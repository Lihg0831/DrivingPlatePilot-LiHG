package com.jiakao.ydt.agent.role.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02A FR-2A-11 / §14.3 / AC-2A-13:
 * Verifies expanded sensitive-data redaction regex covers YAML/JSON password/api_key,
 * PEM private keys, secret=/token=, mongodb:// and redis:// credential URIs, while keeping existing rules.
 */
class SensitiveDataRedactionHardeningTest {

    @Test
    void redactsYamlJsonCredentialsPemKeysQuerySecretsAndDatabaseUris() {
        String sample = String.join("\n",
                "yaml_pw: password: superSecret123",
                "json_pw: {\"password\": \"jsonSecret456\", \"api_key\": \"ak_live_987654\"}",
                "pem: -----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEAtestkey\n-----END RSA PRIVATE KEY-----",
                "kv: secret=myTopSecretValue token=tok_abc123xyz",
                "mongo: mongodb://admin:mongoPass99@10.0.0.1:27017/db",
                "redis: redis://default:redisPass88@10.0.0.2:6379/0",
                "legacy_phone: 13800138000",
                "legacy_sk: sk-1234567890abcdef"
        );

        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(sample);

        assertThat(redacted)
                .doesNotContain("superSecret123")
                .doesNotContain("jsonSecret456")
                .doesNotContain("ak_live_987654")
                .doesNotContain("MIIEowIBAAKCAQEAtestkey")
                .doesNotContain("BEGIN RSA PRIVATE KEY")
                .doesNotContain("myTopSecretValue")
                .doesNotContain("tok_abc123xyz")
                .doesNotContain("mongoPass99")
                .doesNotContain("redisPass88")
                .doesNotContain("13800138000")
                .doesNotContain("sk-1234567890abcdef");
    }
}
