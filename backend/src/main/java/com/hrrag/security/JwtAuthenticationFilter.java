package com.hrrag.security;

import com.hrrag.config.AppProperties;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * JWT 认证过滤器。
 *
 * <p>流程：读取 Authorization 头 → 去掉 Bearer 前缀 → 解析用户名 → 查库加载用户与权限
 * → 写入 SecurityContext。任何一步失败都不抛异常，交由后续的授权链决定是否 401。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtils jwtUtils;
    private final UserDetailsServiceImpl userDetailsService;
    private final AppProperties properties;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String token = resolveToken(request);
        if (StringUtils.hasText(token) && SecurityContextHolder.getContext().getAuthentication() == null) {
            Claims claims = jwtUtils.getClaimsQuietly(token);
            String username = claims == null ? null : claims.getSubject();
            if (StringUtils.hasText(username)) {
                try {
                    UserDetails userDetails = userDetailsService.loadUserByUsername(username);
                    // 密码版本比对：改密/找回密码后旧 Token 立即失效（老 Token 无 pv 视为 0）
                    int tokenPv = claims.get("pv") instanceof Number n ? n.intValue() : 0;
                    int currentPv = userDetails instanceof LoginUser lu && lu.getPwdVersion() != null
                            ? lu.getPwdVersion() : 0;
                    if (userDetails.isEnabled() && tokenPv == currentPv) {
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    } else {
                        log.debug("Token 已因密码变更失效: {}", username);
                    }
                } catch (Exception e) {
                    log.debug("Token 对应用户加载失败: {}", e.getMessage());
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    /** 兼容 Authorization 头与自定义头名 */
    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(properties.jwt().header());
        if (!StringUtils.hasText(header)) {
            header = request.getHeader("Authorization");
        }
        if (!StringUtils.hasText(header)) {
            return null;
        }
        String prefix = properties.jwt().prefix();
        return header.startsWith(prefix) ? header.substring(prefix.length()).trim() : header.trim();
    }
}
