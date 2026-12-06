package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

/**
 * AES-256-GCM encryption with AAD binding and HMAC-SHA256 fingerprinting for role-agent API keys
 * (SPEC-01 NFR-01-01, NFR-01-02, §17.1).
 */
@Component
public class AgentModelConfigCrypto {

    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final int AES_256_KEY_BYTES = 32;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final String MASTER_KEY_MISSING_MSG = "主密钥未配置，无法读取或保存密钥";
    private static final String DECRYPT_FAILED_MSG = "密钥解密失败，配置不可用";

    private final SecureRandom secureRandom = new SecureRandom();
    private final int currentKeyVersion;
    private final SecretKey activeKey;
    private final Map<Integer, SecretKey> keysByVersion;

    @Autowired
    public AgentModelConfigCrypto(AgentModelConfigProperties properties) {
        this(
                properties != null ? properties.getMasterKey() : "",
                properties != null ? properties.getKeyVersion() : 1,
                properties != null && properties.getLegacyMasterKeys() != null
                        ? properties.getLegacyMasterKeys()
                        : Map.of());
    }

    public AgentModelConfigCrypto(
            String encodedMasterKey,
            int keyVersion,
            Map<Integer, String> encodedLegacyKeys) {
        this.currentKeyVersion = keyVersion > 0 ? keyVersion : 1;
        this.activeKey = decodeAes256KeyOrNull(encodedMasterKey);
        Map<Integer, SecretKey> map = new HashMap<>();
        if (encodedLegacyKeys != null) {
            for (Map.Entry<Integer, String> entry : encodedLegacyKeys.entrySet()) {
                if (entry.getKey() != null && entry.getKey() > 0) {
                    SecretKey legacy = decodeAes256KeyOrNull(entry.getValue());
                    if (legacy != null) {
                        map.put(entry.getKey(), legacy);
                    }
                }
            }
        }
        if (this.activeKey != null) {
            map.put(this.currentKeyVersion, this.activeKey);
        }
        this.keysByVersion = Collections.unmodifiableMap(map);
    }

    public boolean isMasterKeyConfigured() {
        return activeKey != null;
    }

    public int currentKeyVersion() {
        return currentKeyVersion;
    }

    public EncryptedKey encrypt(String plaintextKey, AgentModelScope scope, int revision) {
        SecretKey key = requireActiveKey();
        if (plaintextKey == null || plaintextKey.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "API Key 不能为空");
        }
        Objects.requireNonNull(scope, "scope must not be null");
        if (revision <= 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "配置修订号无效");
        }

        byte[] iv = new byte[GCM_IV_BYTES];
        secureRandom.nextBytes(iv);
        byte[] aad = buildAad(scope, revision, currentKeyVersion);

        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad);
            byte[] ciphertextBytes = cipher.doFinal(plaintextKey.getBytes(StandardCharsets.UTF_8));
            return new EncryptedKey(
                    Base64.getEncoder().encodeToString(ciphertextBytes),
                    Base64.getEncoder().encodeToString(iv),
                    computeHmacHex(key, plaintextKey),
                    currentKeyVersion);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), "密钥加密失败");
        }
    }

    public String decrypt(
            String encodedCiphertext,
            String encodedNonce,
            AgentModelScope scope,
            int revision,
            int keyVersion) {
        if (!isMasterKeyConfigured()) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), MASTER_KEY_MISSING_MSG);
        }
        SecretKey key = keysByVersion.get(keyVersion);
        if (key == null) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), DECRYPT_FAILED_MSG);
        }
        if (encodedCiphertext == null || encodedCiphertext.isBlank()
                || encodedNonce == null || encodedNonce.isBlank()
                || scope == null || revision <= 0) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), DECRYPT_FAILED_MSG);
        }

        byte[] ciphertextBytes;
        byte[] iv;
        try {
            ciphertextBytes = Base64.getDecoder().decode(encodedCiphertext.trim());
            iv = Base64.getDecoder().decode(encodedNonce.trim());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), DECRYPT_FAILED_MSG);
        }
        if (iv.length != GCM_IV_BYTES || ciphertextBytes.length == 0) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), DECRYPT_FAILED_MSG);
        }

        byte[] aad = buildAad(scope, revision, keyVersion);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad);
            byte[] plainBytes = cipher.doFinal(ciphertextBytes);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), DECRYPT_FAILED_MSG);
        }
    }

    public String fingerprint(String plaintextKey) {
        SecretKey key = requireActiveKey();
        if (plaintextKey == null || plaintextKey.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "API Key 不能为空");
        }
        return computeHmacHex(key, plaintextKey);
    }

    private SecretKey requireActiveKey() {
        if (activeKey == null) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), MASTER_KEY_MISSING_MSG);
        }
        return activeKey;
    }

    private static byte[] buildAad(AgentModelScope scope, int revision, int keyVersion) {
        return (scope.name() + "|" + revision + "|" + keyVersion).getBytes(StandardCharsets.UTF_8);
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

    private static String computeHmacHex(SecretKey key, String plaintextKey) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key.getEncoded(), HMAC_SHA256));
            byte[] digest = mac.doFinal(plaintextKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ResultCode.SERVER_ERROR.getCode(), "密钥指纹计算失败");
        }
    }

    /**
     * Encrypted API key payload ready for persistence; {@link #toString()} never leaks cryptographic values.
     */
    public record EncryptedKey(
            String ciphertext,
            String nonce,
            String fingerprint,
            int keyVersion) {

        @Override
        public String toString() {
            return "EncryptedKey{keyVersion=" + keyVersion + ", ciphertext=[REDACTED]}";
        }
    }
}
