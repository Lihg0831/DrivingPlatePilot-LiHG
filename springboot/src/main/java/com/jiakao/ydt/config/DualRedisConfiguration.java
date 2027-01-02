package com.jiakao.ydt.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 双 Redis 隔离装配（OPT-04）：
 * 主 {@code spring.data.redis.*} 服务缓存层（{@code allkeys-lru}）；
 * 若配置 {@code spring.data.redis.state.host}，则由 {@link StateRedisTemplateProvider}
 * 独立构建面向状态层（{@code noeviction + AOF}）的连接工厂与模板；
 * 未配置时无缝回落主 {@link StringRedisTemplate}。
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RedisDualProperties.class)
public class DualRedisConfiguration {

    @Bean
    public StateRedisTemplateProvider stateRedisTemplateProvider(
            RedisDualProperties properties,
            ObjectProvider<StringRedisTemplate> primaryTemplateProvider) {
        String stateHost = properties.getHost() == null ? "" : properties.getHost().trim();
        if (stateHost.isEmpty()) {
            StringRedisTemplate primary = primaryTemplateProvider == null
                    ? null : primaryTemplateProvider.getIfAvailable();
            return new StateRedisTemplateProvider(
                    primary,
                    primary == null ? null : primary.getConnectionFactory(),
                    false);
        }

        int port = properties.getPort() > 0 ? properties.getPort() : 6379;
        int db = Math.max(0, properties.getDatabase());
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(stateHost, port);
        standalone.setDatabase(db);
        if (properties.getPassword() != null && !properties.getPassword().isBlank()) {
            standalone.setPassword(RedisPassword.of(properties.getPassword()));
        }

        Duration commandTimeout = properties.getTimeout();
        if (commandTimeout == null || commandTimeout.isNegative() || commandTimeout.isZero()) {
            commandTimeout = Duration.ofMillis(3000);
        }
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(commandTimeout)
                .build();

        LettuceConnectionFactory stateFactory = new LettuceConnectionFactory(standalone, clientConfig);
        stateFactory.afterPropertiesSet();
        stateFactory.start();

        StringRedisTemplate stateTemplate = new StringRedisTemplate(stateFactory);
        stateTemplate.afterPropertiesSet();

        log.info("Initialized dedicated state Redis client host={} port={} db={}", stateHost, port, db);
        return new StateRedisTemplateProvider(stateTemplate, stateFactory, true);
    }
}
