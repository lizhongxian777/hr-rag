package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 商家 AI 趋势解读留痕（V2.8 / M-05）。
 *
 * <p>metricsJson 保存本次注入模型的<b>聚合指标快照</b>，可用于事后核对
 * 「解读确实只基于脱敏统计」，而不是业主原始问题。</p>
 */
@Data
@TableName("merchant_insight_log")
public class MerchantInsightLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long merchantId;

    private Long userId;

    private String question;

    private String answer;

    private String metricsJson;

    private String model;

    private Long latencyMs;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
