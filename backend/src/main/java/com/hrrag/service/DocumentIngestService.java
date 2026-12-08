package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.config.AppProperties;
import com.hrrag.entity.KbChunk;
import com.hrrag.entity.KbDocument;
import com.hrrag.mapper.KbChunkMapper;
import com.hrrag.mapper.KbDocumentMapper;
import com.hrrag.rag.Bm25Index;
import com.hrrag.rag.EmbeddingClient;
import com.hrrag.rag.QdrantClient;
import com.hrrag.rag.SemanticCache;
import com.hrrag.service.document.ChunkSplitter;
import com.hrrag.service.document.DocumentTextExtractor;
import com.hrrag.service.document.TextCleaner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.File;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 文档入库流水线：解析 → 清洗 → 分块 → 向量化 → 写入 Qdrant。
 *
 * <p>单独抽出本类的原因：
 * <ol>
 *   <li>解析与向量化耗时长（PDF 可能数十秒），必须异步执行，不能占用 HTTP 线程；</li>
 *   <li>Spring 的 {@code @Async} 基于代理，同类内部调用不会异步，因此由
 *       {@link DocumentService} 通过注入的 Bean 调用来触发。</li>
 * </ol>
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentIngestService {

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final FileStorageService storageService;
    private final DocumentTextExtractor textExtractor;
    private final TextCleaner textCleaner;
    private final ChunkSplitter chunkSplitter;
    private final EmbeddingClient embeddingClient;
    private final QdrantClient qdrantClient;
    private final Bm25Index bm25Index;
    private final SemanticCache semanticCache;
    private final AppProperties properties;

    /** 异步解析（审核通过后调用） */
    @Async("taskExecutor")
    public void parseAsync(Long docId) {
        try {
            parse(docId);
        } catch (Exception e) {
            log.error("文档[{}]解析失败", docId, e);
        }
    }

    /** 异步向量化 */
    @Async("taskExecutor")
    public void indexAsync(Long docId) {
        try {
            index(docId);
        } catch (Exception e) {
            log.error("文档[{}]向量化失败", docId, e);
        }
    }

    /**
     * 解析并分块（同步实现，供异步方法与测试直接调用）。
     */
    public void parse(Long docId) {
        KbDocument doc = documentMapper.selectById(docId);
        if (doc == null) {
            return;
        }
        updateStatus(docId, "PARSING");
        try {
            Path path = storageService.resolve(doc.getFilePath());
            File file = path.toFile();
            DocumentTextExtractor.Extracted extracted = textExtractor.extract(file, doc.getFileType(), doc.getTitle());
            String cleaned = textCleaner.clean(extracted.text());
            if (cleaned.isBlank()) {
                throw new IllegalStateException("解析结果为空，可能是扫描版 PDF（需先 OCR）");
            }
            List<String> pieces = chunkSplitter.split(cleaned,
                    properties.rag().chunkSize(), properties.rag().chunkOverlap());

            // 重新解析时先清理旧切片及其向量，避免重复
            clearChunks(docId);

            List<KbChunk> chunks = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                KbChunk chunk = new KbChunk();
                chunk.setDocId(docId);
                chunk.setChunkIndex(i);
                chunk.setContent(pieces.get(i));
                chunk.setCharCount(pieces.get(i).length());
                chunk.setEmbeddingStatus(0);
                chunk.setEnabled(1);
                chunkMapper.insert(chunk);
                chunks.add(chunk);
            }

            // PDF 内部标题更准确时同步更新
            String title = (doc.getTitle() == null || doc.getTitle().isBlank())
                    && StringUtils.hasText(extracted.title()) ? extracted.title() : null;
            // 用 lambdaUpdate 显式 SET NULL：MyBatis-Plus 的 updateById 默认 NOT_NULL 策略
            // 会静默丢弃 setErrorMsg(null)，导致"成功后红字仍在"的历史错误残留。
            markSuccess(docId, "PARSED", chunks.size(), cleaned.length(), title);
            // 切片一旦落库就必须立刻刷新 BM25 内存索引：
            // 否则"审核通过 → 解析完成"后仍检索不到，要等向量化或重启才会生效
            bm25Index.rebuildFromDatabase();
            semanticCache.clear();
            log.info("文档[{}]解析完成：{} 字符，{} 个切片", docId, cleaned.length(), chunks.size());
        } catch (Exception e) {
            log.error("文档[{}]解析异常", docId, e);
            markFailure(docId, "PENDING_REVIEW", e.getMessage());
        }
    }

    /**
     * 向量化并写入 Qdrant。
     *
     * <p>只有 PARSED / INDEXED 状态允许执行；写入成功后文档状态置为 INDEXED，
     * 这是"内容进入可检索知识库"的唯一入口。</p>
     */
    public void index(Long docId) {
        KbDocument doc = documentMapper.selectById(docId);
        if (doc == null) {
            return;
        }
        List<KbChunk> enabled = chunkMapper.selectList(
                Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, docId).eq(KbChunk::getEnabled, 1));
        // 空/纯空白切片会让 OpenAI 兼容的 embedding 服务返回 data:[]（prompt_tokens=0），
        // 进而在上层被记成"模型服务异常"，必须在送向量化之前剔除。
        List<KbChunk> chunks = enabled.stream()
                .filter(c -> StringUtils.hasText(c.getContent())).toList();
        if (chunks.isEmpty()) {
            log.warn("文档[{}]没有可向量化的切片", docId);
            markFailure(docId, doc.getStatus(), "没有可向量化的切片（切片正文为空），请先重新解析文档");
            return;
        }
        try {
            List<String> texts = chunks.stream().map(KbChunk::getContent).toList();
            List<float[]> vectors = embeddingClient.embed(texts);
            if (vectors.size() != chunks.size()) {
                throw new IllegalStateException("向量数量(" + vectors.size() + ")与切片数("
                        + chunks.size() + ")不一致");
            }

            List<QdrantClient.Point> points = new ArrayList<>(chunks.size());
            List<String> pointIds = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                KbChunk chunk = chunks.get(i);
                String pointId = StringUtils.hasText(chunk.getQdrantPointId())
                        ? chunk.getQdrantPointId() : UUID.randomUUID().toString();
                pointIds.add(pointId);
                Map<String, Object> payload = new HashMap<>();
                payload.put("chunk_id", chunk.getId());
                payload.put("doc_id", doc.getId());
                payload.put("doc_title", doc.getTitle());
                payload.put("doc_no", doc.getDocNo());
                payload.put("category", doc.getCategory());
                payload.put("source_type", doc.getSourceType());
                payload.put("content", chunk.getContent());
                points.add(new QdrantClient.Point(pointId, vectors.get(i), payload));
            }
            // 关键顺序：先写 Qdrant，成功后才把切片标记为"已向量化"。
            // 反过来（旧实现）会在 upsert 失败时留下"关系库已向量化、向量库没有点"的假阳性。
            qdrantClient.upsert(points);
            for (int i = 0; i < chunks.size(); i++) {
                KbChunk update = new KbChunk();
                update.setId(chunks.get(i).getId());
                update.setQdrantPointId(pointIds.get(i));
                update.setEmbeddingStatus(1);
                chunkMapper.updateById(update);
            }
            markSuccess(docId, "INDEXED", chunks.size(), null, null);

            // 向量库变化后同步刷新 BM25 内存索引
            bm25Index.rebuildFromDatabase();
            // 新内容进入检索范围，历史缓存答案可能已过时
            semanticCache.clear();
            log.info("文档[{}]向量化完成：{} 个切片已写入 Qdrant[{}]", docId, points.size(), qdrantClient.collectionName());
        } catch (Exception e) {
            log.error("文档[{}]向量化异常", docId, e);
            // 保留原有状态（旧向量仍可检索，不因一次重建失败把文档移出知识库），
            // 但记录本次错误与 errorAt：前端据此把标签显示为"入库异常"，
            // 不会再把"本次失败"伪装成"已入库且无异常"。
            markFailure(docId, doc.getStatus(), "向量化失败：" + e.getMessage());
        }
    }

    /** 单个切片重新向量化（管理端编辑切片后调用） */
    public void reindexChunk(KbChunk chunk, KbDocument doc) {
        float[] vector = embeddingClient.embedOne(chunk.getContent());
        String pointId = chunk.getQdrantPointId() == null || chunk.getQdrantPointId().isBlank()
                ? UUID.randomUUID().toString() : chunk.getQdrantPointId();
        Map<String, Object> payload = new HashMap<>();
        payload.put("chunk_id", chunk.getId());
        payload.put("doc_id", doc.getId());
        payload.put("doc_title", doc.getTitle());
        payload.put("doc_no", doc.getDocNo());
        payload.put("category", doc.getCategory());
        payload.put("source_type", doc.getSourceType());
        payload.put("content", chunk.getContent());

        qdrantClient.upsert(List.of(new QdrantClient.Point(pointId, vector, payload)));

        KbChunk update = new KbChunk();
        update.setId(chunk.getId());
        update.setQdrantPointId(pointId);
        update.setEmbeddingStatus(1);
        update.setContent(chunk.getContent());
        update.setCharCount(chunk.getContent().length());
        chunkMapper.updateById(update);
        bm25Index.rebuildFromDatabase();
        semanticCache.clear();
    }

    /** 删除切片对应的向量并从索引中移除 */
    public void removeChunkVector(KbChunk chunk) {
        if (chunk.getQdrantPointId() != null && !chunk.getQdrantPointId().isBlank()) {
            qdrantClient.deleteByIds(List.of(chunk.getQdrantPointId()));
        }
        bm25Index.rebuildFromDatabase();
        semanticCache.clear();
    }

    /** 删除文档全部切片（重新解析/删除文档时调用） */
    public void clearChunks(Long docId) {
        chunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, docId));
        try {
            // 向量库不可用不应阻断解析流程：切片删除后由"重建向量"兜底清理
            qdrantClient.deleteByDocId(docId);
        } catch (Exception e) {
            log.warn("清理文档[{}]向量失败（不影响解析）: {}", docId, e.getMessage());
        }
    }

    /** 管理端"重建全部向量" */
    public int reindexAll() {
        List<KbDocument> docs = documentMapper.selectList(
                Wrappers.<KbDocument>lambdaQuery().in(KbDocument::getStatus, List.of("PARSED", "INDEXED")));
        for (KbDocument doc : docs) {
            index(doc.getId());
        }
        return docs.size();
    }

    private void updateStatus(Long docId, String status) {
        documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getId, docId)
                .set(KbDocument::getStatus, status));
    }

    /**
     * 标记一次成功：显式 SET NULL 清空历史错误。
     *
     * <p><b>为什么不能用 updateById：</b>MyBatis-Plus 默认 FieldStrategy.NOT_NULL，
     * {@code setErrorMsg(null)} 不会出现在生成的 UPDATE 语句里，导致"任务成功但红字不消失"。
     * LambdaUpdateWrapper.set() 是显式赋值，可以设置 null。lastSuccessAt 同时作为
     * 前端轮询异步任务是否真正结束的凭据。</p>
     */
    private void markSuccess(Long docId, String status, int chunkCount, Integer charCount, String title) {
        var uw = Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getId, docId)
                .set(KbDocument::getStatus, status)
                .set(KbDocument::getChunkCount, chunkCount)
                .set(KbDocument::getLastSuccessAt, LocalDateTime.now())
                // 用原生片段置 NULL，彻底绕开 NOT_NULL 字段策略
                .setSql("error_msg = NULL, error_at = NULL");
        if (charCount != null) {
            uw.set(KbDocument::getCharCount, charCount);
        }
        if (StringUtils.hasText(title)) {
            uw.set(KbDocument::getTitle, title);
        }
        documentMapper.update(null, uw);
    }

    /** 标记一次失败：错误文本 + 发生时间，供前端区分"历史错误"与"当前错误" */
    private void markFailure(Long docId, String status, String message) {
        documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getId, docId)
                .set(KbDocument::getStatus, status)
                .set(KbDocument::getErrorMsg, truncate(message, 400))
                .set(KbDocument::getErrorAt, LocalDateTime.now()));
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "未知错误";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
