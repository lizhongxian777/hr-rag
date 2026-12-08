package com.hrrag.controller;

import com.hrrag.common.PageResult;
import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.CrawlerService;
import com.hrrag.service.crawler.SmartCrawlerService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 爬虫任务与采集资源审核接口。
 *
 * <p><b>合规提示：</b>采集功能仅用于学习研究，请勿用于商业用途；
 * 采集结果必须经人工审核（{@code /resources/{id}/review}）后才能进入知识库。</p>
 */
@Tag(name = "04-爬虫采集")
@RestController
@RequestMapping("/api/crawler")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('crawler:manage')")
public class CrawlerController {

    private final CrawlerService crawlerService;
    private final SmartCrawlerService smartCrawlerService;

    @Operation(summary = "AI 智能爬虫：只描述目标，AI 自动搜索、评估并抓取", description = "LLM 生成搜索词 → 联网搜索 → 逐页评估相关度 → 达标内容进入临时池等待人工审核")
    @PostMapping("/smart")
    public R<Long> smartCrawl(@Valid @RequestBody Requests.SmartCrawlReq req) {
        return R.ok(smartCrawlerService.start(req.goal(), req.maxPages()));
    }

    @Operation(summary = "创建采集任务")
    @PostMapping("/tasks")
    public R<Long> create(@Valid @RequestBody Requests.CrawlTaskCreateReq req) {
        return R.ok(crawlerService.create(req));
    }

    @Operation(summary = "任务列表")
    @GetMapping("/tasks")
    public R<PageResult<Views.CrawlTaskView>> tasks(@RequestParam(defaultValue = "1") long current,
                                                    @RequestParam(defaultValue = "10") long size,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) String keyword) {
        return R.ok(crawlerService.page(current, size, status, keyword));
    }

    @Operation(summary = "任务详情")
    @GetMapping("/tasks/{id}")
    public R<Views.CrawlTaskView> task(@PathVariable Long id) {
        return R.ok(crawlerService.detail(id));
    }

    @Operation(summary = "启动任务")
    @PostMapping("/tasks/{id}/start")
    public R<Void> start(@PathVariable Long id) {
        crawlerService.start(id);
        return R.ok();
    }

    @Operation(summary = "停止任务")
    @PostMapping("/tasks/{id}/stop")
    public R<Void> stop(@PathVariable Long id) {
        crawlerService.stop(id);
        return R.ok();
    }

    @Operation(summary = "删除任务")
    @DeleteMapping("/tasks/{id}")
    public R<Void> delete(@PathVariable Long id) {
        crawlerService.delete(id);
        return R.ok();
    }

    @Operation(summary = "断点续爬（跳过已成功页面，同时重试失败页）")
    @PostMapping("/tasks/{id}/resume")
    public R<Long> resume(@PathVariable Long id) {
        return R.ok(crawlerService.resume(id));
    }

    @Operation(summary = "逐页抓取明细（爬虫控制台核心表格）")
    @GetMapping("/tasks/{id}/pages")
    public R<PageResult<Views.CrawlPageView>> pages(@PathVariable Long id,
                                                    @RequestParam(defaultValue = "1") long current,
                                                    @RequestParam(defaultValue = "20") long size,
                                                    @RequestParam(required = false) String result,
                                                    @RequestParam(required = false) String keyword) {
        return R.ok(crawlerService.pages(id, current, size, result, keyword));
    }

    @Operation(summary = "任务页面汇总（各结果计数 + 落地目录）")
    @GetMapping("/tasks/{id}/summary")
    public R<Map<String, Object>> summary(@PathVariable Long id) {
        return R.ok(crawlerService.pageSummary(id));
    }

    @Operation(summary = "调整任务存储子目录（仅影响后续写入）")
    @PutMapping("/tasks/{id}/storage-dir")
    public R<Void> updateStorageDir(@PathVariable Long id, @RequestBody Requests.CrawlTaskPathReq req) {
        crawlerService.updateStorageDir(id, req.storageDir());
        return R.ok();
    }

    @Operation(summary = "临时资源池列表")
    @GetMapping("/resources")
    public R<PageResult<Views.CrawlResourceView>> resources(@RequestParam(defaultValue = "1") long current,
                                                            @RequestParam(defaultValue = "10") long size,
                                                            @RequestParam(required = false) Long taskId,
                                                            @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) String keyword) {
        return R.ok(crawlerService.resources(current, size, taskId, status, keyword));
    }

    @Operation(summary = "资源详情（查看采集正文）")
    @GetMapping("/resources/{id}")
    public R<Views.CrawlResourceView> resource(@PathVariable Long id) {
        return R.ok(crawlerService.resourceDetail(id));
    }

    @Operation(summary = "人工审核采集资源")
    @PostMapping("/resources/{id}/review")
    @PreAuthorize("hasAuthority('crawl:review')")
    public R<Long> review(@PathVariable Long id, @Valid @RequestBody Requests.CrawlReviewReq req) {
        return R.ok(crawlerService.review(id, req));
    }

    @Operation(summary = "待审核资源数量")
    @GetMapping("/pending-count")
    public R<Long> pendingCount() {
        return R.ok(crawlerService.pendingCount());
    }
}
