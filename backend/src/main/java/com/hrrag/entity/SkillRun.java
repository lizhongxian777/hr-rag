package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 内置技能执行记录（V2.7）。
 *
 * <p>保存「参数快照 + 报告快照 + 溯源快照」而非引用：房屋档案被改/删后，
 * 历史报告仍能自证当时的面积、预算与依据原文；导出也直接读快照，不重新调模型。</p>
 *
 * <p>{@code status=NEED_PARAMS} 表示参数未齐、只存了已收集参数，不产生空报告；
 * 用户补参后带 runId 续跑，同一条记录更新为 DONE。</p>
 */
@Data
@TableName("skill_run")
public class SkillRun {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String skillCode;

    private String skillName;

    /** DONE / NEED_PARAMS / NO_HIT */
    private String status;

    /** 参数快照（含房屋档案字段） */
    private String inputJson;

    /** 结构化报告快照 JSON；NEED_PARAMS / NO_HIT 时为空 */
    private String reportJson;

    private String sourcesJson;

    private String question;

    private String model;

    private Long latencyMs;

    private Integer estimate;

    private Long sessionId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
