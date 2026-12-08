package com.hrrag.controller;

import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.entity.SysRole;
import com.hrrag.service.UserService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 用户管理接口（仅超级管理员）。
 *
 * <p>权限控制：类级别 {@code @PreAuthorize} 限定 user:manage 权限，
 * 对应角色表中 SUPER_ADMIN 的授权。</p>
 */
@Tag(name = "02-用户管理")
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('user:manage')")
public class UserController {

    private final UserService userService;

    @Operation(summary = "分页查询用户")
    @GetMapping
    public R<PageResult<Views.UserView>> page(@RequestParam(defaultValue = "1") long current,
                                              @RequestParam(defaultValue = "10") long size,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String roleCode,
                                              @RequestParam(required = false) Integer status) {
        return R.ok(userService.page(current, size, keyword, roleCode, status));
    }

    @Operation(summary = "新增用户")
    @PostMapping
    public R<Long> create(@Valid @RequestBody Requests.UserCreateReq req) {
        return R.ok(userService.create(req));
    }

    @Operation(summary = "修改用户信息")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @RequestBody Requests.UserUpdateReq req) {
        userService.update(id, req);
        return R.ok();
    }

    @Operation(summary = "删除用户（逻辑删除）")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        userService.delete(id);
        return R.ok();
    }

    @Operation(summary = "重置密码")
    @PutMapping("/{id}/password")
    public R<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody Requests.PasswordReq req) {
        userService.resetPassword(id, req.password());
        return R.ok();
    }

    @Operation(summary = "启用/禁用用户")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody Requests.StatusReq req) {
        userService.updateStatus(id, req.status());
        return R.ok();
    }

    @Operation(summary = "分配角色")
    @PutMapping("/{id}/roles")
    public R<Void> assignRoles(@PathVariable Long id, @Valid @RequestBody Requests.RoleAssignReq req) {
        userService.assignRoles(id, req.roleCodes());
        return R.ok();
    }

    @Operation(summary = "角色下拉列表")
    @GetMapping("/roles")
    public R<List<SysRole>> roles() {
        return R.ok(userService.listRoles());
    }
}
