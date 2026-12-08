package com.hrrag.controller;

import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.FavoriteService;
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
 * 个人收藏接口。
 *
 * <p>所有角色（业主/知识库管理员/超管）都可用，统一要求 {@code chat:use}；
 * 数据隔离在 Service 层完成 —— 任何按 ID 的操作都会校验归属，
 * 拿别人的收藏 ID 也只会得到 404/403，而不是数据。</p>
 */
@Tag(name = "08-个人收藏")
@RestController
@RequestMapping("/api/favorites")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class FavoriteController {

    private final FavoriteService favoriteService;

    @Operation(summary = "我的收藏夹（含条目数）")
    @GetMapping("/folders")
    public R<List<Views.FolderView>> folders() {
        return R.ok(favoriteService.folders());
    }

    @Operation(summary = "新建收藏夹")
    @PostMapping("/folders")
    public R<Long> createFolder(@Valid @RequestBody Requests.FolderReq req) {
        return R.ok(favoriteService.createFolder(req.name()));
    }

    @Operation(summary = "重命名收藏夹")
    @PutMapping("/folders/{id}")
    public R<Void> renameFolder(@PathVariable Long id, @Valid @RequestBody Requests.FolderReq req) {
        favoriteService.renameFolder(id, req.name());
        return R.ok();
    }

    @Operation(summary = "删除收藏夹（夹内条目转为未分类）")
    @DeleteMapping("/folders/{id}")
    public R<Void> deleteFolder(@PathVariable Long id) {
        favoriteService.deleteFolder(id);
        return R.ok();
    }

    @Operation(summary = "收藏列表（可按收藏夹/类型/关键词筛选）")
    @GetMapping
    public R<PageResult<Views.FavoriteView>> page(@RequestParam(defaultValue = "1") long current,
                                                 @RequestParam(defaultValue = "10") long size,
                                                 @RequestParam(required = false) Long folderId,
                                                 @RequestParam(required = false) String targetType,
                                                 @RequestParam(required = false) String keyword) {
        return R.ok(favoriteService.page(current, size, folderId, targetType, keyword));
    }

    @Operation(summary = "收藏详情")
    @GetMapping("/{id}")
    public R<Views.FavoriteView> detail(@PathVariable Long id) {
        return R.ok(favoriteService.detail(id));
    }

    @Operation(summary = "新增收藏（幂等，重复收藏只更新分组）")
    @PostMapping
    public R<Long> add(@Valid @RequestBody Requests.FavoriteAddReq req) {
        return R.ok(favoriteService.add(req));
    }

    @Operation(summary = "修改收藏（备注/标签/移动分组）")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @RequestBody Requests.FavoriteUpdateReq req) {
        favoriteService.update(id, req);
        return R.ok();
    }

    @Operation(summary = "取消收藏")
    @DeleteMapping("/{id}")
    public R<Void> remove(@PathVariable Long id) {
        favoriteService.remove(id);
        return R.ok();
    }

    @Operation(summary = "按目标取消收藏")
    @DeleteMapping("/target")
    public R<Void> removeByTarget(@RequestParam String targetType, @RequestParam Long targetId) {
        favoriteService.removeByTarget(targetType, targetId);
        return R.ok();
    }

    @Operation(summary = "查询某目标是否已收藏")
    @GetMapping("/status")
    public R<Map<String, Object>> status(@RequestParam String targetType, @RequestParam Long targetId) {
        return R.ok(favoriteService.status(targetType, targetId));
    }
}
