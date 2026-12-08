package com.hrrag.rag;

import com.hrrag.entity.KbChunk;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 内存版 BM25 关键词检索索引。
 *
 * <p><b>为什么需要 BM25：</b>向量检索对"GB 50327-2001""4.1.2 条""闭水试验 24h"这类
 * 精确编号/数字/专有名词不敏感，而家装规范问答恰恰高度依赖这些精确匹配，
 * 因此采用 BM25 + 向量的混合检索互补。</p>
 *
 * <p><b>中文分词策略：</b>引入 IK/jieba 会增加部署复杂度，本系统采用"字二元组（bigram）+ 英文单词"
 * 的轻量方案：对中文连续串生成相邻两字组合，既保留"防水""闭水"等术语的区分度，
 * 又不需要维护词典，适合毕设规模（万级切片）的数据量。</p>
 *
 * <p><b>索引更新：</b>文档入库、切片编辑、切片删除后调用 {@link #rebuild(List)} 全量重建。
 * 万级切片重建耗时在百毫秒级，配合读写锁即可满足演示与小型生产场景。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Bm25Index {

    /* BM25 经验参数：k1 控制词频饱和，b 控制文档长度归一化强度 */
    private static final double K1 = 1.2;
    private static final double B = 0.75;

    private final com.hrrag.mapper.KbChunkMapper chunkMapper;

    /** chunkId -> 文档信息与长度 */
    private final Map<Long, DocEntry> docStore = new ConcurrentHashMap<>();
    /** term -> (chunkId -> 词频) */
    private final Map<String, Map<Long, Integer>> invertedIndex = new ConcurrentHashMap<>();

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile double avgDocLength = 1.0;
    private volatile int totalDocs = 0;
    private volatile boolean initialized = false;

    /** 索引中的一条切片 */
    private record DocEntry(Long chunkId, Long docId, String docTitle, String docNo,
                            String content, int length) {
    }

    /** 应用启动后异步预热（DB 未就绪时不影响启动） */
    @PostConstruct
    public void init() {
        try {
            rebuildFromDatabase();
        } catch (Exception e) {
            log.warn("BM25 索引预热失败（可稍后手动重建）: {}", e.getMessage());
        }
    }

    /** 从数据库全量重建索引 */
    public void rebuildFromDatabase() {
        List<KbChunk> chunks = chunkMapper.selectSearchable();
        rebuild(chunks);
    }

    /**
     * 用给定切片集合重建索引。
     *
     * <p>采用"先构建新索引，再整体替换"的方式，避免重建期间检索到半成品数据。</p>
     */
    public void rebuild(List<KbChunk> chunks) {
        Map<Long, DocEntry> newDocs = new HashMap<>();
        Map<String, Map<Long, Integer>> newIndex = new HashMap<>();
        long totalLength = 0;

        for (KbChunk chunk : chunks) {
            if (chunk.getContent() == null || chunk.getContent().isBlank()) {
                continue;
            }
            List<String> terms = tokenize(chunk.getContent());
            DocEntry entry = new DocEntry(chunk.getId(), chunk.getDocId(), chunk.getDocTitle(),
                    chunk.getDocNo(), chunk.getContent(), terms.size());
            newDocs.put(chunk.getId(), entry);
            totalLength += terms.size();
            for (String term : terms) {
                newIndex.computeIfAbsent(term, k -> new HashMap<>())
                        .merge(chunk.getId(), 1, Integer::sum);
            }
        }

        lock.writeLock().lock();
        try {
            docStore.clear();
            docStore.putAll(newDocs);
            invertedIndex.clear();
            invertedIndex.putAll(newIndex);
            totalDocs = newDocs.size();
            avgDocLength = totalDocs == 0 ? 1.0 : (double) totalLength / totalDocs;
            initialized = true;
        } finally {
            lock.writeLock().unlock();
        }
        log.info("BM25 索引重建完成：切片 {} 条，词项 {} 个，平均长度 {}", totalDocs, invertedIndex.size(),
                Math.round(avgDocLength * 100) / 100.0);
    }

    /**
     * BM25 检索。
     *
     * @param query 用户问题
     * @param topK  返回条数
     */
    public List<RetrievalHit> search(String query, int topK) {
        if (!initialized) {
            rebuildFromDatabase();
        }
        List<String> queryTerms = tokenize(query);
        if (queryTerms.isEmpty() || totalDocs == 0) {
            return List.of();
        }
        Map<Long, Double> scores = new HashMap<>();
        Set<String> distinctTerms = new HashSet<>(queryTerms);

        lock.readLock().lock();
        try {
            int docCount = totalDocs;
            double avgLen = avgDocLength;
            for (String term : distinctTerms) {
                Map<Long, Integer> postings = invertedIndex.get(term);
                if (postings == null || postings.isEmpty()) {
                    continue;
                }
                // IDF：出现该词的文档越少，权重越高
                double idf = Math.log(1 + (docCount - postings.size() + 0.5) / (postings.size() + 0.5));
                for (Map.Entry<Long, Integer> posting : postings.entrySet()) {
                    DocEntry entry = docStore.get(posting.getKey());
                    if (entry == null) {
                        continue;
                    }
                    double tf = posting.getValue();
                    double denom = tf + K1 * (1 - B + B * entry.length() / avgLen);
                    double score = idf * tf * (K1 + 1) / denom;
                    scores.merge(posting.getKey(), score, Double::sum);
                }
            }
        } finally {
            lock.readLock().unlock();
        }

        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(topK)
                .map(e -> {
                    DocEntry d = docStore.get(e.getKey());
                    return new RetrievalHit(d.chunkId(), d.docId(), d.docTitle(), d.docNo(),
                            d.content(), e.getValue(), "bm25");
                })
                .toList();
    }

    /**
     * 轻量分词：中文按 bigram，英文/数字按整词，过滤单字停用与纯标点。
     */
    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return tokens;
        }
        String lower = text.toLowerCase();
        StringBuilder cjk = new StringBuilder();
        StringBuilder latin = new StringBuilder();

        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (isCjk(c)) {
                flushLatin(latin, tokens);
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushCjk(cjk, tokens);
                latin.append(c);
            } else {
                flushLatin(latin, tokens);
                flushCjk(cjk, tokens);
            }
        }
        flushLatin(latin, tokens);
        flushCjk(cjk, tokens);
        return tokens;
    }

    private static void flushLatin(StringBuilder latin, List<String> tokens) {
        if (latin.length() > 1) {
            tokens.add(latin.toString());
        }
        latin.setLength(0);
    }

    private static void flushCjk(StringBuilder cjk, List<String> tokens) {
        String s = cjk.toString();
        if (s.length() == 1) {
            tokens.add(s);
        } else if (s.length() > 1) {
            for (int i = 0; i + 1 < s.length(); i++) {
                tokens.add(s.substring(i, i + 2));
            }
        }
        cjk.setLength(0);
    }

    private static boolean isCjk(char c) {
        return c >= '\u4e00' && c <= '\u9fa5';
    }

    /** 索引规模（管理端展示） */
    public Map<String, Object> stats() {
        return Map.of("chunks", totalDocs, "terms", invertedIndex.size(),
                "avgLength", Math.round(avgDocLength * 100) / 100.0);
    }

    /** 排序辅助：按分数降序 */
    public static Comparator<RetrievalHit> byScoreDesc() {
        return Comparator.comparingDouble(RetrievalHit::score).reversed();
    }
}
