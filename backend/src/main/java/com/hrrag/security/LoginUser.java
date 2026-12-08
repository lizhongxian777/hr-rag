package com.hrrag.security;

import com.hrrag.entity.SysUser;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 登录用户主体（放入 SecurityContext）。
 *
 * <p>权限装配规则：角色编码加 {@code ROLE_} 前缀（如 ROLE_KB_ADMIN），
 * 细粒度权限编码原样加入（如 doc:review），两者共同构成 authorities。</p>
 */
@Getter
public class LoginUser implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final String realName;
    private final Integer status;
    /** 密码版本，用于校验 JWT 是否已被改密/找回密码作废 */
    private final Integer pwdVersion;
    /** V2.8：所属商家 ID（MERCHANT 角色必填），服务端据此强制隔离商家数据 */
    private final Long merchantId;
    /** 角色编码，如 OWNER / KB_ADMIN / SUPER_ADMIN / MERCHANT */
    private final List<String> roles;
    /** 权限编码，如 doc:review */
    private final List<String> permissions;
    private final Collection<GrantedAuthority> authorities;

    public LoginUser(SysUser user, List<String> roles, List<String> permissions) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.password = user.getPassword();
        this.realName = user.getRealName();
        this.status = user.getStatus();
        this.pwdVersion = user.getPwdVersion() == null ? 0 : user.getPwdVersion();
        this.merchantId = user.getMerchantId();
        this.roles = roles == null ? List.of() : roles;
        this.permissions = permissions == null ? List.of() : permissions;

        List<GrantedAuthority> list = new ArrayList<>();
        this.roles.forEach(r -> list.add(new SimpleGrantedAuthority("ROLE_" + r)));
        this.permissions.forEach(p -> list.add(new SimpleGrantedAuthority(p)));
        this.authorities = list;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    /** status = 0 时账号禁用，Security 会抛 DisabledException */
    @Override
    public boolean isEnabled() {
        return status != null && status == 1;
    }

    /** 是否管理员（知识库管理员或超管） */
    public boolean isAdmin() {
        return roles.contains("KB_ADMIN") || roles.contains("SUPER_ADMIN");
    }
}
