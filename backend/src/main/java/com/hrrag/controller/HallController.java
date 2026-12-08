package com.hrrag.controller;

import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.HallService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 问答大厅接口。
 *
 * <p>浏览、点赞、举报、申请公开都面向全部登录用户（{@code chat:use}）；
 * 审核与处置仅限知识库管理员与超管，用角色判定而不是新建权限码 ——
 * 大厅是"内容策展"，处置权天然属于已经拥有文档审核权的那批人。</p>
 */
@Tag(name = "09-问答大厅")
@RestController
@RequestMapping("/api/hall")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class HallController {

    private final HallService hallService;

    @Operation(summary = "大厅列表（hot=热度，new=最新）")
    @GetMapping
    public R<PageResult<Views.HallPostView>> page(@RequestParam(defaultValue = "1") long current,
                                                  @RequestParam(defaultValue = "10") long size,
                                                  @RequestParam(required = false) String category,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(defaultValue = "hot") String sort) {
        return R.ok(hallService.page(current, size, category, keyword, sort));
    }

    @Operation(summary = "规范热度榜（按被引用次数聚合）")
    @GetMapping("/hot-docs")
    public R<List<Map<String, Object>>> hotDocs(@RequestParam(defaultValue = "8") int limit) {
        return R.ok(hallService.hotDocs(limit));
    }

    @Operation(summary = "我公开过的问答（含审核状态）")
    @GetMapping("/my")
    public R<PageResult<Views.HallPostView>> my(@RequestParam(defaultValue = "1") long current,
                                                @RequestParam(defaultValue = "10") long size) {
        return R.ok(hallService.myPosts(current, size));
    }

    @Operation(summary = "大厅问答详情（浏览数自增）")
    @GetMapping("/{id}")
    public R<Views.HallPostView> detail(@PathVariable Long id) {
        return R.ok(hallService.detail(id));
    }

    @Operation(summary = "申请把我的回答公开到大厅")
    @PostMapping("/publish")
    public R<Long> publish(@Valid @RequestBody Requests.HallPublishReq req) {
        return R.ok(hallService.publish(req));
    }

    @Operation(summary = "点赞/取消点赞")
    @PostMapping("/{id}/like")
    public R<Map<String, Object>> like(@PathVariable Long id) {
        return R.ok(hallService.toggleLike(id));
    }

    @Operation(summary = "举报")
    @PostMapping("/{id}/report")
    public R<Void> report(@PathVariable Long id, @Valid @RequestBody Requests.HallReportReq req) {
        hallService.report(id, req.reason());
        return R.ok();
    }

    /* ------------------------------ 后台 ------------------------------ */

    @Operation(summary = "后台：大厅内容分页（默认待审核）")
    @GetMapping("/admin/posts")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<PageResult<Views.HallPostView>> adminPage(@RequestParam(defaultValue = "1") long current,
                                                       @RequestParam(defaultValue = "10") long size,
                                                       @RequestParam(defaultValue = "PENDING") String status,
                                                       @RequestParam(required = false) String keyword) {
        return R.ok(hallService.adminPage(current, size, status, keyword));
    }

    @Operation(summary = "后台：审核（通过即公开，可同时设精选）")
    @PostMapping("/admin/{id}/review")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<Void> review(@PathVariable Long id, @Valid @RequestBody Requests.HallReviewReq req) {
        hallService.review(id, req);
        return R.ok();
    }

    @Operation(summary = "后台：下架/恢复")
    @PostMapping("/admin/{id}/status")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<Void> changeStatus(@PathVariable Long id, @RequestParam String status) {
        hallService.changeStatus(id, status);
        return R.ok();
    }

    @Operation(summary = "后台：调整分类与精选")
    @PostMapping("/admin/{id}/editorial")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<Void> editorial(@PathVariable Long id,
                             @RequestParam(required = false) String category,
                             @RequestParam(required = false) Boolean featured) {
        hallService.editorial(id, category, featured);
        return R.ok();
    }

    @Operation(summary = "后台：大厅概览数字")
    @GetMapping("/admin/stats")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<Map<String, Object>> stats() {
        return R.ok(hallService.stats());
    }

    @Operation(summary = "后台：待处理举报")
    @GetMapping("/admin/reports")
    @PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
    public R<List<Map<String, Object>>> reports(@RequestParam(defaultValue = "20") int limit) {
        return R.ok(hallService.openReports(limit));
    }
}
