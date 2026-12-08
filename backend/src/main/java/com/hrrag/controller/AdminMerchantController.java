package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.MerchantService;
import com.hrrag.service.ProductService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 管理端商家与商品审核（V2.8）。
 *
 * <p>用角色而非权限码限定：商家角色本身也持有 {@code merchant:view / product:manage}，
 * 若按权限码判断会让商家能审自己。这里只允许 KB_ADMIN / SUPER_ADMIN。</p>
 */
@Tag(name = "16-商家与商品审核")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('KB_ADMIN', 'SUPER_ADMIN')")
public class AdminMerchantController {

    private final MerchantService merchantService;
    private final ProductService productService;

    @Operation(summary = "入驻申请列表（可按状态筛选）")
    @GetMapping("/merchants")
    public R<List<Views.MerchantView>> merchants(@RequestParam(required = false) String status) {
        return R.ok(merchantService.list(status));
    }

    @Operation(summary = "入驻详情")
    @GetMapping("/merchants/{id}")
    public R<Views.MerchantView> merchant(@PathVariable Long id) {
        return R.ok(merchantService.detail(id));
    }

    @Operation(summary = "审核入驻（可同时创建商家账号）")
    @PostMapping("/merchants/{id}/audit")
    public R<Views.MerchantView> audit(@PathVariable Long id,
                                       @Valid @RequestBody Requests.MerchantAuditReq req) {
        return R.ok(merchantService.audit(id, req));
    }

    @Operation(summary = "停用 / 恢复商家")
    @PostMapping("/merchants/{id}/toggle")
    public R<Views.MerchantView> toggle(@PathVariable Long id,
                                        @Valid @RequestBody Requests.MerchantToggleReq req) {
        return R.ok(merchantService.toggle(id, req));
    }

    @Operation(summary = "入驻审核留痕")
    @GetMapping("/merchants/{id}/logs")
    public R<List<Views.MerchantAuditLogView>> logs(@PathVariable Long id) {
        return R.ok(merchantService.logs(id));
    }

    @Operation(summary = "商品审核列表")
    @GetMapping("/products")
    public R<List<Views.ProductView>> products(@RequestParam(required = false) String auditStatus) {
        return R.ok(productService.adminList(auditStatus));
    }

    @Operation(summary = "审核商品")
    @PostMapping("/products/{id}/audit")
    public R<Views.ProductView> auditProduct(@PathVariable Long id,
                                             @Valid @RequestBody Requests.ProductAuditReq req) {
        return R.ok(productService.adminAudit(id, req));
    }
}
