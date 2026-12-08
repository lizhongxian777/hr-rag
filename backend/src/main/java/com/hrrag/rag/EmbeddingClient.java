package com.hrrag.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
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

/**
 * BGE-M3 向量化客户端。
 *
 * <p>BGE-M3 通过 Xinference / TEI / 自建 FastAPI 部署，对外暴露与 OpenAI 兼容的
 * {@code POST /v1/embeddings} 接口，因此本类只依赖该通用协议，不绑定具体推理框架。</p>
 *
 * <p>配置项：{@code app.embedding.*}（base-url / api-key / model / dimension）。</p>
 */
@Slf4j
@Component
public class EmbeddingClient {

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public EmbeddingClient(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(10).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(60).toMillis());
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** 单条文本向量化 */
    public float[] embedOne(String text) {
        List<float[]> vectors = embed(List.of(text));
        if (vectors.isEmpty()) {
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "向量化服务返回为空");
        }
        return vectors.get(0);
    }

    /**
     * 批量向量化（内部按 batch-size 分批，失败重试 2 次）。
     *
     * @return 与入参顺序一致的向量列表
     */
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        // 空文本会让部分 OpenAI 兼容服务直接返回 data:[]（prompt_tokens=0），
        // 进而在上层被误判为"模型服务异常"。这里提前给出可定位的错误。
        for (String text : texts) {
            if (!StringUtils.hasText(text)) {
                throw new BizException(ResultCode.MODEL_SERVICE_ERROR,
                        "待向量化文本中存在空切片，请先重新解析或清理切片");
            }
        }
        List<float[]> result = new ArrayList<>(texts.size());
        int batchSize = Math.max(1, properties.rag().embeddingBatchSize());
        for (int i = 0; i < texts.size(); i += batchSize) {
            List<String> batch = texts.subList(i, Math.min(i + batchSize, texts.size()));
            result.addAll(embedBatchWithRetry(batch));
        }
        return result;
    }

    private List<float[]> embedBatchWithRetry(List<String> batch) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                return doEmbed(batch);
            } catch (Exception e) {
                last = new BizException(ResultCode.MODEL_SERVICE_ERROR,
                        "向量化失败（" + properties.embedding().model() + "）: " + e.getMessage());
                log.warn("向量化第 {} 次失败: {}", attempt, e.getMessage());
                sleep(500L * attempt);
            }
        }
        throw last == null ? new BizException(ResultCode.MODEL_SERVICE_ERROR) : last;
    }

    private List<float[]> doEmbed(List<String> batch) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("model", properties.embedding().model());
        body.put("input", batch);
        String raw = restClient.post()
                // 拼接绝对地址，避免 baseUrl 带 /v1 前缀时路径被覆盖
                .uri(trimTrailingSlash(properties.embedding().baseUrl()) + "/embeddings")
                .headers(h -> {
                    if (StringUtils.hasText(properties.embedding().apiKey())) {
                        h.setBearerAuth(properties.embedding().apiKey());
                    }
                })
                .body(body)
                .retrieve()
                .body(String.class);
        JsonNode root = objectMapper.readTree(raw);
        JsonNode data = root.path("data");
        if (!data.isArray() || data.isEmpty()) {
            throw new IllegalStateException("返回结构异常（data 为空，通常表示服务未处理任何文本，"
                    + "请检查 embedding 地址 / 模型名 / 切片正文）: " + truncateRaw(raw));
        }
        if (data.size() != batch.size()) {
            throw new IllegalStateException("返回向量数量(" + data.size() + ")与入参文本数("
                    + batch.size() + ")不一致，模型可能只处理了部分文本");
        }
        List<float[]> vectors = new ArrayList<>(data.size());
        for (JsonNode item : data) {
            JsonNode array = item.path("embedding");
            if (!array.isArray() || array.isEmpty()) {
                throw new IllegalStateException("返回结构中缺少 embedding 向量: " + truncateRaw(raw));
            }
            float[] vector = new float[array.size()];
            for (int i = 0; i < array.size(); i++) {
                vector[i] = (float) array.get(i).asDouble();
            }
            vectors.add(vector);
        }
        // 维度校验：防止误配模型导致写入 Qdrant 失败
        int expect = properties.embedding().dimension();
        if (expect > 0 && vectors.get(0).length != expect) {
            throw new IllegalStateException("向量维度不匹配，期望 " + expect + "，实际 " + vectors.get(0).length);
        }
        return vectors;
    }

    public int dimension() {
        return properties.embedding().dimension();
    }

    private static String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String truncateRaw(String raw) {
        if (raw == null) {
            return "(空响应)";
        }
        return raw.length() <= 400 ? raw : raw.substring(0, 400) + "…";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
