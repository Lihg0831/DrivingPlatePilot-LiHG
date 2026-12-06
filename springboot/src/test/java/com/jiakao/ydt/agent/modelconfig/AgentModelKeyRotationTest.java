package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.agent.modelconfig.dto.ScopeConfigView;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T1-7 / AC-01-12 acceptance test: Master-key rotation dry-run across encryption,
 * legacy key resolution, KEEP re-encryption to keyVersion=2, ClientCache key-version
 * invalidation, legacy key removal, and 4-role resolution (SPEC-01 §17.1, §18, AC-01-12).
 */
class AgentModelKeyRotationTest {

    private static final String MASTER_KEY_V1 = Base64.getEncoder()
            .encodeToString("11111111111111111111111111111111".getBytes(StandardCharsets.UTF_8));
    private static final String MASTER_KEY_V2 = Base64.getEncoder()
            .encodeToString("22222222222222222222222222222222".getBytes(StandardCharsets.UTF_8));

    @Test
    void rotatesMasterKeyFromVersion1ToVersion2WithKeepReEncryptionCacheEvictionAndFourRoleResolution() {
        InMemoryConfigStore store = new InMemoryConfigStore();
        SysAgentModelConfigMapper mapper = store.asMapper();
        AgentModelConfigRepository repository = new AgentModelConfigRepository(mapper);

        AgentModelConfigProperties props = baseProperties(MASTER_KEY_V1, 1, Map.of());
        AgentModelConfigValidator validator = publicValidator(props);
        AgentModelClientCache clientCache = new AgentModelClientCache(new DefaultAgentChatModelFactory(validator));
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);

        // Phase 1: Encrypt GLOBAL and COACH under keyVersion = 1
        AgentModelConfigCrypto cryptoV1 = new AgentModelConfigCrypto(props);
        AgentModelConfigService serviceV1 = new AgentModelConfigService(
                props, repository, cryptoV1, validator, clientCache,
                mock(AgentConnectionProbe.class), new AiRequestGuard(new AiRateLimitProperties()),
                mock(SysUserMapper.class));
        DefaultAgentModelResolver resolverV1 = new DefaultAgentModelResolver(props, repository, cryptoV1, validator);

        ScopeConfigView g1 = serviceV1.saveRevision("GLOBAL", new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-global-secret-v1", true, "v1 init"), admin);
        ScopeConfigView c1 = serviceV1.saveRevision("COACH", new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1", "qwen/qwen-plus",
                AgentModelApiKeyAction.REPLACE, "sk-coach-secret-v1", true, "v1 coach"), admin);
        assertThat(g1.revision()).isEqualTo(1);
        assertThat(c1.revision()).isEqualTo(1);

        // Populate ClientCache under keyVersion=1 for all 4 roles
        ResolvedAgentModelConfig studentV1 = resolverV1.resolve("STUDENT");
        ResolvedAgentModelConfig coachV1 = resolverV1.resolve("COACH");
        ResolvedAgentModelConfig schoolV1 = resolverV1.resolve("SCHOOL");
        ResolvedAgentModelConfig adminV1 = resolverV1.resolve("ADMIN");
        assertThat(studentV1.keyVersion()).isEqualTo(1);
        assertThat(coachV1.keyVersion()).isEqualTo(1);

        ChatModel cachedStudentV1 = clientCache.getOrCreate(studentV1);
        ChatModel cachedCoachV1 = clientCache.getOrCreate(coachV1);
        clientCache.getOrCreate(schoolV1);
        clientCache.getOrCreate(adminV1);
        assertThat(clientCache.size()).isEqualTo(2); // (GLOBAL/student/school/admin share cache key) + COACH = 2

        // Phase 2: Rotate to keyVersion = 2 with legacyMasterKeys = {1: MASTER_KEY_V1}
        AgentModelConfigProperties rotatedProps = baseProperties(MASTER_KEY_V2, 2, Map.of(1, MASTER_KEY_V1));
        AgentModelConfigValidator rotatedValidator = publicValidator(rotatedProps);
        AgentModelConfigCrypto cryptoV2WithLegacy = new AgentModelConfigCrypto(rotatedProps);
        AgentModelConfigService serviceV2 = new AgentModelConfigService(
                rotatedProps, repository, cryptoV2WithLegacy, rotatedValidator, clientCache,
                mock(AgentConnectionProbe.class), new AiRequestGuard(new AiRateLimitProperties()),
                mock(SysUserMapper.class));
        DefaultAgentModelResolver resolverV2WithLegacy = new DefaultAgentModelResolver(
                rotatedProps, repository, cryptoV2WithLegacy, rotatedValidator);

        // Legacy v1 rows remain readable during rotation window
        assertThat(resolverV2WithLegacy.resolve("STUDENT").apiKey()).isEqualTo("sk-global-secret-v1");
        assertThat(resolverV2WithLegacy.resolve("COACH").apiKey()).isEqualTo("sk-coach-secret-v1");

        // Re-encrypt GLOBAL and COACH via KEEP -> new revisions get keyVersion=2 and cache evicts keyVersion=1
        ScopeConfigView g2 = serviceV2.saveRevision("GLOBAL", new SaveAgentModelConfigRequest(
                1, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.KEEP, null, true, "rotate to v2"), admin);
        assertThat(g2.revision()).isEqualTo(2);
        // After GLOBAL re-encryption with keyVersion change, keyVersion=1 entries were invalidated
        assertThat(clientCache.size()).isZero();

