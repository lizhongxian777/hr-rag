package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.config.AppProperties;
import com.hrrag.dto.Requests;
import com.hrrag.rag.Bm25Index;
import com.hrrag.rag.EmbeddingClient;
import com.hrrag.rag.QdrantClient;
import com.hrrag.rag.RerankClient;
import com.hrrag.security.SecurityUtils;
import com.hrrag.service.StatsService;
import com.hrrag.service.StoragePathService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 系统级接口：健康检查、依赖组件自检、运营统计。
 *
 * <p>依赖自检接口在答辩演示时很实用：可一键确认 MySQL / Qdrant / BGE-M3 / 重排服务
 * 是否就绪，快速定位环境问题。</p>
 */
@Tag(name = "06-系统与统计")
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SystemController {

    private final StatsService statsService;
    private final QdrantClient qdrantClient;
    private final Bm25Index bm25Index;
    private final StoragePathService pathService;
    private final AppProperties properties;
    private final EmbeddingClient embeddingClient;
    private final RerankClient rerankClient;
    private final ChatModel chatModel;

    /** 生成模型名（仅用于自检面板展示；配置缺失时不影响启动） */
    @Value("${spring.ai.openai.chat.options.model:未知}")
    private String chatModelName;

    @Operation(summary = "健康检查（免登录）")
    @GetMapping("/health")
    public R<Map<String, Object>> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "UP");
        data.put("application", "hr-rag");
        data.put("timestamp", System.currentTimeMillis());
        return R.ok(data);
    }

    @Operation(summary = "依赖组件自检")
    @GetMapping("/system/components")
    @PreAuthorize("hasAuthority('vector:manage')")
    public R<Map<String, Object>> components() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("qdrant", Map.of("address", qdrantClient.baseUrl(), "available", qdrantClient.isAvailable(),
                "collection", qdrantClient.collectionName(), "points", qdrantClient.count()));
        data.put("embedding", Map.of("baseUrl", properties.embedding().baseUrl(),
                "model", properties.embedding().model(), "dimension", properties.embedding().dimension()));
        data.put("rerank", Map.of("enabled", properties.rerank().enabled(),
                "baseUrl", properties.rerank().baseUrl(), "model", properties.rerank().model()));
        data.put("bm25", bm25Index.stats());
        return R.ok(data);
    }

    @Operation(summary = "模型服务自检（真实调用生成/向量/重排）")
    @GetMapping("/system/model-check")
    @PreAuthorize("hasAuthority('vector:manage')")
    public R<Map<String, Object>> modelCheck() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("chat", probeChat());
        data.put("embedding", probeEmbedding());
        data.put("rerank", probeRerank());
        return R.ok(data);
    }

    /**
     * 生成模型探活：发一句最短指令，成功即证明 api-key / base-url / model 三者都对。
     *
     * <p>刻意不吞异常信息 —— 换密钥、换服务商时，"401 key invalid" 这类原文
     * 比一句"调用失败"有用得多。</p>
     */
    private Map<String, Object> probeChat() {
        long start = System.currentTimeMillis();
        Map<String, Object> item = new LinkedHashMap<>();
        try {
            ChatResponse response = chatModel.call(new Prompt("连通性自检，请只回复 OK"));
            String model = response != null && response.getMetadata() != null
                    ? String.valueOf(response.getMetadata().getModel()) : chatModelName;
            item.put("ok", true);
            item.put("model", model);
            item.put("message", "正常");
        } catch (Exception e) {
            item.put("ok", false);
            item.put("model", chatModelName);
            item.put("message", brief(e));
        }
        item.put("latencyMs", System.currentTimeMillis() - start);
        return item;
    }

    private Map<String, Object> probeEmbedding() {
        long start = System.currentTimeMillis();
        Map<String, Object> item = new LinkedHashMap<>();
        try {
            float[] vector = embeddingClient.embedOne("连通性自检");
            int dim = vector == null ? 0 : vector.length;
            item.put("ok", dim == properties.embedding().dimension());
            item.put("dimension", dim);
            item.put("message", dim == properties.embedding().dimension()
                    ? "正常" : "维度不符：期望 " + properties.embedding().dimension() + "，实际 " + dim);
        } catch (Exception e) {
            item.put("ok", false);
            item.put("dimension", 0);
            item.put("message", brief(e));
        }
        item.put("model", properties.embedding().model());
        item.put("latencyMs", System.currentTimeMillis() - start);
        return item;
    }

    private Map<String, Object> probeRerank() {
        long start = System.currentTimeMillis();
        String error = rerankClient.probe();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("ok", error == null);
        item.put("enabled", properties.rerank().enabled());
        item.put("model", properties.rerank().model());
        item.put("message", error == null ? "正常" : brief(error));
        item.put("latencyMs", System.currentTimeMillis() - start);
        return item;
    }

    /** 上游报错常常一屏 JSON，面板只留前 160 字，完整内容仍在服务端日志里 */
    private String brief(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return e.getClass().getSimpleName();
        }
        return message.length() > 160 ? message.substring(0, 160) + "…" : message;
    }

    /** 字符串版 brief：重排自检返回的是消息而不是异常 */
    private String brief(String message) {
        if (message == null || message.isBlank()) {
            return "未知错误";
        }
        return message.length() > 160 ? message.substring(0, 160) + "…" : message;
    }

    @Operation(summary = "运营统计概览")
    @GetMapping("/stats/overview")
    @PreAuthorize("hasAuthority('stats:view')")
    public R<Views.StatsView> overview() {
        return R.ok(statsService.overview());
    }

    @Operation(summary = "知识库健康度")
    @GetMapping("/stats/health")
    @PreAuthorize("hasAuthority('stats:view')")
    public R<Map<String, Object>> knowledgeHealth() {
        return R.ok(statsService.knowledgeHealth());
    }

    @Operation(summary = "检索质量报告（零命中率/引用数/冷门问题）")
    @GetMapping("/stats/retrieval")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<Map<String, Object>> retrieval() {
        return R.ok(statsService.retrievalQuality());
    }

    @Operation(summary = "每日运营趋势（回答量/零命中/耗时/引用数）")
    @GetMapping("/stats/trends")
    @PreAuthorize("hasAuthority('stats:view')")
    public R<Map<String, Object>> trends(@RequestParam(defaultValue = "14") int days) {
        return R.ok(statsService.dailyTrend(days));
    }

    /* ------------------------------ 存储配置（超管） ------------------------------ */
    @Operation(summary = "当前存储根目录")
    @GetMapping("/system/storage")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN')")
    public R<Views.StorageConfigView> storage() {
        String effective = pathService.rootPath();
        String fallback = pathService.defaultRootPath();
        return R.ok(new Views.StorageConfigView(effective, fallback,
                effective.equals(fallback) ? "默认配置" : "后台配置"));
    }

    @Operation(summary = "修改存储根目录（只影响后续写入的文件）")
    @PutMapping("/system/storage")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN')")
    public R<String> updateStorage(@Valid @RequestBody Requests.StorageRootReq req) {
        String path = pathService.changeRoot(req.rootPath(), SecurityUtils.currentUserId());
        return R.ok(path);
    }

    @Operation(summary = "恢复默认存储根目录（清空后台覆盖配置）")
    @DeleteMapping("/system/storage")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN')")
    public R<String> resetStorage() {
        return R.ok(pathService.resetRoot(SecurityUtils.currentUserId()));
    }
}
