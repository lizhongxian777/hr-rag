package com.hrrag.security;

import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前登录用户工具，避免每个 Controller 都写一遍 SecurityContext 取值。
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    /** 获取当前登录用户，未登录抛 401 业务异常 */
    public static LoginUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof LoginUser loginUser)) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return loginUser;
    }

    public static Long currentUserId() {
        return currentUser().getId();
    }

    public static String currentUsername() {
        return currentUser().getUsername();
    }

    /** 是否管理员（知识库管理员或超管），用于"本人数据/全部数据"的可见性判断 */
    public static boolean isAdmin() {
        return currentUser().isAdmin();
    }

    /**
     * V2.8：取当前登录人绑定的商家 ID。
     *
     * <p>商家接口只允许从这里取 merchantId，绝不接受前端传参，否则 A 商家可以查 B 商家的商品。
     * 角色不是 MERCHANT 或没绑定商家时直接拒绝。</p>
     */
    public static Long currentMerchantId() {
        LoginUser user = currentUser();
        if (!user.getRoles().contains("MERCHANT") || user.getMerchantId() == null) {
            throw new BizException(ResultCode.FORBIDDEN, "当前账号未绑定商家，无法访问商家数据");
        }
        return user.getMerchantId();
    }
}
