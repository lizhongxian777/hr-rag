package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.DmConversation;
import com.hrrag.entity.DmMessage;
import com.hrrag.entity.Merchant;
import com.hrrag.entity.Product;
import com.hrrag.entity.SysUser;
import com.hrrag.mapper.DmConversationMapper;
import com.hrrag.mapper.DmMessageMapper;
import com.hrrag.mapper.MerchantMapper;
import com.hrrag.mapper.ProductMapper;
import com.hrrag.mapper.SysUserMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 业主与入驻商家一对一私聊（V2.9）。
 *
 * <p><b>隔离规则：</b>当前登录人带 MERCHANT 角色即视为商家侧，商家 ID 一律从
 * {@code SecurityUtils.currentMerchantId()} 取；其余登录人视为业主侧，业主 ID 取
 * {@code currentUserId()}。所有会话查询、消息读取与发送都先走 {@link #own(long)} 校验归属，
 * 因此商家只能看到并回复自己店铺的会话，业主只能看到自己的会话。</p>
 */
@Service
@RequiredArgsConstructor
public class DirectMessageService {

    private final DmConversationMapper conversationMapper;
    private final DmMessageMapper messageMapper;
    private final MerchantMapper merchantMapper;
    private final ProductMapper productMapper;
    private final SysUserMapper userMapper;

    /** 业主发起（或复用）与某个入驻商家的会话；同一对身份只保留一个会话 */
    @Transactional(rollbackFor = Exception.class)
    public Views.DmConversationView start(Requests.DmStartReq req) {
        if (merchantSide()) {
            throw new BizException(ResultCode.FORBIDDEN, "商家账号不能发起业主会话");
        }
        Long ownerId = SecurityUtils.currentUserId();
        Merchant m = merchantMapper.selectById(req.merchantId());
        if (m == null || !"APPROVED".equals(m.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "商家不存在或尚未通过入驻审核");
        }
        String title = m.getName();
        if (req.productId() != null) {
            Product p = productMapper.selectById(req.productId());
            if (p == null || !req.merchantId().equals(p.getMerchantId())) {
                throw new BizException(ResultCode.BAD_REQUEST, "咨询商品不属于该商家");
            }
            title = p.getTitle();
        }
        DmConversation c = conversationMapper.selectOne(Wrappers.<DmConversation>lambdaQuery()
                .eq(DmConversation::getOwnerId, ownerId)
                .eq(DmConversation::getMerchantId, req.merchantId()).last("LIMIT 1"));
        if (c == null) {
            c = new DmConversation();
            c.setOwnerId(ownerId);
            c.setMerchantId(req.merchantId());
            c.setProductId(req.productId());
            c.setTitle(title);
            c.setStatus("OPEN");
            c.setOwnerUnread(0);
            c.setMerchantUnread(0);
            conversationMapper.insert(c);
        } else if (req.productId() != null) {
            // 复用会话时更新咨询上下文，商家端能看出业主这次问的是哪件商品
            c.setProductId(req.productId());
            c.setTitle(title);
            conversationMapper.updateById(c);
        }
        if (StringUtils.hasText(req.content())) {
            append(c, "OWNER", ownerId, req.content().trim());
        }
        return toView(c, "OWNER");
    }

    public List<Views.DmConversationView> conversations() {
        String role = selfRole();
        List<DmConversation> rows;
        if (merchantSide()) {
            rows = conversationMapper.selectList(Wrappers.<DmConversation>lambdaQuery()
                    .eq(DmConversation::getMerchantId, SecurityUtils.currentMerchantId()));
        } else {
            rows = conversationMapper.selectList(Wrappers.<DmConversation>lambdaQuery()
                    .eq(DmConversation::getOwnerId, SecurityUtils.currentUserId()));
        }
        Map<Long, String> peerNames = peerNames(rows, role);
        List<Views.DmConversationView> views = new ArrayList<>();
        for (DmConversation c : rows) {
            views.add(new Views.DmConversationView(c.getId(), c.getOwnerId(), c.getMerchantId(),
                    peerNames.getOrDefault(merchantSide() ? c.getOwnerId() : c.getMerchantId(), "会话对象"),
                    role, c.getTitle(), c.getLastMessage(), c.getLastMessageAt(),
                    merchantSide() ? nvl(c.getMerchantUnread()) : nvl(c.getOwnerUnread()),
                    c.getStatus(), c.getCreateTime()));
        }
        views.sort(Comparator.comparing(Views.DmConversationView::lastMessageAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Views.DmConversationView::id, Comparator.reverseOrder()));
        return views;
    }

    public Views.DmConversationView conversation(long id) {
        return toView(own(id), selfRole());
    }

    /** 读取消息并把对方发来的未读消息标记已读 */
    @Transactional(rollbackFor = Exception.class)
    public List<Views.DmMessageView> messages(long id) {
        DmConversation c = own(id);
        String role = selfRole();
        String other = "OWNER".equals(role) ? "MERCHANT" : "OWNER";
        List<DmMessage> rows = messageMapper.selectList(Wrappers.<DmMessage>lambdaQuery()
                .eq(DmMessage::getConversationId, id).orderByAsc(DmMessage::getId));
        messageMapper.update(null, Wrappers.<DmMessage>lambdaUpdate()
                .eq(DmMessage::getConversationId, id)
                .eq(DmMessage::getSenderRole, other)
                .eq(DmMessage::getReadFlag, 0)
                .set(DmMessage::getReadFlag, 1));
        conversationMapper.update(null, Wrappers.<DmConversation>lambdaUpdate()
                .eq(DmConversation::getId, id)
                .setSql("OWNER".equals(role)
                        ? "owner_unread = 0"
                        : "merchant_unread = 0"));
        return rows.stream().map(m -> new Views.DmMessageView(m.getId(), m.getConversationId(),
                m.getSenderRole(), role.equals(m.getSenderRole()), m.getContent(), m.getCreateTime())).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Views.DmMessageView send(long id, String content) {
        DmConversation c = own(id);
        if (!"OPEN".equals(c.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "会话已关闭，无法继续发送");
        }
        String role = selfRole();
        DmMessage m = append(c, role, SecurityUtils.currentUserId(), content.trim());
        return new Views.DmMessageView(m.getId(), id, role, true, m.getContent(), m.getCreateTime());
    }

    /* ------------------------------ 私有 ------------------------------ */

    private DmMessage append(DmConversation c, String role, Long senderId, String content) {
        LocalDateTime now = LocalDateTime.now();
        DmMessage m = new DmMessage();
        m.setConversationId(c.getId());
        m.setSenderRole(role);
        m.setSenderId(senderId);
        m.setContent(content);
        m.setReadFlag(0);
        m.setCreateTime(now);
        messageMapper.insert(m);
        conversationMapper.update(null, Wrappers.<DmConversation>lambdaUpdate()
                .eq(DmConversation::getId, c.getId())
                .set(DmConversation::getLastMessage, brief(content))
                .set(DmConversation::getLastMessageAt, now)
                .setSql("OWNER".equals(role)
                        ? "merchant_unread = IFNULL(merchant_unread,0) + 1"
                        : "owner_unread = IFNULL(owner_unread,0) + 1"));
        return m;
    }

    /** 会话归属校验：商家按绑定 merchantId，业主按 ownerId；越权直接 403 */
    private DmConversation own(long id) {
        DmConversation c = conversationMapper.selectById(id);
        if (c == null) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        boolean allowed = merchantSide()
                ? SecurityUtils.currentMerchantId().equals(c.getMerchantId())
                : SecurityUtils.currentUserId().equals(c.getOwnerId());
        if (!allowed) {
            throw new BizException(ResultCode.FORBIDDEN, "无权访问其他人的会话");
        }
        return c;
    }

    private Views.DmConversationView toView(DmConversation c, String role) {
        Map<Long, String> names = peerNames(List.of(c), role);
        String peer = merchantSide()
                ? names.getOrDefault(c.getOwnerId(), "业主")
                : names.getOrDefault(c.getMerchantId(), "商家");
        return new Views.DmConversationView(c.getId(), c.getOwnerId(), c.getMerchantId(), peer, role,
                c.getTitle(), c.getLastMessage(), c.getLastMessageAt(),
                merchantSide() ? nvl(c.getMerchantUnread()) : nvl(c.getOwnerUnread()),
                c.getStatus(), c.getCreateTime());
    }

    /** 业主侧查商家名，商家侧查业主名；Map 的 key 按调用侧传入的 ID 解释 */
    private Map<Long, String> peerNames(List<DmConversation> rows, String role) {
        Map<Long, String> map = new HashMap<>();
        if (rows.isEmpty()) {
            return map;
        }
        if ("MERCHANT".equals(role)) {
            List<Long> ids = rows.stream().map(DmConversation::getOwnerId).distinct().toList();
            List<SysUser> users = userMapper.selectList(Wrappers.<SysUser>lambdaQuery().in(SysUser::getId, ids));
            for (SysUser u : users) {
                map.put(u.getId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
            }
        } else {
            List<Long> ids = rows.stream().map(DmConversation::getMerchantId).distinct().toList();
            List<Merchant> merchants = merchantMapper.selectList(Wrappers.<Merchant>lambdaQuery()
                    .in(Merchant::getId, ids));
            for (Merchant m : merchants) {
                map.put(m.getId(), m.getName());
            }
        }
        return map;
    }

    private static boolean merchantSide() {
        return SecurityUtils.currentUser().getRoles().contains("MERCHANT");
    }

    private static String selfRole() {
        return merchantSide() ? "MERCHANT" : "OWNER";
    }

    private static int nvl(Integer v) {
        return v == null ? 0 : v;
    }

    private static String brief(String s) {
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
