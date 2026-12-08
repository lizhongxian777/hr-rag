package com.hrrag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import com.hrrag.dto.Requests;
import com.hrrag.entity.CrawlPage;
import com.hrrag.entity.CrawlResource;
import com.hrrag.entity.CrawlTask;
import com.hrrag.entity.KbDocument;
import com.hrrag.mapper.CrawlPageMapper;
import com.hrrag.mapper.CrawlResourceMapper;
import com.hrrag.mapper.CrawlTaskMapper;
import com.hrrag.mapper.KbDocumentMapper;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.service.crawler.CrawlerEngine;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 爬虫任务与临时资源池管理。
 *
 * <p><b>人工审核闸门：</b>采集内容只有经过 {@link #review} 通过后才会创建知识库文档，
 * 审核动作会记录审核人、时间与合规意见，形成可追溯的责任链。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerService {

    private final CrawlTaskMapper taskMapper;
    private final CrawlResourceMapper resourceMapper;
    private final CrawlPageMapper pageMapper;
    private final KbDocumentMapper documentMapper;
    private final CrawlerEngine crawlerEngine;
    private final FileStorageService storageService;
    private final StoragePathService pathService;
    private final DocumentIngestService ingestService;
    private final AppProperties properties;

    /* ------------------------------ 任务管理 ------------------------------ */

    public Long create(Requests.CrawlTaskCreateReq req) {
        AppProperties.Crawler cfg = properties.crawler();
        if (!req.seedUrl().startsWith("http")) {
            throw new BizException(ResultCode.BAD_REQUEST, "种子地址必须以 http/https 开头");
        }
        LoginUser user = SecurityUtils.currentUser();
        CrawlTask task = new CrawlTask();
        task.setTaskName(req.taskName());
        task.setSeedUrl(req.seedUrl().trim());
        task.setAllowDomain(StringUtils.hasText(req.allowDomain()) ? req.allowDomain() : null);
        task.setUrlPattern(req.urlPattern());
        task.setCategory(req.category());
        // 任务级子目录：只接受相对路径，越界（../）直接拒绝，见 StoragePathService
        task.setStorageDir(pathService.normalizeSubDir(req.storageDir()));
        task.setMaxPages(Math.min(req.maxPages() == null ? 20 : req.maxPages(), cfg.maxPagesLimit()));
        // 强制不低于最小间隔，防止把"采集器"配置成压测工具
        task.setRateLimitMs(Math.max(req.rateLimitMs() == null ? cfg.defaultRateLimitMs() : req.rateLimitMs(),
                cfg.minRateLimitMs()));
        task.setStatus("CREATED");
        task.setFetchedCount(0);
        task.setSavedCount(0);
        task.setFailCount(0);
        task.setSkippedCount(0);
        task.setCreatorId(user.getId());
        taskMapper.insert(task);
        return task.getId();
    }

    public PageResult<Views.CrawlTaskView> page(long current, long size, String status, String keyword) {
        LambdaQueryWrapper<CrawlTask> wrapper = Wrappers.<CrawlTask>lambdaQuery()
                .eq(StringUtils.hasText(status), CrawlTask::getStatus, status)
                .like(StringUtils.hasText(keyword), CrawlTask::getTaskName, keyword)
                .orderByDesc(CrawlTask::getCreateTime);
        Page<CrawlTask> page = taskMapper.selectPage(new Page<>(current, size), wrapper);
        return PageResult.of(page, Views.CrawlTaskView::of);
    }

    public Views.CrawlTaskView detail(Long id) {
        return Views.CrawlTaskView.of(requireTask(id));
    }

    /** 启动任务：先置为 RUNNING 抢占，避免并发重复启动 */
    public void start(Long id) {
        CrawlTask task = requireTask(id);
        if ("RUNNING".equals(task.getStatus())) {
            throw new BizException(ResultCode.CRAWL_TASK_RUNNING);
        }
        CrawlTask update = new CrawlTask();
        update.setId(id);
        update.setStatus("RUNNING");
        taskMapper.updateById(update);
        crawlerEngine.run(id);
    }

    /** 停止任务：设置停止标记，引擎在当前页处理完后退出 */
    public void stop(Long id) {
        requireTask(id);
        crawlerEngine.requestStop(id);
        CrawlTask update = new CrawlTask();
        update.setId(id);
        update.setStatus("STOPPED");
        update.setEndTime(LocalDateTime.now());
        taskMapper.updateById(update);
    }

    /**
     * 断点续爬（同时也是"失败页重试"）。
     *
     * <p>引擎启动时会加载该任务已成功（SAVED）的 URL 哈希并跳过它们，
     * 因此"重跑任务"天然只处理未成功的页面：失败页会重试、没爬到的新链接会继续入队，
     * 已经拿到的内容不会重复请求对方站点。这个设计比单独维护一张"重试队列"更省事，
     * 也不会出现两套状态互相打架。</p>
     *
     * @return 本次可重试的页面数（失败 + 跳过），仅用于前端提示
     */
    public long resume(Long id) {
        CrawlTask task = requireTask(id);
        if ("RUNNING".equals(task.getStatus())) {
            throw new BizException(ResultCode.CRAWL_TASK_RUNNING);
        }
        long retryable = pageMapper.selectCount(Wrappers.<CrawlPage>lambdaQuery()
                .eq(CrawlPage::getTaskId, id)
                .in(CrawlPage::getResult, List.of("HTTP_ERROR", "PARSE_ERROR", "TOO_SHORT", "DUPLICATE")));
        start(id);
        log.info("任务[{}]断点续爬：已成功页面跳过，待重试 {} 页", id, retryable);
        return retryable;
    }

    /** 修改任务的文件子目录（只影响后续写入的文件） */
    public void updateStorageDir(Long id, String storageDir) {
        CrawlTask task = requireTask(id);
        CrawlTask update = new CrawlTask();
        update.setId(id);
        update.setStorageDir(pathService.normalizeSubDir(storageDir));
        taskMapper.updateById(update);
        log.info("任务[{}]存储子目录调整为 {}（仅影响后续写入）", id, update.getStorageDir());
    }

    /* ------------------------------ 页面级明细 ------------------------------ */

    /** 逐页明细（可按结果/关键词筛选），爬虫控制台的核心表格 */
    public PageResult<Views.CrawlPageView> pages(Long taskId, long current, long size, String result, String keyword) {
        requireTask(taskId);
        Page<CrawlPage> page = pageMapper.selectPage(new Page<>(current, size),
                Wrappers.<CrawlPage>lambdaQuery()
                        .eq(CrawlPage::getTaskId, taskId)
                        .eq(StringUtils.hasText(result), CrawlPage::getResult, result)
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(CrawlPage::getUrl, keyword)
                                .or().like(CrawlPage::getTitle, keyword))
                        .orderByDesc(CrawlPage::getId));
        return PageResult.of(page, Views.CrawlPageView::of);
    }

    /** 任务详情页顶部汇总：各结果类型计数 + 存储根目录，让管理员一眼看清"钱花在哪" */
    public Map<String, Object> pageSummary(Long taskId) {
        CrawlTask task = requireTask(taskId);
        Map<String, Object> summary = new LinkedHashMap<>();
        long total = 0;
        for (Map<String, Object> row : pageMapper.countByResult(taskId)) {
            String result = String.valueOf(row.get("result"));
            Object totalObj = row.get("total");
            long count = totalObj instanceof Number n ? n.longValue() : 0;
            summary.put(result, count);
            total += count;
        }
        summary.put("TOTAL", total);
        summary.put("storageRoot", pathService.rootPath());
        summary.put("taskStorageDir", task.getStorageDir());
        return summary;
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        CrawlTask task = requireTask(id);
        if ("RUNNING".equals(task.getStatus())) {
            throw new BizException(ResultCode.CRAWL_TASK_RUNNING, "请先停止任务再删除");
        }
        // 未审核（PENDING）的资源随任务一起清理，避免临时池里留下指向已删任务的悬空记录；
        // 已审核（IMPORTED / REJECTED）的资源保留：它们已生成文档或留有驳回意见，
        // 是审核责任链的追溯依据，不能因为删任务而消失。
        List<CrawlResource> pendings = resourceMapper.selectList(Wrappers.<CrawlResource>lambdaQuery()
                .eq(CrawlResource::getTaskId, id)
                .eq(CrawlResource::getStatus, "PENDING"));
        for (CrawlResource resource : pendings) {
            if (StringUtils.hasText(resource.getFilePath())) {
                storageService.deleteQuietly(resource.getFilePath());
            }
        }
        if (!pendings.isEmpty()) {
            resourceMapper.deleteByIds(pendings.stream().map(CrawlResource::getId).toList());
        }
        // 页面明细随任务删除：它是任务的执行足迹，任务没了就没有独立价值
        pageMapper.delete(Wrappers.<CrawlPage>lambdaQuery().eq(CrawlPage::getTaskId, id));
        taskMapper.deleteById(id);
        log.info("删除采集任务[{}]：清理未审核资源 {} 条，已审核资源保留用于追溯", id, pendings.size());
    }

    /* ------------------------------ 临时资源池 ------------------------------ */

    public PageResult<Views.CrawlResourceView> resources(long current, long size, Long taskId, String status,
                                                         String keyword) {
        LambdaQueryWrapper<CrawlResource> wrapper = Wrappers.<CrawlResource>lambdaQuery()
                .eq(taskId != null, CrawlResource::getTaskId, taskId)
                .eq(StringUtils.hasText(status), CrawlResource::getStatus, status)
                .like(StringUtils.hasText(keyword), CrawlResource::getTitle, keyword)
                .orderByDesc(CrawlResource::getId);
        Page<CrawlResource> page = resourceMapper.selectPage(new Page<>(current, size), wrapper);
        return PageResult.of(page, Views.CrawlResourceView::of);
    }

    public Views.CrawlResourceView resourceDetail(Long id) {
        return Views.CrawlResourceView.of(requireResource(id));
    }

    /**
     * 人工审核采集资源。
     *
     * <p>注意：本方法<b>故意不加事务</b>。审核通过后需要异步触发解析，
     * 若包在事务里，异步线程可能读不到尚未提交的文档记录。这里每次写库独立提交，
     * 顺序为"先落库文档 → 再触发异步解析"。</p>
     */
    public Long review(Long resourceId, Requests.CrawlReviewReq req) {
        CrawlResource resource = requireResource(resourceId);
        if (!"PENDING".equals(resource.getStatus())) {
            throw new BizException(ResultCode.RESOURCE_ALREADY_REVIEWED);
        }
        LoginUser reviewer = SecurityUtils.currentUser();

        if (!Boolean.TRUE.equals(req.pass())) {
            resource.setStatus("REJECTED");
            resource.setReviewerId(reviewer.getId());
            resource.setReviewRemark(req.remark());
            resource.setReviewTime(LocalDateTime.now());
            resourceMapper.updateById(resource);
            return null;
        }

        String content = resource.getContentText();
        if (!StringUtils.hasText(content) || content.length() < 200) {
            throw new BizException(ResultCode.BAD_REQUEST, "正文过短，无法生成知识库文档");
        }

        CrawlTask task = taskMapper.selectById(resource.getTaskId());
        // 正文固化落盘，保证后续解析与"原文溯源"始终有据可查；
        // 沿用任务自己的子目录，与抓取时落地的 PDF 原件放在同一处，便于按任务整体迁移
        String subDir = task == null ? null : task.getStorageDir();
        String relativePath = storageService.storeText(content, "crawl-doc", subDir);

        KbDocument doc = new KbDocument();
        doc.setTitle(StringUtils.hasText(req.title()) ? req.title() : resource.getTitle());
        doc.setDocNo(req.docNo());
        doc.setCategory(StringUtils.hasText(req.category())
                ? req.category() : (task == null ? null : task.getCategory()));
        doc.setSourceType("CRAWL");
        doc.setSourceUrl(resource.getSourceUrl());
        doc.setFileName(doc.getTitle() + ".txt");
        doc.setFilePath(relativePath);
        doc.setFileType("txt");
        doc.setFileSize((long) content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        // 已经过人工合规审核，直接进入解析；解析完成状态为 PARSED，仍需管理员"向量化入库"
        doc.setStatus("PARSING");
        doc.setChunkCount(0);
        doc.setCharCount(0);
        doc.setUploaderId(reviewer.getId());
        doc.setUploaderName(reviewer.getRealName() == null ? reviewer.getUsername() : reviewer.getRealName());
        doc.setReviewerId(reviewer.getId());
        doc.setReviewTime(LocalDateTime.now());
        doc.setReviewRemark(req.remark());
        documentMapper.insert(doc);

        resource.setStatus("IMPORTED");
        resource.setReviewerId(reviewer.getId());
        resource.setReviewRemark(req.remark());
        resource.setReviewTime(LocalDateTime.now());
        resource.setDocId(doc.getId());
        resourceMapper.updateById(resource);

        ingestService.parseAsync(doc.getId());
        log.info("采集资源[{}]审核通过，已生成文档[{}]", resourceId, doc.getId());
        return doc.getId();
    }

    /** 待审核资源数量（后台角标） */
    public long pendingCount() {
        return resourceMapper.selectCount(Wrappers.<CrawlResource>lambdaQuery()
                .eq(CrawlResource::getStatus, "PENDING"));
    }

    /** 某个任务下的资源条数 */
    public List<CrawlResource> listByTask(Long taskId) {
        return resourceMapper.selectList(Wrappers.<CrawlResource>lambdaQuery()
                .eq(CrawlResource::getTaskId, taskId).orderByDesc(CrawlResource::getId));
    }

    private CrawlTask requireTask(Long id) {
        CrawlTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException(ResultCode.CRAWL_TASK_NOT_FOUND);
        }
        return task;
    }

    private CrawlResource requireResource(Long id) {
        CrawlResource resource = resourceMapper.selectById(id);
        if (resource == null) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND);
        }
        return resource;
    }
}
