package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.SysUserMapper;
import com.hrrag.security.JwtUtils;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 认证服务：登录、当前用户信息、修改本人密码。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtUtils jwtUtils;
    private final SysUserMapper userMapper;
    private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    /**
     * 账号密码登录。
     *
     * <p>交给 Spring Security 的 AuthenticationManager 完成密码比对与账号状态校验，
     * 成功后签发 JWT；密码错误抛 BadCredentialsException，由全局异常处理器转为 1002。</p>
     */
    public Views.LoginView login(Requests.LoginReq req) {
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(req.username().trim(), req.password()));
        LoginUser loginUser = (LoginUser) authentication.getPrincipal();

        SysUser update = new SysUser();
        update.setId(loginUser.getId());
        update.setLastLoginTime(LocalDateTime.now());
        userMapper.updateById(update);

        String token = jwtUtils.generate(loginUser.getId(), loginUser.getUsername(),
                loginUser.getPwdVersion() == null ? 0 : loginUser.getPwdVersion());
        Views.UserView userView = new Views.UserView(loginUser.getId(), loginUser.getUsername(),
                loginUser.getRealName(), null, null, loginUser.getStatus(), loginUser.getRoles(),
                loginUser.getRoles().stream().map(Views::roleName).toList(),
                LocalDateTime.now(), null);
        log.info("用户登录成功: {}", loginUser.getUsername());
        return new Views.LoginView(token, "Bearer", jwtUtils.getExpireSeconds(), userView);
    }

    /** 当前登录用户信息（含权限编码，前端据此控制菜单与按钮） */
    public Views.UserView currentUser() {
        LoginUser loginUser = SecurityUtils.currentUser();
        SysUser user = userMapper.selectById(loginUser.getId());
        if (user == null) {
            throw new BizException(ResultCode.USER_NOT_FOUND);
        }
        return Views.UserView.of(user, loginUser.getRoles());
    }

    /** 当前用户的权限编码列表 */
    public List<String> currentPermissions() {
        return SecurityUtils.currentUser().getPermissions();
    }

    /** 修改本人密码（需校验旧密码） */
    public void changePassword(String oldPassword, String newPassword) {
        LoginUser loginUser = SecurityUtils.currentUser();
        if (!passwordEncoder.matches(oldPassword, loginUser.getPassword())) {
            throw new BizException(ResultCode.BAD_REQUEST, "原密码不正确");
        }
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 32) {
            throw new BizException(ResultCode.BAD_REQUEST, "密码长度 6-32");
        }
        if (passwordEncoder.matches(newPassword, loginUser.getPassword())) {
            throw new BizException(ResultCode.BAD_REQUEST, "新密码不能与原密码相同");
        }
        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, loginUser.getId())
                .set(SysUser::getPassword, passwordEncoder.encode(newPassword))
                // 密码版本 +1，旧 JWT 立即失效
                .setSql("pwd_version = pwd_version + 1"));
    }

    /** 按用户名精确查询（供后续小程序中台复用） */
    public SysUser findByUsername(String username) {
        return userMapper.selectOne(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));
    }
}
