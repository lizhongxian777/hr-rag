package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.DirectMessageService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 业主与入驻商家一对一私聊（V2.9）。
 *
 * <p>业主（{@code chat:use}）与商家（{@code merchant:view}）共用这一组接口，
 * 服务端按登录身份分流数据；商家 ID 一律从登录态取，前端无法伪造。</p>
 */
@Tag(name = "16-业主商家私聊")
@RestController
@RequestMapping("/api/dm")
@RequiredArgsConstructor
@PreAuthorize("hasAnyAuthority('chat:use','merchant:view')")
public class DirectMessageController {

    private final DirectMessageService dmService;

    @Operation(summary = "业主发起 / 复用与某商家的会话（可带商品上下文与首条消息）")
    @PostMapping("/conversations")
    public R<Views.DmConversationView> start(@Valid @RequestBody Requests.DmStartReq req) {
        return R.ok(dmService.start(req));
    }

    @Operation(summary = "我的会话列表（按业主 / 商家身份隔离）")
    @GetMapping("/conversations")
    public R<List<Views.DmConversationView>> conversations() {
        return R.ok(dmService.conversations());
    }

    @Operation(summary = "会话详情")
    @GetMapping("/conversations/{id}")
    public R<Views.DmConversationView> conversation(@PathVariable Long id) {
        return R.ok(dmService.conversation(id));
    }

    @Operation(summary = "会话消息（读取时自动标记对方消息已读）")
    @GetMapping("/conversations/{id}/messages")
    public R<List<Views.DmMessageView>> messages(@PathVariable Long id) {
        return R.ok(dmService.messages(id));
    }

    @Operation(summary = "发送消息")
    @PostMapping("/conversations/{id}/messages")
    public R<Views.DmMessageView> send(@PathVariable Long id, @Valid @RequestBody Requests.DmSendReq req) {
        return R.ok(dmService.send(id, req.content()));
    }
}
