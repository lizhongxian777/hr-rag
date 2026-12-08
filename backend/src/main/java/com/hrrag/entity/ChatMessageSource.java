package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 回答溯源记录（chat_message_source）。
 *
 * <p>保存引用切片的"快照"（文档名 + 标准号 + 原文片段 + 得分），
 * 即使后续切片被编辑或删除，历史回答的溯源信息依然可复现，满足毕设"回答可追溯"的要求。</p>
 */
@Data
@TableName("chat_message_source")
public class ChatMessageSource {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long messageId;

    private Long chunkId;

    private Long docId;

    private String docTitle;

    private String docNo;

    private String snippet;

    private BigDecimal score;

    /** 引用序号，对应答案中的 [n] */
    private Integer rankNo;

    /** 网页来源链接（联网热点模式；国标溯源模式为空） */
    private String sourceUrl;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
