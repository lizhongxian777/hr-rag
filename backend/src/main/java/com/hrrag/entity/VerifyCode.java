package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 动态验证码与密码重置凭据（verify_code）。
 *
 * <p>安全约定：库里只存验证码的 SHA-256 摘要，不存明文；一条记录一次性使用，
 * 校验通过即置 used=1；找回密码校验通过后在同一行签发一次性 resetToken，
 * 使用后立即清空，避免"验证码 / 重置凭据被重放"。</p>
 */
@Data
@TableName("verify_code")
public class VerifyCode {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** REGISTER 注册 / BIND_CONTACT 改绑邮箱 / RESET_PASSWORD 找回密码 */
    private String scene;

    /** 接收目标（本项目一律为邮箱地址，不发送短信） */
    private String target;

    /** 验证码 SHA-256 摘要 */
    private String codeHash;

    private LocalDateTime expireTime;

    /** 0-有效 1-已使用或作废 */
    private Integer used;

    /** 校验失败次数，达到上限后作废旧码 */
    private Integer attempts;

    /** 找回密码校验通过后签发的一次性重置凭据 */
    private String resetToken;

    private LocalDateTime resetExpireTime;

    private String ip;

    private LocalDateTime createTime;
}
