package com.hrrag.service.crawler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.config.AppProperties;
import com.hrrag.entity.CrawlPage;
import com.hrrag.entity.CrawlResource;
import com.hrrag.entity.CrawlTask;
import com.hrrag.mapper.CrawlPageMapper;
import com.hrrag.mapper.CrawlResourceMapper;
import com.hrrag.mapper.CrawlTaskMapper;
import com.hrrag.rag.WebSearchClient;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * AI 智能爬虫：管理员只描述"想要什么"，不填网址。
 *
 * <p><b>流程（LLM 三步）：</b></p>
 * <ol>
 *   <li><b>规划</b>：LLM 把自然语言目标翻译成 2~3 条搜索词 + 建议分类；</li>
 *   <li><b>搜索</b>：走 {@link WebSearchClient}（DuckDuckGo / 必应），聚合去重出候选 URL；</li>
 *   <li><b>评估</b>：逐页抓取正文后由 LLM 打相关度分（0-10）并给一句话理由，
 *       ≥6 分才进入 {@code crawl_resource} 临时池。</li>
 * </ol>
 *
 * <p><b>与现有系统的集成方式：</b>复用普通爬虫的全部基础设施——任务行（crawl_task，
 * task_type=SMART）、逐页明细（crawl_page）、临时资源池与<b>人工审核闸门</b>（crawl_resource）。
 * AI 只负责"找"与"预筛"，入库仍必须经管理员审核，合规链路与手动爬虫完全一致。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SmartCrawlerService {

    /** AI 相关度达标线：低于此分数的页面不进入临时池 */
    static final int MIN_AI_SCORE = 6;

    private final CrawlTaskMapper taskMapper;
    private final CrawlResourceMapper resourceMapper;
    private final CrawlPageMapper pageMapper;
    private final FileStorageService storageService;
    private final WebSearchClient webSearchClient;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final ChatModel chatModel;
    /** 自身代理：@Async 基于代理，同类内部直调不会异步，必须经代理调用 */
    private final ObjectProvider<SmartCrawlerService> selfProvider;

    /**
     * 创建并启动智能爬取任务。
     *
     * @param goal     自然语言目标，如"帮我找最新的住宅装修验收规范全文"
     * @param maxPages 最多抓取的候选网页数（默认 6，上限 10）
     */
    public Long start(String goal, Integer maxPages) {
        if (!StringUtils.hasText(goal) || goal.trim().length() < 5) {
            throw new com.hrrag.common.BizException(com.hrrag.common.ResultCode.BAD_REQUEST,
                    "请用一句话描述想爬取的内容（至少 5 个字）");
        }
        LoginUser user = SecurityUtils.currentUser();
        CrawlTask task = new CrawlTask();
        task.setTaskName("智能爬取：" + goal.trim());
        // seed_url 列存目标描述，控制台能直接看出这个任务"要什么"
        task.setSeedUrl("smart://" + truncate(goal.trim(), 900));
        task.setTaskType("SMART");
        int pages = Math.min(Math.max(maxPages == null ? 6 : maxPages, 1), 10);
        task.setMaxPages(pages);
        task.setRateLimitMs(properties.crawler().minRateLimitMs());
        task.setStatus("RUNNING");
        task.setFetchedCount(0);
        task.setSavedCount(0);
        task.setFailCount(0);
        task.setSkippedCount(0);
        task.setCreatorId(user.getId());
        task.setStartTime(LocalDateTime.now());
        taskMapper.insert(task);
        // 经代理调用才能触发 @Async
        selfProvider.getObject().run(task.getId());
        return task.getId();
    }

    @Async("crawlerExecutor")
    void run(Long taskId) {
        CrawlTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        String goal = task.getSeedUrl().replaceFirst("^smart://", "");
        int fetched = 0;
        int saved = 0;
        int failed = 0;
        int skipped = 0;
        String finalStatus = "FINISHED";
        try {
            // ---------- 第 1 步：LLM 规划搜索词 ----------
            Plan plan = plan(goal);
            updateCategory(taskId, plan.category());
            updateProgress(taskId, 0, 0, 0, 0, "AI 规划搜索词：" + String.join(" / ", plan.queries()));
            log.info("智能爬虫[{}] 规划完成：{}（分类 {}）", taskId, plan.queries(), plan.category());

            // ---------- 第 2 步：搜索聚合候选 ----------
            Set<String> seen = new HashSet<>();
            List<WebSearchClient.WebResult> candidates = new ArrayList<>();
            for (String query : plan.queries()) {
                for (WebSearchClient.WebResult r : webSearchClient.search(query, 10)) {
                    String url = r.url().split("#")[0];
                    if (seen.add(url)) {
                        candidates.add(r);
                    }
                }
            }
            int cap = task.getMaxPages() == null ? 6 : task.getMaxPages();
            if (candidates.size() > cap) {
                candidates = candidates.subList(0, cap);
            }
            if (candidates.isEmpty()) {
                throw new IllegalStateException("三个搜索引擎均未返回结果，请稍后重试或换一个目标描述");
            }

            // ---------- 第 3 步：逐页抓取 + LLM 评估 ----------
            for (WebSearchClient.WebResult candidate : candidates) {
                fetched++;
                updateProgress(taskId, fetched, saved, failed, skipped, candidate.url());
                WebSearchClient.PageText page = webSearchClient.fetchText(candidate.url());
                if (page == null) {
                    failed++;
                    recordPage(taskId, candidate.url(), "HTTP_ERROR",
                            "候选页抓取失败或正文过短", candidate.title(), 0);
                    continue;
                }
                Evaluation eval = evaluate(goal, page);
                if (eval.score() >= MIN_AI_SCORE) {
                    String outcome = saveResource(taskId, page, eval);
                    if (outcome.equals("SAVED")) {
                        saved++;
                        recordPage(taskId, candidate.url(), "SAVED",
                                "AI 相关度 " + eval.score() + "/10：" + eval.reason(), page.title(),
                                page.text().length());
                    } else {
                        skipped++;
                        recordPage(taskId, candidate.url(), "DUPLICATE", outcome, page.title(),
                                page.text().length());
                    }
                } else {
                    skipped++;
                    recordPage(taskId, candidate.url(), "IRRELEVANT",
                            "AI 相关度 " + eval.score() + "/10 低于达标线 " + MIN_AI_SCORE + "：" + eval.reason(),
                            page.title(), page.text().length());
                }
                updateProgress(taskId, fetched, saved, failed, skipped, null);
            }
        } catch (Exception e) {
            log.error("智能爬虫任务[{}]异常终止", taskId, e);
            finalStatus = "FAILED";
            CrawlTask fail = new CrawlTask();
            fail.setId(taskId);
            fail.setErrorMsg(truncate(e.getMessage(), 480));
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
            log.info("智能爬虫任务[{}]结束：状态={}，抓取={}，入池={}，不相关/重复={}，失败={}",
                    taskId, finalStatus, fetched, saved, skipped, failed);
        }
    }

    /* ------------------------------ LLM 步骤 ------------------------------ */

    private record Plan(List<String> queries, String category) {
    }

    /** 规划：自然语言目标 → 搜索词 + 建议分类（JSON） */
    private Plan plan(String goal) {
        String json = chat(goal, """
                你是家装行业知识库的采集规划助手。用户想给知识库爬取一批网页资料，请把目标翻译成搜索引擎查询词。
                要求输出纯 JSON（不要 markdown 代码块）：
                {"queries": ["查询词1", "查询词2", "查询词3"], "category": "分类"}
                约束：
                - queries 共 2~3 条，中文，可含"标准全文/规范/国标 编号"等利于搜到权威原文的词；
                - category 从这些里选一个：设计规范/施工验收/防水保温/水电暖通/材料环保/其他；
                - 只输出 JSON。""");
        try {
            JsonNode node = objectMapper.readTree(stripFences(json));
            List<String> queries = new ArrayList<>();
            node.path("queries").forEach(q -> {
                String s = q.asText().trim();
                if (StringUtils.hasText(s) && queries.size() < 3) {
                    queries.add(s);
                }
            });
            if (queries.isEmpty()) {
                queries.add(goal);
            }
            String category = node.path("category").asText("其他");
            return new Plan(queries, category);
        } catch (Exception e) {
            log.warn("规划解析失败，退化为原目标单查询: {}", e.getMessage());
            return new Plan(List.of(goal), "其他");
        }
    }

    private record Evaluation(int score, String reason, String title) {
    }

    /** 评估：候选页正文 → 相关度 0-10 + 一句话理由（JSON） */
    private Evaluation evaluate(String goal, WebSearchClient.PageText page) {
        String sample = page.text();
        if (sample.length() > 1500) {
            sample = sample.substring(0, 1500);
        }
        String json = chat("采集目标：" + goal, """
                你是知识库入库把关员。判断下面网页正文与采集目标的相关度，输出纯 JSON（不要 markdown 代码块）：
                {"score": 0到10的整数, "reason": "一句话理由", "title": "为这份资料起的规范标题"}
                评分标准：
                - 9-10 权威原文（国标/行标全文、官方发布），可直接入库；
                - 7-8  与目标高度相关的完整技术资料；
                - 5-6  部分相关或内容较浅；
                - 0-4  广告页、导航页、无关内容，坚决不给高分。
                标题用页面真实主题命名（若是标准写标准号+名称）。
                只输出 JSON。

                网页标题：""" + page.title() + "\n网页正文：\n" + sample);
        try {
            JsonNode node = objectMapper.readTree(stripFences(json));
            int score = Math.max(0, Math.min(10, node.path("score").asInt(0)));
            String reason = truncate(node.path("reason").asText("无说明"), 480);
            String title = truncate(node.path("title").asText(page.title()), 480);
            return new Evaluation(score, reason, title);
        } catch (Exception e) {
            log.warn("评估解析失败按 0 分处理: {}", e.getMessage());
            return new Evaluation(0, "AI 评估解析失败，按不相关处理", page.title());
        }
    }

    /** LLM 调用小工具：system + 可选 user，失败抛出由上层降级 */
    private String chat(String user, String system) {
        String content = ChatClient.builder(chatModel).build().prompt()
                .system(system)
                .user(user)
                .call()
                .content();
        if (!StringUtils.hasText(content)) {
            throw new IllegalStateException("大模型返回内容为空");
        }
        return content;
    }

    /* ------------------------------ 入池与明细 ------------------------------ */

    /** 正文写入临时资源池（任务内按内容哈希去重），返回 SAVED / DUPLICATE */
    private String saveResource(Long taskId, WebSearchClient.PageText page, Evaluation eval) {
        String text = page.text();
        String hash = sha256(text);
        Long exists = resourceMapper.selectCount(Wrappers.<CrawlResource>lambdaQuery()
                .eq(CrawlResource::getTaskId, taskId)
                .eq(CrawlResource::getContentHash, hash));
        if (exists != null && exists > 0) {
            return "DUPLICATE";
        }
        String subDir = "smart-crawl";
        String filePath = storageService.storeText(text, "crawl-page", subDir);

        CrawlResource resource = new CrawlResource();
        resource.setTaskId(taskId);
        resource.setTitle(eval.title());
        resource.setSourceUrl(truncate(page.url(), 990));
        resource.setFileType("html");
        resource.setFilePath(filePath);
        resource.setContentText(text);
        resource.setContentHash(hash);
        resource.setContentLength(text.length());
        // 合规不变式：智能爬虫与手动爬虫一样，只入池、状态恒 PENDING，入库必须过人工审核
        resource.setStatus("PENDING");
        resource.setAiScore(eval.score());
        resource.setAiComment(truncate("相关度 " + eval.score() + "/10：" + eval.reason(), 500));
        resourceMapper.insert(resource);
        return "SAVED";
    }

    private void recordPage(Long taskId, String url, String result, String reason, String title, int charCount) {
        try {
            CrawlPage page = new CrawlPage();
            page.setTaskId(taskId);
            page.setUrl(truncate(url, 990));
            page.setUrlHash(sha256(url));
            page.setDepth(0);
            page.setTitle(truncate(title, 300));
            page.setCharCount(charCount);
            page.setResult(result);
            page.setReason(truncate(reason, 300));
            pageMapper.insert(page);
        } catch (Exception e) {
            log.warn("智能爬虫记录明细失败 {}: {}", url, e.getMessage());
        }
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

    private void updateCategory(Long taskId, String category) {
        if (StringUtils.hasText(category)) {
            CrawlTask update = new CrawlTask();
            update.setId(taskId);
            update.setCategory(category);
            taskMapper.updateById(update);
        }
    }

    /* ------------------------------ 工具 ------------------------------ */

    private static String stripFences(String text) {
        String t = text.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\n?", "");
            int fence = t.lastIndexOf("```");
            if (fence >= 0) {
                t = t.substring(0, fence);
            }
        }
        // 容错：模型偶尔在 JSON 前后加说明文字，截取第一个 { 到最后一个 }
        int start = t.indexOf('{');
        int end = t.lastIndexOf('}');
        if (start >= 0 && end > start) {
            t = t.substring(start, end + 1);
        }
        return t.trim();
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
}
