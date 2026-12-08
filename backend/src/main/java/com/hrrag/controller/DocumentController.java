package com.hrrag.controller;

import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.DocumentService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 知识库文档与切片管理接口。
 *
 * <p>文档生命周期接口：upload（待审核）→ review（通过后自动解析）→ index（向量化入库）
 * → discard（废弃）。切片支持编辑、启停、删除，编辑后自动重建该切片的向量。</p>
 */
@Tag(name = "03-知识库管理")
@RestController
@RequestMapping("/api/documents")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;

    @Operation(summary = "分页查询文档")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('doc:view','doc:manage')")
    public R<PageResult<Views.DocumentView>> page(@RequestParam(defaultValue = "1") long current,
                                                  @RequestParam(defaultValue = "10") long size,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String sourceType,
                                                  @RequestParam(required = false) String category) {
        return R.ok(documentService.page(current, size, keyword, status, sourceType, category));
    }

    @Operation(summary = "文档详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('doc:view','doc:manage')")
    public R<Views.DocumentView> detail(@PathVariable Long id) {
        return R.ok(documentService.detail(id));
    }

    @Operation(summary = "文档切片列表")
    @GetMapping("/{id}/chunks")
    @PreAuthorize("hasAuthority('chunk:manage')")
    public R<List<Views.ChunkView>> chunks(@PathVariable Long id) {
        return R.ok(documentService.chunks(id));
    }

    @Operation(summary = "上传文档（进入待审核）")
    @PostMapping("/upload")
    @PreAuthorize("hasAuthority('doc:upload')")
    public R<Long> upload(@RequestParam("file") MultipartFile file,
                          @RequestParam(required = false) String title,
                          @RequestParam(required = false) String docNo,
                          @RequestParam(required = false) String category) {
        return R.ok(documentService.upload(file, title, docNo, category));
    }

    @Operation(summary = "修改文档元信息")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('doc:manage')")
    public R<Void> update(@PathVariable Long id, @RequestBody Requests.DocumentUpdateReq req) {
        documentService.updateMeta(id, req);
        return R.ok();
    }

    @Operation(summary = "文档审核（通过后自动解析分块）")
    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('doc:review')")
    public R<Void> review(@PathVariable Long id, @Valid @RequestBody Requests.DocumentReviewReq req) {
        documentService.review(id, Boolean.TRUE.equals(req.pass()), req.remark());
        return R.ok();
    }

    @Operation(summary = "重新解析")
    @PostMapping("/{id}/reparse")
    @PreAuthorize("hasAuthority('doc:manage')")
    public R<Void> reparse(@PathVariable Long id) {
        documentService.reparse(id);
        return R.ok();
    }

    @Operation(summary = "向量化入库（写入 Qdrant）")
    @PostMapping("/{id}/index")
    @PreAuthorize("hasAuthority('vector:manage')")
    public R<Void> index(@PathVariable Long id) {
        documentService.index(id);
        return R.ok();
    }

    @Operation(summary = "废弃文档（移出知识库，保留记录）")
    @PostMapping("/{id}/discard")
    @PreAuthorize("hasAuthority('doc:manage')")
    public R<Void> discard(@PathVariable Long id) {
        documentService.discard(id);
        return R.ok();
    }

    @Operation(summary = "彻底删除文档（含切片与向量）")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('doc:manage')")
    public R<Void> delete(@PathVariable Long id) {
        documentService.delete(id);
        return R.ok();
    }

    /* ------------------------------ 切片 ------------------------------ */

    @Operation(summary = "编辑切片（自动重建向量）")
    @PutMapping("/chunks/{chunkId}")
    @PreAuthorize("hasAuthority('chunk:manage')")
    public R<Void> updateChunk(@PathVariable Long chunkId, @Valid @RequestBody Requests.ChunkUpdateReq req) {
        documentService.updateChunk(chunkId, req);
        return R.ok();
    }

    @Operation(summary = "启用/禁用切片")
    @PutMapping("/chunks/{chunkId}/enabled")
    @PreAuthorize("hasAuthority('chunk:manage')")
    public R<Void> updateChunkEnabled(@PathVariable Long chunkId, @RequestParam Integer enabled) {
        documentService.updateChunkEnabled(chunkId, enabled);
        return R.ok();
    }

    @Operation(summary = "删除切片")
    @DeleteMapping("/chunks/{chunkId}")
    @PreAuthorize("hasAuthority('chunk:manage')")
    public R<Void> deleteChunk(@PathVariable Long chunkId) {
        documentService.deleteChunk(chunkId);
        return R.ok();
    }

    /* ------------------------------ 向量库 ------------------------------ */

    @Operation(summary = "核对单篇文档是否真实入库（状态 / 切片 / 向量库三层计数）")
    @GetMapping("/{id}/verify")
    @PreAuthorize("hasAnyAuthority('doc:view','doc:manage')")
    public R<Map<String, Object>> verify(@PathVariable Long id) {
        return R.ok(documentService.verifyDocument(id));
    }

    @Operation(summary = "向量库运行状态")
    @GetMapping("/vector/status")
    @PreAuthorize("hasAuthority('vector:manage')")
    public R<Map<String, Object>> vectorStatus() {
        return R.ok(documentService.vectorStatus());
    }

    @Operation(summary = "重建全部向量与 BM25 索引")
    @PostMapping("/vector/rebuild")
    @PreAuthorize("hasAuthority('vector:manage')")
    public R<Map<String, Object>> rebuild() {
        return R.ok(documentService.rebuildVectors());
    }
}
