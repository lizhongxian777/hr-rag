package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库文档实体（kb_document）。
 *
 * <p>状态机：PENDING_REVIEW → PARSING → PARSED → INDEXED；任意状态可转 DISCARDED。
 * 只有 INDEXED 状态的文档切片才会被检索到，从机制上保证"未审核内容不进知识库"。</p>
 */
@Data
@TableName("kb_document")
public class KbDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    /** 标准编号，如 GB 50327-2001 */
    private String docNo;

    /** 分类：水电/泥瓦/木工/油漆/验收/材料 */
    private String category;

    /** UPLOAD-人工上传 CRAWL-爬虫采集 */
    private String sourceType;

    private String sourceUrl;

    private String fileName;

    private String filePath;

    private String fileType;

    private Long fileSize;

    /** 见类注释中的状态机 */
    private String status;

    private Integer chunkCount;

    private Integer charCount;

    private Long uploaderId;

    private String uploaderName;

    private Long reviewerId;

    private LocalDateTime reviewTime;

    private String reviewRemark;

    private String errorMsg;

    /** 最近一次失败时间；与 lastSuccessAt 比较即可判断错误是否已解决 */
    private LocalDateTime errorAt;

    /** 最近一次解析 / 向量化成功时间；作为异步任务的完成凭据 */
    private LocalDateTime lastSuccessAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
