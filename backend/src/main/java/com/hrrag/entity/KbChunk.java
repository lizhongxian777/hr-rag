package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档切片实体（kb_chunk）。
 *
 * <p>切片是 RAG 检索的最小单元，与 Qdrant 中的 point 一一对应：
 * point id 使用切片的 UUID（{@code qdrantPointId}），payload 中保存 doc_id / 标题 / 标准号。</p>
 */
@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;

    private Integer chunkIndex;

    private String content;

    private Integer charCount;

    private String qdrantPointId;

    /** 0-未向量化 1-已向量化 2-失败 */
    private Integer embeddingStatus;

    /** 是否参与检索 */
    private Integer enabled;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /* ---------------- 非数据库字段：联表查询时回填，便于 BM25 结果直接展示来源 ---------------- */
    @TableField(exist = false)
    private String docTitle;

    @TableField(exist = false)
    private String docNo;
}
