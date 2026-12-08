package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 问答消息（chat_message）。
 */
@Data
@TableName("chat_message")
public class ChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private Long userId;

    /** user / assistant */
    private String role;

    private String content;

    private String model;

    private Integer promptTokens;

    private Integer completionTokens;

    /** 端到端耗时（毫秒），用于论文中的性能分析 */
    private Long latencyMs;

    /**
     * 追问建议（JSON 数组字符串）。
     * 仅 assistant 消息有值，用于"回答后一键继续提问"；随消息持久化，
     * 重新打开历史会话时仍能还原当时的建议，避免每次都要重新计算。
     */
    private String suggestions;

    /**
     * 召回明细快照（JSON 数组）：记录本轮检索命中的切片、来源、分数与所处阶段（bm25/vector/hybrid/rerank）。
     * 用途有两个：① 管理端"检索调试"可复现当时的召回情况；② 论文中统计召回质量与消融实验。
     */
    private String recallJson;

    /** 是否零命中（1=未检索到依据，未调用大模型）。用于计算"零命中率"这一核心质量指标 */
    private Integer noHit;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
