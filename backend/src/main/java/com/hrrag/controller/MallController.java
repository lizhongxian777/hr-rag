package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.MerchantMallService;
import com.hrrag.service.PlatformProductService;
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
 * 业主端商城接口（V2.8 推荐流 + V2.9 双区域商城）。
 *
 * <p>V2.9 把商城拆成两条互不相交的数据通道：</p>
 * <ul>
 *   <li>{@code /platform-products}：主流购物平台商品，每条必有平台外链，「查看详情」直接外跳；</li>
 *   <li>{@code /merchant-products}：入驻商家自营商品，与商家端共用 product 表，
 *       有 URL 外跳、无 URL 进入站内详情终点 {@code /merchant-products/{id}} 取数。</li>
 * </ul>
 * <p>商家角色没有 {@code chat:use} 权限，因此无法用商家账号访问业主端商城。</p>
 */
@Tag(name = "15-装修商城")
@RestController
@RequestMapping("/api/mall")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class MallController {

    private final ProductService productService;
    private final PlatformProductService platformProductService;
    private final MerchantMallService merchantMallService;

    /* ------------------------------ V2.8：推荐商品流（保持不变） ------------------------------ */

    @Operation(summary = "五维筛选枚举（来自已上架商品标签）")
    @GetMapping("/filters")
    public R<Views.MallFilters> filters() {
        return R.ok(productService.filters());
    }

    @Operation(summary = "商城商品分页（场景 / 品类 / 预算 / 户型 / 风格 / 关键词）")
    @GetMapping("/products")
    public R<Views.MallPage> products(@RequestParam(required = false) String scene,
                                      @RequestParam(required = false) String category,
                                      @RequestParam(required = false) String budget,
                                      @RequestParam(required = false) String layout,
                                      @RequestParam(required = false) String style,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(defaultValue = "1") long page,
                                      @RequestParam(defaultValue = "12") long size) {
        return R.ok(productService.mall(scene, category, budget, layout, style, keyword, page, size));
    }

    @Operation(summary = "商品详情点击埋点（只记计数，不记提问原文）")
    @PostMapping("/click")
    public R<Void> click(@Valid @RequestBody Requests.ProductClickReq req) {
        productService.click(req);
        return R.ok();
    }

    /* ------------------------------ V2.9：平台商品区 ------------------------------ */

    @Operation(summary = "平台可选来源列表")
    @GetMapping("/platforms")
    public R<List<String>> platforms() {
        return R.ok(platformProductService.platforms());
    }

    @Operation(summary = "按关键词搜索主流购物平台商品（online=true 时叠加联网搜索增强）")
    @GetMapping("/platform-products")
    public R<List<Views.PlatformProductView>> platformProducts(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String platform,
            @RequestParam(defaultValue = "false") boolean online) {
        return R.ok(platformProductService.search(keyword, platform, online));
    }

    /* ------------------------------ V2.9：入驻商家商品区 ------------------------------ */

    @Operation(summary = "已入驻商家卡片（供发起一对一会话）")
    @GetMapping("/merchants")
    public R<List<Views.MerchantCardView>> merchants() {
        return R.ok(merchantMallService.merchants());
    }

    @Operation(summary = "入驻商家商品列表（与商家端同源，含审核 / 上架状态）")
    @GetMapping("/merchant-products")
    public R<Views.MerchantMallPage> merchantProducts(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long merchantId,
            @RequestParam(required = false) String scene,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String budget,
            @RequestParam(required = false) String layout,
            @RequestParam(required = false) String style,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "12") long size) {
        return R.ok(merchantMallService.merchantProducts(keyword, merchantId, scene, category,
                budget, layout, style, page, size));
    }

    @Operation(summary = "站内商品详情终点数据（未配置外部 URL 时承接）")
    @GetMapping("/merchant-products/{id}")
    public R<Views.ProductDetailView> merchantProductDetail(@PathVariable Long id) {
        return R.ok(merchantMallService.detail(id));
    }
}
