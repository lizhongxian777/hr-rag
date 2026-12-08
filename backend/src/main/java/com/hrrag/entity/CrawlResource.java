package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 爬虫临时资源池（crawl_resource）。
 *
 * <p><b>合规设计：</b>爬虫抓到的任何内容只写入本表，状态恒为 PENDING，
 * 不会触发解析、更不会写入向量库；必须由管理员在后台逐条确认"内容合规、来源可用"后，
 * 才允许生成知识库文档。</p>
 */
@Data
@TableName("crawl_resource")
public class CrawlResource {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private String title;

    private String sourceUrl;

    private String fileType;

    private String filePath;

    private String contentText;

    /** 正文 SHA-256，用于任务内去重 */
    private String contentHash;

    private Integer contentLength;

    /** PENDING / APPROVED / REJECTED / IMPORTED */
    private String status;

    private Long reviewerId;

    private String reviewRemark;

    private LocalDateTime reviewTime;

    /** 审核通过后生成的知识库文档 ID */
    private Long docId;

    /** AI 相关度评分 0-10（智能爬虫写入，供人工审核时参考） */
    private Integer aiScore;

    /** AI 相关性判断说明（一句话理由） */
    private String aiComment;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
