package com.jiakao.ydt.realtime;

import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.agent.graph.async.AgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.graph.async.RedisAgentAsyncQueueCoordinator;
import com.jiakao.ydt.agent.modelconfig.AgentModelCacheInvalidator;
import com.jiakao.ydt.security.ratelimit.RateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.RedisLuaRateLimitCounterStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.sql.DataSource;
import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 {@code @SpringBootTest} 装配回归测试：
 * 验证在完整 {@link YdtApplication} + {@code RedisAutoConfiguration} 生命周期下，
 * 当 {@code app.scaling.redis-enabled=true} 时，4 个 Redis 水平扩展 Bean
 * （Pub/Sub 扇出、Lua 限流、分布式 Agent 槽位协调器、跨节点模型缓存广播器）
 * 均能正常激活并成功注入由 {@code RedisAutoConfiguration} 创建的 {@link StringRedisTemplate}，
 * 不会因 {@code @Component} 上误标 {@code @ConditionalOnBean} 而被静默跳过。
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key",
                "app.scaling.redis-enabled=true",
                "spring.data.redis.host=127.0.0.1",
                "spring.data.redis.port=1",
                "spring.data.redis.timeout=200ms",
                "management.health.redis.enabled=false",
                "app.questions.builtin-seed-enabled=false",
                "app.alerts.scheduled-scan-enabled=false",
                "app.payment.reconcile-enabled=false",
                "app.external-reminder.enabled=false",
                "app.lifecycle.enabled=false"
        }
)
class RedisScalingAutoWiringIntegrationTest {

    @MockBean
    private DataSource dataSource;

    @Autowired
    private ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider;

    @Autowired
    private RealtimeFanout realtimeFanout;

    @Autowired
    private RateLimitCounterStore rateLimitCounterStore;

    @Autowired
    private AgentAsyncQueueCoordinator agentAsyncQueueCoordinator;

    @Autowired
    private ObjectProvider<AgentModelCacheInvalidator> modelCacheInvalidatorProvider;

    @Test
    void activatesAllFourRedisScalingBeansWithAutoConfiguredStringRedisTemplate() throws Exception {
        StringRedisTemplate autoConfiguredTemplate = stringRedisTemplateProvider.getIfAvailable();
        assertThat(autoConfiguredTemplate)
                .as("RedisAutoConfiguration 必须注册 StringRedisTemplate")
                .isNotNull();

        assertThat(realtimeFanout)
                .as("RealtimeFanout 主实现必须装配为 RedisPubSubRealtimeFanout")
                .isInstanceOf(RedisPubSubRealtimeFanout.class);
        assertThat(readField(realtimeFanout, "redisTemplate"))
                .isSameAs(autoConfiguredTemplate);

        assertThat(rateLimitCounterStore)
                .as("RateLimitCounterStore 主实现必须装配为 RedisLuaRateLimitCounterStore")
                .isInstanceOf(RedisLuaRateLimitCounterStore.class);
        assertThat(readField(rateLimitCounterStore, "redisTemplate"))
                .isSameAs(autoConfiguredTemplate);

        assertThat(agentAsyncQueueCoordinator)
                .as("AgentAsyncQueueCoordinator 主实现必须装配为 RedisAgentAsyncQueueCoordinator")
                .isInstanceOf(RedisAgentAsyncQueueCoordinator.class);
        assertThat(readField(agentAsyncQueueCoordinator, "redisTemplate"))
                .isSameAs(autoConfiguredTemplate);

        AgentModelCacheInvalidator invalidator = modelCacheInvalidatorProvider.getIfAvailable();
        assertThat(invalidator)
                .as("AgentModelCacheInvalidator 必须激活并注入 StringRedisTemplate")
                .isNotNull();
        assertThat(readField(invalidator, "redisTemplate"))
                .isSameAs(autoConfiguredTemplate);
    }

    private static Object readField(Object target, String fieldName) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(target);
    }
}