        ScopeConfigView c2 = serviceV2.saveRevision("COACH", new SaveAgentModelConfigRequest(
                1, "OPENAI_COMPATIBLE", "https://openrouter.ai/api/v1", "qwen/qwen-plus",
                AgentModelApiKeyAction.KEEP, null, true, "rotate coach to v2"), admin);
        assertThat(c2.revision()).isEqualTo(2);

        SysAgentModelConfig latestGlobal = store.selectLatest("GLOBAL");
        SysAgentModelConfig latestCoach = store.selectLatest("COACH");
        assertThat(latestGlobal.getKeyVersion()).isEqualTo(2);
        assertThat(latestCoach.getKeyVersion()).isEqualTo(2);
        assertThat(latestGlobal.getApiKeyFingerprint())
                .isNotEqualTo(store.selectRevision("GLOBAL", 1).getApiKeyFingerprint());
        assertThat(latestGlobal.toString()).doesNotContain("sk-global-secret-v1");
        assertThat(latestCoach.toString()).doesNotContain("sk-coach-secret-v1");

        // Phase 3: Remove legacyMasterKeys[1] completely
        AgentModelConfigProperties finalProps = baseProperties(MASTER_KEY_V2, 2, Map.of());
        AgentModelConfigCrypto cryptoV2Only = new AgentModelConfigCrypto(finalProps);
        DefaultAgentModelResolver finalResolver = new DefaultAgentModelResolver(
                finalProps, repository, cryptoV2Only, publicValidator(finalProps));

        // All 4 roles resolve cleanly under v2 without legacy key
        ResolvedAgentModelConfig studentFinal = finalResolver.resolve("STUDENT");
        ResolvedAgentModelConfig coachFinal = finalResolver.resolve("COACH");
        ResolvedAgentModelConfig schoolFinal = finalResolver.resolve("SCHOOL");
        ResolvedAgentModelConfig adminFinal = finalResolver.resolve("ADMIN");

        assertThat(studentFinal.apiKey()).isEqualTo("sk-global-secret-v1");
        assertThat(studentFinal.keyVersion()).isEqualTo(2);
        assertThat(schoolFinal.apiKey()).isEqualTo("sk-global-secret-v1");
        assertThat(schoolFinal.keyVersion()).isEqualTo(2);
        assertThat(adminFinal.apiKey()).isEqualTo("sk-global-secret-v1");
        assertThat(adminFinal.keyVersion()).isEqualTo(2);
        assertThat(coachFinal.apiKey()).isEqualTo("sk-coach-secret-v1");
        assertThat(coachFinal.keyVersion()).isEqualTo(2);

        // New cached clients are distinct instances from old v1 clients
        assertThat(clientCache.getOrCreate(studentFinal)).isNotSameAs(cachedStudentV1);
        assertThat(clientCache.getOrCreate(coachFinal)).isNotSameAs(cachedCoachV1);

        // Old v1 pinned revision can no longer be decrypted after legacy key removal
        assertThatThrownBy(() -> finalResolver.resolvePinned(1, null, "STUDENT"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("密钥解密失败，配置不可用");
    }

    private static AgentModelConfigProperties baseProperties(
            String masterKey, int keyVersion, Map<Integer, String> legacyKeys) {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        props.setConfigEnabled(true);
        props.setMasterKey(masterKey);
        props.setKeyVersion(keyVersion);
        props.setLegacyMasterKeys(legacyKeys);
        props.setAllowedHosts(List.of("api.deepseek.com", "openrouter.ai", "dashscope.aliyuncs.com"));
        props.setProvider("DASHSCOPE_NATIVE");
        props.setBaseUrl("https://dashscope.aliyuncs.com");
        props.setApiKey("sk-env-fallback");
        props.setModel("qwen-plus");
        return props;
    }

    private static AgentModelConfigValidator publicValidator(AgentModelConfigProperties props) {
        return new AgentModelConfigValidator(props, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static final class InMemoryConfigStore {
        private final Map<String, List<SysAgentModelConfig>> byScope = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong(1);

        SysAgentModelConfigMapper asMapper() {
            SysAgentModelConfigMapper mapper = Mockito.mock(SysAgentModelConfigMapper.class);
            when(mapper.insert(any(SysAgentModelConfig.class))).thenAnswer(inv -> {
                SysAgentModelConfig row = inv.getArgument(0);
                row.setId(ids.getAndIncrement());
                if (row.getCreateTime() == null) {
                    row.setCreateTime(LocalDateTime.now());
                }
                byScope.computeIfAbsent(row.getScopeCode(), ignored -> new ArrayList<>()).add(row);
                return 1;
            });
            when(mapper.selectLatestByScope(anyString())).thenAnswer(inv -> selectLatest(inv.getArgument(0)));
            when(mapper.selectByScopeAndRevision(anyString(), anyInt()))
                    .thenAnswer(inv -> selectRevision(inv.getArgument(0), inv.getArgument(1)));
            when(mapper.countByScope(anyString()))
                    .thenAnswer(inv -> (long) byScope.getOrDefault(inv.getArgument(0), List.of()).size());
            return mapper;
        }

        SysAgentModelConfig selectLatest(String scope) {
            return byScope.getOrDefault(scope, List.of()).stream()
                    .max(Comparator.comparingInt(SysAgentModelConfig::getRevision))
                    .orElse(null);
        }

        SysAgentModelConfig selectRevision(String scope, int revision) {
            return byScope.getOrDefault(scope, List.of()).stream()
                    .filter(r -> r.getRevision() == revision)
                    .findFirst()
                    .orElse(null);
        }
    }
}
