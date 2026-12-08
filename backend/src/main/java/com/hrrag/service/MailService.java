package com.hrrag.service;

import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import jakarta.mail.internet.InternetAddress;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * 邮件发送服务（QQ 邮箱 SMTP / 465 / SSL）。
 *
 * <p>本项目不接短信通道：注册、改绑邮箱、找回密码的动态验证码统一走邮件。
 * 发件邮箱与授权码来自 git 忽略的 application-local.yml 或环境变量，代码里不含任何密钥。</p>
 *
 * <p><b>降级策略：</b>未配置发件邮箱 / 授权码、显式关闭、或 dry-run=true 时，
 * 不真发信，只把验证码打进服务端日志并返回 {@code false}，保证本地联调与自动化测试
 * 不会因为缺少 SMTP 凭据整块失败；填入发件邮箱后自动切换为真实发送。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailService {

    private final AppProperties properties;

    private volatile JavaMailSenderImpl sender;

    /**
     * 发送动态验证码。
     *
     * @return true=已真实投递；false=配置为 dry-run / 未配置发件账号，仅打印日志
     */
    public boolean sendVerifyCode(String target, String code, String scene, int ttlMinutes) {
        AppProperties.Mail cfg = properties.mail();
        String sceneText = switch (scene) {
            case "REGISTER" -> "注册账号";
            case "BIND_CONTACT" -> "修改绑定邮箱";
            case "RESET_PASSWORD" -> "找回密码";
            default -> "身份验证";
        };
        String content = "您好，\n\n"
                + "您正在进行「" + sceneText + "」操作，本次动态验证码为：\n\n"
                + "    " + code + "\n\n"
                + "验证码 " + ttlMinutes + " 分钟内有效，仅可使用一次，请勿转发给他人。\n"
                + "若非本人操作，请忽略本邮件，账号仍然安全。\n\n"
                + "家装规范智能问答系统";

        if (!shouldReallySend(cfg)) {
            log.warn("[邮件 DRY-RUN] 未真实发信 | to={} | scene={} | code={} | 原因={}",
                    target, scene, code, dryRunReason(cfg));
            return false;
        }
        try {
            var message = mailSender(cfg).createMimeMessage();
            var helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(cfg.username(), cfg.fromName(), StandardCharsets.UTF_8.name()));
            helper.setTo(target);
            helper.setSubject(cfg.subject());
            helper.setText(content);
            mailSender(cfg).send(message);
            log.info("验证码邮件已发送 | to={} | scene={}", mask(target), scene);
            return true;
        } catch (Exception e) {
            // SMTP 细节只进服务端日志，对外统一提示，避免泄露发件账号/主机名。
            // 真实发送失败必须抛错：否则前端仍显示"已发送"，用户永远等不到邮件。
            log.error("验证码邮件发送失败 | to={} | scene={}", mask(target), scene, e);
            throw new BizException(ResultCode.ERROR, "验证码邮件发送失败，请稍后重试或联系管理员");
        }
    }

    private boolean shouldReallySend(AppProperties.Mail cfg) {
        return cfg != null && cfg.enabled() && !cfg.dryRun()
                && hasText(cfg.username()) && hasText(cfg.password()) && hasText(cfg.host());
    }

    private String dryRunReason(AppProperties.Mail cfg) {
        if (cfg == null) return "缺少 app.mail 配置";
        if (!cfg.enabled()) return "MAIL_ENABLED=false";
        if (cfg.dryRun()) return "MAIL_DRY_RUN=true";
        if (!hasText(cfg.username())) return "未配置发件 QQ 邮箱（MAIL_USERNAME）";
        if (!hasText(cfg.password())) return "未配置授权码（MAIL_PASSWORD）";
        return "未配置 SMTP 主机";
    }

    /** 懒加载并缓存 sender，避免每次发信都重建连接工厂 */
    private JavaMailSenderImpl mailSender(AppProperties.Mail cfg) {
        JavaMailSenderImpl local = sender;
        if (local == null) {
            synchronized (this) {
                local = sender;
                if (local == null) {
                    local = new JavaMailSenderImpl();
                    local.setHost(cfg.host());
                    local.setPort(cfg.port());
                    local.setUsername(cfg.username());
                    local.setPassword(cfg.password());
                    local.setDefaultEncoding(StandardCharsets.UTF_8.name());
                    Properties p = new Properties();
                    p.setProperty("mail.smtp.auth", "true");
                    p.setProperty("mail.smtp.ssl.enable", "true");
                    p.setProperty("mail.smtp.ssl.trust", cfg.host());
                    p.setProperty("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
                    p.setProperty("mail.smtp.socketFactory.port", String.valueOf(cfg.port()));
                    int timeout = Math.max(3000, cfg.timeoutMs());
                    p.setProperty("mail.smtp.connectiontimeout", String.valueOf(timeout));
                    p.setProperty("mail.smtp.timeout", String.valueOf(timeout));
                    p.setProperty("mail.smtp.writetimeout", String.valueOf(timeout));
                    local.setJavaMailProperties(p);
                    sender = local;
                }
            }
        }
        return local;
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    /** 日志脱敏：只留首尾各 2 位 */
    private static String mask(String email) {
        if (email == null || email.length() < 6) return "***";
        int at = email.indexOf('@');
        if (at <= 2) return "***" + email.substring(at);
        return email.substring(0, 2) + "***" + email.substring(at);
    }
}
