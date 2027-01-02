package com.jiakao.ydt.config;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;

/**
 * 状态层 Redis 模板提供者（OPT-04）。
 *
 * <p>故意不直接向 Spring 容器暴露第二个 {@link StringRedisTemplate} Bean，
 * 避免与 Boot 自动装配的主 {@code stringRedisTemplate} 及 {@code ObjectProvider<StringRedisTemplate>} 冲突。</p>
 */
public class StateRedisTemplateProvider implements DisposableBean {

    @Nullable
    private final StringRedisTemplate stateTemplate;
    @Nullable
    private final RedisConnectionFactory stateConnectionFactory;
    private final boolean dedicated;

    public StateRedisTemplateProvider(
            @Nullable StringRedisTemplate stateTemplate,
            @Nullable RedisConnectionFactory stateConnectionFactory,
            boolean dedicated) {
        this.stateTemplate = stateTemplate;
        this.stateConnectionFactory = stateConnectionFactory;
        this.dedicated = dedicated;
    }

    @Nullable
    public StringRedisTemplate stateTemplate() {
        return stateTemplate;
    }

    @Nullable
    public RedisConnectionFactory stateConnectionFactory() {
        return stateConnectionFactory;
    }

    public boolean isDedicated() {
        return dedicated;
    }

    @Nullable
    public static StringRedisTemplate resolve(
            @Nullable ObjectProvider<StateRedisTemplateProvider> stateProvider,
            @Nullable ObjectProvider<StringRedisTemplate> fallbackProvider) {
        StateRedisTemplateProvider provider = stateProvider == null ? null : stateProvider.getIfAvailable();
        if (provider != null) {
            return provider.stateTemplate();
        }
        return fallbackProvider == null ? null : fallbackProvider.getIfAvailable();
    }

    @Override
    public void destroy() throws Exception {
        if (dedicated && stateConnectionFactory instanceof DisposableBean disposable) {
            disposable.destroy();
        }
    }
}
