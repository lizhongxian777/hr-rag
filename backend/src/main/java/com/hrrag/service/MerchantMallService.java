package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.Product;
import com.hrrag.entity.ProductTag;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.ProductMapper;
import com.hrrag.mapper.ProductTagMapper;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 业主端「入驻商家商品区」与站内商品详情终点（V2.9）。
 *
 * <p><b>数据一致性：</b>与商家端商品管理读同一张 {@code product} 表，不做缓存、不做快照。
 * 商家修改名称 / 介绍 / 基础信息 / 跳转 URL 后，业主端刷新即可看到最新值。
 * 与 V2.8「推荐商品流」的区别：这里展示商家录入的全部商品并带审核／上架状态徽标，
 * 而问答推荐流与 {@code /mall/products} 仍只展示「审核通过 + 已上架」的商品，审核红线不变。</p>
 *
 * <p><b>跳转分流：</b>{@code detailMode=EXTERNAL} 表示商家配置了外链，前端外跳；
 * {@code INTERNAL} 表示未配置，前端进入站内详情终点 {@code /mall/product/:id}。</p>
 */
@Service
@RequiredArgsConstructor
public class MerchantMallService {

    private final ProductMapper productMapper;
    private final ProductTagMapper tagMapper;
    private final MerchantMapper merchantMapper;

    /** 已入驻（审核通过）的商家卡片，供业主发起一对一会话 */
    public List<Views.MerchantCardView> merchants() {
        List<Merchant> merchants = merchantMapper.selectList(Wrappers.<Merchant>lambdaQuery()
                .eq(Merchant::getStatus, "APPROVED").orderByAsc(Merchant::getId));
        List<Product> products = productMapper.selectList(null);
        Map<Long, Long> counts = new HashMap<>();
        for (Product p : products) {
            counts.merge(p.getMerchantId(), 1L, Long::sum);
        }
        return merchants.stream().map(m -> new Views.MerchantCardView(m.getId(), m.getName(),
                m.getCategory(), m.getIntro(), m.getContactName(), m.getStatus(),
                counts.getOrDefault(m.getId(), 0L))).toList();
    }

    public Views.MerchantMallPage merchantProducts(String keyword, Long merchantId, String scene,
                                                   String category, String budget, String layout,
                                                   String style, long page, long size) {
        List<Merchant> merchants = approvedMerchants();
        Set<Long> allowed = merchants.stream().map(Merchant::getId).collect(java.util.stream.Collectors.toSet());
        if (allowed.isEmpty()) {
            return new Views.MerchantMallPage(List.of(), 0, Math.max(1, page), Math.max(1, size));
        }
        Map<Long, Merchant> merchantMap = new HashMap<>();
        merchants.forEach(m -> merchantMap.put(m.getId(), m));

        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .in(Product::getMerchantId, allowed)
                .eq(merchantId != null, Product::getMerchantId, merchantId)
                .orderByDesc(Product::getId));
        Map<Long, List<ProductTag>> tags = allTags(rows);
        int provided = countProvided(scene, category, budget, layout, style, keyword);

        List<Views.MerchantProductCard> matched = new ArrayList<>();
        for (Product p : rows) {
            List<ProductTag> ts = tags.getOrDefault(p.getId(), List.of());
            int hit = 0;
            if (StringUtils.hasText(scene) && hasTag(ts, "SCENE", scene)) hit++;
            if (StringUtils.hasText(category) && (category.equals(p.getCategory())
                    || hasTag(ts, "MATERIAL", category))) hit++;
            if (StringUtils.hasText(budget) && hasTag(ts, "BUDGET", budget)) hit++;
            if (StringUtils.hasText(layout) && hasTag(ts, "LAYOUT", layout)) hit++;
            if (StringUtils.hasText(style) && hasTag(ts, "STYLE", style)) hit++;
            if (StringUtils.hasText(keyword) && containsKeyword(p, keyword)) hit++;
            if (provided > 0 && hit == 0) {
                continue;
            }
            Merchant m = merchantMap.get(p.getMerchantId());
            String merchantName = m == null ? "未知商家" : m.getName();
            matched.add(new Views.MerchantProductCard(p.getId(), p.getMerchantId(), merchantName,
                    p.getTitle(), p.getCategory(), p.getSpec(), p.getPriceMin(), p.getPriceMax(),
                    p.getDetailUrl(), p.getImageUrl(), p.getDescription(), tagViews(ts),
                    p.getAuditStatus(), p.getSaleStatus(), detailMode(p.getDetailUrl()), p.getUpdateTime()));
        }
        matched.sort(Comparator.comparing(Views.MerchantProductCard::id).reversed());

