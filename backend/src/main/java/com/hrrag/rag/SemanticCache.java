package com.hrrag.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 语义缓存：相似问题直接返回历史答案，不再走"检索 + 生成"。
 *
 * <p>实现为 Qdrant 的第二个 collection（qa_cache），point 的向量是<b>问题</b>的
 * bge-m3 向量，payload 里带答案全文与溯源快照。查找 = 向量近邻 + 相似度阈值 +
 * TTL 三重校验，全部通过才认为"这个问题我们最近回答过"。</p>
 *
 * <p>为什么用 Qdrant 而不是 MySQL：语义缓存的命中条件是"问题相似"而不是
 * "问题相同"，必须做近邻检索；复用 Qdrant 与已有向量化的基础设施，零新增组件。</p>
 *
 * <p>失效策略：① TTL（默认 6 小时，过期条目直接视为未命中，防止陈旧答案长期驻留）；
 * ② 语料变更主动清空（文档解析/入库/重建时调用 {@link #clear()}），
 * 否则"删了文档但缓存还在引用它"会破坏可溯源承诺。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemanticCache {

    private static final String COLLECTION = "qa_cache";

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final EmbeddingClient embeddingClient;

    @Value("${app.rag.semantic-cache-enabled:true}")
    private boolean enabled;
    @Value("${app.rag.semantic-cache-threshold:0.93}")
    private double threshold;
    @Value("${app.rag.semantic-cache-ttl-hours:6}")
    private int ttlHours;

    private volatile RestClient restClient;
    private final AtomicBoolean ready = new AtomicBoolean(false);

    /** 一次查找的结果：查询向量（供命中失败后写缓存复用）+ 可选的历史答案 */
    public record Lookup(float[] vector, Entry entry) {
    }

    /** 缓存条目（已反序列化为业务对象） */
    public record Entry(String question, String answer, String model, long cachedAt,
                        List<RetrievalHit> sources) {
        public boolean expired(int ttlHours) {
            return System.currentTimeMillis() - cachedAt > Duration.ofHours(ttlHours).toMillis();
        }
    }

    /** 查找：未启用/向量化失败/无相似问题 时返回 entry=null，调用方走正常链路 */
    public Lookup lookup(String question) {
        if (!enabled) {
            return new Lookup(null, null);
        }
        try {
            float[] vector = embeddingClient.embedOne(question);
            ensureCollection();
            Map<String, Object> body = new HashMap<>();
            body.put("vector", vector);
            body.put("limit", 1);
            body.put("with_payload", true);
            body.put("score_threshold", threshold);
            String raw = client().post().uri("/collections/{name}/points/search", COLLECTION)
                    .body(body).retrieve().body(String.class);
            var root = objectMapper.readTree(raw);
            var results = root.path("result");
            if (results.isArray() && !results.isEmpty()) {
                var hit = results.get(0);
                double score = hit.path("score").asDouble(0);
                var payload = hit.path("payload");
                long cachedAt = payload.path("cachedAt").asLong(0);
                if (score >= threshold && !new Entry(null, null, null, cachedAt, null).expired(ttlHours)) {
                    Entry entry = new Entry(
                            payload.path("q").asText(),
                            payload.path("a").asText(),
                            payload.path("m").asText(),
                            cachedAt,
                            fromPayload(payload.path("sources")));
                    log.info("语义缓存命中: score={}, 原问题={}, 耗缓存已存 {} 分钟",
                            String.format("%.3f", score), abbrev(question),
                            (System.currentTimeMillis() - cachedAt) / 60000);
                    return new Lookup(vector, entry);
                }
            }
            return new Lookup(vector, null);
        } catch (Exception e) {
            // 缓存层任何故障都不允许影响问答主链路
            log.warn("语义缓存查找失败（降级为正常问答）: {}", e.getMessage());
            return new Lookup(null, null);
        }
    }

    /** 写入：只有正常生成的回答（有溯源、非空命中）才值得缓存 */
    public void store(String question, float[] vector, String answer, String model,
                      List<RetrievalHit> sources) {
        if (!enabled || vector == null || sources.isEmpty()) {
            return;
        }
        try {
            ensureCollection();
            Map<String, Object> payload = new HashMap<>();
            payload.put("q", question);
            payload.put("a", answer);
            payload.put("m", model);
            payload.put("cachedAt", System.currentTimeMillis());
            List<Map<String, Object>> srcPayload = new ArrayList<>(sources.size());
            for (RetrievalHit h : sources) {
                Map<String, Object> s = new HashMap<>();
                s.put("chunkId", h.chunkId());
                s.put("docId", h.docId());
                s.put("docTitle", h.docTitle());
                s.put("docNo", h.docNo());
                s.put("content", h.content());
                s.put("score", h.score());
                srcPayload.add(s);
            }
            payload.put("sources", srcPayload);
            Map<String, Object> point = Map.of("id", UUID.randomUUID().toString(),
                    "vector", vector, "payload", payload);
            client().put()
                    .uri(uriBuilder -> uriBuilder.path("/collections/{name}/points")
                            .queryParam("wait", true).build(COLLECTION))
                    .body(Map.of("points", List.of(point)))
                    .retrieve().toBodilessEntity();
        } catch (Exception e) {
            log.warn("语义缓存写入失败（不影响本次回答）: {}", e.getMessage());
        }
    }

    /** 语料变更时整体失效：删 collection，下次写入时懒重建 */
    public void clear() {
        if (!enabled) {
            return;
        }
        try {
            client().delete().uri("/collections/{name}", COLLECTION)
                    .retrieve().toBodilessEntity();
            ready.set(false);
            log.info("语义缓存已清空（语料变更）");
        } catch (Exception e) {
            log.warn("语义缓存清空失败: {}", e.getMessage());
        }
    }

    private List<RetrievalHit> fromPayload(com.fasterxml.jackson.databind.JsonNode node) {
        List<RetrievalHit> hits = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return hits;
        }
        for (var s : node) {
            hits.add(new RetrievalHit(
                    s.path("chunkId").isNumber() ? s.path("chunkId").asLong() : null,
                    s.path("docId").isNumber() ? s.path("docId").asLong() : null,
                    s.path("docTitle").asText(null),
                    s.path("docNo").asText(null),
                    s.path("content").asText(null),
                    s.path("score").asDouble(0),
                    "cache"));
        }
        return hits;
    }

    private void ensureCollection() {
        if (ready.get()) {
            return;
        }
        synchronized (this) {
            if (ready.get()) {
                return;
            }
            try {
                client().get().uri("/collections/{name}", COLLECTION)
                        .retrieve().toBodilessEntity();
            } catch (Exception e) {
                client().put().uri("/collections/{name}", COLLECTION)
                        .body(Map.of("vectors", Map.of(
                                "size", properties.embedding().dimension(),
                                "distance", "Cosine")))
                        .retrieve().toBodilessEntity();
                log.info("语义缓存 collection[{}] 创建成功", COLLECTION);
            }
            ready.set(true);
        }
    }

    private RestClient client() {
        if (restClient == null) {
            synchronized (this) {
                if (restClient == null) {
                    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                    factory.setConnectTimeout(5000);
                    factory.setReadTimeout((int) Duration.ofSeconds(
                            properties.qdrant().timeoutSeconds()).toMillis());
                    RestClient.Builder builder = RestClient.builder()
                            .baseUrl("http://" + properties.qdrant().host() + ":" + properties.qdrant().port())
                            .requestFactory(factory)
                            .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE);
                    if (StringUtils.hasText(properties.qdrant().apiKey())) {
                        builder.defaultHeaders(h -> h.set("api-key", properties.qdrant().apiKey()));
                    }
                    restClient = builder.build();
                }
            }
        }
        return restClient;
    }

    private static String abbrev(String s) {
        return s != null && s.length() <= 50 ? s : (s == null ? "" : s.substring(0, 50) + "…");
    }
}
