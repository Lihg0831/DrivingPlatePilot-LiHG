package com.jiakao.ydt.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 生成与解析（SPEC-02A FR-2A-11 / §14.1）：
 * - JWT_SECRET 为空或不足 32 字节时启动期 fail-fast（移除 padSecret，且错误信息不泄露密钥内容）；
 * - 嵌入用户级吊销声明 {@code tv}（token_version）；
 * - 默认 Access Token 有效期缩短为 120 分钟。
 */
@Component
public class JwtUtils {

    public static final int MIN_SECRET_BYTES = 32;
    public static final String CLAIM_TOKEN_VERSION = "tv";

    private final SecretKey key;
    private final long expireMillis;

    public JwtUtils(
            @Value("${jwt.secret:}") String secret,
            @Value("${jwt.expire-minutes:120}") long expireMinutes) {
        if (secret == null || secret.isBlank()
                || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET 未配置或长度不足 " + MIN_SECRET_BYTES + " 字节，应用拒绝启动");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expireMillis = expireMinutes * 60 * 1000;
    }

    public String createToken(Long userId, String roleCode, Long schoolId) {
        return createToken(userId, roleCode, schoolId, 0);
    }

    public String createToken(Long userId, String roleCode, Long schoolId, Integer tokenVersion) {
        int tv = tokenVersion == null ? 0 : tokenVersion;
        Date now = new Date();
        Date exp = new Date(now.getTime() + expireMillis);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("role", roleCode)
                .claim("schoolId", schoolId == null ? null : schoolId)
                .claim(CLAIM_TOKEN_VERSION, tv)
                .issuedAt(now)
                .expiration(exp)
                .signWith(key)
                .compact();
    }

    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
