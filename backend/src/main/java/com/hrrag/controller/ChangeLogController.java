package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.ChangeLogService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 系统迭代日志接口（管理后台"系统日志"页）。
 *
 * <p>读与写都要求 KB_ADMIN / SUPER_ADMIN —— 迭代记录面向项目内部，
 * 不对业主端开放。前端以时间线展示，最新版本在最前。</p>
 */
@Tag(name = "10-系统迭代日志")
@RestController
@RequestMapping("/api/changelog")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('KB_ADMIN','SUPER_ADMIN')")
public class ChangeLogController {

    private final ChangeLogService changeLogService;

    @Operation(summary = "全部迭代日志（按时间倒序）")
    @GetMapping
    public R<List<Views.ChangeLogView>> list() {
        return R.ok(changeLogService.list());
    }

    @Operation(summary = "新增迭代记录")
    @PostMapping
    public R<Long> create(@Valid @RequestBody Requests.ChangeLogReq req) {
        return R.ok(changeLogService.create(req));
    }

    @Operation(summary = "编辑迭代记录")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody Requests.ChangeLogReq req) {
        changeLogService.update(id, req);
        return R.ok();
    }

    @Operation(summary = "删除迭代记录")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        changeLogService.delete(id);
        return R.ok();
    }
}
