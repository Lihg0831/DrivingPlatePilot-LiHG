package com.jiakao.ydt.security.crypto;

import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.service.AuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 敏感 PII（身份证号）AES-256-GCM + AAD 密文加密、HMAC-SHA256 盲索引与前 4 后 4 脱敏服务（§5.1 / AC-S1-08）。
 *
 * <p>密钥解析顺序：{@code app.security.pii-master-key} → 回落 {@code ai.agent.model.master-key}；
 * 若两者皆空且 {@code pii-require-master-key=false}，开发环境仅落脱敏展示值并记警告日志；
 * {@code pii-require-master-key=true} 时启动即 fail-fast。</p>
 */
@Slf4j
@Service
public class PiiCryptoService {

    public static final String AAD_STUDENT = "sys_student:id_card";
    public static final String AAD_ENROLLMENT = "biz_enrollment:id_card";
    public static final String AAD_EXTERNAL_WEBHOOK_SECRET = "external_webhook_secret";

    private static final String CIPHER_PREFIX = "ENC:v1:";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final int AES_256_KEY_BYTES = 32;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final PiiCryptoService NO_KEY_FALLBACK = new PiiCryptoService("", false, null, false);

    private final SecureRandom secureRandom = new SecureRandom();
    private final SecretKey activeKey;

    @Autowired
    public PiiCryptoService(
            @Value("${app.security.pii-master-key:}") String piiMasterKey,
            @Value("${app.security.pii-require-master-key:false}") boolean requireMasterKey,
            ObjectProvider<AgentModelConfigProperties> agentModelConfigPropertiesProvider) {
        this(
                piiMasterKey,
                requireMasterKey,
                agentModelConfigPropertiesProvider != null ? agentModelConfigPropertiesProvider.getIfAvailable() : null,
                true);
    }

    public PiiCryptoService(String piiMasterKey, boolean requireMasterKey) {
        this(piiMasterKey, requireMasterKey, (AgentModelConfigProperties) null, true);
    }

    public PiiCryptoService(
            String piiMasterKey,
            boolean requireMasterKey,
            AgentModelConfigProperties fallbackProperties) {
        this(piiMasterKey, requireMasterKey, fallbackProperties, true);
    }

    private PiiCryptoService(
            String piiMasterKey,
            boolean requireMasterKey,
            AgentModelConfigProperties fallbackProperties,
            boolean logMissing) {
        String candidate = resolveCandidateKey(piiMasterKey, fallbackProperties);
        this.activeKey = decodeAes256KeyOrNull(candidate);
        if (this.activeKey == null) {
            if (requireMasterKey) {
                throw new IllegalStateException(
                        "PII 主密钥未配置或格式无效（需 Base64 编码的 32 字节 AES-256 密钥），已按 app.security.pii-require-master-key=true 阻断启动");
            }
            if (logMissing) {
                log.warn("pii_master_key_not_configured mode=dev_masked_only reason={}",
                        (candidate == null || candidate.isBlank()) ? "missing" : "invalid_length_or_base64");
            }
        }
    }

    /**
     * 供兼容旧构造重载在未注入 Spring Bean 时执行只脱敏兜底，确保绝不明文落库。
     */
    public static PiiCryptoService noKeyFallback() {
        return NO_KEY_FALLBACK;
    }

    public boolean isMasterKeyConfigured() {
        return activeKey != null;
    }

    /**
     * 对身份证号执行加密、盲索引计算与前 4 后 4 脱敏。
     * 若输入本身为空返回全空；若输入已脱敏（含 {@code *}）则仅保留脱敏值而不误加密占位符。
     */
    public ProtectedIdCard protectIdCard(String rawIdCard, String aadContext) {
        if (rawIdCard == null || rawIdCard.isBlank()) {
            return new ProtectedIdCard(null, null, null);
        }
        String normalized = rawIdCard.trim().toUpperCase(Locale.ROOT);
        String masked = AuthService.maskIdCard(normalized);
        if (looksLikeMasked(normalized) || activeKey == null) {
            return new ProtectedIdCard(null, null, masked);
        }
        String cipher = encryptInternal(normalized, aadContext);
        String hash = computeHmacHex(activeKey, "pii:id_card:v1|" + normalized);
        return new ProtectedIdCard(cipher, hash, masked);
    }

    public String decryptIdCard(String cipherText, String aadContext) {
        return decryptInternal(cipherText, aadContext, "PII 主密钥未配置，无法解密身份证密文", "身份证密文");
    }

