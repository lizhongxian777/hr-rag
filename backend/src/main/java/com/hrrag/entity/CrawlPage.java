package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 爬虫页面级抓取明细（crawl_page）。
 *
 * <p><b>这张表是爬虫可观测性的核心：</b>每访问一个 URL 记一行，
 * 无论成功、跳过还是失败都记录原因，管理员据此回答"爬了哪些、为什么跳过、文件放在哪"。
 * 同时它也是断点续爬的依据——已成功的 URL 在重跑时会被跳过，避免重复消耗对方站点资源。</p>
 */
@Data
@TableName("crawl_page")
public class CrawlPage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private String url;

    /** URL 的 SHA-256，用于唯一约束（长 URL 无法直接建索引） */
    private String urlHash;

    private Integer depth;

    private Integer httpStatus;

    private String contentType;

    private String title;

    private Integer charCount;

    /** SAVED / DUPLICATE / TOO_SHORT / ROBOTS_DENY / HTTP_ERROR / PARSE_ERROR */
    private String result;

    private String reason;

    /** 相对 app.storage.root 的落地路径 */
    private String filePath;

    private Long fileSize;

    private Integer durationMs;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
