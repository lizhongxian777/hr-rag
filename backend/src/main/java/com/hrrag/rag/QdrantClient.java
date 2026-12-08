package com.hrrag.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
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
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Qdrant 向量库轻量客户端（直接调用 Qdrant REST API）。
 *
 * <p>为什么不用 Spring AI 的 QdrantVectorStore：本系统需要自定义 point payload
 * （doc_id / 标准号 / 原文片段）以及按文档批量删除的能力，直接封装 REST 更可控，
 * 也便于在论文中说明"向量库读写"的具体过程。</p>
 *
 * <p>Collection 采用懒初始化：应用启动不依赖 Qdrant 在线，首次写入/检索时自动建表。</p>
 */
@Slf4j
@Component
public class QdrantClient {

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final AtomicBoolean collectionReady = new AtomicBoolean(false);

    public QdrantClient(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout((int) Duration.ofSeconds(properties.qdrant().timeoutSeconds()).toMillis());
        this.restClient = RestClient.builder()
                .baseUrl("http://" + properties.qdrant().host() + ":" + properties.qdrant().port())
                .requestFactory(factory)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                // 云端 Qdrant 需要 api-key，本地 docker 部署留空即可
                .defaultHeaders(headers -> {
                    if (StringUtils.hasText(properties.qdrant().apiKey())) {
                        headers.set("api-key", properties.qdrant().apiKey());
                    }
                })
                .build();
    }

    /** 检索命中结果 */
    @Getter
    public static class Hit {
        private final String pointId;
        private final double score;
        private final Map<String, Object> payload;

        public Hit(String pointId, double score, Map<String, Object> payload) {
            this.pointId = pointId;
            this.score = score;
            this.payload = payload;
        }
    }

    /** 待写入的向量点 */
    public record Point(String id, float[] vector, Map<String, Object> payload) {
    }

    /** 确保 collection 存在（不存在则按配置维度创建，余弦距离） */
    public void ensureCollection() {
        if (collectionReady.get()) {
            return;
        }
        synchronized (this) {
            if (collectionReady.get()) {
                return;
            }
            try {
                restClient.get().uri("/collections/{name}", properties.qdrant().collection())
                        .retrieve().toBodilessEntity();
                collectionReady.set(true);
                return;
            } catch (Exception e) {
                log.info("Qdrant collection[{}] 不存在，准备创建", properties.qdrant().collection());
            }
            Map<String, Object> body = Map.of(
                    "vectors", Map.of("size", properties.embedding().dimension(), "distance", "Cosine"));
            restClient.put().uri("/collections/{name}", properties.qdrant().collection())
                    .body(body).retrieve().toBodilessEntity();
            collectionReady.set(true);
            log.info("Qdrant collection[{}] 创建成功，维度={}", properties.qdrant().collection(),
                    properties.embedding().dimension());
        }
    }

    /** 批量写入/更新向量（wait=true 保证立即可检索） */
    public void upsert(List<Point> points) {
        if (points == null || points.isEmpty()) {
            return;
        }
        ensureCollection();
        List<Map<String, Object>> payloadPoints = new ArrayList<>(points.size());
        for (Point p : points) {
            Map<String, Object> item = new HashMap<>();
            item.put("id", p.id());
            item.put("vector", p.vector());
            item.put("payload", p.payload());
            payloadPoints.add(item);
        }
        restClient.put()
                .uri(uriBuilder -> uriBuilder.path("/collections/{name}/points")
                        .queryParam("wait", true).build(properties.qdrant().collection()))
                .body(Map.of("points", payloadPoints))
                .retrieve()
                .toBodilessEntity();
    }

    /** 向量检索 */
    public List<Hit> search(float[] vector, int limit, double scoreThreshold) {
        ensureCollection();
        Map<String, Object> body = new HashMap<>();
        body.put("vector", vector);
        body.put("limit", limit);
        body.put("with_payload", true);
        if (scoreThreshold > 0) {
            body.put("score_threshold", scoreThreshold);
        }
        String raw = restClient.post()
                .uri("/collections/{name}/points/search", properties.qdrant().collection())
                .body(body)
                .retrieve()
                .body(String.class);
        return parseHits(raw);
    }

    /** 按文档删除全部向量（文档废弃/删除时调用） */
    public void deleteByDocId(Long docId) {
        ensureCollection();
        Map<String, Object> filter = Map.of("must", List.of(
                Map.of("key", "doc_id", "match", Map.of("value", docId))));
        restClient.post()
                .uri(uriBuilder -> uriBuilder.path("/collections/{name}/points/delete")
                        .queryParam("wait", true).build(properties.qdrant().collection()))
                .body(Map.of("filter", filter))
                .retrieve()
                .toBodilessEntity();
    }

    /** 按 point id 删除（切片删除/禁用时调用） */
    public void deleteByIds(List<String> pointIds) {
        if (pointIds == null || pointIds.isEmpty()) {
            return;
        }
        ensureCollection();
        restClient.post()
                .uri(uriBuilder -> uriBuilder.path("/collections/{name}/points/delete")
                        .queryParam("wait", true).build(properties.qdrant().collection()))
                .body(Map.of("points", pointIds))
                .retrieve()
                .toBodilessEntity();
    }

    /** collection 中的向量数量（管理端展示） */
    public long count() {
        try {
            ensureCollection();
            String raw = restClient.post()
                    .uri("/collections/{name}/points/count", properties.qdrant().collection())
                    .body(Map.of("exact", true))
                    .retrieve().body(String.class);
            return objectMapper.readTree(raw).path("result").path("count").asLong(0);
        } catch (Exception e) {
            log.warn("查询 Qdrant 数量失败: {}", e.getMessage());
            return 0;
        }
    }

    /**
     * 按 doc_id 精确统计该文档的 point 数（-1 表示向量库不可用）。
     *
     * <p>管理端"核对入库"用它替代全局 count：全局点数增长无法证明某篇文档真的写入了向量库。</p>
     */
    public long countByDocId(Long docId) {
        try {
            ensureCollection();
            Map<String, Object> body = new HashMap<>();
            body.put("exact", true);
            body.put("filter", Map.of("must", List.of(
                    Map.of("key", "doc_id", "match", Map.of("value", docId)))));
            String raw = restClient.post()
                    .uri("/collections/{name}/points/count", properties.qdrant().collection())
                    .body(body)
                    .retrieve().body(String.class);
            return objectMapper.readTree(raw).path("result").path("count").asLong(0);
        } catch (Exception e) {
            log.warn("按文档统计 Qdrant 点数失败: {}", e.getMessage());
            return -1;
        }
    }

    private List<Hit> parseHits(String raw) {
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode result = root.path("result");
            List<Hit> hits = new ArrayList<>();
            if (result.isArray()) {
                for (JsonNode node : result) {
                    Map<String, Object> payload = objectMapper.convertValue(
                            node.path("payload"), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                            });
                    hits.add(new Hit(node.path("id").asText(), node.path("score").asDouble(), payload));
                }
            }
            return hits;
        } catch (Exception e) {
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "Qdrant 返回解析失败");
        }
    }

    public String collectionName() {
        return properties.qdrant().collection();
    }

    public boolean isAvailable() {
        try {
            restClient.get().uri("/collections").retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 供配置检查接口展示 */
    public String baseUrl() {
        return "http://" + properties.qdrant().host() + ":" + properties.qdrant().port()
                + (StringUtils.hasText(properties.qdrant().apiKey()) ? "（已配置 API Key）" : "");
    }
}
