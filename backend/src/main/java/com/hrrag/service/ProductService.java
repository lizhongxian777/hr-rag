package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.Product;
import com.hrrag.entity.ProductClick;
import com.hrrag.entity.ProductTag;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.ProductClickMapper;
import com.hrrag.mapper.ProductMapper;
import com.hrrag.mapper.ProductTagMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 商品管理、审核、商城检索与问答场景匹配（V2.8）。
 *
 * <p><b>三条设计红线：</b></p>
 * <ol>
 *   <li><b>数据隔离</b>：商家端所有读写都从 {@code SecurityUtils.currentMerchantId()} 取商家 ID，
 *       且编辑/删除/上下架前再校验 {@code product.merchantId} 属于当前商家，杜绝越权改别人商品；</li>
 *   <li><b>不蹭国标</b>：商品文案禁止「符合国标 / 国标认证 / 通过 GB 认证」等表述，
 *       前端卡片也明确标注「商家提供 · 非国标依据」，与国标溯源区在视觉与语义上都分离；</li>
 *   <li><b>拒答不挂商品</b>：只有国标溯源模式且真实检索到依据时才做场景匹配，
 *       售后维权类问题不推商品，避免把「没查到 / 正在投诉」变成导购现场。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductMapper productMapper;
    private final ProductTagMapper tagMapper;
    private final ProductClickMapper clickMapper;
    private final MerchantMapper merchantMapper;
    private final MerchantService merchantService;
    private final DemandSignalService demandSignalService;

    /** 场景匹配权重：场景最重要，品类次之，预算/户型/风格做微调 */
    private static final double W_SCENE = 0.40;
    private static final double W_CATEGORY = 0.25;
    private static final double W_BUDGET = 0.12;
    private static final double W_LAYOUT = 0.10;
    private static final double W_STYLE = 0.10;
    private static final double MIN_MATCH = 0.15;
    private static final int MAX_CARDS = 6;

    private static final Pattern COMPLIANCE = Pattern.compile(
            "符合国标|国标认证|国家标准认证|通过国标|达到国标|国标级|符合\\s*GB|GB\\s*\\d+\\s*认证|国家强制标准认证");
    private static final Pattern BUDGET = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*万");
    private static final Set<String> TAG_TYPES = Set.of("SCENE", "MATERIAL", "BUDGET", "LAYOUT", "STYLE");
    private static final Set<String> AFTERSALE = Set.of("售后", "退款", "退货", "投诉", "维权", "保修", "纠纷", "赔偿", "谁负责", "起诉");

    /** 场景关键词 → 归一化的 SCENE 标签值 */
    private static final Map<String, String> SCENE_KEYS = new LinkedHashMap<>();
    private static final Map<String, String> STYLE_KEYS = new LinkedHashMap<>();
    private static final Map<String, String> LAYOUT_KEYS = new LinkedHashMap<>();

    static {
        SCENE_KEYS.put("卫生间", "卫生间");
        SCENE_KEYS.put("卫浴", "卫生间");
        SCENE_KEYS.put("蓄水试验", "防水");
        SCENE_KEYS.put("防水", "防水");
        SCENE_KEYS.put("屋面", "屋面");
        SCENE_KEYS.put("地下室", "防水");
        SCENE_KEYS.put("厨房", "厨房");
        SCENE_KEYS.put("泥木", "泥木");
        SCENE_KEYS.put("瓦工", "泥木");
        SCENE_KEYS.put("瓷砖", "卫生间");
        SCENE_KEYS.put("油漆", "油漆");
        SCENE_KEYS.put("涂饰", "油漆");
        SCENE_KEYS.put("墙面", "油漆");
        SCENE_KEYS.put("软装", "软装");
        SCENE_KEYS.put("验收", "验收");
        SCENE_KEYS.put("竣工", "验收");

        STYLE_KEYS.put("极简", "极简");
        STYLE_KEYS.put("原木", "原木");
        STYLE_KEYS.put("新中式", "新中式");
        STYLE_KEYS.put("奶油风", "奶油风");
        LAYOUT_KEYS.put("小户型", "小户型");
        LAYOUT_KEYS.put("一居", "小户型");
        LAYOUT_KEYS.put("两居", "小户型");
        LAYOUT_KEYS.put("复式", "大户型");
        LAYOUT_KEYS.put("别墅", "大户型");
    }

    /* ------------------------------ 商家端 ------------------------------ */

    public List<Views.ProductView> myProducts() {
        Long mid = SecurityUtils.currentMerchantId();
        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .eq(Product::getMerchantId, mid).orderByDesc(Product::getId));
        Map<Long, String> names = merchantNames(rows);
        return rows.stream().map(p -> toView(p, names)).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Views.ProductView save(Requests.ProductSaveReq req, Long id) {
        Long mid = SecurityUtils.currentMerchantId();
        merchantService.requireActive(mid);
        validate(req);
        Product p;
        if (id == null) {
            p = new Product();
            p.setMerchantId(mid);
            p.setAuditStatus("DRAFT");
            p.setSaleStatus("OFF_SALE");
        } else {
            p = ownProduct(id, mid);
            // 已通过审核的商品一旦被改动，必须重新审核并下架，避免「审核后偷换文案」
            if ("APPROVED".equals(p.getAuditStatus())) {
                p.setAuditStatus("DRAFT");
                p.setSaleStatus("OFF_SALE");
            }
            if ("PENDING".equals(p.getAuditStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST, "审核中的商品不能修改，请等待审核结果");
            }
        }
        p.setTitle(req.title().trim());
        p.setCategory(trimToNull(req.category()));
        p.setSpec(trimToNull(req.spec()));
        p.setPriceMin(req.priceMin());
        p.setPriceMax(req.priceMax());
        p.setDetailUrl(trimToNull(req.detailUrl()));
        p.setImageUrl(trimToNull(req.imageUrl()));
        p.setDescription(trimToNull(req.description()));
        p.setAuditReason(null);
        if (id == null) {
            productMapper.insert(p);
        } else {
            productMapper.updateById(p);
        }
        writeTags(p.getId(), req.tags());
        return toView(p, merchantNames(List.of(p)));
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        Long mid = SecurityUtils.currentMerchantId();
        Product p = ownProduct(id, mid);
        if ("PENDING".equals(p.getAuditStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "审核中的商品不能删除");
        }
        tagMapper.delete(Wrappers.<ProductTag>lambdaQuery().eq(ProductTag::getProductId, id));
        productMapper.deleteById(id);
    }

    /** 提交审核：DRAFT / REJECTED → PENDING */
    public Views.ProductView submit(Long id) {
        Long mid = SecurityUtils.currentMerchantId();
        merchantService.requireActive(mid);
        Product p = ownProduct(id, mid);
        if (!"DRAFT".equals(p.getAuditStatus()) && !"REJECTED".equals(p.getAuditStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "只有草稿或被驳回的商品可以提交审核");
        }
        p.setAuditStatus("PENDING");
        p.setAuditReason(null);
        productMapper.updateById(p);
        return toView(p, merchantNames(List.of(p)));
    }

    /** 上下架：只有 APPROVED 能上架；停用商家的商品已在停用流程里统一下架 */
    public Views.ProductView sale(Long id, boolean onSale) {
        Long mid = SecurityUtils.currentMerchantId();
        merchantService.requireActive(mid);
        Product p = ownProduct(id, mid);
        if (onSale && !"APPROVED".equals(p.getAuditStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "商品尚未审核通过，不能上架");
        }
        p.setSaleStatus(onSale ? "ON_SALE" : "OFF_SALE");
        productMapper.updateById(p);
        return toView(p, merchantNames(List.of(p)));
    }

    /* ------------------------------ 管理端 ------------------------------ */

    public List<Views.ProductView> adminList(String auditStatus) {
        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .eq(StringUtils.hasText(auditStatus), Product::getAuditStatus, auditStatus)
                .orderByDesc(Product::getId));
        Map<Long, String> names = merchantNames(rows);
        return rows.stream().map(p -> toView(p, names)).toList();
    }

    public Views.ProductView adminAudit(Long id, Requests.ProductAuditReq req) {
        Product p = requireProduct(id);
        if (!"PENDING".equals(p.getAuditStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该商品不在待审核状态");
        }
        boolean pass = Boolean.TRUE.equals(req.pass());
        if (!pass && !StringUtils.hasText(req.reason())) {
            throw new BizException(ResultCode.BAD_REQUEST, "驳回时必须填写原因");
        }
        p.setAuditStatus(pass ? "APPROVED" : "REJECTED");
        p.setAuditReason(pass ? null : req.reason().trim());
        p.setAuditBy(SecurityUtils.currentUserId());
        if (!pass) {
            p.setSaleStatus("OFF_SALE");
        }
        productMapper.updateById(p);
        return toView(p, merchantNames(List.of(p)));
    }

    /* ------------------------------ 业主端商城 ------------------------------ */

    public Views.MallFilters filters() {
        return new Views.MallFilters(
                distinctTag("SCENE"), distinctCategory(), distinctTag("BUDGET"),
                distinctTag("LAYOUT"), distinctTag("STYLE"));
    }

    public Views.MallPage mall(String scene, String category, String budget, String layout,
                               String style, String keyword, long page, long size) {
        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .eq(Product::getAuditStatus, "APPROVED")
                .eq(Product::getSaleStatus, "ON_SALE")
                .orderByDesc(Product::getId));
        Map<Long, List<ProductTag>> tags = allTags(rows);
        Map<Long, String> names = merchantNames(rows);
        int provided = countProvided(scene, category, budget, layout, style, keyword);
        List<Views.ProductCard> matched = new ArrayList<>();
        for (Product p : rows) {
            List<ProductTag> ts = tags.getOrDefault(p.getId(), List.of());
            int hit = 0;
            List<String> reasons = new ArrayList<>();
            if (StringUtils.hasText(scene) && hasTag(ts, "SCENE", scene)) {
                hit++;
                reasons.add("场景「" + scene + "」");
            }
            if (StringUtils.hasText(category) && category.equals(p.getCategory())) {
                hit++;
                reasons.add("品类「" + category + "」");
            }
            if (StringUtils.hasText(budget) && hasTag(ts, "BUDGET", budget)) {
                hit++;
                reasons.add("预算「" + budget + "」");
            }
            if (StringUtils.hasText(layout) && hasTag(ts, "LAYOUT", layout)) {
                hit++;
                reasons.add("户型「" + layout + "」");
            }
            if (StringUtils.hasText(style) && hasTag(ts, "STYLE", style)) {
                hit++;
                reasons.add("风格「" + style + "」");
            }
            // 关键词命中也算一个维度，否则「只按关键词搜」会被下面的零命中规则全部过滤掉
            if (StringUtils.hasText(keyword)) {
                if (!containsKeyword(p, keyword)) {
                    continue;
                }
                hit++;
                reasons.add("关键词「" + keyword + "」");
            }
            // 有筛选条件却一个维度都没命中，不展示；无筛选时全部展示
            if (provided > 0 && hit == 0) {
                continue;
            }
            double score = provided == 0 ? 1.0 : Math.min(1.0, (double) hit / provided);
            matched.add(toCard(p, names, ts, round(score),
                    reasons.isEmpty() ? "平台在售商品" : "符合筛选：" + String.join("、", reasons)));
        }
        matched.sort(Comparator.comparingDouble(Views.ProductCard::matchScore).reversed()
                .thenComparing(Views.ProductCard::id));
        long total = matched.size();
        long safePage = Math.max(1, page);
        long safeSize = Math.min(48, Math.max(1, size));
        int from = (int) Math.min(total, (safePage - 1) * safeSize);
        int to = (int) Math.min(total, from + safeSize);
        return new Views.MallPage(from >= to ? List.of() : matched.subList(from, to),
                total, safePage, safeSize);
    }

    /** 点击埋点：只记行为计数，不记提问原文与身份；失败静默，不阻塞跳转 */
    public void click(Requests.ProductClickReq req) {
        Product p = productMapper.selectById(req.productId());
        if (p == null || !"ON_SALE".equals(p.getSaleStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在或已下架");
        }
        ProductClick c = new ProductClick();
        c.setProductId(p.getId());
        c.setMerchantId(p.getMerchantId());
        c.setUserId(SecurityUtils.currentUserId());
        c.setMessageId(req.messageId());
        c.setSource(StringUtils.hasText(req.source()) ? req.source() : "MALL");
        c.setScene(trimToNull(req.scene()));
        c.setPosition(req.position() == null ? 1 : Math.max(1, req.position()));
        c.setCreateTime(LocalDateTime.now());
        clickMapper.insert(c);
        demandSignalService.click(p.getCategory());
    }

    /* ------------------------------ 问答场景匹配 ------------------------------ */

    /**
     * 国标溯源回答下方的商品推荐。
     *
     * <p>拒答、联网热点模式、售后维权类问题一律返回空列表；返回的每条卡片都带
     * {@code matchScore} 具体数值与可读命中原因，前端不允许以 "-" 代替。</p>
     */
    public List<Views.ProductCard> match(String question, String model, boolean noHit) {
        if (noHit || question == null || question.isBlank()) {
            return List.of();
        }
        // 联网热点模式是网页观点汇总，不挂商城导购
        if (model != null && model.toLowerCase().contains("hot")) {
            return List.of();
        }
        for (String word : AFTERSALE) {
            if (question.contains(word)) {
                return List.of();
            }
        }
        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .eq(Product::getAuditStatus, "APPROVED")
                .eq(Product::getSaleStatus, "ON_SALE"));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ProductTag>> tags = allTags(rows);
        Map<Long, String> names = merchantNames(rows);
        String scene = firstMatch(question, SCENE_KEYS);
        String style = firstMatch(question, STYLE_KEYS);
        String layout = firstMatch(question, LAYOUT_KEYS);
        String budget = budgetBand(question);
        String category = categoryOf(question);
        if (scene == null && style == null && layout == null && budget == null && category == null) {
            return List.of();
        }
        List<Views.ProductCard> cards = new ArrayList<>();
        for (Product p : rows) {
            List<ProductTag> ts = tags.getOrDefault(p.getId(), List.of());
            double score = 0;
            List<String> reasons = new ArrayList<>();
            if (scene != null && hasTag(ts, "SCENE", scene)) {
                score += W_SCENE;
                reasons.add("场景「" + scene + "」");
            }
            if (category != null && (hasTag(ts, "MATERIAL", category)
                    || category.equals(p.getCategory()))) {
                score += W_CATEGORY;
                reasons.add("品类「" + category + "」");
            }
            if (budget != null && hasTag(ts, "BUDGET", budget)) {
                score += W_BUDGET;
                reasons.add("预算「" + budget + "」");
            }
            if (layout != null && hasTag(ts, "LAYOUT", layout)) {
                score += W_LAYOUT;
                reasons.add("户型「" + layout + "」");
            }
            if (style != null && hasTag(ts, "STYLE", style)) {
                score += W_STYLE;
                reasons.add("风格「" + style + "」");
            }
            if (score < MIN_MATCH) {
                continue;
            }
            cards.add(toCard(p, names, ts, round(score), "命中" + String.join("、", reasons)));
        }
        cards.sort(Comparator.comparingDouble(Views.ProductCard::matchScore).reversed()
                .thenComparing(Views.ProductCard::id));
        return cards.size() > MAX_CARDS ? cards.subList(0, MAX_CARDS) : cards;
    }

    /* ------------------------------ 私有 ------------------------------ */

    private void validate(Requests.ProductSaveReq req) {
        assertCompliance(req.title() + " " + nullSafe(req.description()) + " " + nullSafe(req.spec()));
        BigDecimal min = req.priceMin();
        BigDecimal max = req.priceMax();
        if (min != null && min.signum() < 0 || max != null && max.signum() < 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "价格不能为负数");
        }
        if (min != null && max != null && max.compareTo(min) < 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "价格区间上限不能小于下限");
        }
        if (req.tags() != null && req.tags().size() > 40) {
            throw new BizException(ResultCode.BAD_REQUEST, "标签数量不能超过 40 个");
        }
    }

    /** 商家不得借用国家标准做商品背书 */
    private void assertCompliance(String text) {
        if (text != null && COMPLIANCE.matcher(text).find()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "商品文案不得使用「符合国标 / 国标认证」等符合性表述，请改为客观描述参数与检测报告");
        }
    }

    private Product ownProduct(Long id, Long merchantId) {
        Product p = requireProduct(id);
        if (!merchantId.equals(p.getMerchantId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权操作其他商家的商品");
        }
        return p;
    }

    private Product requireProduct(Long id) {
        Product p = id == null ? null : productMapper.selectById(id);
        if (p == null) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在");
        }
        return p;
    }

    private void writeTags(Long productId, List<Requests.ProductTagReq> tags) {
        tagMapper.delete(Wrappers.<ProductTag>lambdaQuery().eq(ProductTag::getProductId, productId));
        if (tags == null || tags.isEmpty()) {
            return;
        }
        Set<String> seen = new HashSet<>();
        for (Requests.ProductTagReq t : tags) {
            if (t == null || !StringUtils.hasText(t.tagValue())) {
                continue;
            }
            String type = StringUtils.hasText(t.tagType()) ? t.tagType().trim().toUpperCase() : "SCENE";
            if (!TAG_TYPES.contains(type)) {
                continue;
            }
            String value = t.tagValue().trim();
            String key = type + ":" + value;
            if (!seen.add(key)) {
                continue;
            }
            ProductTag tag = new ProductTag();
            tag.setProductId(productId);
            tag.setTagType(type);
            tag.setTagValue(value.length() > 64 ? value.substring(0, 64) : value);
            tagMapper.insert(tag);
        }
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

    private Map<Long, String> merchantNames(List<Product> products) {
        if (products.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = products.stream().map(Product::getMerchantId).distinct().toList();
        List<Merchant> merchants = merchantMapper.selectList(Wrappers.<Merchant>lambdaQuery()
                .in(Merchant::getId, ids));
        Map<Long, String> map = new HashMap<>();
        merchants.forEach(m -> map.put(m.getId(), m.getName()));
        return map;
    }

    private Views.ProductView toView(Product p, Map<Long, String> names) {
        return new Views.ProductView(p.getId(), p.getMerchantId(),
                names.getOrDefault(p.getMerchantId(), "未知商家"), p.getTitle(), p.getCategory(),
                p.getSpec(), p.getPriceMin(), p.getPriceMax(), p.getDetailUrl(), p.getImageUrl(),
                p.getDescription(), p.getAuditStatus(), p.getSaleStatus(), p.getAuditReason(),
                tagViews(p.getId()), p.getCreateTime(), p.getUpdateTime());
    }

    private Views.ProductCard toCard(Product p, Map<Long, String> names, List<ProductTag> tags,
                                     double score, String reason) {
        return new Views.ProductCard(p.getId(), p.getMerchantId(),
                names.getOrDefault(p.getMerchantId(), "未知商家"), p.getTitle(), p.getCategory(),
                p.getSpec(), p.getPriceMin(), p.getPriceMax(), p.getDetailUrl(), p.getImageUrl(),
                p.getDescription(), tagViews(tags), score, reason);
    }

    private List<Views.ProductTagView> tagViews(Long productId) {
        return tagViews(tagMapper.selectList(Wrappers.<ProductTag>lambdaQuery()
                .eq(ProductTag::getProductId, productId)));
    }

    private List<Views.ProductTagView> tagViews(List<ProductTag> tags) {
        return tags.stream().map(t -> new Views.ProductTagView(t.getTagType(), t.getTagValue())).toList();
    }

    private List<String> distinctTag(String type) {
        List<ProductTag> rows = tagMapper.selectList(Wrappers.<ProductTag>lambdaQuery()
                .eq(ProductTag::getTagType, type));
        Set<String> values = new LinkedHashSet<>();
        rows.forEach(t -> values.add(t.getTagValue()));
        return new ArrayList<>(values);
    }

    private List<String> distinctCategory() {
        List<Product> rows = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                .eq(Product::getAuditStatus, "APPROVED").eq(Product::getSaleStatus, "ON_SALE"));
        Set<String> values = new LinkedHashSet<>();
        rows.forEach(p -> {
            if (StringUtils.hasText(p.getCategory())) {
                values.add(p.getCategory());
            }
        });
        return new ArrayList<>(values);
    }

    private static boolean hasTag(List<ProductTag> tags, String type, String value) {
        return tags.stream().anyMatch(t -> type.equals(t.getTagType()) && value.equals(t.getTagValue()));
    }

    private static boolean containsKeyword(Product p, String keyword) {
        String k = keyword.trim().toLowerCase();
        return (p.getTitle() != null && p.getTitle().toLowerCase().contains(k))
                || (p.getCategory() != null && p.getCategory().toLowerCase().contains(k))
                || (p.getDescription() != null && p.getDescription().toLowerCase().contains(k));
    }

    private static int countProvided(String... values) {
        int n = 0;
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                n++;
            }
        }
        return n;
    }

    private static String firstMatch(String text, Map<String, String> dict) {
        for (Map.Entry<String, String> e : dict.entrySet()) {
            if (text.contains(e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String categoryOf(String text) {
        String[] keys = {"涂料", "卷材", "瓷砖", "板材", "五金", "地板", "门窗", "灯具", "洁具", "橱柜"};
        for (String k : keys) {
            if (text.contains(k)) {
                return k;
            }
        }
        return null;
    }

    private static String budgetBand(String text) {
        Matcher m = BUDGET.matcher(text);
        if (!m.find()) {
            return null;
        }
        try {
            double wan = Double.parseDouble(m.group(1));
            if (wan <= 5) {
                return "≤5万";
            }
            if (wan <= 15) {
                return "5–15万";
            }
            if (wan <= 30) {
                return "15–30万";
            }
            return "≥30万";
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static double round(double v) {
        return Math.round(Math.min(1.0, v) * 1000) / 1000.0;
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
