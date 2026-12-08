package com.hrrag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.KbChunk;
import com.hrrag.entity.KbDocument;
import com.hrrag.mapper.KbChunkMapper;
import com.hrrag.mapper.KbDocumentMapper;
import com.hrrag.rag.Bm25Index;
import com.hrrag.rag.QdrantClient;
import com.hrrag.rag.SemanticCache;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 知识库文档服务：上传、审核、解析调度、切片管理、废弃与删除。
 *
 * <p><b>状态机校验集中在本类：</b>所有状态流转都先校验当前状态是否允许，
 * 防止"未审核就直接向量化"这类绕过风控的调用。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentService {

    /** 允许上传的文件类型 */
    private static final Set<String> ALLOWED_EXT = Set.of("pdf", "docx", "txt", "md", "html", "htm");

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final FileStorageService storageService;
    private final DocumentIngestService ingestService;
    private final QdrantClient qdrantClient;
    private final Bm25Index bm25Index;
    private final SemanticCache semanticCache;

    /* ------------------------------ 查询 ------------------------------ */

    public PageResult<Views.DocumentView> page(long current, long size, String keyword, String status,
                                               String sourceType, String category) {
        LambdaQueryWrapper<KbDocument> wrapper = Wrappers.<KbDocument>lambdaQuery()
                .and(StringUtils.hasText(keyword), w -> w.like(KbDocument::getTitle, keyword)
                        .or().like(KbDocument::getDocNo, keyword))
                .eq(StringUtils.hasText(status), KbDocument::getStatus, status)
                .eq(StringUtils.hasText(sourceType), KbDocument::getSourceType, sourceType)
                .eq(StringUtils.hasText(category), KbDocument::getCategory, category)
                .orderByDesc(KbDocument::getCreateTime);
        Page<KbDocument> page = documentMapper.selectPage(new Page<>(current, size), wrapper);
        return PageResult.of(page, Views.DocumentView::of);
    }

    public Views.DocumentView detail(Long id) {
        return Views.DocumentView.of(requireDoc(id));
    }

    public List<Views.ChunkView> chunks(Long docId) {
        requireDoc(docId);
        return chunkMapper.selectByDocId(docId).stream().map(Views.ChunkView::of).toList();
    }

    /* ------------------------------ 上传与审核 ------------------------------ */

    /**
     * 上传文档：落盘 + 创建"待审核"记录，不解析、不入库。
     */
    public Long upload(MultipartFile file, String title, String docNo, String category) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "请选择要上传的文件");
        }
        String ext = FileStorageService.extName(file.getOriginalFilename() == null ? "" : file.getOriginalFilename());
        if (!ALLOWED_EXT.contains(ext)) {
            throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED, "仅支持 " + ALLOWED_EXT + " 格式");
        }
        LoginUser user = SecurityUtils.currentUser();
        String path = storageService.store(file);

        KbDocument doc = new KbDocument();
        doc.setTitle(StringUtils.hasText(title) ? title : file.getOriginalFilename());
        doc.setDocNo(docNo);
        doc.setCategory(category);
        doc.setSourceType("UPLOAD");
        doc.setFileName(file.getOriginalFilename());
        doc.setFilePath(path);
        doc.setFileType(ext);
        doc.setFileSize(file.getSize());
        doc.setStatus("PENDING_REVIEW");
        doc.setChunkCount(0);
        doc.setCharCount(0);
        doc.setUploaderId(user.getId());
        doc.setUploaderName(StringUtils.hasText(user.getRealName()) ? user.getRealName() : user.getUsername());
        documentMapper.insert(doc);
        log.info("用户[{}]上传文档[{}]：{}", user.getUsername(), doc.getId(), doc.getTitle());
        return doc.getId();
    }

    /**
     * 文档审核。
     *
     * <p>通过后异步进入"解析 → 分块"流程，状态变为 PARSED（已切片待入库）；
     * 仍需管理员显式点击"向量化入库"才会写入 Qdrant，双重把关。</p>
     */
    public void review(Long id, boolean pass, String remark) {
        KbDocument doc = requireDoc(id);
        if (!"PENDING_REVIEW".equals(doc.getStatus())) {
            throw new BizException(ResultCode.DOC_STATUS_ILLEGAL, "只有待审核文档可以审核");
        }
        LoginUser user = SecurityUtils.currentUser();
        KbDocument update = new KbDocument();
        update.setId(id);
        update.setReviewerId(user.getId());
        update.setReviewTime(LocalDateTime.now());
        update.setReviewRemark(remark);
        if (pass) {
            update.setStatus("PARSING");
            documentMapper.updateById(update);
            ingestService.parseAsync(id);
        } else {
            update.setStatus("REJECTED");
            documentMapper.updateById(update);
        }
    }

    /** 重新解析（解析失败或需要按新参数重新分块时） */
    public void reparse(Long id) {
        KbDocument doc = requireDoc(id);
        if ("PARSING".equals(doc.getStatus())) {
            throw new BizException(ResultCode.DOC_STATUS_ILLEGAL, "文档正在解析中");
        }
        if ("PENDING_REVIEW".equals(doc.getStatus()) || "REJECTED".equals(doc.getStatus())) {
            throw new BizException(ResultCode.DOC_STATUS_ILLEGAL, "文档尚未审核通过");
        }
        ingestService.parseAsync(id);
    }

    /** 向量化入库（写入 Qdrant，状态变为 INDEXED） */
    public void index(Long id) {
        KbDocument doc = requireDoc(id);
        if (!List.of("PARSED", "INDEXED").contains(doc.getStatus())) {
            throw new BizException(ResultCode.DOC_STATUS_ILLEGAL, "请先完成解析与切片");
        }
        ingestService.indexAsync(id);
    }

    /** 废弃文档：状态置为 DISCARDED，并从向量库中移除，但保留元数据用于审计 */
    @Transactional(rollbackFor = Exception.class)
    public void discard(Long id) {
        KbDocument doc = requireDoc(id);
        if ("DISCARDED".equals(doc.getStatus())) {
            return;
        }
        qdrantClient.deleteByDocId(id);
        chunkMapper.update(null, Wrappers.<KbChunk>lambdaUpdate()
                .eq(KbChunk::getDocId, id).set(KbChunk::getEnabled, 0));
        documentMapper.update(null, Wrappers.<KbDocument>lambdaUpdate()
                .eq(KbDocument::getId, id)
                .set(KbDocument::getStatus, "DISCARDED")
                .set(KbDocument::getChunkCount, 0)
                .setSql("error_msg = NULL, error_at = NULL"));
        bm25Index.rebuildFromDatabase();
        semanticCache.clear();
        log.info("文档[{}]已废弃并移出检索范围", id);
    }

    /** 彻底删除（含切片与向量），仅超级管理员可用 */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        KbDocument doc = requireDoc(id);
        ingestService.clearChunks(id);
        documentMapper.deleteById(id);
        storageService.deleteQuietly(doc.getFilePath());
        bm25Index.rebuildFromDatabase();
        semanticCache.clear();
    }

    public void updateMeta(Long id, Requests.DocumentUpdateReq req) {
        KbDocument doc = requireDoc(id);
        doc.setTitle(StringUtils.hasText(req.title()) ? req.title() : doc.getTitle());
        doc.setDocNo(req.docNo());
        doc.setCategory(req.category());
        documentMapper.updateById(doc);
    }

    /* ------------------------------ 切片管理 ------------------------------ */

    /**
     * 编辑切片：内容变更后立即重新向量化，保证向量库与关系库一致。
     */
    public void updateChunk(Long chunkId, Requests.ChunkUpdateReq req) {
        KbChunk chunk = requireChunk(chunkId);
        KbDocument doc = requireDoc(chunk.getDocId());
        chunk.setContent(req.content().trim());
        if (req.enabled() != null) {
            chunk.setEnabled(req.enabled());
        }
        chunkMapper.updateById(chunk);
        if (chunk.getEnabled() != null && chunk.getEnabled() == 1) {
            ingestService.reindexChunk(chunk, doc);
        } else {
            ingestService.removeChunkVector(chunk);
        }
        refreshChunkCount(doc.getId());
    }

    /** 启用/禁用切片（禁用后不再参与检索） */
    public void updateChunkEnabled(Long chunkId, Integer enabled) {
        KbChunk chunk = requireChunk(chunkId);
        KbDocument doc = requireDoc(chunk.getDocId());
        chunk.setEnabled(enabled);
        chunkMapper.updateById(chunk);
        if (enabled != null && enabled == 1) {
            ingestService.reindexChunk(chunk, doc);
        } else {
            ingestService.removeChunkVector(chunk);
        }
    }

    public void deleteChunk(Long chunkId) {
        KbChunk chunk = requireChunk(chunkId);
        ingestService.removeChunkVector(chunk);
        chunkMapper.deleteById(chunkId);
        refreshChunkCount(chunk.getDocId());
    }

    /** 手动触发全量重建（BM25 + 指定文档向量） */
    public Map<String, Object> rebuildVectors() {
        int docs = ingestService.reindexAll();
        bm25Index.rebuildFromDatabase();
        semanticCache.clear();
        return Map.of("documents", docs, "collection", qdrantClient.collectionName(),
                "points", qdrantClient.count(), "bm25", bm25Index.stats());
    }

    /** 向量库运行状态（管理端"知识库管理"页顶部展示） */
    public Map<String, Object> vectorStatus() {
        return Map.of(
                "qdrantAvailable", qdrantClient.isAvailable(),
                "qdrantAddress", qdrantClient.baseUrl(),
                "collection", qdrantClient.collectionName(),
                "points", qdrantClient.count(),
                "bm25", bm25Index.stats());
    }

    /**
     * 单篇文档"是否真实入库"的三层核对（对应 docs/09 的 L1~L3）。
     *
     * <p>状态列显示 INDEXED 只是关系库的一个字符串，必须同时满足：
     * 启用切片数 == chunk_count == 已向量化切片数 == 有 pointId 切片数 == Qdrant 中该文档的
     * point 数，且 error_msg 为空，才算真实入库。返回的 consistent 是唯一判定结论。</p>
     */
    public Map<String, Object> verifyDocument(Long id) {
        KbDocument doc = requireDoc(id);
        long enabled = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, id).eq(KbChunk::getEnabled, 1));
        long embedded = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, id).eq(KbChunk::getEnabled, 1)
                .eq(KbChunk::getEmbeddingStatus, 1));
        long withPoint = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, id).eq(KbChunk::getEnabled, 1)
                .isNotNull(KbChunk::getQdrantPointId).ne(KbChunk::getQdrantPointId, ""));
        long qdrantPoints = qdrantClient.countByDocId(id);
        int chunkCount = doc.getChunkCount() == null ? 0 : doc.getChunkCount();

        boolean l1 = "INDEXED".equals(doc.getStatus()) && chunkCount > 0
                && doc.getErrorMsg() == null;
        boolean l2 = enabled > 0 && enabled == chunkCount && enabled == embedded && enabled == withPoint;
        boolean l3 = qdrantPoints == enabled;

        Map<String, Object> result = new HashMap<>();
        result.put("docId", id);
        result.put("title", doc.getTitle());
        result.put("status", doc.getStatus());
        result.put("errorMsg", doc.getErrorMsg());
        result.put("lastSuccessAt", doc.getLastSuccessAt());
        result.put("errorAt", doc.getErrorAt());
        result.put("chunkCount", chunkCount);
        result.put("enabledChunks", enabled);
        result.put("embeddedChunks", embedded);
        result.put("chunksWithPoint", withPoint);
        result.put("qdrantPoints", qdrantPoints);
        result.put("documentLayerOk", l1);
        result.put("chunkLayerOk", l2);
        result.put("vectorLayerOk", l3);
        result.put("consistent", l1 && l2 && l3);
        result.put("bm25", bm25Index.stats());
        result.put("hint", l1 && l2 && l3 ? "三层计数一致，文档真实入库"
                : "存在不一致：请检查切片标记、Qdrant 写入与历史错误信息");
        return result;
    }

    /* ------------------------------ 私有方法 ------------------------------ */

    private KbDocument requireDoc(Long id) {
        KbDocument doc = documentMapper.selectById(id);
        if (doc == null) {
            throw new BizException(ResultCode.DOC_NOT_FOUND);
        }
        return doc;
    }

    private KbChunk requireChunk(Long id) {
        KbChunk chunk = chunkMapper.selectById(id);
        if (chunk == null) {
            throw new BizException(ResultCode.CHUNK_NOT_FOUND);
        }
        return chunk;
    }

    private void refreshChunkCount(Long docId) {
        // 只统计参与检索的切片：禁用/废弃后列表数字必须跟着变，避免"显示 1253 片但一片都查不到"
        Long count = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId).eq(KbChunk::getEnabled, 1));
        KbDocument update = new KbDocument();
        update.setId(docId);
        update.setChunkCount(count == null ? 0 : count.intValue());
        documentMapper.updateById(update);
    }
}
