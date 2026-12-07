package com.jiakao.ydt;

import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.UserController;
import com.jiakao.ydt.dto.GeoPointDto;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.StudentReviewRequest;
import com.jiakao.ydt.service.AmapGeocodeService;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.StudentPortalService;
import org.junit.jupiter.api.Test;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.cache.concurrent.ConcurrentMapCache;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RedisCacheBehaviorTest {

    @Test
    void cacheErrorsAreIgnoredSoCoreRequestsCanFallbackToTheirSource() {
        CacheErrorHandler handler = new RedisCacheConfig().errorHandler();
        Cache cache = mock(Cache.class);
        RuntimeException failure = new RuntimeException("redis unavailable");

        assertThat(handler).isNotNull();
        handler.handleCacheGetError(failure, cache, "key");
        handler.handleCachePutError(failure, cache, "key", "value");
        handler.handleCacheEvictError(failure, cache, "key");
        handler.handleCacheClearError(failure, cache);
    }

    @Test
    void springCacheInterceptorFallsBackToTheTargetWhenCacheReadFails() {
        CacheProbe.LOAD_COUNT.set(0);
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(FailingCacheContext.class)) {
            CacheProbe probe = context.getBean(CacheProbe.class);

            assertThat(probe.load("private-user-key")).isEqualTo("source:private-user-key");
            assertThat(CacheProbe.LOAD_COUNT).hasValue(1);
        }
    }

    @Test
    void cacheFailureLogsDoNotIncludeFullBusinessKeys() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/jiakao/ydt/config/RedisCacheConfig.java"));

        assertThat(source).doesNotContain("key={}");
    }

    @Test
    void localDefaultUsesInProcessCacheSoRedisIsNotRequiredForCorePages() throws Exception {
        String application = Files.readString(Path.of("src/main/resources/application.yml"));

        assertThat(application).contains("type: ${SPRING_CACHE_TYPE:simple}");
    }

    @Test
    void geocodeCachesNullableDtoInsteadOfOptional() throws Exception {
        Method method = AmapGeocodeService.class.getMethod("geocode", String.class);

        assertThat(method.getReturnType()).isEqualTo(GeoPointDto.class);

        Cacheable cacheable = method.getAnnotation(Cacheable.class);
        assertThat(cacheable).isNotNull();
        assertThat(cacheable.cacheNames()).containsExactly(RedisCacheConfig.AMAP_GEOCODE);
        assertThat(cacheable.unless()).isEqualTo("#result == null");
    }

    @Test
    void registerSchoolEvictsPublicSchoolCaches() throws Exception {
        Method method = AuthService.class.getMethod("registerSchool", RegisterSchoolRequest.class);

        assertThat(evictedCaches(method)).containsExactlyInAnyOrder(
                RedisCacheConfig.SCHOOLS_PUBLIC_LIST,
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL
        );
    }

    @Test
    void createCoachEvictsSchoolDetailCache() throws Exception {
        Method method = com.jiakao.ydt.service.UserCommandService.class.getMethod(
                "createCoach", com.jiakao.ydt.security.SecurityUser.class, UserController.CreateCoachBody.class);

        CacheEvict evict = method.getAnnotation(CacheEvict.class);
        assertThat(evict).isNotNull();
        assertThat(evict.cacheNames()).containsExactly(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL);
        assertThat(evict.allEntries()).isTrue();
    }

    @Test
    void submitReviewStillEvictsReviewDependentSchoolCaches() throws Exception {
        Method method = StudentPortalService.class.getMethod("submitReview", Long.class, StudentReviewRequest.class);

        assertThat(evictedCaches(method)).containsExactlyInAnyOrder(
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL,
                RedisCacheConfig.REVIEWS_PUBLIC_RECENT
        );
    }

    private static Set<String> evictedCaches(Method method) {
        Caching caching = method.getAnnotation(Caching.class);
        if (caching != null) {
            return Arrays.stream(caching.evict())
                    .flatMap(evict -> Arrays.stream(evict.cacheNames()))
                    .collect(Collectors.toSet());
        }
        CacheEvict evict = method.getAnnotation(CacheEvict.class);
        if (evict != null) {
            return Arrays.stream(evict.cacheNames()).collect(Collectors.toSet());
        }
        return Set.of();
    }

    @Configuration
    @EnableCaching
    static class FailingCacheContext implements CachingConfigurer {
        @Bean
        public CacheManager cacheManager() {
            SimpleCacheManager manager = new SimpleCacheManager();
            manager.setCaches(List.of(new FailingCache("probe")));
            manager.initializeCaches();
            return manager;
        }

        @Bean
        CacheProbe cacheProbe() {
            return new CacheProbe();
        }

        @Override
        public CacheErrorHandler errorHandler() {
            return new RedisCacheConfig().errorHandler();
        }
    }

    static class CacheProbe {
        private static final AtomicInteger LOAD_COUNT = new AtomicInteger();

        @Cacheable(cacheNames = "probe")
        String load(String key) {
            LOAD_COUNT.incrementAndGet();
            return "source:" + key;
        }
    }

    static class FailingCache extends ConcurrentMapCache {
        FailingCache(String name) {
            super(name);
        }

        @Override
        public Cache.ValueWrapper get(Object key) {
            throw new IllegalStateException("cache unavailable");
        }

        @Override
        public void put(Object key, Object value) {
            throw new IllegalStateException("cache unavailable");
        }
    }
}
