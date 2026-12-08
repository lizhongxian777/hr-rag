package com.hrrag.rag;

import com.hrrag.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 混合检索器：BM25 关键词召回 + 向量语义召回 → RRF 融合 → CrossEncoder 重排。
 *
 * <p><b>RRF（Reciprocal Rank Fusion）：</b>不同检索器的分数量纲不可比（BM25 无上界、
 * 余弦相似度在 0~1），直接加权求和需要反复调参。RRF 只利用"名次"：
 * {@code score = Σ 1 / (k + rank)}，无需归一化即可稳定融合，是工业界常用的做法。</p>
 *
 * <p><b>完整链路：</b>
 * <ol>
 *   <li>BM25 取 Top-20：负责标准编号、条文号、专有名词的精确命中；</li>
 *   <li>BGE-M3 向量检索取 Top-20：负责"同义表述/口语化提问"的语义命中；</li>
 *   <li>RRF 融合后保留 20 条候选；</li>
 *   <li>BGE-Reranker 交叉编码重排，取 Top-6 送入 Qwen。</li>
 * </ol>
 * 本类只负责"召回与排序"，生成逻辑在 {@link RagQaService}，便于分别做消融实验。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HybridRetriever {

    private final Bm25Index bm25Index;
    private final EmbeddingClient embeddingClient;
    private final QdrantClient qdrantClient;
    private final RerankClient rerankClient;
    private final AppProperties properties;

    /**
     * 相关度下限（输出门槛 + 拒答线）：低于该值的溯源原文不输出，
     * 且最高分仍低于它时判定"知识库未覆盖"，直接走固定拒答。
     * 0.2 的取值依据：实测 bge-reranker-v2-m3 对无关问题最高分 0.007、
     * 弱相关 0.19~0.2、强相关 0.7+；置 0 即关闭闸门。
     */
    @Value("${app.rag.min-rerank-score:0.2}")
    private double minRerankScore;

    /** 存在高相关原文（≥0.8）时，其余片段的保留下限 */
    private static final double STRONG_SCORE = 0.8;
    private static final double STRONG_KEEP_SCORE = 0.5;
    /** 溯源原文最多输出条数 */
    private static final int MAX_OUTPUT_SOURCES = 5;

    /**
     * 执行混合检索。
     *
     * @param question 用户问题
     * @return 重排后的片段列表（按相关性降序）
     */
    public List<RetrievalHit> retrieve(String question) {
        AppProperties.Rag rag = properties.rag();
        long start = System.currentTimeMillis();

        // ---------- 1+2. 双路召回 + RRF 融合 ----------
        FusionResult fused = fuse(question, rag.fusionTopK());
        List<RetrievalHit> candidates = fused.candidates();
        if (candidates.isEmpty()) {
            log.info("混合检索无命中: question={}", abbreviate(question));
            return List.of();
        }

        // ---------- 3. CrossEncoder 重排 ----------
        List<RetrievalHit> ranked = rerank(question, candidates, rag.rerankTopN());

        // ---------- 4. 相关度过滤（防幻觉闸门 + 输出规则） ----------
        List<RetrievalHit> output = applyRelevancePolicy(ranked, question);

        log.info("混合检索完成: bm25={}, vector={}, 候选={}, 输出={}, 耗时={}ms, question={}",
                fused.bm25Count(), fused.vectorCount(), candidates.size(), output.size(),
                System.currentTimeMillis() - start, abbreviate(question));
        return output;
    }

    /**
     * 消融实验入口：按指定模式只跑检索链路的一部分，供论文对比 BM25 / 向量 / 混合 / 重排的贡献。
     *
     * <p>模式说明：{@code bm25} 纯关键词；{@code vector} 纯向量；{@code fusion} 双路召回 + RRF（不重排）；
     * {@code rerank} 融合后再 CrossEncoder 重排（不卡相关度闸门，便于观察原始分排序）；
     * {@code full} 即线上真实链路（含闸门与输出规则）。</p>
     *
     * @param question 用户问题
     * @param mode     bm25 / vector / fusion / rerank / full
     * @param topK     返回条数
     */
    public List<RetrievalHit> retrieveForEval(String question, String mode, int topK) {
        AppProperties.Rag rag = properties.rag();
        return switch (mode == null ? "full" : mode.toLowerCase()) {
            case "bm25" -> safeBm25(question, topK);
            case "vector" -> safeVector(question, topK);
            case "fusion" -> fuse(question, Math.max(topK, rag.fusionTopK())).candidates()
                    .stream().limit(topK).toList();
            case "rerank" -> rerank(question, fuse(question, rag.fusionTopK()).candidates(), topK);
            default -> retrieve(question);
        };
    }

    /** 融合中间结果（带回路计数，供日志与消融统计） */
    private record FusionResult(List<RetrievalHit> candidates, int bm25Count, int vectorCount) {
    }

    /** 双路召回 + RRF 融合（不含重排与闸门，独立成方法供消融实验复用） */
    private FusionResult fuse(String question, int fusionTopK) {
        AppProperties.Rag rag = properties.rag();
        List<RetrievalHit> keywordHits = safeBm25(question, rag.keywordTopK());
        List<RetrievalHit> vectorHits = safeVector(question, rag.vectorTopK());

        Map<Long, Double> fusionScore = new LinkedHashMap<>();
        Map<Long, RetrievalHit> hitMap = new LinkedHashMap<>();
        accumulate(keywordHits, fusionScore, hitMap, rag.rrfK());
        accumulate(vectorHits, fusionScore, hitMap, rag.rrfK());

        List<RetrievalHit> candidates = fusionScore.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(fusionTopK)
                .map(e -> hitMap.get(e.getKey()).withScore(e.getValue(), "hybrid"))
                .toList();
        return new FusionResult(candidates, keywordHits.size(), vectorHits.size());
    }

    /**
     * 相关度输出规则（仅当重排真正生效，即 score 为 CrossEncoder 语义分时应用）：
     * <ol>
     *   <li>最高分低于 {@code min-rerank-score}(0.2)：知识库未覆盖，返回空 → 上层固定拒答，不调用大模型；</li>
     *   <li>存在 ≥0.8 的高相关原文：只保留 >0.5 的片段（弱片段会稀释答案并诱导模型脑补）；</li>
     *   <li>其余情况：保留所有 ≥0.2 的片段；</li>
     *   <li>无论哪种情况，都按分数从高到低最多输出 5 条。</li>
     * </ol>
     * 重排降级时 score 是 RRF 融合分（0.016 量级），与语义分量纲不同，直接跳过本规则。
     */
    private List<RetrievalHit> applyRelevancePolicy(List<RetrievalHit> ranked, String question) {
        if (ranked.isEmpty() || !"rerank".equals(ranked.get(0).source())) {
            // 重排降级：score 是 RRF 融合分，量纲不同，只限制输出条数
            return ranked.stream().limit(MAX_OUTPUT_SOURCES).toList();
        }
        double topScore = ranked.get(0).score();
        if (topScore < minRerankScore) {
            log.info("重排最高分 {} 低于阈值 {}，判定知识库未覆盖: question={}",
                    String.format("%.4f", topScore), minRerankScore, abbreviate(question));
            return List.of();
        }
        double keepAbove = topScore >= STRONG_SCORE ? STRONG_KEEP_SCORE : minRerankScore;
        List<RetrievalHit> filtered = ranked.stream()
                // 重排不足时 rerank() 会用融合片段补齐，那些是 RRF 分值，必须剔除
                .filter(h -> "rerank".equals(h.source()) && h.score() >= keepAbove)
                .limit(MAX_OUTPUT_SOURCES)
                .toList();
        if (filtered.isEmpty()) {
            log.info("全部片段相关度低于 {}，判定知识库未覆盖", keepAbove);
            return List.of();
        }
        return filtered;
    }

    /* ------------------------------ 内部实现 ------------------------------ */

    private List<RetrievalHit> safeBm25(String question, int topK) {
        try {
            return bm25Index.search(question, topK);
        } catch (Exception e) {
            log.warn("BM25 检索失败: {}", e.getMessage());
            return List.of();
        }
    }

    private List<RetrievalHit> safeVector(String question, int topK) {
        try {
            float[] vector = embeddingClient.embedOne(question);
            return qdrantClient.search(vector, topK, properties.rag().minVectorScore()).stream()
                    .map(hit -> {
                        Map<String, Object> payload = hit.getPayload();
                        return new RetrievalHit(
                                asLong(payload.get("chunk_id")),
                                asLong(payload.get("doc_id")),
                                asString(payload.get("doc_title")),
                                asString(payload.get("doc_no")),
                                asString(payload.get("content")),
                                hit.getScore(),
                                "vector");
                    })
                    .filter(h -> h.content() != null && !h.content().isBlank())
                    .toList();
        } catch (Exception e) {
            // 向量库不可用时仍然返回 BM25 结果，保证系统可用
            log.warn("向量检索失败，降级为纯关键词检索: {}", e.getMessage());
            return List.of();
        }
    }

    /** 累加 RRF 分数；同一 chunk 在两路都命中时分数叠加，体现"双重确认" */
    private void accumulate(List<RetrievalHit> hits, Map<Long, Double> fusionScore,
                            Map<Long, RetrievalHit> hitMap, int k) {
        for (int i = 0; i < hits.size(); i++) {
            RetrievalHit hit = hits.get(i);
            double score = 1.0 / (k + i + 1);
            fusionScore.merge(hit.chunkId(), score, Double::sum);
            hitMap.putIfAbsent(hit.chunkId(), hit);
        }
    }

    private List<RetrievalHit> rerank(String question, List<RetrievalHit> candidates, int topN) {
        if (!rerankClient.enabled() || candidates.size() <= 1) {
            return candidates.stream().limit(topN).toList();
        }
        List<String> documents = candidates.stream().map(RetrievalHit::content).toList();
        List<RerankClient.Result> results = rerankClient.rerank(question, documents, topN);
        if (results.isEmpty()) {
            // 降级：保持 RRF 顺序
            return candidates.stream().limit(topN).toList();
        }
        List<RetrievalHit> reranked = new ArrayList<>();
        for (RerankClient.Result r : results) {
            if (r.index() >= 0 && r.index() < candidates.size()) {
                reranked.add(candidates.get(r.index()).withScore(r.score(), "rerank"));
            }
        }
        // 重排结果不足时用融合结果补齐，避免上下文过少
        if (reranked.size() < topN) {
            for (RetrievalHit hit : candidates) {
                if (reranked.size() >= topN) {
                    break;
                }
                boolean exists = reranked.stream().anyMatch(x -> x.chunkId().equals(hit.chunkId()));
                if (!exists) {
                    reranked.add(hit);
                }
            }
        }
        return reranked.stream()
                .sorted(Comparator.comparingDouble(RetrievalHit::score).reversed())
                .limit(topN)
                .toList();
    }

    private static Long asLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 40 ? text : text.substring(0, 40) + "...";
    }
}
