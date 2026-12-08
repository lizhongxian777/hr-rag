package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 房屋装修建议（house_advice）：一次生成的建议全文 + 溯源快照。
 *
 * <p><b>为什么要落库：</b>生成一次要 10 秒左右且消耗大模型 token，
 * 用户回看历史不该再花一次钱；同时用"快照"而非"引用"保存——
 * 房屋档案被改（改面积/预算）或删除后，历史建议仍应显示当时的参数与溯源原文，
 * 否则"基于 89㎡ 生成"的建议会莫名其妙变成 120㎡ 的语境，无法自证。</p>
 */
@Data
@TableName("house_advice")
public class HouseAdvice {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long houseId;

    /** 生成时的房屋档案快照（档案后续被修改/删除，历史建议仍可自证） */
    private String houseProfile;

    /** 送进检索的组题（含房屋参数） */
    private String question;

    /** 建议全文（含 [n] 引用编号） */
    private String answer;

    /** 生成模型，如 deepseek-chat */
    private String model;

    /** 生成耗时（毫秒） */
    private Long latencyMs;

    /** 溯源快照 JSON：[{rankNo,chunkId,docId,docTitle,docNo,snippet,score,url}] */
    private String sourcesJson;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
