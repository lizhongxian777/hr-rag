package com.hrrag.security;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 用户认证信息加载：登录校验与每次请求的权限装配共用。
 *
 * <p>权限每次请求实时查库（两次轻量关联查询，数据量小可接受），
 * 这样管理员调整角色/权限后无需用户重新登录即可生效。</p>
 */
@Service
@RequiredArgsConstructor
public class UserDetailsServiceImpl implements UserDetailsService {

    private final SysUserMapper userMapper;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        SysUser user = userMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));
        if (user == null) {
            throw new UsernameNotFoundException("用户不存在: " + username);
        }
        // SysUser.password 标注了 select = false，这里显式补齐密码字段
        user.setPassword(userMapper.selectPasswordById(user.getId()));
        List<String> roles = userMapper.selectRoleCodes(user.getId());
        List<String> perms = userMapper.selectPermCodes(user.getId());
        return new LoginUser(user, roles, perms);
    }
}