    /**
     * 对高敏感密钥（如站外 Webhook 签名密钥）执行大小写敏感的 AES-256-GCM + AAD 加密。
     * 主密钥未配置时明确抛出 400 BusinessException，绝不静默丢弃或明文落库。
     */
    public String encryptSecret(String rawSecret, String aadContext) {
        if (rawSecret == null || rawSecret.isBlank()) {
            return null;
        }
        if (activeKey == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "系统加密主密钥未配置，无法安全保存 Webhook 密钥");
        }
        return encryptInternal(rawSecret, aadContext);
    }

    /**
     * 解密由 {@link #encryptSecret(String, String)} 加密的大小写敏感密钥。
     */
    public String decryptSecret(String cipherText, String aadContext) {
        if (cipherText == null || cipherText.isBlank()) {
            return null;
        }
        return decryptInternal(cipherText, aadContext, "系统加密主密钥未配置，无法解密敏感密钥", "密钥密文");
    }

    private String decryptInternal(String cipherText, String aadContext, String noKeyMsg, String label) {
        if (activeKey == null) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), noKeyMsg);
        }
        if (cipherText == null || !cipherText.startsWith(CIPHER_PREFIX)) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), label + "格式无效");
        }
        String[] parts = cipherText.trim().split(":");
        if (parts.length != 4) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), label + "格式无效");
        }
        byte[] iv;
        byte[] encryptedBytes;
        try {
            iv = Base64.getDecoder().decode(parts[2]);
            encryptedBytes = Base64.getDecoder().decode(parts[3]);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), label + "解码失败");
        }
        if (iv.length != GCM_IV_BYTES || encryptedBytes.length == 0) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), label + "参数无效");
        }
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, activeKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(aadContext));
            byte[] plain = cipher.doFinal(encryptedBytes);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), label + "解密校验失败");
        }
    }

    public String blindIndex(String rawIdCard) {
        if (activeKey == null || rawIdCard == null || rawIdCard.isBlank()) {
            return null;
        }
        String normalized = rawIdCard.trim().toUpperCase(Locale.ROOT);
        if (looksLikeMasked(normalized)) {
            return null;
        }
        return computeHmacHex(activeKey, "pii:id_card:v1|" + normalized);
    }

    public String resolveMasked(String idCardMasked, String legacyPlainOrMasked) {
        if (idCardMasked != null && !idCardMasked.isBlank()) {
            return idCardMasked.trim();
        }
        return maskIdCard(legacyPlainOrMasked);
    }

    public static String maskIdCard(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return AuthService.maskIdCard(raw.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean looksLikeMasked(String value) {
        return value != null && value.contains("*");
    }

    private String encryptInternal(String plaintext, String aadContext) {
        byte[] iv = new byte[GCM_IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, activeKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(aadContext));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return CIPHER_PREFIX
                    + Base64.getEncoder().encodeToString(iv)
                    + ":"
                    + Base64.getEncoder().encodeToString(encrypted);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), "身份证加密失败");
        }
    }

    private static byte[] buildAad(String aadContext) {
        String ctx = aadContext == null ? "" : aadContext.trim();
        return (ctx + "|v1").getBytes(StandardCharsets.UTF_8);
    }

    private static String resolveCandidateKey(String piiMasterKey, AgentModelConfigProperties fallbackProperties) {
        if (piiMasterKey != null && !piiMasterKey.isBlank()) {
            return piiMasterKey.trim();
        }
        if (fallbackProperties != null && fallbackProperties.getMasterKey() != null
                && !fallbackProperties.getMasterKey().isBlank()) {
            return fallbackProperties.getMasterKey().trim();
        }
        return "";
    }

    private static SecretKey decodeAes256KeyOrNull(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded.trim());
            if (decoded.length != AES_256_KEY_BYTES) {
                return null;
            }
            return new SecretKeySpec(decoded, "AES");
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String computeHmacHex(SecretKey key, String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key.getEncoded(), HMAC_SHA256));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), "身份证盲索引计算失败");
        }
    }

    /**
     * 加密后的身份证存储载荷；{@link #toString()} 永不泄露密文或盲索引。
     */
    public record ProtectedIdCard(String cipher, String hash, String masked) {
        @Override
        public String toString() {
            return "ProtectedIdCard{masked=" + masked + ", cipher=[REDACTED]}";
        }
    }
}
