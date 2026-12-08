package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.entity.PlatformProduct;
import com.hrrag.mapper.PlatformProductMapper;
import com.hrrag.rag.WebSearchClient;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 业主端「平台商品区」检索（V2.9）。
 *
 * <p><b>与商家自营商品的边界：</b>本服务只读 {@code platform_product} 与联网搜索结果，
 * 每条卡片都带一个对应平台的可达链接，前端「查看详情」一律外跳，绝不落到站内详情终点；
 * 商家自营商品由 {@link MerchantMallService} 提供，两者互不混用。</p>
 *
 * <p>内置目录保证无外网时也能演示；{@code online=true} 时再叠加一次联网搜索增强，
 * 只保留主流购物平台域名的结果，且有 8 秒硬超时，失败静默降级为纯目录。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformProductService {

    private final PlatformProductMapper mapper;
    private final WebSearchClient webSearchClient;

    private static final int MAX_RESULTS = 30;
    private static final int ONLINE_TIMEOUT_SECONDS = 8;

    private static final Map<String, String> SEARCH_TEMPLATES = Map.of(
            "淘宝", "https://s.taobao.com/search?q=%s",
            "天猫", "https://list.tmall.com/search_product.htm?q=%s",
            "京东", "https://search.jd.com/Search?keyword=%s",
            "拼多多", "https://mobile.yangkeduo.com/search_result.html?search_key=%s",
            "苏宁", "https://search.suning.com/%s/");

    /** 联网结果只保留这些平台的域名，避免把资讯站误当成商品页 */
    private static final List<Map.Entry<String, String>> HOST_PLATFORMS = List.of(
            Map.entry("tmall.com", "天猫"),
            Map.entry("taobao.com", "淘宝"),
            Map.entry("jd.com", "京东"),
            Map.entry("3.cn", "京东"),
            Map.entry("yangkeduo.com", "拼多多"),
            Map.entry("pinduoduo.com", "拼多多"),
            Map.entry("suning.com", "苏宁"));

    public List<Views.PlatformProductView> search(String keyword, String platform, boolean online) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : "";
        String pf = StringUtils.hasText(platform) ? platform.trim() : "";
        List<Views.PlatformProductView> result = new ArrayList<>();
        Set<String> seenLinks = new LinkedHashSet<>();

        List<PlatformProduct> rows = mapper.selectList(Wrappers.<PlatformProduct>lambdaQuery()
                .eq(PlatformProduct::getStatus, "ON").orderByAsc(PlatformProduct::getId));
        for (PlatformProduct p : rows) {
            if (StringUtils.hasText(pf) && !pf.equals(p.getPlatform())) {
                continue;
            }
            if (StringUtils.hasText(kw) && !matches(p, kw)) {
                continue;
            }
            String link = platformLink(p);
            if (!StringUtils.hasText(link) || !seenLinks.add(link)) {
                continue;
            }
            result.add(new Views.PlatformProductView(p.getId(), p.getPlatform(), p.getTitle(),
                    p.getCategory(), p.getSpec(), p.getPriceMin(), p.getPriceMax(), p.getImageUrl(),
                    link, p.getDescription(), "CATALOG"));
            if (result.size() >= MAX_RESULTS) {
                return result;
            }
        }

        if (online && StringUtils.hasText(kw)) {
            for (Views.PlatformProductView v : onlineSearch(kw, pf)) {
                if (seenLinks.add(v.detailUrl()) && result.size() < MAX_RESULTS) {
                    result.add(v);
                }
            }
        }
        return result;
    }

    public List<String> platforms() {
        return List.copyOf(SEARCH_TEMPLATES.keySet());
    }

    /** 内置目录卡片：商家／管理员配置的具体商品页优先，否则按平台生成站内商品页 */
    private String platformLink(PlatformProduct p) {
        if (safeHttp(p.getDetailUrl())) {
            return p.getDetailUrl();
        }
        String template = SEARCH_TEMPLATES.get(p.getPlatform());
        if (template == null) {
            return null;
        }
        String key = StringUtils.hasText(p.getSearchKey()) ? p.getSearchKey() : p.getTitle();
        return String.format(template, URLEncoder.encode(key, StandardCharsets.UTF_8));
    }

    private List<Views.PlatformProductView> onlineSearch(String keyword, String platform) {
        String query = keyword + " " + (StringUtils.hasText(platform) ? platform : "淘宝") + " 商品";
        List<WebSearchClient.WebResult> hits;
        try {
            hits = CompletableFuture.supplyAsync(() -> webSearchClient.search(query, 12))
                    .get(ONLINE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("平台商品联网搜索降级为内置目录：{}", e.getMessage());
            return List.of();
        }
        List<Views.PlatformProductView> out = new ArrayList<>();
        for (WebSearchClient.WebResult hit : hits) {
            if (!safeHttp(hit.url())) {
                continue;
            }
            String pf = platformOf(hit.url());
            if (pf == null || (StringUtils.hasText(platform) && !platform.equals(pf))) {
                continue;
            }
            String title = StringUtils.hasText(hit.title()) ? hit.title().trim() : pf + "相关商品";
            out.add(new Views.PlatformProductView(null, pf, title.length() > 200 ? title.substring(0, 200) : title,
                    null, null, null, null, null, hit.url(),
                    abbreviate(hit.snippet(), 300), "NETWORK"));
        }
        return out;
    }

    private static String platformOf(String url) {
        String host;
        try {
            host = URI.create(url).getHost();
        } catch (Exception e) {
            return null;
        }
        if (host == null) {
            return null;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : HOST_PLATFORMS) {
            if (h.equals(e.getKey()) || h.endsWith("." + e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

    private static boolean matches(PlatformProduct p, String kw) {
        String k = kw.toLowerCase(Locale.ROOT);
        return concat(p.getTitle(), p.getCategory(), p.getSpec(), p.getDescription(), p.getKeywords(), p.getPlatform())
                .toLowerCase(Locale.ROOT).contains(k);
    }

    private static String concat(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String s : parts) {
            if (StringUtils.hasText(s)) {
                sb.append(s).append(' ');
            }
        }
        return sb.toString();
    }

    private static boolean safeHttp(String url) {
        if (!StringUtils.hasText(url)) {
            return false;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String abbreviate(String s, int max) {
        if (!StringUtils.hasText(s)) {
            return "";
        }
        String v = s.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }
}
