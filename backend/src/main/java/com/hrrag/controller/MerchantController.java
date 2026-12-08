package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.MerchantService;
import com.hrrag.service.MerchantStatsService;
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
 * 商家入驻与商家工作台接口（V2.8）。
 *
 * <p>{@code POST /api/merchant/apply} 是唯一匿名端点（在 SecurityConfig 白名单里），
 * 其余接口按权限码逐个校验；商家 ID 一律由服务端从登录态取，前端不能传。</p>
 */
@Tag(name = "14-商家工作台")
@RestController
@RequestMapping("/api/merchant")
@RequiredArgsConstructor
public class MerchantController {

    private final MerchantService merchantService;
    private final ProductService productService;
    private final MerchantStatsService statsService;

    /* ------------------------------ 匿名入驻 ------------------------------ */

    @Operation(summary = "商家入驻申请（匿名，提交后进入待审核）")
    @PostMapping("/apply")
    public R<Views.MerchantApplyResult> apply(@Valid @RequestBody Requests.MerchantApplyReq req) {
        return R.ok(merchantService.apply(req));
    }

    /* ------------------------------ 商家资料 ------------------------------ */

    @Operation(summary = "本商家资料与状态")
    @GetMapping("/me")
    @PreAuthorize("hasAuthority('merchant:view')")
    public R<Views.MerchantView> me() {
        return R.ok(merchantService.me());
    }

    @Operation(summary = "本商家入驻审核留痕")
    @GetMapping("/audit-logs")
    @PreAuthorize("hasAuthority('merchant:view')")
    public R<List<Views.MerchantAuditLogView>> auditLogs() {
        return R.ok(merchantService.myLogs());
    }

    /* ------------------------------ 商品管理 ------------------------------ */

    @Operation(summary = "本商家商品列表")
    @GetMapping("/products")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<List<Views.ProductView>> products() {
        return R.ok(productService.myProducts());
    }

    @Operation(summary = "新增商品（草稿）")
    @PostMapping("/products")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<Views.ProductView> createProduct(@Valid @RequestBody Requests.ProductSaveReq req) {
        return R.ok(productService.save(req, null));
    }

    @Operation(summary = "编辑商品（已通过的商品会退回草稿重新审核）")
    @PutMapping("/products/{id}")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<Views.ProductView> updateProduct(@PathVariable Long id,
                                              @Valid @RequestBody Requests.ProductSaveReq req) {
        return R.ok(productService.save(req, id));
    }

    @Operation(summary = "删除商品")
    @DeleteMapping("/products/{id}")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<Void> deleteProduct(@PathVariable Long id) {
        productService.delete(id);
        return R.ok();
    }

    @Operation(summary = "提交商品审核")
    @PostMapping("/products/{id}/submit")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<Views.ProductView> submitProduct(@PathVariable Long id) {
        return R.ok(productService.submit(id));
    }

    @Operation(summary = "商品上架 / 下架")
    @PostMapping("/products/{id}/sale")
    @PreAuthorize("hasAuthority('product:manage')")
    public R<Views.ProductView> sale(@PathVariable Long id, @RequestParam(defaultValue = "true") boolean onSale) {
        return R.ok(productService.sale(id, onSale));
    }

    /* ------------------------------ 需求趋势看板 ------------------------------ */

    @Operation(summary = "脱敏需求趋势看板（7 / 30 日）")
    @GetMapping("/dashboard")
    @PreAuthorize("hasAuthority('merchant:stats')")
    public R<Views.DashboardView> dashboard(@RequestParam(defaultValue = "7") int days) {
        return R.ok(statsService.dashboard(days));
    }

    @Operation(summary = "向 AI 询问业主需求趋势（仅基于脱敏聚合指标）")
    @PostMapping("/insight")
    @PreAuthorize("hasAuthority('merchant:stats')")
    public R<Views.InsightView> insight(@Valid @RequestBody Requests.InsightReq req) {
        return R.ok(statsService.insight(req));
    }

    @Operation(summary = "AI 趋势解读历史")
    @GetMapping("/insights")
    @PreAuthorize("hasAuthority('merchant:stats')")
    public R<List<Views.InsightBrief>> insights() {
        return R.ok(statsService.insights());
    }
}
