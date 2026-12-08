package com.hrrag.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.SysRoleMapper;
import com.hrrag.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 演示账号初始化器。
 *
 * <p>首次启动时创建三个角色对应的演示账号（密码统一 123456，BCrypt 加密后入库）。
 * 使用"不存在才创建"的幂等策略，重启不会覆盖已修改的密码。
 * 生产环境可通过 {@code app.init.enabled=false} 关闭（此处为简化直接执行）。</p>
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)   // 必须晚于 SchemaGuard：依赖它补的 MERCHANT 角色与演示商家数据
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private static final String DEFAULT_PASSWORD = "123456";

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        createIfAbsent("admin", "超级管理员", "SUPER_ADMIN");
        createIfAbsent("kbadmin", "知识库管理员", "KB_ADMIN");
        createIfAbsent("owner", "业主小明", "OWNER");
    }

    private void createIfAbsent(String username, String realName, String roleCode) {
        Long exists = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));
        if (exists != null && exists > 0) {
            return;
        }
        Long roleId = roleMapper.selectIdByCode(roleCode);
        if (roleId == null) {
            log.warn("角色 {} 不存在，请先执行 sql/init_data.sql", roleCode);
            return;
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
        user.setRealName(realName);
        user.setStatus(1);
        user.setRemark("系统初始化演示账号");
        userMapper.insert(user);
        userMapper.insertUserRole(user.getId(), roleId);
        log.info("已创建演示账号 {} / {}（角色 {}）", username, DEFAULT_PASSWORD, roleCode);
    }
}
