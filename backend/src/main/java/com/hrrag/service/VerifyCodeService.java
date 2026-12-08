package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import com.hrrag.entity.VerifyCode;
import com.hrrag.mapper.VerifyCodeMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/**
 * 动态验证码服务：注册、改绑邮箱、找回密码三处共用。
 *
 * <p>安全约束（对应 docs/09 的验收标准）：</p>
 * <ul>
 *   <li>库里只存 SHA-256 摘要，验证码明文仅出现在邮件与本地 dry-run 日志；</li>
 *   <li>一次性：校验通过、重新发送、错误次数超限都会作废旧码；</li>
 *   <li>限频：同一目标同一场景 60s 内只能发一次，单日总量上限；</li>
 *   <li>找回密码：校验通过后签发 10 分钟一次性 resetToken，用后立即清空。</li>
 * </ul>
 *
 * <p>本项目不发送短信，{@code target} 一律为邮箱地址。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VerifyCodeService {

    public static final String SCENE_REGISTER = "REGISTER";
    public static final String SCENE_BIND_CONTACT = "BIND_CONTACT";
    public static final String SCENE_RESET_PASSWORD = "RESET_PASSWORD";

    private static final Set<String> SCENES = Set.of(SCENE_REGISTER, SCENE_BIND_CONTACT, SCENE_RESET_PASSWORD);
    private static final java.util.regex.Pattern EMAIL =
            java.util.regex.Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final VerifyCodeMapper codeMapper;
    private final MailService mailService;
    private final AppProperties properties;

    private final SecureRandom random = new SecureRandom();

    /**
     * 发送验证码。发送失败不抛枚举性错误，由 Controller 统一返回固定文案。
     *
     * @return true=真实投递；false=dry-run（仅日志）
     */
    public boolean send(String scene, String target, String ip) {
        if (!SCENES.contains(scene)) {
            throw new BizException(ResultCode.BAD_REQUEST, "不支持的验证码场景");
        }
        String email = normalizeEmail(target);
        AppProperties.Verify cfg = properties.verify();

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = now.minusSeconds(Math.max(1, cfg.sendIntervalSeconds()));
        Long recent = codeMapper.selectCount(Wrappers.<VerifyCode>lambdaQuery()
                .eq(VerifyCode::getTarget, email)
                .eq(VerifyCode::getScene, scene)
                .ge(VerifyCode::getCreateTime, since));
        if (recent != null && recent > 0) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "验证码发送过于频繁，请 " + cfg.sendIntervalSeconds() + " 秒后再试");
        }
        Long today = codeMapper.selectCount(Wrappers.<VerifyCode>lambdaQuery()
                .eq(VerifyCode::getTarget, email)
                .ge(VerifyCode::getCreateTime, LocalDate.now().atStartOfDay()));
        if (today != null && today >= cfg.dailyLimit()) {
            throw new BizException(ResultCode.BAD_REQUEST, "今日验证码发送次数已达上限，请明天再试");
        }

        // 新码发出即作废旧码：同一场景同一邮箱永远只有一条有效记录
        codeMapper.update(null, Wrappers.<VerifyCode>lambdaUpdate()
                .eq(VerifyCode::getTarget, email)
                .eq(VerifyCode::getScene, scene)
                .eq(VerifyCode::getUsed, 0)
                .set(VerifyCode::getUsed, 1));

        String code = randomCode(cfg.codeLength());
        VerifyCode row = new VerifyCode();
        row.setScene(scene);
        row.setTarget(email);
        row.setCodeHash(hash(scene, email, code));
        row.setExpireTime(now.plusMinutes(Math.max(1, cfg.ttlMinutes())));
        row.setUsed(0);
        row.setAttempts(0);
        row.setIp(ip);
        row.setCreateTime(now);
        codeMapper.insert(row);

        return mailService.sendVerifyCode(email, code, scene, cfg.ttlMinutes());
    }

    /** 校验验证码，成功即消费（一次性）。失败累加次数，超上限自动作废。 */
    public VerifyCode verify(String scene, String target, String code) {
        String email = normalizeEmail(target);
        if (!StringUtils.hasText(code)) {
            throw new BizException(ResultCode.BAD_REQUEST, "请输入验证码");
        }
        VerifyCode row = codeMapper.selectOne(Wrappers.<VerifyCode>lambdaQuery()
                .eq(VerifyCode::getScene, scene)
                .eq(VerifyCode::getTarget, email)
                .eq(VerifyCode::getUsed, 0)
                .orderByDesc(VerifyCode::getId)
                .last("LIMIT 1"));
        if (row == null || row.getExpireTime() == null || row.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new BizException(ResultCode.BAD_REQUEST, "验证码已过期，请重新获取");
        }
        int attempts = row.getAttempts() == null ? 0 : row.getAttempts();
        if (attempts >= properties.verify().maxAttempts()) {
            invalidate(row.getId());
            throw new BizException(ResultCode.BAD_REQUEST, "验证码错误次数过多，请重新获取");
        }
        if (!constantTimeEquals(row.getCodeHash(), hash(scene, email, code.trim()))) {
            codeMapper.update(null, Wrappers.<VerifyCode>lambdaUpdate()
                    .eq(VerifyCode::getId, row.getId())
                    .setSql("attempts = attempts + 1"));
            int left = properties.verify().maxAttempts() - attempts - 1;
            throw new BizException(ResultCode.BAD_REQUEST,
                    left > 0 ? "验证码不正确，还可尝试 " + left + " 次" : "验证码错误次数过多，请重新获取");
        }
        invalidate(row.getId());
        return row;
    }

    /** 找回密码：验证码校验通过后签发一次性重置凭据 */
    public String issueResetToken(String target, String code) {
        VerifyCode row = verify(SCENE_RESET_PASSWORD, target, code);
        String token = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");
        codeMapper.update(null, Wrappers.<VerifyCode>lambdaUpdate()
                .eq(VerifyCode::getId, row.getId())
                .set(VerifyCode::getResetToken, token)
                .set(VerifyCode::getResetExpireTime,
                        LocalDateTime.now().plusMinutes(Math.max(1, properties.verify().resetTokenMinutes()))));
        return token;
    }

    /** 消费重置凭据：返回该凭据绑定的邮箱，随即清空，杜绝重放 */
    public String consumeResetToken(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BizException(ResultCode.BAD_REQUEST, "重置凭据无效，请重新验证");
        }
        VerifyCode row = codeMapper.selectOne(Wrappers.<VerifyCode>lambdaQuery()
                .eq(VerifyCode::getResetToken, token)
                .orderByDesc(VerifyCode::getId)
                .last("LIMIT 1"));
        if (row == null || row.getResetExpireTime() == null
                || row.getResetExpireTime().isBefore(LocalDateTime.now())) {
            throw new BizException(ResultCode.BAD_REQUEST, "重置凭据已过期或已使用，请重新找回密码");
        }
        codeMapper.update(null, Wrappers.<VerifyCode>lambdaUpdate()
                .eq(VerifyCode::getId, row.getId())
                .setSql("reset_token = NULL"));
        return row.getTarget();
    }

    public static String normalizeEmail(String raw) {
        String email = raw == null ? "" : raw.trim().toLowerCase();
        if (!EMAIL.matcher(email).matches()) {
            throw new BizException(ResultCode.BAD_REQUEST, "邮箱格式不正确");
        }
        return email;
    }

    private void invalidate(Long id) {
        codeMapper.update(null, Wrappers.<VerifyCode>lambdaUpdate()
                .eq(VerifyCode::getId, id)
                .set(VerifyCode::getUsed, 1));
    }

    private String randomCode(int length) {
        int len = Math.max(4, Math.min(8, length));
        int bound = (int) Math.pow(10, len);
        return String.format("%0" + len + "d", random.nextInt(bound));
    }

    /** 摘要加 pepper + 场景 + 目标，避免不同邮箱/场景的相同验证码互相命中 */
    private String hash(String scene, String target, String code) {
        String pepper = properties.verify().hashPepper() == null ? "" : properties.verify().hashPepper();
        String raw = pepper + "|" + scene + "|" + target + "|" + code;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
