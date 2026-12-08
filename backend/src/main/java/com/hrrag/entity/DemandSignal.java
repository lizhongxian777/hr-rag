package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 业主需求脱敏日聚合（V2.8 / M-04）。
 *
 * <p>只保存「某天 + 某维度 + 某分组值 + 计数」，不保存任何业主问题原文、
 * 手机号、邮箱或用户 ID；商家看板与 AI 解读只能读这张表的统计量。</p>
 */
@Data
@TableName("demand_signal")
public class DemandSignal {

    @TableId(type = IdType.AUTO)
    private Long id;

    private LocalDate signalDate;

    /** SCENE / CATEGORY / BUDGET / LAYOUT / QUESTION */
    private String dimension;

    private String dimValue;

    private Integer questionCount;

    private Integer clickCount;

    private Integer userCount;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
