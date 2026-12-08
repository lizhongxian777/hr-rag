package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.rag.HybridRetriever;
import com.hrrag.rag.RetrievalHit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索消融实验接口：按指定模式只跑检索链路的一段，返回带分数的命中列表，
 * 供评测脚本计算 Recall@k / MRR 等指标（论文实验章节的核心数据来源）。
 *
 * <p>与问答接口的区别：不调用生成模型、不做相关度闸门（full 模式除外），
 * 输出的是"检索器眼中的世界"，指标好坏只归检索器，不被生成侧噪声干扰。</p>
 */
@Tag(name = "11-检索消融实验")
@RestController
@RequestMapping("/api/eval")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
public class EvalController {

    private final HybridRetriever hybridRetriever;

    @Operation(summary = "按模式检索（bm25/vector/fusion/rerank/full）")
    @GetMapping("/search")
    public R<List<Map<String, Object>>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "full") String mode,
            @RequestParam(defaultValue = "10") int topK) {
        List<RetrievalHit> hits = hybridRetriever.retrieveForEval(q, mode, Math.min(Math.max(topK, 1), 50));
        List<Map<String, Object>> rows = new java.util.ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            RetrievalHit h = hits.get(i);
            Map<String, Object> row = new HashMap<>();
            row.put("rank", i + 1);
            row.put("chunkId", h.chunkId());
            row.put("docId", h.docId());
            row.put("docNo", h.docNo());
            row.put("docTitle", h.docTitle());
            row.put("score", h.score());
            row.put("source", h.source());
            rows.add(row);
        }
        return R.ok(rows);
    }
}
