package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentAsyncSubmitDeduplicator;
import com.jiakao.ydt.agent.graph.async.LocalAgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.graph.async.RedisAgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.modelconfig.AgentModelCacheInvalidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.service.ChatStateStore;
import com.jiakao.ydt.lifecycle.TableLifecycleArchiverService;
import com.jiakao.ydt.lifecycle.TableLifecycleProperties;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.realtime.InProcessRealtimeFanout;
import com.jiakao.ydt.realtime.RedisPubSubRealtimeFanout;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.RedisLuaRateLimitCounterStore;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.ObjectStorageConfiguration;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OPT-04 双 Redis 隔离与零配置回落测试：
 * 1) 未配置 spring.data.redis.state.host 时无缝回落主 StringRedisTemplate（且无双 StringRedisTemplate Bean 冲突）；
 * 2) 配置 spring.data.redis.state.host 时 StateRedisTemplateProvider 独立构建专用连接工厂，
 *    全部 8 个状态层消费组件绑定状态模板，缓存侧保持绑定主 StringRedisTemplate；
 * 3) OBJECT_STORAGE_PROVIDER 为空串时安全回落 local。
 */
class DualRedisConfigurationTest {

    @Test
    void fallsBackToPrimaryTemplateWhenStateHostIsUnsetAndNeverExposesSecondStringRedisTemplateBean() {
        new ApplicationContextRunner()
                .withUserConfiguration(PrimaryRedisTestConfig.class, DualRedisConfiguration.class, StateConsumersTestConfig.class)
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(StringRedisTemplate.class);
                    assertThat(ctx).hasSingleBean(StateRedisTemplateProvider.class);

                    StringRedisTemplate primary = ctx.getBean(StringRedisTemplate.class);
                    StateRedisTemplateProvider provider = ctx.getBean(StateRedisTemplateProvider.class);
                    assertThat(provider.isDedicated()).isFalse();
                    assertThat(provider.stateTemplate()).isSameAs(primary);

                    assertAllEightStateConsumersUseTemplate(ctx, primary);
                });
    }

    @Test
    void isolatesDedicatedStateRedisWhenStateHostConfiguredWithoutPollutingPrimaryStringRedisTemplate() {
        new ApplicationContextRunner()
                .withUserConfiguration(PrimaryRedisTestConfig.class, DualRedisConfiguration.class, StateConsumersTestConfig.class)
                .withPropertyValues(
                        "spring.data.redis.state.host=redis-state.internal",
                        "spring.data.redis.state.port=6380",
                        "spring.data.redis.state.database=2",
                        "spring.data.redis.state.password=secret-state",
                        "app.scaling.redis-enabled=true")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(StringRedisTemplate.class);
                    assertThat(ctx).hasSingleBean(StateRedisTemplateProvider.class);

                    StringRedisTemplate primary = ctx.getBean(StringRedisTemplate.class);
                    StateRedisTemplateProvider provider = ctx.getBean(StateRedisTemplateProvider.class);
                    assertThat(provider.isDedicated()).isTrue();
                    assertThat(provider.stateTemplate()).isNotNull();
                    assertThat(provider.stateTemplate()).isNotSameAs(primary);
                    assertThat(provider.stateConnectionFactory()).isInstanceOf(LettuceConnectionFactory.class);

                    LettuceConnectionFactory lcf = (LettuceConnectionFactory) provider.stateConnectionFactory();
                    assertThat(lcf.getHostName()).isEqualTo("redis-state.internal");
                    assertThat(lcf.getPort()).isEqualTo(6380);
                    assertThat(lcf.getDatabase()).isEqualTo(2);

                    assertAllEightStateConsumersUseTemplate(ctx, provider.stateTemplate());
                });
    }

    @Test
    void blankObjectStorageProviderEnvFallsBackCleanlyToLocal() {
        new ApplicationContextRunner()
                .withUserConfiguration(EnableStoragePropsConfig.class, ObjectStorageConfiguration.class)
                .withPropertyValues("OBJECT_STORAGE_PROVIDER=", "app.storage.provider=")
                .run(ctx -> {
                    ObjectStorageService svc = ctx.getBean(ObjectStorageService.class);
                    assertThat(svc).isInstanceOf(LocalDiskObjectStorageService.class);
                });

        new ApplicationContextRunner()
                .withUserConfiguration(EnableStoragePropsConfig.class, ObjectStorageConfiguration.class)
                .withPropertyValues(
                        "OBJECT_STORAGE_PROVIDER=",
                        "APP_STORAGE_PROVIDER=s3",
                        "app.storage.provider=",
                        "app.storage.s3.endpoint=http://localhost:9000",
                        "app.storage.s3.bucket=ydt-media",
                        "app.storage.s3.access-key=test-ak",
                        "app.storage.s3.secret-key=test-sk")
                .run(ctx -> {
                    // Blank app.storage.provider should still resolve non-blank APP_STORAGE_PROVIDER if set
                    assertThat(ctx).hasSingleBean(ObjectStorageService.class);
                    assertThat(ctx.getBean(ObjectStorageService.class)).isNotInstanceOf(LocalDiskObjectStorageService.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(StorageProperties.class)
    static class EnableStoragePropsConfig {
    }

    private static void assertAllEightStateConsumersUseTemplate(
            org.springframework.context.ApplicationContext ctx,
            StringRedisTemplate expectedTemplate) {
        assertThat(ReflectionTestUtils.getField(ctx.getBean(SecurityStateStore.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(RedisLuaRateLimitCounterStore.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(RedisAgentAsyncQueueCoordinator.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(RedisPubSubRealtimeFanout.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(AgentModelCacheInvalidator.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(ChatStateStore.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(AgentAsyncSubmitDeduplicator.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(TableLifecycleArchiverService.class), "redisTemplate"))
                .isSameAs(expectedTemplate);
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryRedisTestConfig {
        @Bean
        StringRedisTemplate primaryStringRedisTemplate() {
            StringRedisTemplate tpl = mock(StringRedisTemplate.class);
            when(tpl.getConnectionFactory()).thenReturn(mock(RedisConnectionFactory.class));
            return tpl;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class StateConsumersTestConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean ScalingProperties scalingProperties() {
            ScalingProperties p = new ScalingProperties();
            p.setRedisEnabled(true);
            return p;
        }
        @Bean TableLifecycleProperties tableLifecycleProperties() { return new TableLifecycleProperties(); }
        @Bean SecurityStateStore securityStateStore(
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp) {
            return new SecurityStateStore(sp, fp);
        }
        @Bean InMemoryRateLimitCounterStore inMemoryRateLimitCounterStore() {
            return new InMemoryRateLimitCounterStore();
        }
        @Bean RedisLuaRateLimitCounterStore redisLuaRateLimitCounterStore(
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp,
                InMemoryRateLimitCounterStore fallback) {
            return new RedisLuaRateLimitCounterStore(sp, fp, fallback);
        }
        @Bean LocalAgentAsyncQueueCoordinator localAgentAsyncQueueCoordinator() {
            return new LocalAgentAsyncQueueCoordinator();
        }
        @Bean RedisAgentAsyncQueueCoordinator redisAgentAsyncQueueCoordinator(
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp,
                LocalAgentAsyncQueueCoordinator local) {
            return new RedisAgentAsyncQueueCoordinator(sp, fp, local);
        }
        @Bean InProcessRealtimeFanout inProcessRealtimeFanout() {
            return mock(InProcessRealtimeFanout.class);
        }
        @Bean RedisPubSubRealtimeFanout redisPubSubRealtimeFanout(
                InProcessRealtimeFanout local,
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp,
                ObjectMapper mapper,
                ScalingProperties scaling) {
            return new RedisPubSubRealtimeFanout(local, sp, fp, mapper, scaling);
        }
        @Bean AgentModelClientCache agentModelClientCache() {
            return new AgentModelClientCache((cfg, t) -> mock(ChatModel.class));
        }
        @Bean AgentModelCacheInvalidator agentModelCacheInvalidator(
                AgentModelClientCache cache,
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp,
                ObjectMapper mapper,
                ScalingProperties scaling) {
            return new AgentModelCacheInvalidator(cache, sp, fp, mapper, scaling);
        }
        @Bean ChatStateStore chatStateStore(
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp) {
            return new ChatStateStore(sp, fp);
        }
        @Bean AgentAsyncSubmitDeduplicator agentAsyncSubmitDeduplicator(
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp) {
            return new AgentAsyncSubmitDeduplicator(sp, fp);
        }
        @Bean TableLifecycleArchiverService tableLifecycleArchiverService(
                TableLifecycleProperties props,
                org.springframework.beans.factory.ObjectProvider<ScalingProperties> scalingProvider,
                org.springframework.beans.factory.ObjectProvider<StateRedisTemplateProvider> sp,
                org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> fp) {
            return new TableLifecycleArchiverService(
                    props,
                    scalingProvider,
                    mock(BizAiAgentRunMapper.class),
                    mock(BizMockExamSessionMapper.class),
                    mock(BizAlertNotificationMapper.class),
                    mock(SysRefreshTokenMapper.class),
                    mock(BizChatMessageMapper.class),
                    sp,
                    fp,
                    null);
        }
    }
}
