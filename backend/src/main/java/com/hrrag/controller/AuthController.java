package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.AccountService;
import com.hrrag.service.AuthService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 认证接口。
 *
 * <p>RESTful 约定：{@code POST /api/auth/login} 获取 Token，后续请求在
 * Header 中携带 {@code Authorization: Bearer <token>}。</p>
 *
 * <p>V2.6 新增匿名自助能力：注册户主、发送验证码、邮箱找回密码三步；
 * 已登录用户可自助改绑手机号与邮箱。所有验证码统一走 QQ 邮箱，不发送短信。</p>
 */
@Tag(name = "01-认证")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AccountService accountService;

    @Operation(summary = "账号密码登录")
    @PostMapping("/login")
    public R<Views.LoginView> login(@Valid @RequestBody Requests.LoginReq req) {
        return R.ok(authService.login(req));
    }

    @Operation(summary = "注册户主账号（匿名，角色固定 OWNER）")
    @PostMapping("/register")
    public R<Long> register(@Valid @RequestBody Requests.RegisterReq req, HttpServletRequest request) {
        return R.ok(accountService.register(req, clientIp(request)));
    }

    @Operation(summary = "发送动态验证码（匿名：注册 / 找回密码）")
    @PostMapping("/code/send")
    public R<Map<String, String>> sendCode(@Valid @RequestBody Requests.CodeSendReq req,
                                           HttpServletRequest request) {
        accountService.sendAnonymousCode(req, clientIp(request));
        // 防枚举：无论账号是否存在、是否真的发信，对外文案完全一致
        return R.ok(Map.of("message", "若账号与邮箱可用，验证码已发送，请在 10 分钟内查收邮件"));
    }

    @Operation(summary = "发送改绑新邮箱的验证码（需登录，不发短信）")
    @PostMapping("/profile/email/code")
    public R<Map<String, String>> sendBindEmailCode(@RequestBody Map<String, String> body,
                                                    HttpServletRequest request) {
        accountService.sendBindEmailCode(body.get("email"), clientIp(request));
        return R.ok(Map.of("message", "验证码已发送，请查收新邮箱"));
    }

    @Operation(summary = "自助修改本人手机号 / 邮箱")
    @PutMapping("/profile")
    public R<Views.UserView> updateProfile(@Valid @RequestBody Requests.ProfileUpdateReq req,
                                           HttpServletRequest request) {
        return R.ok(accountService.updateProfile(req, clientIp(request)));
    }

    @Operation(summary = "忘记密码 1/3：账号 + 绑定邮箱 → 发送邮件验证码")
    @PostMapping("/password/forgot/send")
    public R<Map<String, String>> forgotSend(@Valid @RequestBody Requests.CodeSendReq req,
                                             HttpServletRequest request) {
        accountService.sendAnonymousCode(req, clientIp(request));
        return R.ok(Map.of("message", "若账号与绑定邮箱匹配，验证码已发送，请查收邮件"));
    }

    @Operation(summary = "忘记密码 2/3：校验验证码 → 换取一次性重置凭据")
    @PostMapping("/password/forgot/verify")
    public R<Map<String, String>> forgotVerify(@Valid @RequestBody Requests.CodeVerifyReq req,
                                               HttpServletRequest request) {
        return R.ok(Map.of("resetToken", accountService.verifyForgotCode(req, clientIp(request))));
    }

    @Operation(summary = "忘记密码 3/3：凭重置凭据设置新密码（旧 JWT 失效）")
    @PostMapping("/password/forgot/reset")
    public R<Void> forgotReset(@Valid @RequestBody Requests.PasswordResetReq req,
                               HttpServletRequest request) {
        accountService.resetPassword(req, clientIp(request));
        return R.ok();
    }

    @Operation(summary = "获取当前登录用户信息")
    @GetMapping("/me")
    public R<Views.UserView> me() {
        return R.ok(authService.currentUser());
    }

    @Operation(summary = "获取当前用户权限编码（前端按钮级控制）")
    @GetMapping("/permissions")
    public R<List<String>> permissions() {
        return R.ok(authService.currentPermissions());
    }

    @Operation(summary = "修改本人密码（需校验旧密码）")
    @PutMapping("/password")
    public R<Void> changePassword(@RequestBody Map<String, String> body) {
        authService.changePassword(body.get("oldPassword"), body.get("newPassword"));
        return R.ok();
    }

    /**
     * 登出：JWT 无状态，服务端不维护会话，前端清除本地 Token 即可。
     * 保留该接口是为了给小程序中台统一调用（后续可在此加入黑名单）。
     */
    @Operation(summary = "登出")
    @PostMapping("/logout")
    public R<Void> logout() {
        return R.ok();
    }

    /** 取客户端 IP：兼容反向代理的 X-Forwarded-For，超长截断防止写爆审计字段 */
    private static String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isBlank() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isBlank() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getRemoteAddr();
        }
        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }
        return ip == null ? "" : (ip.length() > 60 ? ip.substring(0, 60) : ip);
    }
}
