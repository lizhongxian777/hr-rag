package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 商家审核留痕（V2.8 / M-01）：每一次状态流转都留一条，可审计、可回溯驳回原因。 */
@Data
@TableName("merchant_audit_log")
public class MerchantAuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long merchantId;

    /** APPLY / APPROVE / REJECT / DISABLE / ENABLE / CREATE_ACCOUNT */
    private String action;

    private String fromStatus;

    private String toStatus;

    /** 匿名提交入驻时为空 */
    private Long operatorId;

    private String reason;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
