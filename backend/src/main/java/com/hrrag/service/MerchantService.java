package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.MerchantAuditLog;
import com.hrrag.entity.Product;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.MerchantAuditLogMapper;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.ProductMapper;
import com.hrrag.mapper.SysUserMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 商家入驻、审核与账号绑定（V2.8）。
 *
 * <p><b>三条硬约束：</b></p>
 * <ol>
 *   <li>入驻申请是匿名端点，但所有敏感字段在服务端做长度/格式校验与防刷，
 *       且只允许写入 PENDING 状态，绝不接受前端传 status / roleCode；</li>
 *   <li>商家账号只能由管理端在「审核通过」时创建，角色硬编码 MERCHANT 并绑定 merchantId，
 *       未审核 / 已驳回 / 已停用的主体不允许建号；</li>
 *   <li>每次状态变更都写 {@code merchant_audit_log}，包括匿名提交本身，便于事后追溯。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MerchantService {

    private final MerchantMapper merchantMapper;
    private final MerchantAuditLogMapper auditLogMapper;
    private final ProductMapper productMapper;
    private final SysUserMapper userMapper;
    private final UserService userService;

    /* ------------------------------ 匿名入驻 ------------------------------ */

    @Transactional(rollbackFor = Exception.class)
    public Views.MerchantApplyResult apply(Requests.MerchantApplyReq req) {
        String name = req.name().trim();
        String phone = req.contactPhone().trim();
        String credit = trimToNull(req.creditCode());
        // 防刷 1：同一信用代码已存在且不是被驳回的，直接拒绝，避免重复主体
        if (credit != null) {
            Long exists = merchantMapper.selectCount(Wrappers.<Merchant>lambdaQuery()
                    .eq(Merchant::getCreditCode, credit)
                    .ne(Merchant::getStatus, "REJECTED"));
            if (exists != null && exists > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "该企业已提交入驻申请，请勿重复提交");
            }
        }
        // 防刷 2：同一联系电话 10 分钟内只能提交一次
        LocalDateTime since = LocalDateTime.now().minusMinutes(10);
        Long recent = merchantMapper.selectCount(Wrappers.<Merchant>lambdaQuery()
                .eq(Merchant::getContactPhone, phone)
                .ge(Merchant::getCreateTime, since));
        if (recent != null && recent > 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "提交过于频繁，请 10 分钟后再试");
        }
        Merchant m = new Merchant();
        m.setName(name);
        m.setCreditCode(credit);
        m.setCategory(trimToNull(req.category()));
        m.setContactName(req.contactName().trim());
        m.setContactPhone(phone);
        m.setContactEmail(trimToNull(req.contactEmail()));
        m.setIntro(trimToNull(req.intro()));
        m.setQualificationUrl(trimToNull(req.qualificationUrl()));
        m.setStatus("PENDING");
        merchantMapper.insert(m);
        writeLog(m.getId(), "APPLY", null, "PENDING", null, "提交入驻申请");
        return new Views.MerchantApplyResult(m.getId(), "PENDING", "申请已提交，等待管理员审核");
    }

    /* ------------------------------ 管理端 ------------------------------ */

    public List<Views.MerchantView> list(String status) {
        List<Merchant> rows = merchantMapper.selectList(Wrappers.<Merchant>lambdaQuery()
                .eq(StringUtils.hasText(status), Merchant::getStatus, status)
                .orderByDesc(Merchant::getCreateTime));
        return rows.stream().map(this::toView).toList();
    }

    public Views.MerchantView detail(Long id) {
        return toView(requireMerchant(id));
    }

    /**
     * 审核入驻。通过时可顺带创建商家账号（{@code createAccount=true} + 账号密码），
     * 也可以只通过不建号，稍后由超管在用户管理里自行创建。
     */
    @Transactional(rollbackFor = Exception.class)
    public Views.MerchantView audit(Long id, Requests.MerchantAuditReq req) {
        Merchant m = requireMerchant(id);
        boolean pass = Boolean.TRUE.equals(req.pass());
        if (!pass && !StringUtils.hasText(req.reason())) {
            throw new BizException(ResultCode.BAD_REQUEST, "驳回时必须填写原因");
        }
        String from = m.getStatus();
        if (pass) {
            if ("DISABLED".equals(from)) {
                throw new BizException(ResultCode.BAD_REQUEST, "已停用商家请先恢复，再执行审核");
            }
            if (!"PENDING".equals(from) && !"REJECTED".equals(from) && !"APPROVED".equals(from)) {
                throw new BizException(ResultCode.BAD_REQUEST, "当前状态不允许审核通过");
            }
            m.setStatus("APPROVED");
            m.setAuditReason(null);
        } else {
            if ("APPROVED".equals(from)) {
                throw new BizException(ResultCode.BAD_REQUEST, "已通过的商家请用「停用」操作，不能改为驳回");
            }
            m.setStatus("REJECTED");
            m.setAuditReason(req.reason().trim());
        }
        m.setAuditBy(SecurityUtils.currentUserId());
        merchantMapper.updateById(m);
        writeLog(id, pass ? "APPROVE" : "REJECT", from, m.getStatus(),
                SecurityUtils.currentUserId(), pass ? "审核通过" : req.reason().trim());

        if (pass && Boolean.TRUE.equals(req.createAccount())) {
            if (!StringUtils.hasText(req.username()) || !StringUtils.hasText(req.password())) {
                throw new BizException(ResultCode.BAD_REQUEST, "创建商家账号需要填写账号与密码");
            }
            if (m.getBoundUserId() != null) {
                throw new BizException(ResultCode.BAD_REQUEST, "该商家已绑定账号，请勿重复创建");
            }
            Long userId = userService.create(new Requests.UserCreateReq(
                    req.username().trim(), req.password(), m.getContactName(), null,
                    m.getContactEmail(), "MERCHANT", id, "商家入驻审核通过后自动创建"));
            Merchant bind = new Merchant();
            bind.setId(id);
            bind.setBoundUserId(userId);
            merchantMapper.updateById(bind);
            m.setBoundUserId(userId);
            writeLog(id, "CREATE_ACCOUNT", m.getStatus(), m.getStatus(),
                    SecurityUtils.currentUserId(), "创建商家账号 " + req.username().trim());
        }
        return toView(m);
    }

    /** 停用 / 恢复：停用时同步禁用绑定账号并下架全部商品，避免停用后仍能对外展示 */
    @Transactional(rollbackFor = Exception.class)
    public Views.MerchantView toggle(Long id, Requests.MerchantToggleReq req) {
        Merchant m = requireMerchant(id);
        boolean enable = Boolean.TRUE.equals(req.enabled());
        String from = m.getStatus();
        if (enable) {
            if (!"DISABLED".equals(from)) {
                throw new BizException(ResultCode.BAD_REQUEST, "只有已停用商家可以恢复");
            }
            m.setStatus("APPROVED");
            m.setAuditReason(null);
            if (m.getBoundUserId() != null) {
                SysUser u = new SysUser();
                u.setId(m.getBoundUserId());
                u.setStatus(1);
                userMapper.updateById(u);
            }
        } else {
            if (!"APPROVED".equals(from)) {
                throw new BizException(ResultCode.BAD_REQUEST, "只有已通过商家可以停用");
            }
            m.setStatus("DISABLED");
            m.setAuditReason(req.reason());
            if (m.getBoundUserId() != null) {
                SysUser u = new SysUser();
                u.setId(m.getBoundUserId());
                u.setStatus(0);
                userMapper.updateById(u);
            }
            Product p = new Product();
            p.setSaleStatus("OFF_SALE");
            productMapper.update(p, Wrappers.<Product>lambdaUpdate()
                    .eq(Product::getMerchantId, id).eq(Product::getSaleStatus, "ON_SALE"));
        }
        m.setAuditBy(SecurityUtils.currentUserId());
        merchantMapper.updateById(m);
        writeLog(id, enable ? "ENABLE" : "DISABLE", from, m.getStatus(),
                SecurityUtils.currentUserId(), req.reason());
        return toView(m);
    }

    public List<Views.MerchantAuditLogView> logs(Long id) {
        requireMerchant(id);
        return auditLogMapper.selectList(Wrappers.<MerchantAuditLog>lambdaQuery()
                        .eq(MerchantAuditLog::getMerchantId, id)
                        .orderByDesc(MerchantAuditLog::getId))
                .stream().map(Views.MerchantAuditLogView::of).toList();
    }

    /* ------------------------------ 商家端 ------------------------------ */

    /** 商家看自己：merchantId 只从登录态取，绝不信前端参数 */
    public Views.MerchantView me() {
        return toView(requireMerchant(SecurityUtils.currentMerchantId()));
    }

    public List<Views.MerchantAuditLogView> myLogs() {
        Long id = SecurityUtils.currentMerchantId();
        return auditLogMapper.selectList(Wrappers.<MerchantAuditLog>lambdaQuery()
                        .eq(MerchantAuditLog::getMerchantId, id)
                        .orderByDesc(MerchantAuditLog::getId))
                .stream().map(Views.MerchantAuditLogView::of).toList();
    }

    /** 供商品服务判断主体是否可用（停用商家不能上架 / 提交审核） */
    public Merchant requireActive(Long merchantId) {
        Merchant m = requireMerchant(merchantId);
        if (!"APPROVED".equals(m.getStatus())) {
            throw new BizException(ResultCode.FORBIDDEN, "商家主体未通过审核或已停用，暂不能操作商品");
        }
        return m;
    }

    /* ------------------------------ 私有 ------------------------------ */

    private Merchant requireMerchant(Long id) {
        Merchant m = id == null ? null : merchantMapper.selectById(id);
        if (m == null) {
            throw new BizException(ResultCode.NOT_FOUND, "商家不存在");
        }
        return m;
    }

    private Views.MerchantView toView(Merchant m) {
        Long count = productMapper.selectCount(Wrappers.<Product>lambdaQuery()
                .eq(Product::getMerchantId, m.getId()));
        return Views.MerchantView.of(m, count == null ? 0L : count);
    }

    private void writeLog(Long merchantId, String action, String from, String to,
                          Long operatorId, String reason) {
        MerchantAuditLog l = new MerchantAuditLog();
        l.setMerchantId(merchantId);
        l.setAction(action);
        l.setFromStatus(from);
        l.setToStatus(to);
        l.setOperatorId(operatorId);
        l.setReason(reason);
        l.setCreateTime(LocalDateTime.now());
        auditLogMapper.insert(l);
    }

    private static String trimToNull(String s) {
        if (!StringUtils.hasText(s)) {
            return null;
        }
        return s.trim();
    }
}
