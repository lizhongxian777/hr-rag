package com.hrrag.rag;

/**
 * 检索命中项（BM25、向量检索、融合、重排共用同一结构）。
 *
 * @param chunkId  切片 ID
 * @param docId    文档 ID
 * @param docTitle 文档标题
 * @param docNo    标准编号
 * @param content  切片原文
 * @param score    当前阶段的得分（语义随 stage 变化）
 * @param source   来源标记：bm25 / vector / hybrid / rerank / web（联网热点模式）
 * @param url      网页来源链接（仅联网热点模式使用，知识库检索恒为 null）
 */
public record RetrievalHit(Long chunkId,
                           Long docId,
                           String docTitle,
                           String docNo,
                           String content,
                           double score,
                           String source,
                           String url) {

    /** 兼容构造器：知识库检索没有 URL 概念，全部走这个入口 */
    public RetrievalHit(Long chunkId, Long docId, String docTitle, String docNo,
                        String content, double score, String source) {
        this(chunkId, docId, docTitle, docNo, content, score, source, null);
    }

    public RetrievalHit withScore(double newScore, String newSource) {
        return new RetrievalHit(chunkId, docId, docTitle, docNo, content, newScore, newSource, url);
    }
}
