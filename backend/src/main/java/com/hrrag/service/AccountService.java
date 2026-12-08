package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.SysOperationLogMapper;
import com.hrrag.mapper.SysRoleMapper;
import com.hrrag.mapper.SysUserMapper;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 账号自助服务（V2.6）：注册户主、自助改绑手机/邮箱、邮箱找回密码。
 *
 * <p>与既有 {@link UserService}（超管维护通道）严格分离：本类只操作当前登录者本人，
 * 身份一律从 SecurityContext 取，忽略任何前端传入的 userId / roleCode。</p>
 *
 * <p><b>不发短信：</b>手机号改绑用登录密码校验，邮箱改绑与找回密码用 QQ 邮箱验证码，
 * 所有验证码由 {@link VerifyCodeService} 统一签发与消费。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

    /** 注册账号固定角色，不开放管理员自助注册 */
    private static final String OWNER_ROLE = "OWNER";

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysOperationLogMapper logMapper;
    private final VerifyCodeService verifyCodeService;
    private final PasswordEncoder passwordEncoder;
    private final FavoriteService favoriteService;

    /* ------------------------------ 注册 ------------------------------ */

    @Transactional(rollbackFor = Exception.class)
    public Long register(Requests.RegisterReq req, String ip) {
        if (!req.password().equals(req.confirmPassword())) {
            throw new BizException(ResultCode.BAD_REQUEST, "两次输入的密码不一致");
        }
        String username = req.username().trim();
        String email = VerifyCodeService.normalizeEmail(req.email());
        String phone = blankToNull(req.phone());

        // 验证码先消费，再落用户：验证码错绝不建号
        verifyCodeService.verify(VerifyCodeService.SCENE_REGISTER, email, req.code());

        if (userMapper.selectCount(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username)) > 0) {
            throw new BizException(ResultCode.USERNAME_EXISTS, "该账号已被注册");
        }
        assertContactAvailable(phone, email, null);
        Long roleId = roleMapper.selectIdByCode(OWNER_ROLE);
        if (roleId == null) {
            throw new BizException(ResultCode.ERROR, "户主角色未初始化，请联系管理员");
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(req.password()));
        user.setRealName(StringUtils.hasText(req.realName()) ? req.realName().trim() : username);
        user.setPhone(phone);
        user.setEmail(email);
        user.setStatus(1);
        user.setRemark("用户自助注册（户主）");
        userMapper.insert(user);
        userMapper.insertUserRole(user.getId(), roleId);
        // 与既有户主账号体验一致：注册即拥有默认收藏夹
        favoriteService.ensureDefaultFolder(user.getId());
        audit(user.getId(), username, "账号", "REGISTER", String.valueOf(user.getId()),
                "自助注册户主账号，邮箱=" + email, ip);
        log.info("新户主注册成功: {} / {}", username, email);
        return user.getId();
    }

    /* ------------------------------ 自助改绑 ------------------------------ */

    /** 发送改绑新邮箱的验证码（需登录；不发短信，手机号改动用登录密码） */
    public boolean sendBindEmailCode(String target, String ip) {
        LoginUser loginUser = SecurityUtils.currentUser();
        String email = VerifyCodeService.normalizeEmail(target);
        SysUser current = userMapper.selectById(loginUser.getId());
        if (current == null) {
            throw new BizException(ResultCode.USER_NOT_FOUND);
        }
        if (email.equalsIgnoreCase(current.getEmail())) {
            throw new BizException(ResultCode.BAD_REQUEST, "新邮箱不能与当前绑定邮箱相同");
        }
        assertContactAvailable(null, email, current.getId());
        return verifyCodeService.send(VerifyCodeService.SCENE_BIND_CONTACT, email, ip);
    }

    @Transactional(rollbackFor = Exception.class)
    public Views.UserView updateProfile(Requests.ProfileUpdateReq req, String ip) {
        LoginUser loginUser = SecurityUtils.currentUser();
        SysUser current = userMapper.selectById(loginUser.getId());
        if (current == null) {
            throw new BizException(ResultCode.USER_NOT_FOUND);
        }
        // 邮箱是找回密码的唯一凭据，不允许通过自助接口清空（防止账号失去找回能力）
        if (req.email() != null && !StringUtils.hasText(req.email())) {
            throw new BizException(ResultCode.BAD_REQUEST, "绑定邮箱不能清空，请填写新邮箱");
        }
        boolean changePhone = req.phone() != null
                && !req.phone().trim().equals(current.getPhone() == null ? "" : current.getPhone());
        boolean changeEmail = req.email() != null
                && !req.email().trim().equalsIgnoreCase(current.getEmail() == null ? "" : current.getEmail());
        if (!changePhone && !changeEmail) {
            return Views.UserView.of(current, loginUser.getRoles());
        }

        String newPhone = changePhone ? blankToNull(req.phone()) : current.getPhone();
        String newEmail = changeEmail ? VerifyCodeService.normalizeEmail(req.email()) : current.getEmail();

        if (changePhone) {
            // 不发短信：手机号的改动以登录密码作为二次校验
            if (!StringUtils.hasText(req.password())
                    || !passwordEncoder.matches(req.password(), loginUser.getPassword())) {
                throw new BizException(ResultCode.BAD_REQUEST, "修改手机号需输入正确的登录密码");
            }
        }
        if (changeEmail) {
            // 邮箱的改动以发往"新邮箱"的验证码作为二次校验，验证码正确前绝不落库
            if (!StringUtils.hasText(req.code())) {
                throw new BizException(ResultCode.BAD_REQUEST, "请输入新邮箱收到的验证码");
            }
            verifyCodeService.verify(VerifyCodeService.SCENE_BIND_CONTACT, newEmail, req.code());
        }
        assertContactAvailable(newPhone, newEmail, current.getId());

        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, current.getId())
                // lambdaUpdate 是显式 SET，可以写 null（清空绑定），不受 NOT_NULL 策略影响
                .set(SysUser::getPhone, newPhone)
                .set(SysUser::getEmail, newEmail));
        SysUser updated = userMapper.selectById(current.getId());
        audit(current.getId(), current.getUsername(), "账号", "UPDATE_PROFILE",
                String.valueOf(current.getId()),
                "自助改绑" + (changePhone ? " 手机号" : "") + (changeEmail ? " 邮箱" : ""), ip);
        return Views.UserView.of(updated, loginUser.getRoles());
    }

    /* ------------------------------ 找回密码 ------------------------------ */

    /**
     * 匿名发送验证码。返回固定文案所需的信息，绝不向调用方泄露"账号是否存在"。
     */
    public boolean sendAnonymousCode(Requests.CodeSendReq req, String ip) {
        String scene = req.scene();
        String email = VerifyCodeService.normalizeEmail(req.target());
        if (VerifyCodeService.SCENE_REGISTER.equals(scene)) {
            assertContactAvailable(null, email, null);
            return verifyCodeService.send(scene, email, ip);
        }
        if (VerifyCodeService.SCENE_RESET_PASSWORD.equals(scene)) {
            SysUser user = findMatchingUser(req.username(), email);
            return user != null && verifyCodeService.send(scene, email, ip);
        }
        throw new BizException(ResultCode.BAD_REQUEST, "该场景的验证码需要登录后获取");
    }

    /** 找回密码第二步：校验验证码，返回一次性重置凭据 */
    public String verifyForgotCode(Requests.CodeVerifyReq req, String ip) {
        String email = VerifyCodeService.normalizeEmail(req.email());
        SysUser user = findMatchingUser(req.username(), email);
        if (user == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "验证码不正确或已过期，请重新获取");
        }
        String token = verifyCodeService.issueResetToken(email, req.code());
        audit(user.getId(), user.getUsername(), "账号", "FORGOT_VERIFY",
                String.valueOf(user.getId()), "邮箱验证码校验通过", ip);
        return token;
    }

    /** 找回密码第三步：凭一次性凭据设置新密码，并使旧 JWT 失效 */
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(Requests.PasswordResetReq req, String ip) {
        if (!req.newPassword().equals(req.confirmPassword())) {
            throw new BizException(ResultCode.BAD_REQUEST, "两次输入的新密码不一致");
        }
        String tokenEmail = verifyCodeService.consumeResetToken(req.resetToken());
        String email = VerifyCodeService.normalizeEmail(req.email());
        if (!tokenEmail.equalsIgnoreCase(email)) {
            throw new BizException(ResultCode.BAD_REQUEST, "重置凭据与邮箱不匹配，请重新找回密码");
        }
        SysUser user = findMatchingUser(req.username(), email);
        if (user == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "重置凭据无效，请重新找回密码");
        }
        if (passwordEncoder.matches(req.newPassword(), userMapper.selectPasswordById(user.getId()))) {
            throw new BizException(ResultCode.BAD_REQUEST, "新密码不能与原密码相同");
        }
        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPassword, passwordEncoder.encode(req.newPassword()))
                // 密码版本 +1：JwtAuthenticationFilter 拒绝携带旧 pv 的 Token
                .setSql("pwd_version = pwd_version + 1"));
        audit(user.getId(), user.getUsername(), "账号", "FORGOT_RESET",
                String.valueOf(user.getId()), "通过邮箱验证码重置密码，旧 JWT 已失效", ip);
        log.info("用户[{}]通过邮箱验证码重置密码成功", user.getUsername());
    }

    /* ------------------------------ 私有方法 ------------------------------ */

    /** 账号存在、启用、且绑定邮箱与输入一致时才返回用户；否则一律 null（防枚举） */
    private SysUser findMatchingUser(String username, String email) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        SysUser user = userMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username.trim())
                .last("LIMIT 1"));
        if (user == null || user.getStatus() == null || user.getStatus() != 1
                || !StringUtils.hasText(user.getEmail())
                || !email.equalsIgnoreCase(user.getEmail().trim())) {
            return null;
        }
        return user;
    }

    /** 手机号 / 邮箱全局唯一校验；逻辑删除账号占用的联系方式自动释放，避免唯一键死锁 */
    private void assertContactAvailable(String phone, String email, Long excludeId) {
        if (StringUtils.hasText(email)) {
            Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                    .eq(SysUser::getEmail, email)
                    .ne(excludeId != null, SysUser::getId, excludeId));
            if (count != null && count > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "该邮箱已被其他账号绑定");
            }
            // 逻辑删除账号不参与查询，但其 email 仍占着唯一索引，先释放
            userMapper.releaseContactOfDeleted(email, phone);
        }
        if (StringUtils.hasText(phone)) {
            Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                    .eq(SysUser::getPhone, phone)
                    .ne(excludeId != null, SysUser::getId, excludeId));
            if (count != null && count > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "该手机号已被其他账号绑定");
            }
            userMapper.releaseContactOfDeleted(email, phone);
        }
    }

    private void audit(Long userId, String username, String module, String action,
                       String targetId, String detail, String ip) {
        try {
            logMapper.insert(userId, username, module, action, targetId, detail, ip);
        } catch (Exception e) {
            // 审计失败不应回滚主流程
            log.warn("账号操作审计写入失败: {}", e.getMessage());
        }
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
