package com.hrrag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.SysRole;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.SysRoleMapper;
import com.hrrag.mapper.SysUserMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 用户管理服务（仅超级管理员可调用，权限在 Controller 上用 @PreAuthorize 控制）。
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final MerchantMapper merchantMapper;
    private final PasswordEncoder passwordEncoder;

    /** 分页查询用户，支持账号/姓名模糊搜索、角色筛选、状态筛选 */
    public PageResult<Views.UserView> page(long current, long size, String keyword, String roleCode, Integer status) {
        LambdaQueryWrapper<SysUser> wrapper = Wrappers.<SysUser>lambdaQuery()
                .and(StringUtils.hasText(keyword), w -> w.like(SysUser::getUsername, keyword)
                        .or().like(SysUser::getRealName, keyword)
                        .or().like(SysUser::getPhone, keyword))
                .eq(status != null, SysUser::getStatus, status)
                .orderByDesc(SysUser::getCreateTime);

        if (StringUtils.hasText(roleCode)) {
            List<Long> ids = userMapper.selectUserIdsByRole(roleCode);
            if (ids.isEmpty()) {
                PageResult<Views.UserView> empty = new PageResult<>();
                empty.setTotal(0);
                empty.setRecords(List.of());
                empty.setCurrent(current);
                empty.setSize(size);
                return empty;
            }
            wrapper.in(SysUser::getId, ids);
        }

        Page<SysUser> page = userMapper.selectPage(new Page<>(current, size), wrapper);
        Map<Long, List<String>> roleMap = loadRoles(page.getRecords());
        return PageResult.of(page, u -> Views.UserView.of(u, roleMap.getOrDefault(u.getId(), List.of())));
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(Requests.UserCreateReq req) {
        Long exists = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, req.username()));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.USERNAME_EXISTS);
        }
        assertContactUnique(req.phone(), req.email(), null);
        SysUser user = new SysUser();
        user.setUsername(req.username().trim());
        user.setPassword(passwordEncoder.encode(req.password()));
        user.setRealName(req.realName());
        user.setPhone(req.phone());
        user.setEmail(req.email());
        user.setStatus(1);
        user.setRemark(req.remark());
        // V2.8：商家账号必须绑定一个已审核通过的商家主体，避免建出"无主体"或"未审核"的商家账号
        if ("MERCHANT".equalsIgnoreCase(req.roleCode())) {
            if (req.merchantId() == null) {
                throw new BizException(ResultCode.BAD_REQUEST, "创建商家账号必须指定已审核通过的商家");
            }
            Merchant merchant = merchantMapper.selectById(req.merchantId());
            if (merchant == null || !"APPROVED".equals(merchant.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST, "所选商家不存在或尚未审核通过");
            }
            user.setMerchantId(req.merchantId());
        }
        userMapper.insert(user);
        assignRolesInternal(user.getId(), List.of(req.roleCode()));
        return user.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, Requests.UserUpdateReq req) {
        SysUser user = requireUser(id);
        assertContactUnique(req.phone(), req.email(), id);
        user.setRealName(req.realName());
        user.setPhone(req.phone());
        user.setEmail(req.email());
        user.setRemark(req.remark());
        userMapper.updateById(user);
    }

    /** 逻辑删除用户（保留其历史会话，便于审计） */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requireUser(id);
        if (Objects.equals(id, SecurityUtils.currentUserId())) {
            throw new BizException(ResultCode.CANNOT_DELETE_SELF);
        }
        userMapper.deleteById(id);
        userMapper.deleteUserRoles(id);
    }

    public void resetPassword(Long id, String password) {
        requireUser(id);
        // 超管重置密码同样递增密码版本，使该用户此前签发的 JWT 全部失效
        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .set(SysUser::getPassword, passwordEncoder.encode(password))
                .setSql("pwd_version = pwd_version + 1"));
    }

    public void updateStatus(Long id, Integer status) {
        requireUser(id);
        SysUser update = new SysUser();
        update.setId(id);
        update.setStatus(status);
        userMapper.updateById(update);
    }

    @Transactional(rollbackFor = Exception.class)
    public void assignRoles(Long id, List<String> roleCodes) {
        requireUser(id);
        assignRolesInternal(id, roleCodes);
    }

    /** 角色下拉列表 */
    public List<SysRole> listRoles() {
        return roleMapper.selectList(Wrappers.<SysRole>lambdaQuery().orderByAsc(SysRole::getId));
    }

    /* ------------------------------ 私有方法 ------------------------------ */

    private SysUser requireUser(Long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException(ResultCode.USER_NOT_FOUND);
        }
        return user;
    }

    private void assignRolesInternal(Long userId, List<String> roleCodes) {
        if (CollectionUtils.isEmpty(roleCodes)) {
            return;
        }
        userMapper.deleteUserRoles(userId);
        for (String code : roleCodes) {
            Long roleId = roleMapper.selectIdByCode(code);
            if (roleId != null) {
                userMapper.insertUserRole(userId, roleId);
            }
        }
    }

    /**
     * 邮箱 / 手机号唯一校验（V2.6 新增 uk_email / uk_phone 后必须前置校验）。
     * 不做这一步时管理员维护通道会直接撞 MySQL 1062，前端只看到笼统的 500。
     */
    private void assertContactUnique(String phone, String email, Long excludeId) {
        if (StringUtils.hasText(email)) {
            Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                    .eq(SysUser::getEmail, email.trim())
                    .ne(excludeId != null, SysUser::getId, excludeId));
            if (count != null && count > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "该邮箱已被其他账号绑定");
            }
            userMapper.releaseContactOfDeleted(email.trim(), phone);
        }
        if (StringUtils.hasText(phone)) {
            Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                    .eq(SysUser::getPhone, phone.trim())
                    .ne(excludeId != null, SysUser::getId, excludeId));
            if (count != null && count > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "该手机号已被其他账号绑定");
            }
        }
    }

    /** 批量装配"用户 -> 角色编码"，避免逐行查询 */
    private Map<Long, List<String>> loadRoles(List<SysUser> users) {
        if (CollectionUtils.isEmpty(users)) {
            return Map.of();
        }
        List<Long> ids = users.stream().map(SysUser::getId).toList();
        List<Map<String, Object>> rows = userMapper.selectRolesByUserIds(ids);
        Map<Long, List<String>> map = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Long userId = ((Number) row.get("userId")).longValue();
            String roleCode = String.valueOf(row.get("roleCode"));
            map.computeIfAbsent(userId, k -> new ArrayList<>()).add(roleCode);
        }
        return map;
    }

    /** 统计用：用户总数 */
    public long count() {
        return userMapper.selectCount(null);
    }

    /** 供后台会话页展示用户名 */
    public Map<Long, String> usernameMap(List<Long> userIds) {
        if (CollectionUtils.isEmpty(userIds)) {
            return Map.of();
        }
        return userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }
}
