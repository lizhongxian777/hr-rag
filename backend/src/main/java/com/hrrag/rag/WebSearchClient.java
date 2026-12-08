package com.hrrag.rag;

import com.hrrag.config.AppProperties;
import com.hrrag.service.document.DocumentTextExtractor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 联网搜索与网页抓取客户端（智能爬虫与"联网热点"问答模式共用）。
 *
 * <p>不依赖任何付费搜索 API：按 DuckDuckGo HTML 版 → 必应 → cn.bing 的顺序
 * 抓取搜索结果页并解析自然搜索结果（标题 + 链接 + 摘要），任一引擎失败自动降级。</p>
 *
 * <p><b>合规约束：</b>
 * <ul>
 *   <li>只抓公开网页，不登录、不绕过反爬验证码；</li>
 *   <li>同域名请求间隔不低于配置的爬虫最小限速，并带随机抖动；</li>
 *   <li>网页正文只用于两种场景：① 智能爬虫 → 进入 crawl_resource 临时池等待人工审核
 *       （与普通爬虫同一条合规链路）；② 联网热点问答 → 即时汇总展示并附来源链接，不落知识库。</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSearchClient {

    /** 明显无正文的资源后缀，与 CrawlerEngine.SKIP_EXT 保持一致口径 */
    private static final Set<String> SKIP_EXT = Set.of("jpg", "jpeg", "png", "gif", "webp", "svg", "css", "js",
            "zip", "rar", "7z", "mp4", "mp3", "exe", "apk", "ico", "woff", "woff2", "ttf", "pdf");

    private final AppProperties properties;
    private final DocumentTextExtractor textExtractor;

    /** 每个域名的上次请求时间（同域名串行 + 最小间隔） */
    private final Map<String, Long> lastRequestAt = new ConcurrentHashMap<>();

    /**
     * 搜索引擎专用 UA：Bing/DDG 对自报机器人 UA 返回降级结果页（中文查询被截断成单字），
     * 必须用浏览器 UA 才能拿到正常结果集。目标网页抓取仍用合规的爬虫 UA。
     */
    private static final String SEARCH_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    /** 一条搜索结果 */
    public record WebResult(String title, String url, String snippet, String engine) {
    }

    /** 一个网页的正文 */
    public record PageText(String title, String text, String url) {
    }

    /**
     * 搜索：依次尝试搜狗 / DuckDuckGo HTML / Bing / cn.bing，直到拿到结果。
     *
     * <p>实测（2026-11）：本网络环境 DDG 不可达；Bing 对无 JS 客户端的口语化中文查询
     * 会降级为"首词实体解释"结果（如"卫生间防水…"只返回"卫生"词条页），
     * 而搜狗对口语长尾查询召回正常，故搜狗放首位。</p>
     *
     * @param query 查询词（已编码由内部完成）
     * @param limit 最多返回条数
     */
    public List<WebResult> search(String query, int limit) {
        List<WebResult> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String engine : List.of("sogou", "duckduckgo", "bing", "cnbing")) {
            try {
                List<WebResult> batch = switch (engine) {
                    case "sogou" -> searchSogou(query);
                    case "duckduckgo" -> searchDuckDuckGo(query);
                    case "bing" -> searchBing("https://www.bing.com", query);
                    default -> searchBing("https://cn.bing.com", query);
                };
                for (WebResult r : batch) {
                    if (!StringUtils.hasText(r.url()) || !r.url().startsWith("http")) {
                        continue;
                    }
                    String normalized = r.url().split("#")[0];
                    if (!seen.add(normalized)) {
                        continue;
                    }
                    results.add(r);
                    if (results.size() >= limit) {
                        return results;
                    }
                }
                if (!results.isEmpty()) {
                    return results;
                }
            } catch (Exception e) {
                log.warn("搜索引擎[{}]查询失败: {}", engine, e.getMessage());
            }
        }
        return results;
    }

    /** 抓取并抽取网页正文（失败/正文过短返回 null） */
    public PageText fetchText(String url) {
        try {
            if (SKIP_EXT.contains(extension(url))) {
                return null;
            }
            throttle(url);
            Document doc = Jsoup.connect(url)
                    .userAgent(properties.crawler().userAgent())
                    .timeout(properties.crawler().readTimeoutMs())
                    .followRedirects(true)
                    .maxBodySize(3 * 1024 * 1024)
                    .get();
            if (doc.body() == null) {
                return null;
            }
            String html = doc.html();
            DocumentTextExtractor.Extracted extracted = textExtractor.extractHtmlContent(html, url);
            int minChars = properties.crawler().minContentChars();
            if (extracted.text() == null || extracted.text().length() < Math.min(minChars, 300)) {
                return null;
            }
            String text = extracted.text();
            if (text.length() > properties.crawler().maxContentChars()) {
                text = text.substring(0, properties.crawler().maxContentChars());
            }
            return new PageText(StringUtils.hasText(extracted.title()) ? extracted.title() : url,
                    text, url);
        } catch (Exception e) {
            log.debug("抓取网页失败 {}: {}", url, e.getMessage());
            return null;
        }
    }

    /* ------------------------------ 搜索引擎解析 ------------------------------ */

    /**
     * 搜狗：对口语化中文长尾查询召回质量最好。结果链接是 /link?url=… 跳转格式，
     * 需 HEAD 跟随重定向解析真实地址（少量结果解析失败则跳过该条）。
     */
    private List<WebResult> searchSogou(String query) throws Exception {
        throttle("www.sogou.com");
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        Document doc = Jsoup.connect("https://www.sogou.com/web?query=" + encoded)
                .userAgent(SEARCH_UA)
                .timeout(properties.crawler().readTimeoutMs())
                .followRedirects(true)
                .get();
        List<WebResult> results = new ArrayList<>();
        for (Element block : doc.select("div.vrwrap, div.rb")) {
            Element link = block.selectFirst("h3 a");
            if (link == null || !StringUtils.hasText(link.attr("href"))) {
                continue;
            }
            String href = link.attr("href");
            String url = href.startsWith("http") ? href
                    : "https://www.sogou.com" + (href.startsWith("/") ? href : "/" + href);
            // 搜狗跳转链接解析真实地址
            if (url.contains("/link?")) {
                String resolved = resolveSogouLink(url);
                if (resolved == null) {
                    continue;
                }
                url = resolved;
            }
            String snippet = "";
            Element sn = block.selectFirst(".str-text-info, .space-txt, .str_info, p");
            if (sn != null) {
                snippet = sn.text();
            }
            if (StringUtils.hasText(url) && url.startsWith("http")) {
                results.add(new WebResult(link.text(), url, snippet, "sogou"));
            }
            if (results.size() >= 12) {
                break;
            }
        }
        return results;
    }

    /** 解析搜狗 /link 跳转：HEAD 跟随 302 拿真实地址；少数返回 meta/JS 跳转页则正则兜底 */
    private String resolveSogouLink(String linkUrl) {
        try {
            throttle("www.sogou.com");
            org.jsoup.Connection.Response resp = Jsoup.connect(linkUrl)
                    .userAgent(SEARCH_UA)
                    .timeout(properties.crawler().readTimeoutMs())
                    .followRedirects(true)
                    .method(org.jsoup.Connection.Method.HEAD)
                    .execute();
            String finalUrl = resp.url().toString();
            if (!finalUrl.contains("sogou.com/link")) {
                return finalUrl;
            }
            // HEAD 后仍停在跳转页：GET 取正文里的真实地址（window.location.replace('…')）
            org.jsoup.Connection.Response body = Jsoup.connect(linkUrl)
                    .userAgent(SEARCH_UA)
                    .timeout(properties.crawler().readTimeoutMs())
                    .followRedirects(false)
                    .execute();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?:URL=|location\\.replace\\(['\"]|href=\")(https?://[^'\"<>]+)")
                    .matcher(body.body());
            if (m.find()) {
                return m.group(1);
            }
            return null;
        } catch (Exception e) {
            log.debug("解析搜狗跳转失败 {}: {}", linkUrl, e.getMessage());
            return null;
        }
    }

    /** DuckDuckGo HTML 版（无 JS 依赖，最适合服务端解析） */
    private List<WebResult> searchDuckDuckGo(String query) throws Exception {
        throttle("html.duckduckgo.com");
        Document doc = Jsoup.connect("https://html.duckduckgo.com/html/")
                .data("q", query)
                .userAgent(SEARCH_UA)
                .timeout(properties.crawler().readTimeoutMs())
                .post();
        List<WebResult> results = new ArrayList<>();
        for (Element block : doc.select("div.result")) {
            Element link = block.selectFirst("a.result__a");
            if (link == null) {
                continue;
            }
            String url = decodeDdgLink(link.absUrl("href"));
            String snippet = "";
            Element sn = block.selectFirst(".result__snippet");
            if (sn != null) {
                snippet = sn.text();
            }
            if (StringUtils.hasText(url)) {
                results.add(new WebResult(link.text(), url, snippet, "duckduckgo"));
            }
            if (results.size() >= 12) {
                break;
            }
        }
        return results;
    }

    /** 必应（bing / cn.bing 同结构）。查询词 UTF-8 编码后直接拼 URL：POST/表单体方式会被按错误编码截断 */
    private List<WebResult> searchBing(String host, String query) throws Exception {
        throttle(host.replace("https://", ""));
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        Document doc = Jsoup.connect(host + "/search?q=" + encoded + "&mkt=zh-CN&count=20")
                .userAgent(SEARCH_UA)
                .timeout(properties.crawler().readTimeoutMs())
                .followRedirects(true)
                .get();
        List<WebResult> results = new ArrayList<>();
        for (Element block : doc.select("li.b_algo")) {
            Element link = block.selectFirst("h2 a");
            if (link == null) {
                continue;
            }
            String snippet = "";
            Element sn = block.selectFirst(".b_caption p");
            if (sn == null) {
                sn = block.selectFirst("p");
            }
            if (sn != null) {
                snippet = sn.text();
            }
            String url = link.absUrl("href");
            if (StringUtils.hasText(url)) {
                results.add(new WebResult(link.text(), url, snippet, "bing"));
            }
            if (results.size() >= 12) {
                break;
            }
        }
        return results;
    }

    /**
     * DDG 的结果链接是跳转格式 //duckduckgo.com/l/?uddg=<urlencoded>，需要还原真实地址；
     * 非跳转格式原样返回。
     */
    private static String decodeDdgLink(String href) {
        try {
            if (href.contains("uddg=")) {
                String query = URI.create(href).getRawQuery();
                if (query != null) {
                    for (String kv : query.split("&")) {
                        if (kv.startsWith("uddg=")) {
                            return URLDecoder.decode(kv.substring(5), StandardCharsets.UTF_8);
                        }
                    }
                }
            }
            return href;
        } catch (Exception e) {
            return href;
        }
    }

    /* ------------------------------ 限速 ------------------------------ */

    private void throttle(String urlOrHost) {
        String domain = urlOrHost.startsWith("http")
                ? host(urlOrHost) : urlOrHost;
        long interval = Math.max(properties.crawler().minRateLimitMs(), 800);
        long now = System.currentTimeMillis();
        Long last = lastRequestAt.get(domain);
        long jitter = (long) (interval * 0.3 * Math.random());
        long wait = last == null ? 0 : interval + jitter - (now - last);
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestAt.put(domain, System.currentTimeMillis());
    }

    private static String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return "";
        }
    }

    private static String extension(String url) {
        String path = url.split("\\?")[0];
        int idx = path.lastIndexOf('.');
        return idx < 0 ? "" : path.substring(idx + 1).toLowerCase();
    }
}
