package com.hrrag.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * CrossEncoder 重排客户端（BGE-Reranker-v2-M3）。
 *
 * <p><b>为什么需要重排：</b>BM25 与向量检索都是"双塔/稀疏"召回，只能粗筛；
 * CrossEncoder 把 (query, passage) 拼接后送入同一个模型打分，能显著提升
 * "同义但表述不同"场景的排序质量，是 RAG 中性价比最高的精度提升手段。</p>
 *
 * <p>降级策略：重排服务不可用时记录警告并沿用融合排序，保证问答链路不中断，
 * 这一点在论文"系统可用性"部分可作为设计取舍说明。</p>
 */
@Slf4j
@Component
public class RerankClient {

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public RerankClient(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout((int) Duration.ofSeconds(properties.rerank().timeoutSeconds()).toMillis());
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** 重排结果：documents 中的下标 + 相关性得分 */
    public record Result(int index, double score) {
    }

    /**
     * 对候选片段重排。
     *
     * @param query     用户问题
     * @param documents 候选原文列表
     * @param topN      保留条数
     * @return 按得分降序的结果；服务异常时返回空列表（调用方降级）
     */
    public List<Result> rerank(String query, List<String> documents, int topN) {
        if (!properties.rerank().enabled() || documents.isEmpty()) {
            return List.of();
        }
        try {
            return call(query, documents, topN);
        } catch (Exception e) {
            log.warn("CrossEncoder 重排失败，降级为融合排序: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 连通性自检：用两条短文本真实打一次重排接口。
     *
     * <p>与 {@link #rerank} 的区别是不吞异常 —— 自检要的就是失败原因，
     * 面板上显示"重排不可用"却看不到是 401 还是 404，等于没自检。</p>
     *
     * @return {@code null} 表示正常；否则返回错误原因（未启用时返回提示文案）
     */
    public String probe() {
        if (!properties.rerank().enabled()) {
            return "未启用（enabled=false，检索降级为 RRF 融合顺序）";
        }
        try {
            call("自检", List.of("卫生间防水层应上翻至墙面", "电线穿管敷设"), 1);
            return null;
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    /** 真正发请求的那一层：把报文差异与解析都收在这里，异常向上抛 */
    private List<Result> call(String query, List<String> documents, int topN) throws Exception {
        Map<String, Object> body = new HashMap<>();
        String url;
        if (dashscope()) {
            // 百炼 gte-rerank：query/documents 包在 input 里，top_n 在 parameters 里
            body.put("model", properties.rerank().model());
            body.put("input", Map.of("query", query, "documents", documents));
            body.put("parameters", Map.of("return_documents", false, "top_n", topN));
            url = trimTrailingSlash(properties.rerank().baseUrl()) + "/text-rerank";
        } else {
            // Xinference / TEI 原生格式
            body.put("model", properties.rerank().model());
            body.put("query", query);
            body.put("documents", documents);
            body.put("top_n", topN);
            body.put("return_documents", false);
            url = trimTrailingSlash(properties.rerank().baseUrl()) + "/rerank";
        }

        String raw = restClient.post()
                .uri(url)
                .headers(h -> {
                    if (StringUtils.hasText(properties.rerank().apiKey())) {
                        h.setBearerAuth(properties.rerank().apiKey());
                    }
                })
                .body(body)
                .retrieve()
                .body(String.class);

        return parse(raw);
    }

    /** 是否使用阿里云百炼的重排协议：显式配置优先，其次看地址里是否含 dashscope */
    private boolean dashscope() {
        String protocol = properties.rerank().protocol();
        if (StringUtils.hasText(protocol)) {
            return "DASHSCOPE".equalsIgnoreCase(protocol.trim());
        }
        String url = properties.rerank().baseUrl();
        return url != null && url.contains("dashscope");
    }

    /**
     * 兼容三种返回格式：
     * <ul>
     *   <li>Xinference：{@code {"results":[{"index":0,"relevance_score":0.87}]}}</li>
     *   <li>TEI：顶层数组 {@code [{"index":0,"score":0.87}]}</li>
     *   <li>百炼 gte-rerank：{@code {"output":{"results":[{"index":0,"relevance_score":0.87}]}}}</li>
     * </ul>
     */
    private List<Result> parse(String raw) throws Exception {
        JsonNode root = objectMapper.readTree(raw);
        JsonNode array = root.isArray() ? root
                : root.has("results") ? root.path("results")
                : root.path("output").path("results");
        List<Result> results = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode node : array) {
                int index = node.path("index").asInt(-1);
                double score = node.has("relevance_score") ? node.path("relevance_score").asDouble()
                        : node.path("score").asDouble();
                if (index >= 0) {
                    results.add(new Result(index, score));
                }
            }
        }
        results.sort((a, b) -> Double.compare(b.score(), a.score()));
        return results;
    }

    public boolean enabled() {
        return properties.rerank().enabled();
    }

    private static String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
