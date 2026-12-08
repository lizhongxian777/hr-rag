package com.hrrag.controller;

import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.rag.RetrievalHit;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.service.ChatService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 智能问答与会话接口。
 *
 * <p>{@code /api/chat/**} 面向业主端；{@code /api/chat/admin/**} 面向后台会话审计，
 * 需要 session:view:all 权限。</p>
 */
@Tag(name = "05-智能问答")
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class ChatController {

    private final ChatService chatService;

    /** SSE 推流专用线程池：请求线程只负责建连接，生成在这里跑 */
    private static final ExecutorService STREAM_POOL = Executors.newFixedThreadPool(10);

    @PreDestroy
    void shutdown() {
        STREAM_POOL.shutdownNow();
    }

    @Operation(summary = "提问（RAG 检索 + 生成 + 溯源）")
    @PostMapping("/ask")
    public R<Views.AnswerView> ask(@Valid @RequestBody Requests.AskReq req) {
        return R.ok(chatService.ask(req));
    }

    /**
     * 流式提问（SSE）。事件序列：
     * <ol>
     *   <li>{@code sources}：检索完成即推送命中列表，前端可先渲染溯源面板；</li>
     *   <li>{@code delta}：逐段生成文本，打字机效果；</li>
     *   <li>{@code skill}：V2.7，识别出适配的内置技能时推送卡片（可能没有该事件）；</li>
     *   <li>{@code products}：V2.8，按场景匹配到的商品卡片（可能没有该事件）；</li>
     *   <li>{@code done}：最终聚合视图（引用清洗后的全文、建议、耗时、消息 ID、技能卡片、商品卡片）；</li>
     *   <li>{@code error}：任何失败以一条事件结束。</li>
     * </ol>
     *
     * <p>异步执行原因：Tomcat 请求线程必须在响应头写出后尽快释放；
     * SSE 的长连接由容器维持，业务在独立线程里往 emitter 写事件。
     * 因此 LoginUser 必须在请求线程里先取好（SecurityContext 是 ThreadLocal 的）。</p>
     */
    @Operation(summary = "流式提问（SSE 打字机效果）")
    @PostMapping("/ask/stream")
    public SseEmitter askStream(@Valid @RequestBody Requests.AskReq req) {
        LoginUser user = SecurityUtils.currentUser();
        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(emitter::complete);
        STREAM_POOL.execute(() -> {
            try {
                Views.AnswerView view = chatService.askStream(req, user,
                        hits -> send(emitter, "sources", toSourcesView(hits)),
                        delta -> send(emitter, "delta", delta));
                // V2.7：国标溯源回答若识别出适配的内置技能，先推一张卡片再结束
                if (view.skillCard() != null) {
                    send(emitter, "skill", view.skillCard());
                }
                // V2.8：商品卡片单独成事件，前端与国标溯源区分区渲染
                if (view.products() != null && !view.products().isEmpty()) {
                    send(emitter, "products", view.products());
                }
                send(emitter, "done", view);
                emitter.complete();
            } catch (BizException e) {
                send(emitter, "error", e.getMessage());
                emitter.complete();
            } catch (Exception e) {
                send(emitter, "error", "大模型服务暂时不可用");
                emitter.complete();
            }
        });
        return emitter;
    }

    private void send(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (Exception ignore) {
            // 客户端中途断开是正常行为（关页面/停止生成），静默即可
        }
    }

    /** 检索命中的轻量视图（delta 阶段前端只有这些信息可展示） */
    private List<Map<String, Object>> toSourcesView(List<RetrievalHit> hits) {
        List<Map<String, Object>> rows = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            RetrievalHit h = hits.get(i);
            Map<String, Object> row = new HashMap<>();
            row.put("rankNo", i + 1);
            row.put("chunkId", h.chunkId());
            row.put("docId", h.docId());
            row.put("docTitle", h.docTitle());
            row.put("docNo", h.docNo());
            row.put("snippet", h.content() == null ? "" : h.content());
            row.put("score", h.score());
            // 联网热点模式带网页链接，前端渲染成可点击来源
            if (h.url() != null) {
                row.put("url", h.url());
            }
            rows.add(row);
        }
        return rows;
    }

    @Operation(summary = "我的会话列表")
    @GetMapping("/sessions")
    public R<List<Views.SessionView>> sessions(@RequestParam(required = false) String keyword) {
        return R.ok(chatService.mySessions(keyword));
    }

    @Operation(summary = "新建会话")
    @PostMapping("/sessions")
    public R<Long> createSession(@RequestBody(required = false) Requests.SessionCreateReq req) {
        return R.ok(chatService.createSession(req == null ? null : req.title()));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/sessions/{id}")
    public R<Void> deleteSession(@PathVariable Long id) {
        chatService.deleteSession(id);
        return R.ok();
    }

    @Operation(summary = "会话消息（含溯源）")
    @GetMapping("/sessions/{id}/messages")
    public R<List<Views.MessageView>> messages(@PathVariable Long id) {
        return R.ok(chatService.messages(id));
    }

    /* ------------------------------ 后台审计 ------------------------------ */

    @Operation(summary = "后台查询全部会话")
    @GetMapping("/admin/sessions")
    @PreAuthorize("hasAuthority('session:view:all')")
    public R<PageResult<Views.SessionView>> adminSessions(@RequestParam(defaultValue = "1") long current,
                                                          @RequestParam(defaultValue = "10") long size,
                                                          @RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) Long userId) {
        return R.ok(chatService.adminSessions(current, size, keyword, userId));
    }

    @Operation(summary = "后台查看会话详情")
    @GetMapping("/admin/sessions/{id}/messages")
    @PreAuthorize("hasAuthority('session:view:all')")
    public R<List<Views.MessageView>> adminMessages(@PathVariable Long id) {
        return R.ok(chatService.adminMessages(id));
    }
}
