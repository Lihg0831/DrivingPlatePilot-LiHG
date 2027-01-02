package com.jiakao.ydt.agent.modelconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentModelCacheInvalidatorTest {

    private static final String TEST_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Test
    void publishesEvictionBroadcastAndRemoteNodeEvictsLocalCacheWhileSelfIgnores() throws Exception {
        AgentRawChatModelFactory factoryA = (cfg, timeout) -> mock(ChatModel.class);
        AgentRawChatModelFactory factoryB = (cfg, timeout) -> mock(ChatModel.class);
        AgentModelClientCache cacheA = new AgentModelClientCache(factoryA);
        AgentModelClientCache cacheB = new AgentModelClientCache(factoryB);

        ResolvedAgentModelConfig configV1 = new ResolvedAgentModelConfig(
                AgentModelScope.STUDENT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-secret",
                "fp-1", "https://api.deepseek.com", 1, null, 1,
                AgentModelConfigSource.GLOBAL);
        cacheA.getOrCreate(configV1);
        cacheB.getOrCreate(configV1);
        assertThat(cacheA.size()).isEqualTo(1);
        assertThat(cacheB.size()).isEqualTo(1);

        StringRedisTemplate redisA = mock(StringRedisTemplate.class);
        ObjectMapper mapper = new ObjectMapper();
        ScalingProperties propsA = new ScalingProperties();
        propsA.setNodeId("node-A");
        AgentModelCacheInvalidator invalidatorA = new AgentModelCacheInvalidator(cacheA, redisA, mapper, propsA);

        ScalingProperties propsB = new ScalingProperties();
        propsB.setNodeId("node-B");
        AgentModelCacheInvalidator invalidatorB = new AgentModelCacheInvalidator(
                cacheB, mock(StringRedisTemplate.class), mapper, propsB);

        invalidatorA.publishEvictAll();
        assertThat(cacheA.size()).isZero();

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisA).convertAndSend(eq(AgentModelCacheInvalidator.CHANNEL_MODEL_CACHE_EVICT), jsonCaptor.capture());

        // Self node ignores own message (eviction count stays 1)
        long countBeforeSelf = cacheA.evictionCount();
        invalidatorA.handlePubSubMessage(jsonCaptor.getValue());
        assertThat(cacheA.evictionCount()).isEqualTo(countBeforeSelf);

        // Remote node evicts its cache
        invalidatorB.handlePubSubMessage(jsonCaptor.getValue());
        assertThat(cacheB.size()).isZero();

        // Key-version targeted invalidation from remote node
        ResolvedAgentModelConfig configV2 = new ResolvedAgentModelConfig(
                AgentModelScope.STUDENT, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1", "deepseek-chat", "sk-secret",
                "fp-2", "https://api.deepseek.com", 2, null, 2,
                AgentModelConfigSource.GLOBAL);
        cacheB.getOrCreate(configV1);
        cacheB.getOrCreate(configV2);
        assertThat(cacheB.size()).isEqualTo(2);

        String kvJson = mapper.writeValueAsString(
                new AgentModelCacheInvalidator.InvalidationPayload(
                        "node-A", AgentModelCacheInvalidator.ACTION_KEY_VERSION, 1));
        invalidatorB.handlePubSubMessage(kvJson);
        assertThat(cacheB.size()).isEqualTo(1);
    }

    @Test
    void saveRevisionBroadcastsInvalidationAndDegradesWhenRedisFails() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        props.setConfigEnabled(true);
        props.setMasterKey(TEST_MASTER_KEY);
        props.setKeyVersion(1);
        props.setAllowedHosts(List.of("api.deepseek.com"));
        AgentModelConfigCrypto crypto = new AgentModelConfigCrypto(props);
        AgentModelConfigValidator validator = new AgentModelConfigValidator(props, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
        AgentModelConfigRepository repo = mock(AgentModelConfigRepository.class);
        when(repo.findLatest(AgentModelScope.GLOBAL)).thenReturn(Optional.empty());

        AgentModelClientCache clientCache = new AgentModelClientCache((cfg, t) -> mock(ChatModel.class));
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        doThrow(new RuntimeException("Redis down")).when(brokenRedis).convertAndSend(anyString(), anyString());

        ScalingProperties scaling = new ScalingProperties();
        scaling.setNodeId("node-A");
        AgentModelCacheInvalidator invalidator = new AgentModelCacheInvalidator(
                clientCache, brokenRedis, new ObjectMapper(), scaling);

        AgentModelConfigService service = new AgentModelConfigService(
                props, repo, crypto, validator, clientCache,
                mock(AgentConnectionProbe.class), new AiRequestGuard(new AiRateLimitProperties()),
                mock(SysUserMapper.class), null, null, null, "", "text-embedding-v4", invalidator);

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        SaveAgentModelConfigRequest req = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-test-123", true, "broadcast test");

        // Must NOT throw even though Redis Pub/Sub failed
        service.saveRevision("GLOBAL", req, admin);
        verify(repo).insertRevision(any());
        verify(brokenRedis, times(1)).convertAndSend(anyString(), anyString());

        // Second broadcast during 30s cooldown skips Redis
        invalidator.publishEvictAll();
        verify(brokenRedis, times(1)).convertAndSend(anyString(), anyString());
    }

    @Test
    void invalidatorIsGuardedByRedisEnabledAndDegradesSafelyWithoutRedisTemplate() {
        assertThat(AgentModelCacheInvalidator.class.getAnnotation(ConditionalOnProperty.class)).isNotNull();
        assertThat(AgentModelCacheInvalidator.class.getAnnotation(ConditionalOnBean.class)).isNull();

        AgentModelClientCache cache = new AgentModelClientCache((cfg, t) -> mock(ChatModel.class));
        ScalingProperties props = new ScalingProperties();
        props.setNodeId("node-no-redis");
        AgentModelCacheInvalidator noRedisInvalidator = new AgentModelCacheInvalidator(
                cache, (org.springframework.beans.factory.ObjectProvider<StringRedisTemplate>) null,
                new ObjectMapper(), props);
        noRedisInvalidator.startListener();
        noRedisInvalidator.publishEvictAll();
        assertThat(cache.evictionCount()).isEqualTo(1);
    }
}
