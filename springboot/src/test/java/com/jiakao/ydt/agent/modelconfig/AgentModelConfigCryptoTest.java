package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T1-2 acceptance tests for AES-256-GCM encryption, AAD binding, HMAC fingerprint,
 * key rotation compatibility, and secret redaction (SPEC-01 NFR-01-01/02, §11, §17.1, AC-01-04/12).
 */
class AgentModelConfigCryptoTest {

    private static final String TEST_KEY_V1 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String TEST_KEY_V2 = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptAndDecryptRoundTripsWithBoundAadAndRandomNonce() {
        AgentModelConfigCrypto crypto = new AgentModelConfigCrypto(TEST_KEY_V1, 1, Map.of());
        assertThat(crypto.isMasterKeyConfigured()).isTrue();
        assertThat(crypto.currentKeyVersion()).isEqualTo(1);

        String plain = "sk-deepseek-test-secret-value-998877";
        AgentModelConfigCrypto.EncryptedKey e1 = crypto.encrypt(plain, AgentModelScope.COACH, 3);
        AgentModelConfigCrypto.EncryptedKey e2 = crypto.encrypt(plain, AgentModelScope.COACH, 3);

        assertThat(e1.ciphertext()).isNotBlank().doesNotContain(plain);
        assertThat(e1.nonce()).isNotBlank().isNotEqualTo(e2.nonce());
        assertThat(e1.fingerprint()).hasSize(64).matches("[0-9a-f]{64}").isEqualTo(e2.fingerprint());
        assertThat(e1.keyVersion()).isEqualTo(1);
        assertThat(e1.toString())
                .doesNotContain(plain)
                .doesNotContain(e1.ciphertext())
                .doesNotContain(e1.nonce())
                .doesNotContain(e1.fingerprint());

        String decrypted = crypto.decrypt(e1.ciphertext(), e1.nonce(), AgentModelScope.COACH, 3, 1);
        assertThat(decrypted).isEqualTo(plain);
    }

    @Test
    void decryptRejectsWrongScopeRevisionKeyVersionOrTamperedCiphertext() {
        AgentModelConfigCrypto crypto = new AgentModelConfigCrypto(TEST_KEY_V1, 1, Map.of());
        AgentModelConfigCrypto.EncryptedKey encrypted = crypto.encrypt("sk-demo-key", AgentModelScope.STUDENT, 2);

        // Wrong scope in AAD
        assertThatThrownBy(() -> crypto.decrypt(
                encrypted.ciphertext(), encrypted.nonce(), AgentModelScope.ADMIN, 2, 1))
                .isInstanceOf(BusinessException.class);

        // Wrong revision in AAD
        assertThatThrownBy(() -> crypto.decrypt(
                encrypted.ciphertext(), encrypted.nonce(), AgentModelScope.STUDENT, 3, 1))
                .isInstanceOf(BusinessException.class);

        // Wrong keyVersion in AAD
        assertThatThrownBy(() -> crypto.decrypt(
                encrypted.ciphertext(), encrypted.nonce(), AgentModelScope.STUDENT, 2, 2))
                .isInstanceOf(BusinessException.class);

        // Tampered ciphertext
        byte[] raw = Base64.getDecoder().decode(encrypted.ciphertext());
        raw[0] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(raw);
        assertThatThrownBy(() -> crypto.decrypt(
                tampered, encrypted.nonce(), AgentModelScope.STUDENT, 2, 1))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void supportsLegacyKeyVersionDecryptionDuringKeyRotationAndChangesFingerprint() {
        AgentModelConfigCrypto v1Crypto = new AgentModelConfigCrypto(TEST_KEY_V1, 1, Map.of());
        String plain = "sk-rotate-me-secret";
        AgentModelConfigCrypto.EncryptedKey oldRow = v1Crypto.encrypt(plain, AgentModelScope.GLOBAL, 1);

        AgentModelConfigCrypto v2Crypto = new AgentModelConfigCrypto(TEST_KEY_V2, 2, Map.of(1, TEST_KEY_V1));
        assertThat(v2Crypto.decrypt(oldRow.ciphertext(), oldRow.nonce(), AgentModelScope.GLOBAL, 1, 1))
                .isEqualTo(plain);

        AgentModelConfigCrypto.EncryptedKey reEncrypted = v2Crypto.encrypt(plain, AgentModelScope.GLOBAL, 2);
        assertThat(reEncrypted.keyVersion()).isEqualTo(2);
        assertThat(reEncrypted.fingerprint()).isNotEqualTo(oldRow.fingerprint());
        assertThat(v2Crypto.decrypt(reEncrypted.ciphertext(), reEncrypted.nonce(), AgentModelScope.GLOBAL, 2, 2))
                .isEqualTo(plain);
    }

    @Test
    void missingOrInvalidMasterKeyMarksUnconfiguredAndRejectsCryptoOperations() {
        AgentModelConfigCrypto missing = new AgentModelConfigCrypto("", 1, Map.of());
        assertThat(missing.isMasterKeyConfigured()).isFalse();
        assertThatThrownBy(() -> missing.encrypt("sk-1", AgentModelScope.GLOBAL, 1))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(500);

        String shortKey = Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8));
        AgentModelConfigCrypto invalid = new AgentModelConfigCrypto(shortKey, 1, Map.of());
        assertThat(invalid.isMasterKeyConfigured()).isFalse();
        assertThatThrownBy(() -> invalid.fingerprint("sk-1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(500);
    }

    @Test
    void resolvedAgentModelConfigRedactsApiKeyInToString() {
        ResolvedAgentModelConfig resolved = new ResolvedAgentModelConfig(
                AgentModelScope.COACH,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1",
                "deepseek-chat",
                "sk-super-secret-deepseek-token",
                "a".repeat(64),
                "https://api.deepseek.com",
                1,
                2,
                1,
                AgentModelConfigSource.ROLE);

        assertThat(resolved.toString())
                .contains("apiKey=[REDACTED]")
                .doesNotContain("sk-super-secret-deepseek-token");
    }
}
