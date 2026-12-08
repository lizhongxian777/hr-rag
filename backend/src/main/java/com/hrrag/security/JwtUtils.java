package com.hrrag.security;

import com.hrrag.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具类：签发与解析 Token。
 *
 * <p>Token 载荷只放 userId 与 username，不放权限列表，避免 Token 过长；
 * 权限在每次请求时由数据库实时加载，管理员改权限后可立即生效。</p>
 */
@Component
public class JwtUtils {

    private final SecretKey key;
    private final long expireMillis;

    public JwtUtils(AppProperties properties) {
        // HS256 要求密钥不少于 256 bit（32 字节），配置文件中已保证长度
        this.key = Keys.hmacShaKeyFor(properties.jwt().secret().getBytes(StandardCharsets.UTF_8));
        this.expireMillis = properties.jwt().expireMinutes() * 60 * 1000;
    }

    /**
     * 签发 Token。
     *
     * <p>{@code pv}（密码版本）随 Token 一起签发：用户改密 / 找回密码后 DB 的
     * pwd_version +1，过滤器比对不一致即拒绝旧 Token，无状态 JWT 也能立即失效。</p>
     */
    public String generate(Long userId, String username, int pwdVersion) {
        Date now = new Date();
        return Jwts.builder()
                .subject(username)
                .claim("uid", userId)
                .claim("pv", pwdVersion)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expireMillis))
                .signWith(key)
                .compact();
    }

    /** 解析 Token，非法/过期时抛 JwtException */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /** 解析完整 Claims，非法/过期返回 null（过滤器据此决定是否放行到后续鉴权） */
    public Claims getClaimsQuietly(String token) {
        try {
            return parse(token);
        } catch (Exception e) {
            return null;
        }
    }

    /** 从 Token 中取用户名，失败返回 null */
    public String getUsernameQuietly(String token) {
        Claims claims = getClaimsQuietly(token);
        return claims == null ? null : claims.getSubject();
    }

    public long getExpireSeconds() {
        return expireMillis / 1000;
    }
}