        long total = matched.size();
        long safePage = Math.max(1, page);
        long safeSize = Math.min(48, Math.max(1, size));
        int from = (int) Math.min(total, (safePage - 1) * safeSize);
        int to = (int) Math.min(total, from + safeSize);
        return new Views.MerchantMallPage(from >= to ? List.of() : matched.subList(from, to),
                total, safePage, safeSize);
    }

    /** 站内商品详情终点：只有已入驻商家的商品可见 */
    public Views.ProductDetailView detail(Long id) {
        Product p = id == null ? null : productMapper.selectById(id);
        if (p == null) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在或已被商家删除");
        }
        Merchant m = merchantMapper.selectById(p.getMerchantId());
        if (m == null || !"APPROVED".equals(m.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "该商品所属商家未通过入驻审核");
        }
        List<ProductTag> ts = tagMapper.selectList(Wrappers.<ProductTag>lambdaQuery()
                .eq(ProductTag::getProductId, p.getId()));
        return new Views.ProductDetailView(p.getId(), p.getMerchantId(), m.getName(), m.getIntro(),
                p.getTitle(), p.getCategory(), p.getSpec(), p.getPriceMin(), p.getPriceMax(),
                p.getImageUrl(), p.getDescription(), tagViews(ts), p.getAuditStatus(),
                p.getSaleStatus(), p.getDetailUrl(), detailMode(p.getDetailUrl()), p.getUpdateTime());
    }

    /* ------------------------------ 私有 ------------------------------ */

    private List<Merchant> approvedMerchants() {
        return merchantMapper.selectList(Wrappers.<Merchant>lambdaQuery()
                .eq(Merchant::getStatus, "APPROVED"));
    }

    public static String detailMode(String url) {
        if (!StringUtils.hasText(url)) {
            return "INTERNAL";
        }
        String v = url.trim().toLowerCase(Locale.ROOT);
        return (v.startsWith("http://") || v.startsWith("https://")) ? "EXTERNAL" : "INTERNAL";
    }

    private Map<Long, List<ProductTag>> allTags(List<Product> products) {
        if (products.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = products.stream().map(Product::getId).toList();
        List<ProductTag> tags = tagMapper.selectList(Wrappers.<ProductTag>lambdaQuery()
                .in(ProductTag::getProductId, ids));
        Map<Long, List<ProductTag>> map = new HashMap<>();
        for (ProductTag t : tags) {
            map.computeIfAbsent(t.getProductId(), k -> new ArrayList<>()).add(t);
        }
        return map;
    }

    private List<Views.ProductTagView> tagViews(List<ProductTag> tags) {
        return tags.stream().map(t -> new Views.ProductTagView(t.getTagType(), t.getTagValue())).toList();
    }

    private static boolean hasTag(List<ProductTag> tags, String type, String value) {
        return tags.stream().anyMatch(t -> type.equals(t.getTagType()) && value.equals(t.getTagValue()));
    }

    private static boolean containsKeyword(Product p, String keyword) {
        String k = keyword.trim().toLowerCase(Locale.ROOT);
        return text(p.getTitle()).contains(k) || text(p.getCategory()).contains(k)
                || text(p.getSpec()).contains(k) || text(p.getDescription()).contains(k);
    }

    private static String text(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static int countProvided(String... values) {
        int n = 0;
        for (String v : values) {
            if (StringUtils.hasText(v)) n++;
        }
        return n;
    }
}
