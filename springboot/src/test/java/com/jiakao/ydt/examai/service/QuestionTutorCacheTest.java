package com.jiakao.ydt.examai.service;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.controller.QuestionController;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.rag.service.QuestionIndexMapStore;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionTutorCacheTest {

    @Test
    void localLruStoresNormalizesAnswersAndEvictsAllBranchesByQuestionId() {
        ExamAiProperties props = new ExamAiProperties();
        props.setCacheEnabled(true);
        props.setCacheMaxEntries(100);
        props.setCacheTtlHours(24);
        QuestionTutorCache cache = new QuestionTutorCache(props, null, Clock.systemUTC());

        cache.put(101L, "b a", "**错因纠偏** 多选解析");
        cache.put(101L, "C", "**错因纠偏** C项解析");
        cache.put(101L, "", "**核心考点** 通用解析");
        cache.put(202L, "A", "**错因纠偏** 另一题");

        assertThat(cache.get(101L, "AB")).contains("**错因纠偏** 多选解析");
        assertThat(cache.get(101L, "c")).contains("**错因纠偏** C项解析");
        assertThat(cache.get(101L, null)).contains("**核心考点** 通用解析");
        assertThat(cache.get(202L, "A")).contains("**错因纠偏** 另一题");

        cache.evictByQuestionId(101L);

        assertThat(cache.get(101L, "AB")).isEmpty();
        assertThat(cache.get(101L, "C")).isEmpty();
        assertThat(cache.get(101L, "")).isEmpty();
        assertThat(cache.get(202L, "A")).contains("**错因纠偏** 另一题");
    }

    @Test
    void localLruExpiresEntriesAfterTtlAndEvictsLeastRecentlyUsed() {
        ExamAiProperties props = new ExamAiProperties();
        props.setCacheEnabled(true);
        props.setCacheMaxEntries(2);
        props.setCacheTtlHours(2);

        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-26T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        QuestionTutorCache cache = new QuestionTutorCache(props, null, mutableClock);
        cache.put(1L, "A", "one");
        cache.put(2L, "A", "two");
        // Access 1L so 2L becomes least recently used
        assertThat(cache.get(1L, "A")).contains("one");
        cache.put(3L, "A", "three");

        assertThat(cache.get(2L, "A")).isEmpty();
        assertThat(cache.get(1L, "A")).contains("one");
        assertThat(cache.get(3L, "A")).contains("three");

        // Advance past 2h TTL
        now.set(now.get().plus(Duration.ofHours(2).plusSeconds(1)));
        assertThat(cache.get(1L, "A")).isEmpty();
        assertThat(cache.get(3L, "A")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisHashModeUsesQuestionHashKeyAndFallsBackToLocalOnRedisFailure() {
        ExamAiProperties props = new ExamAiProperties();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashOps);
        when(hashOps.get("tutor:v1:q:77", "C")).thenReturn("redis-cached-md");

        QuestionTutorCache cache = new QuestionTutorCache(props, redis, Clock.systemUTC());
        cache.put(77L, "C", "redis-cached-md");
        verify(hashOps).put("tutor:v1:q:77", "C", "redis-cached-md");
        verify(redis).expire("tutor:v1:q:77", Duration.ofHours(24));

        assertThat(cache.get(77L, "c")).contains("redis-cached-md");

        cache.evictByQuestionId(77L);
        verify(redis).delete("tutor:v1:q:77");

        // Redis failure falls back gracefully to local cache
        when(hashOps.get("tutor:v1:q:88", "NONE")).thenThrow(new RuntimeException("redis down"));
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(hashOps).put(eq("tutor:v1:q:88"), eq("NONE"), eq("local-fallback"));
        cache.put(88L, "", "local-fallback");
        assertThat(cache.get(88L, null)).contains("local-fallback");
    }

    @Test
    void questionControllerEvictsTutorCacheOnUpdateAndDeleteWhilePreservingLegacyConstructors() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        QuestionIndexMapStore mapStore = mock(QuestionIndexMapStore.class);
        QuestionTutorCache tutorCache = mock(QuestionTutorCache.class);

        // Existing 2-arg and 3-arg constructors remain callable
        assertThat(new QuestionController(mapper, queryService)).isNotNull();
        assertThat(new QuestionController(mapper, queryService, mapStore)).isNotNull();

        BizQuestion existing = new BizQuestion();
        existing.setId(55L);
        existing.setSubject(1);
        existing.setQType(1);
        existing.setTitle("原题");
        existing.setAnswer("A");
        when(mapper.selectById(55L)).thenReturn(existing);
        when(mapper.updateById(any(BizQuestion.class))).thenReturn(1);
        when(mapper.deleteById(55L)).thenReturn(1);

        QuestionController controller = new QuestionController(mapper, queryService, mapStore, tutorCache);
        controller.update(55L, existing);
        verify(mapStore).markDirty(55L);
        verify(tutorCache).evictByQuestionId(55L);

        controller.delete(55L);
        verify(tutorCache, org.mockito.Mockito.times(2)).evictByQuestionId(55L);
    }

    @Test
    void aiRequestGuardEnforcesExamTutorReviewAndGuestSmartDrillLimits() {
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setEnabled(true);
        props.setWindowSeconds(60);
        props.setExamTutorRequestsPerWindow(2);
        props.setGuestExamTutorRequestsPerWindow(1);
        props.setExamReviewRequestsPerWindow(1);
        props.setGuestSmartDrillRequestsPerWindow(1);

        AiRequestGuard guard = new AiRequestGuard(props);
        SecurityUser student = new SecurityUser(9L, "stu9", "", "STUDENT", 1L, true);

        guard.checkExamTutor(student, null);
        guard.checkExamTutor(student, null);
        assertThatThrownBy(() -> guard.checkExamTutor(student, null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(429);

        guard.checkExamTutor(null, "1.2.3.4");
        assertThatThrownBy(() -> guard.checkExamTutor(null, "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(429);

        guard.checkExamReview(null, "1.2.3.4");
        assertThatThrownBy(() -> guard.checkExamReview(null, "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(429);

        guard.checkGuestSmartDrill("1.2.3.4");
        assertThatThrownBy(() -> guard.checkGuestSmartDrill("1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(429);
    }
}
