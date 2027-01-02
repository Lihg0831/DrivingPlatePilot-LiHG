package com.jiakao.ydt.security.ratelimit;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisLuaRateLimitCounterStoreTest {

    @Test
    @SuppressWarnings("unchecked")
    void enforcesAtomicLuaWindowAndBlocksOverLimit() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        AtomicLong counter = new AtomicLong(0);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString()))
                .thenAnswer(inv -> {
                    List<String> keys = inv.getArgument(1);
                    assertThat(keys).containsExactly("rl:ai:chat:user:42");
                    assertThat((String) inv.getArgument(2)).isEqualTo("60000");
                    return counter.incrementAndGet();
                });

        RedisLuaRateLimitCounterStore store = new RedisLuaRateLimitCounterStore(redisTemplate);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setEnabled(true);
        props.setWindowSeconds(60);
        props.setChatRequestsPerWindow(2);
        AiRequestGuard guard = new AiRequestGuard(props, store);

        SecurityUser user = new SecurityUser(42L, "stu42", "", "STUDENT", null, true);
        AiChatRequest req = new AiChatRequest();
        req.setMessage("hello");

        guard.checkChat(user, req);
        guard.checkChat(user, req);
        assertThatThrownBy(() -> guard.checkChat(user, req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fallsBackToInMemoryStoreWithCooldownWhenRedisThrowsOrReturnsNull() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenThrow(new RuntimeException("Redis unreachable"));

        InMemoryRateLimitCounterStore fallback = new InMemoryRateLimitCounterStore();
        RedisLuaRateLimitCounterStore store = new RedisLuaRateLimitCounterStore(brokenRedis, fallback);

        assertThat(store.tryAcquire("rl:test:1", 2, Duration.ofSeconds(30))).isTrue();
        assertThat(store.isRedisTemporarilyUnavailable()).isTrue();
        assertThat(store.tryAcquire("rl:test:1", 2, Duration.ofSeconds(30))).isTrue();
        assertThat(store.tryAcquire("rl:test:1", 2, Duration.ofSeconds(30))).isFalse();

        // During 30s cooldown, Redis was only attempted once
        verify(brokenRedis, times(1)).execute(any(RedisScript.class), anyList(), anyString());
    }

    @Test
    void doesNotActivateWhenRedisFlagDisabledAndDegradesSafelyWithoutRedisTemplate() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(InMemoryRateLimitCounterStore.class, RedisLuaRateLimitCounterStore.class);
            ctx.refresh();

            assertThat(ctx.getBeansOfType(RedisLuaRateLimitCounterStore.class)).isEmpty();
            assertThat(ctx.getBean(RateLimitCounterStore.class)).isInstanceOf(InMemoryRateLimitCounterStore.class);
        }

        assertThat(RedisLuaRateLimitCounterStore.class.getAnnotation(ConditionalOnProperty.class)).isNotNull();
        assertThat(RedisLuaRateLimitCounterStore.class.getAnnotation(ConditionalOnBean.class)).isNull();

        InMemoryRateLimitCounterStore fallback = new InMemoryRateLimitCounterStore();
        RedisLuaRateLimitCounterStore noRedisStore = new RedisLuaRateLimitCounterStore(
                (org.springframework.beans.factory.ObjectProvider<StringRedisTemplate>) null, fallback);
        assertThat(noRedisStore.tryAcquire("rl:no-redis:1", 1, Duration.ofSeconds(10))).isTrue();
        assertThat(noRedisStore.tryAcquire("rl:no-redis:1", 1, Duration.ofSeconds(10))).isFalse();
    }
}
