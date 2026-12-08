package com.hrrag.service.crawler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.config.AppProperties;
import com.hrrag.entity.CrawlPage;
import com.hrrag.entity.CrawlResource;
import com.hrrag.entity.CrawlTask;
import com.hrrag.mapper.CrawlPageMapper;
import com.hrrag.mapper.CrawlResourceMapper;
import com.hrrag.mapper.CrawlTaskMapper;
import com.hrrag.service.FileStorageService;
import com.hrrag.service.document.DocumentTextExtractor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 网页采集引擎（定向、限速、只入临时池）。
 *
 * <p><b>合规声明（代码级约束）：</b>
 * <ul>
 *   <li>本模块仅用于毕业设计的技术学习与研究，禁止商用，禁止用于批量抓取有版权限制的内容；</li>
 *   <li>遵守目标站点 robots.txt，默认串行抓取且每次请求间隔不小于配置值（默认 2.5s，并有 ±30% 随机抖动）；</li>
 *   <li>抓取结果<b>只写入 crawl_resource 临时资源池</b>，不解析、不切分、不入向量库；</li>
 *   <li>任何内容必须经管理员在后台人工确认合规后，才能生成知识库文档。</li>
 * </ul>
 * </p>
 *
 * <p><b>可观测性（V2 新增）：</b>每访问一个 URL 都往 {@code crawl_page} 记一行，
 * 不论成功、跳过还是失败都写清原因。管理员因此能回答三个过去答不上来的问题：
 * 到底爬了哪些页面、为什么跳过了、文件落在磁盘哪里。</p>
 *
 * <p><b>断点续爬：</b>任务启动时先把该任务"已成功（SAVED）"的 URL 哈希读进内存，
 * 重跑时遇到这些 URL 直接跳过、不再发起请求 —— 既省时间，也不重复消耗对方站点资源。
 * 失败与过短的页面不会被跳过，所以"续爬"天然同时完成了"失败页重试"。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrawlerEngine {

    /** 明显不需要抓取的静态资源后缀 */
    private static final Set<String> SKIP_EXT = Set.of("jpg", "jpeg", "png", "gif", "webp", "svg", "css", "js",
            "zip", "rar", "7z", "mp4", "mp3", "exe", "apk", "ico", "woff", "woff2", "ttf");

    private final CrawlTaskMapper taskMapper;
    private final CrawlResourceMapper resourceMapper;
    private final CrawlPageMapper pageMapper;
    private final FileStorageService storageService;
    private final DocumentTextExtractor textExtractor;
    private final AppProperties properties;

    /** 停止标记：管理端点击"停止"后，循环在下一页检查时退出 */
    private final Set<Long> stopFlags = ConcurrentHashMap.newKeySet();
    /** 每个域名的上次请求时间，实现"同域名串行 + 固定间隔" */
    private final Map<String, Long> lastRequestAt = new ConcurrentHashMap<>();
    /** robots.txt 规则缓存 */
    private final Map<String, List<String>> robotsCache = new ConcurrentHashMap<>();

    private final RestClient restClient = RestClient.builder()
            .defaultHeader("Accept", "text/html,application/pdf;q=0.9,*/*;q=0.8")
            .defaultHeader("Accept-Language", "zh-CN,zh;q=0.9")
            .build();

    /** BFS 队列节点：带深度，便于控制台展示"第几层"和后续按深度限流 */
    private record Node(String url, int depth) {
    }

    /**
     * 单页处理结果。
     *
     * @param result    SAVED / DUPLICATE / TOO_SHORT / ROBOTS_DENY / HTTP_ERROR / PARSE_ERROR
     * @param reason    给人看的原因
     * @param filePath  落地文件（相对存储根目录），无文件时为空
     * @param fileSize  文件字节数
     * @param title     页面标题
     * @param charCount 抽取到的正文字符数
     */
    private record Outcome(String result, String reason, String filePath, Long fileSize,
                           String title, Integer charCount) {

        static Outcome saved(String reason, String filePath, Long fileSize, String title, int charCount) {
            return new Outcome("SAVED", reason, filePath, fileSize, title, charCount);
        }

        static Outcome of(String result, String reason, String title, Integer charCount) {
            return new Outcome(result, reason, null, null, title, charCount);
        }
    }

    public void requestStop(Long taskId) {
        stopFlags.add(taskId);
    }

    public boolean isRunning(Long taskId) {
        CrawlTask task = taskMapper.selectById(taskId);
        return task != null && "RUNNING".equals(task.getStatus());
    }

    /**
     * 执行采集任务（异步）。
     *
     * @param taskId 任务 ID
     */
    @Async("crawlerExecutor")
    public void run(Long taskId) {
        CrawlTask task = taskMapper.selectById(taskId);
        // 注意：这里不能因为状态已是 RUNNING 就直接返回——start() 会先置 RUNNING 再调用本方法，
        // 重复启动的并发保护由 CrawlerService.start() 的数据库状态校验负责。
        if (task == null) {
            return;
        }
        AppProperties.Crawler cfg = properties.crawler();
        CrawlTask running = new CrawlTask();
        running.setId(taskId);
        running.setStatus("RUNNING");
        running.setStartTime(LocalDateTime.now());
        running.setErrorMsg(null);
        taskMapper.updateById(running);

        String domain = StringUtils.hasText(task.getAllowDomain()) ? task.getAllowDomain() : host(task.getSeedUrl());
        int maxPages = Math.min(task.getMaxPages() == null ? 20 : task.getMaxPages(), cfg.maxPagesLimit());
        int interval = Math.max(task.getRateLimitMs() == null ? cfg.defaultRateLimitMs() : task.getRateLimitMs(),
                cfg.minRateLimitMs());
        // 任务级文件子目录（已由 StoragePathService 校验过不越界），只影响本任务的落地文件
        String subDir = task.getStorageDir();

        Deque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(task.getSeedUrl(), 0));
        Set<String> visited = new HashSet<>();
        Set<String> savedHashes = new HashSet<>(pageMapper.selectSavedHashes(taskId));

        // 续爬时计数器要接着历史走，否则控制台会显示"抓了 3 页"却已有 30 条明细，
        // 管理员分不清是任务重启了还是数据丢了。这里以 crawl_page 的历史汇总为基线。
        int[] base = priorStats(taskId);
        int fetched = base[0];
        int saved = base[1];
        int failed = base[2];
        int skipped = base[3];
        // 单次运行的请求预算：maxPages 限制的是"这一轮最多发多少个请求"，
        // 而不是任务一生只能抓这么多页 —— 否则续爬/重试永远没有额度可用。
        int runRequests = 0;
        String finalStatus = "FINISHED";
        updateProgress(taskId, fetched, saved, failed, skipped, null);

        try {
            while (!queue.isEmpty() && runRequests < maxPages) {
                if (stopFlags.contains(taskId)) {
                    finalStatus = "STOPPED";
                    break;
                }
                Node node = queue.poll();
                String url = node.url();
                if (!visited.add(url) || !sameDomain(url, domain)) {
                    continue;
                }
                String urlHash = sha256(url);
                // 断点续爬：上次已经成功入池的页面直接跳过，不再发起请求
                // （不计入 skipped —— 它在基线里已经算过 SAVED，重复计数会让汇总对不上）
                if (savedHashes.contains(urlHash)) {
                    continue;
                }
                if (cfg.respectRobots() && !robotsAllowed(url, cfg.userAgent())) {
                    log.info("robots.txt 禁止抓取，跳过: {}", url);
                    skipped++;
                    recordPage(taskId, url, urlHash, node.depth(), null, null,
                            Outcome.of("ROBOTS_DENY", "robots.txt 中 Disallow 命中该路径", null, null), 0L);
                    updateProgress(taskId, fetched, saved, failed, skipped, url);
                    continue;
                }

                throttle(domain, interval);
                runRequests++;
                fetched++;
                // 进度面板的"当前 URL"：抓取开始前就写库，长耗时请求也能看到进度
                updateProgress(taskId, fetched, saved, failed, skipped, url);

                long pageStart = System.currentTimeMillis();
                Integer httpStatus = null;
                String contentType = null;
                Outcome outcome;
                try {
                    ResponseEntity<byte[]> response = restClient.get().uri(URI.create(url))
                            .header("User-Agent", cfg.userAgent())
                            .retrieve()
                            .toEntity(byte[].class);
                    httpStatus = response.getStatusCode().value();
                    contentType = String.valueOf(response.getHeaders().getContentType());
                    byte[] body = response.getBody();
                    if (body == null || body.length == 0) {
                        throw new IllegalStateException("响应体为空");
                    }
                    if (url.toLowerCase().endsWith(".pdf") || contentType.contains("application/pdf")) {
                        outcome = handlePdf(task, url, body, subDir);
                    } else {
                        outcome = handleHtml(task, url, new String(body, StandardCharsets.UTF_8),
                                queue, visited, domain, node.depth(), subDir);
                    }
                } catch (RestClientResponseException e) {
                    // 4xx/5xx 走异常分支，但状态码本身是最有用的排查信息，必须留下来
                    httpStatus = e.getStatusCode().value();
                    contentType = e.getResponseHeaders() == null ? null
                            : String.valueOf(e.getResponseHeaders().getContentType());
                    outcome = Outcome.of("HTTP_ERROR",
                            shorten("请求失败：" + httpStatus + " " + e.getStatusText(), 280), null, null);
                } catch (Exception e) {
                    outcome = Outcome.of("HTTP_ERROR", shorten("请求失败：" + e.getMessage(), 280), null, null);
                }

                switch (outcome.result()) {
                    case "SAVED" -> {
                        saved++;
                        savedHashes.add(urlHash);
                    }
                    case "HTTP_ERROR", "PARSE_ERROR" -> failed++;
                    default -> skipped++;
                }
                recordPage(taskId, url, urlHash, node.depth(), httpStatus, contentType, outcome,
                        System.currentTimeMillis() - pageStart);
                // 实时回写进度，管理端可看到任务进展
                updateProgress(taskId, fetched, saved, failed, skipped, null);
            }
        } catch (Exception e) {
            log.error("采集任务[{}]异常终止", taskId, e);
            finalStatus = "FAILED";
            CrawlTask fail = new CrawlTask();
            fail.setId(taskId);
            fail.setErrorMsg(shorten(e.getMessage(), 480));
            taskMapper.updateById(fail);
        } finally {
            CrawlTask done = new CrawlTask();
            done.setId(taskId);
            done.setStatus(finalStatus);
            done.setEndTime(LocalDateTime.now());
            done.setFetchedCount(fetched);
            done.setSavedCount(saved);
            done.setFailCount(failed);
            done.setSkippedCount(skipped);
            done.setCurrentUrl(null);
            taskMapper.updateById(done);
            stopFlags.remove(taskId);
            log.info("采集任务[{}]结束：状态={}, 抓取={}, 入池={}, 失败={}, 跳过={}",
                    taskId, finalStatus, fetched, saved, failed, skipped);
        }
    }

    /* ------------------------------ 处理逻辑 ------------------------------ */

    /** 处理 HTML 页面：抽取正文入池 + 提取同域链接入队 */
    private Outcome handleHtml(CrawlTask task, String url, String html, Deque<Node> queue,
                               Set<String> visited, String domain, int depth, String subDir) {
        DocumentTextExtractor.Extracted extracted;
        try {
            extracted = textExtractor.extractHtmlContent(html, url);
        } catch (Exception e) {
            return Outcome.of("PARSE_ERROR", shorten("正文抽取失败：" + e.getMessage(), 280), null, null);
        }

        // 先提取链接、再判断正文长度：栏目页/目录页的正文往往很短，
        // 但恰恰是通往详情页的入口；若因正文过短提前 return，爬虫会永远停在种子页。
        enqueueLinks(task, url, html, queue, visited, domain, depth);

        String text = extracted.text();
        int chars = text == null ? 0 : text.length();
        int minChars = properties.crawler().minContentChars();
        if (chars < minChars) {
            return Outcome.of("TOO_SHORT",
                    shorten("正文仅 " + chars + " 字（阈值 " + minChars + "），疑为导航/栏目页", 280),
                    extracted.title(), chars);
        }
        if (chars > properties.crawler().maxContentChars()) {
            text = text.substring(0, properties.crawler().maxContentChars());
        }
        return saveResource(task, url, extracted.title(), "html", null, text, subDir, chars);
    }

    /**
     * 从页面中提取同域链接并入队。
     * 三重过滤：同域名 + 跳过二进制后缀 + 管理端配置的 URL 关键词。
     */
    private void enqueueLinks(CrawlTask task, String url, String html, Deque<Node> queue,
                              Set<String> visited, String domain, int depth) {
        Document doc = Jsoup.parse(html, url);
        for (Element link : doc.select("a[href]")) {
            String href = link.absUrl("href");
            if (!StringUtils.hasText(href) || !href.startsWith("http")) {
                continue;
            }
            href = href.split("#")[0];
            if (!sameDomain(href, domain) || visited.contains(href) || queue.size() > 200) {
                continue;
            }
            String ext = extension(href);
            if (SKIP_EXT.contains(ext)) {
                continue;
            }
            if (StringUtils.hasText(task.getUrlPattern()) && !href.contains(task.getUrlPattern())) {
                continue;
            }
            queue.add(new Node(href, depth + 1));
        }
    }

    /** 处理 PDF：原件落盘 + 抽取正文入池 */
    private Outcome handlePdf(CrawlTask task, String url, byte[] body, String subDir) {
        String relative = null;
        try {
            relative = storageService.storeBytes(body, "pdf", subDir);
        } catch (Exception e) {
            log.warn("PDF 落盘失败 {}: {}", url, e.getMessage());
        }
        String text = "";
        try {
            if (relative != null) {
                java.io.File temp = storageService.resolve(relative).toFile();
                text = textExtractor.extract(temp, "pdf", url).text();
            }
        } catch (Exception e) {
            log.warn("PDF 文本抽取失败 {}: {}", url, e.getMessage());
        }
        int chars = text == null ? 0 : text.length();
        if (chars < properties.crawler().minContentChars()) {
            return new Outcome("TOO_SHORT",
                    shorten("PDF 正文仅 " + chars + " 字，可能是扫描件或加密文档", 280),
                    relative, relative == null ? null : storageService.sizeOf(relative),
                    fileName(url), chars);
        }
        if (chars > properties.crawler().maxContentChars()) {
            text = text.substring(0, properties.crawler().maxContentChars());
        }
        return saveResource(task, url, fileName(url), "pdf", relative, text, subDir, chars);
    }

    /**
     * 写入临时资源池（带去重）。
     *
     * @return 处理结果；DUPLICATE 表示同任务内正文已存在，TOO_SHORT 不在此处返回
     */
    private Outcome saveResource(CrawlTask task, String url, String title, String fileType,
                                 String filePath, String text, String subDir, int charCount) {
        String hash = sha256(text);
        Long exists = resourceMapper.selectCount(Wrappers.<CrawlResource>lambdaQuery()
                .eq(CrawlResource::getTaskId, task.getId())
                .eq(CrawlResource::getContentHash, hash));
        if (exists != null && exists > 0) {
            return new Outcome("DUPLICATE", "正文与任务内已有页面完全一致，未重复入池",
                    filePath, filePath == null ? null : storageService.sizeOf(filePath),
                    title, charCount);
        }
        // HTML 页面没有"原始文件"：把抽取后的正文固化落盘，
        // 控制台才能回答"这份内容存在哪、占多大"，删任务时也才有文件可清
        if (filePath == null) {
            filePath = storageService.storeText(text, "crawl-page", subDir);
        }
        CrawlResource resource = new CrawlResource();
        resource.setTaskId(task.getId());
        resource.setTitle(truncate(title, 480));
        resource.setSourceUrl(truncate(url, 990));
        resource.setFileType(fileType);
        resource.setFilePath(filePath);
        resource.setContentText(text);
        resource.setContentHash(hash);
        resource.setContentLength(text.length());
        // 关键：状态恒为 PENDING，绝不在此处触发解析或向量化
        resource.setStatus("PENDING");
        resourceMapper.insert(resource);

        Long size = filePath == null ? null : storageService.sizeOf(filePath);
        return Outcome.saved("正文 " + text.length() + " 字，已写入临时资源池待人工审核",
                filePath, size, title, charCount);
    }

    /* ------------------------------ 页面明细落库 ------------------------------ */

    /**
     * 记录单页结果（同任务同 URL 只留一行，重试时更新而非新增）。
     */
    private void recordPage(Long taskId, String url, String urlHash, int depth, Integer httpStatus,
                            String contentType, Outcome outcome, long durationMs) {
        try {
            CrawlPage page = pageMapper.selectByTaskAndHash(taskId, urlHash);
            boolean insert = page == null;
            if (insert) {
                page = new CrawlPage();
                page.setTaskId(taskId);
                page.setUrl(truncate(url, 990));
                page.setUrlHash(urlHash);
            }
            page.setDepth(depth);
            page.setHttpStatus(httpStatus);
            page.setContentType(truncate(contentType, 80));
            page.setTitle(truncate(outcome.title(), 300));
            page.setCharCount(outcome.charCount());
            page.setResult(outcome.result());
            page.setReason(truncate(outcome.reason(), 300));
            page.setFilePath(outcome.filePath());
            page.setFileSize(outcome.fileSize());
            page.setDurationMs((int) Math.min(durationMs, Integer.MAX_VALUE));
            if (insert) {
                pageMapper.insert(page);
            } else {
                pageMapper.updateById(page);
            }
        } catch (Exception e) {
            // 明细写失败不能影响抓取主流程
            log.warn("记录页面明细失败 {}: {}", url, e.getMessage());
        }
    }

    /* ------------------------------ 合规与限速 ------------------------------ */

    /** 同域名请求间隔控制（固定间隔 + 随机抖动，避免形成规律性高压请求） */
    private void throttle(String domain, int intervalMs) {
        long now = System.currentTimeMillis();
        Long last = lastRequestAt.get(domain);
        long jitter = (long) (intervalMs * 0.3 * Math.random());
        long wait = last == null ? 0 : intervalMs + jitter - (now - last);
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestAt.put(domain, System.currentTimeMillis());
    }

    /** 解析并缓存 robots.txt 的 Disallow 规则，做前缀匹配 */
    private boolean robotsAllowed(String url, String userAgent) {
        try {
            URI uri = URI.create(url);
            String origin = uri.getScheme() + "://" + uri.getHost()
                    + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            List<String> disallow = robotsCache.computeIfAbsent(origin, o -> {
                try {
                    String robots = restClient.get().uri(o + "/robots.txt")
                            .header("User-Agent", userAgent).retrieve().body(String.class);
                    return parseRobots(robots);
                } catch (Exception e) {
                    // 获取不到 robots.txt 视为不限制（RFC 9309 允许的宽松策略）
                    return List.of();
                }
            });
            String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
            return disallow.stream().noneMatch(d -> !d.isBlank() && path.startsWith(d));
        } catch (Exception e) {
            return true;
        }
    }

    /** 只取 User-agent: * 段落中的 Disallow 行 */
    private List<String> parseRobots(String robots) {
        if (!StringUtils.hasText(robots)) {
            return List.of();
        }
        List<String> rules = new java.util.ArrayList<>();
        boolean inStar = false;
        for (String raw : robots.split("\n")) {
            String line = raw.split("#")[0].trim();
            if (line.toLowerCase().startsWith("user-agent:")) {
                inStar = line.substring(11).trim().equals("*");
            } else if (inStar && line.toLowerCase().startsWith("disallow:")) {
                String path = line.substring(9).trim();
                if (!path.isEmpty()) {
                    rules.add(path);
                }
            }
        }
        return rules;
    }

    /* ------------------------------ 工具方法 ------------------------------ */

    /**
     * 从历史页面明细推出累计计数：[抓取, 入池, 失败, 跳过]。
     * 续爬时作为基线，保证控制台数字反映任务全貌而不是"这一轮"。
     */
    private int[] priorStats(Long taskId) {
        int fetched = 0;
        int saved = 0;
        int failed = 0;
        int skipped = 0;
        for (Map<String, Object> row : pageMapper.countByResult(taskId)) {
            String result = String.valueOf(row.get("result"));
            Object totalObj = row.get("total");
            int total = totalObj instanceof Number n ? n.intValue() : 0;
            fetched += total;
            switch (result) {
                case "SAVED" -> saved += total;
                case "HTTP_ERROR", "PARSE_ERROR" -> failed += total;
                default -> skipped += total;
            }
        }
        return new int[]{fetched, saved, failed, skipped};
    }

    private void updateProgress(Long taskId, int fetched, int saved, int failed, int skipped, String currentUrl) {
        CrawlTask progress = new CrawlTask();
        progress.setId(taskId);
        progress.setFetchedCount(fetched);
        progress.setSavedCount(saved);
        progress.setFailCount(failed);
        progress.setSkippedCount(skipped);
        if (currentUrl != null) {
            progress.setCurrentUrl(truncate(currentUrl, 990));
        }
        taskMapper.updateById(progress);
    }

    private static String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean sameDomain(String url, String domain) {
        String h = host(url);
        return StringUtils.hasText(h) && (h.equals(domain) || h.endsWith("." + domain));
    }

    private static String extension(String url) {
        String path = url.split("\\?")[0];
        int idx = path.lastIndexOf('.');
        return idx < 0 ? "" : path.substring(idx + 1).toLowerCase();
    }

    /** 从 URL 推断文件名（PDF 标题用） */
    private static String fileName(String url) {
        String path = url.split("\\?")[0];
        int idx = path.lastIndexOf('/');
        String name = idx < 0 ? path : path.substring(idx + 1);
        return StringUtils.hasText(name) ? name : url;
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
