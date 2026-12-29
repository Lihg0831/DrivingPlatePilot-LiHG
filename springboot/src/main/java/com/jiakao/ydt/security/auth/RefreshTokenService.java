package com.jiakao.ydt.security.auth;

import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysRefreshToken;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Refresh Token 轮换与重放检测服务（§4.1 / AC-S1-04）：
 * - 数据库仅存 Opaque 32 字节随机串的 SHA-256 十六进制哈希，永不落明文；
 * - 命中已吊销令牌（盗用重放）时立即吊销整个 family_id、递增 user.token_version 并踢线 IM WS，
 *   通过 {@code noRollbackFor = RefreshTokenReplayException.class} 确保安全吊销落库不回滚。
 */
@Slf4j
@Service
public class RefreshTokenService {

    public record RotatedToken(Long userId, String familyId, String refreshToken, LocalDateTime expiresAt) {
    }

    public static class RefreshTokenReplayException extends BusinessException {
        public RefreshTokenReplayException(String message) {
            super(ResultCode.UNAUTHORIZED.getCode(), message);
        }
    }

    private final SysRefreshTokenMapper refreshTokenMapper;
    private final SysUserMapper userMapper;
    private final ChatSessionEvictor chatSessionEvictor;
    private final long refreshExpireDays;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public RefreshTokenService(
            SysRefreshTokenMapper refreshTokenMapper,
            SysUserMapper userMapper,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            @Value("${jwt.refresh-expire-days:7}") long refreshExpireDays) {
        this(refreshTokenMapper, userMapper,
                chatSessionEvictorProvider == null ? null : chatSessionEvictorProvider.getIfAvailable(),
                refreshExpireDays);
    }

    public RefreshTokenService(
            SysRefreshTokenMapper refreshTokenMapper,
            SysUserMapper userMapper,
            ChatSessionEvictor chatSessionEvictor,
            long refreshExpireDays) {
        this.refreshTokenMapper = Objects.requireNonNull(refreshTokenMapper, "refreshTokenMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.chatSessionEvictor = chatSessionEvictor;
        this.refreshExpireDays = Math.max(1L, refreshExpireDays);
    }

    @Transactional(rollbackFor = Exception.class)
    public String issueFamily(Long userId, String clientIp) {
        Objects.requireNonNull(userId, "userId");
        String familyId = UUID.randomUUID().toString();
        String rawToken = generateOpaqueToken();
        String tokenHash = sha256Hex(rawToken);
        LocalDateTime now = LocalDateTime.now();

        SysRefreshToken row = new SysRefreshToken();
        row.setUserId(userId);
        row.setFamilyId(familyId);
        row.setTokenHash(tokenHash);
        row.setExpiresAt(now.plusDays(refreshExpireDays));
        row.setRevoked(0);
        row.setReplacedByHash(null);
        row.setClientIp(truncate(clientIp, 64));
        row.setCreateTime(now);
        refreshTokenMapper.insert(row);
        return rawToken;
    }

    @Transactional(rollbackFor = Exception.class, noRollbackFor = RefreshTokenReplayException.class)
    public RotatedToken rotate(String rawRefreshToken, String clientIp) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "刷新令牌无效，请重新登录");
        }
        String tokenHash = sha256Hex(rawRefreshToken.trim());
        SysRefreshToken existing = refreshTokenMapper.selectByTokenHashForUpdate(tokenHash);
        if (existing == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "刷新令牌无效或已失效，请重新登录");
        }

        // 重放检测：已轮换/已吊销令牌再次被提交 -> 立即吊销整条家族 + 递增 token_version + 踢线 WS
        if (existing.getRevoked() != null && existing.getRevoked() == 1) {
            log.warn("refresh_token_replay_detected userId={} familyId={}", existing.getUserId(), existing.getFamilyId());
            refreshTokenMapper.revokeByFamilyId(existing.getFamilyId());
            incrementUserTokenVersion(existing.getUserId());
            evictChatSession(existing.getUserId(), "检测到登录会话异常重放，已强制下线");
            throw new RefreshTokenReplayException("检测到登录会话异常，已强制下线，请重新登录");
        }

        LocalDateTime now = LocalDateTime.now();
        if (existing.getExpiresAt() == null || !existing.getExpiresAt().isAfter(now)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "登录会话已过期，请重新登录");
        }

        SysUser user = userMapper.selectById(existing.getUserId());
        if (user == null || user.getStatus() == null || user.getStatus() != 1) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "账号不存在或已停用，请重新登录");
        }

        String nextRawToken = generateOpaqueToken();
        String nextHash = sha256Hex(nextRawToken);

        existing.setRevoked(1);
        existing.setReplacedByHash(nextHash);
        refreshTokenMapper.updateById(existing);

        SysRefreshToken next = new SysRefreshToken();
        next.setUserId(existing.getUserId());
        next.setFamilyId(existing.getFamilyId());
        next.setTokenHash(nextHash);
        next.setExpiresAt(now.plusDays(refreshExpireDays));
        next.setRevoked(0);
        next.setReplacedByHash(null);
        next.setClientIp(truncate(clientIp, 64));
        next.setCreateTime(now);
        refreshTokenMapper.insert(next);

        return new RotatedToken(existing.getUserId(), existing.getFamilyId(), nextRawToken, next.getExpiresAt());
    }

    @Transactional(rollbackFor = Exception.class)
    public void revokeFamilyByRawToken(Long userId, String rawRefreshToken) {
        if (userId == null) {
            return;
        }
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            refreshTokenMapper.revokeAllByUserId(userId);
            return;
        }
        String tokenHash = sha256Hex(rawRefreshToken.trim());
        SysRefreshToken existing = refreshTokenMapper.selectByTokenHashForUpdate(tokenHash);
        if (existing != null && Objects.equals(existing.getUserId(), userId) && existing.getFamilyId() != null) {
            refreshTokenMapper.revokeByFamilyId(existing.getFamilyId());
        } else {
            refreshTokenMapper.revokeAllByUserId(userId);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void revokeAllForUser(Long userId) {
        if (userId != null) {
            refreshTokenMapper.revokeAllByUserId(userId);
        }
    }

    public static String sha256Hex(String raw) {
        if (raw == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private void incrementUserTokenVersion(Long userId) {
        if (userId == null) {
            return;
        }
        SysUser user = userMapper.selectById(userId);
        if (user != null) {
            int nextVersion = (user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1;
            user.setTokenVersion(nextVersion);
            userMapper.updateById(user);
        }
    }

    private void evictChatSession(Long userId, String reason) {
        if (chatSessionEvictor != null && userId != null) {
            try {
                chatSessionEvictor.evictIdentity("USER:" + userId, reason);
            } catch (RuntimeException ex) {
                log.warn("refresh_token_evict_ws_failed userId={} errorType={}", userId, ex.getClass().getSimpleName());
            }
        }
    }

    private String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
