package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 爬虫采集任务（crawl_task）。
 */
@Data
@TableName("crawl_task")
public class CrawlTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String taskName;

    private String seedUrl;

    /** 限定域名，为空时取 seedUrl 的 host */
    private String allowDomain;

    /** URL 关键词过滤 */
    private String urlPattern;

    private String category;

    /**
     * 本任务文件子目录（相对 app.storage.root）。
     * 为空时按默认规则生成 {@code crawl/{taskId}-{任务名 slug}}；
     * 管理员可改为任意相对子目录（如 crawl/国标/防水），只影响后续写入，已落盘文件需显式迁移。
     */
    private String storageDir;

    /** 定时表达式（预留：空=仅手动触发） */
    private String cronExpr;

    /** 当前正在抓取的 URL，供进度面板展示 */
    private String currentUrl;

    private Integer maxPages;

    /** 同域名请求间隔（毫秒），防止高频请求给对方站点造成压力 */
    private Integer rateLimitMs;

    /** CREATED / RUNNING / FINISHED / STOPPED / FAILED */
    private String status;

    private Integer fetchedCount;

    private Integer savedCount;

    private Integer failCount;

    /** 跳过数：正文过短 / 内容重复 / robots 禁止 / 文件类型不符 */
    private Integer skippedCount;

    /** 任务类型：MANUAL 手动指定种子地址 / SMART 智能爬虫（AI 识别来源） */
    private String taskType;

    private Long creatorId;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private String errorMsg;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
