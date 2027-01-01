package com.jiakao.ydt.studyplus;

import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.SeedBuiltinResultVO;
import com.jiakao.ydt.studyplus.service.MultiLicenseQuestionSeedService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MultiLicenseQuestionSeedServiceTest {

    @Test
    void seedsAtLeast28CuratedQuestionsIdempotentlyAndEvictsQuestionCaches() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        CacheManager cacheManager = mock(CacheManager.class);
        Cache c1 = mock(Cache.class);
        Cache c2 = mock(Cache.class);
        Cache c3 = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.QUESTIONS_SUBJECT_ALL)).thenReturn(c1);
        when(cacheManager.getCache(RedisCacheConfig.QUESTIONS_BY_IDS)).thenReturn(c2);
        when(cacheManager.getCache(RedisCacheConfig.QUESTIONS_CHAPTERS)).thenReturn(c3);

        List<BizQuestion> stored = new ArrayList<>();
        when(mapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(stored));
        when(mapper.insert(any(BizQuestion.class))).thenAnswer(inv -> {
            BizQuestion q = inv.getArgument(0);
            q.setId((long) (stored.size() + 1));
            stored.add(q);
            return 1;
        });

        MultiLicenseQuestionSeedService service = new MultiLicenseQuestionSeedService(
                mapper, new MockEnvironment(), cacheManager);

        SeedBuiltinResultVO first = service.seedBuiltinQuestions();
        assertThat(first.getTotalSeeds()).isGreaterThanOrEqualTo(28);
        assertThat(first.getInsertedCount()).isEqualTo(first.getTotalSeeds());
        assertThat(first.getSkippedCount()).isZero();

        // Verify coverage across C1/C2, A, B, D/E/F, TRAFFIC_SIGN, POLICE_GESTURE, HB/BJ/GD/SH
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "C1"));
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "A"));
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "B"));
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "D"));
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "E"));
        assertThat(stored).anyMatch(q -> QuestionQueryService.matchesLicenseType(q, "F"));
        assertThat(stored).anyMatch(q -> "TRAFFIC_SIGN".equals(q.getSpecialTopic())
                && q.getImageUrl() != null && q.getImageUrl().startsWith("/signs/"));
        assertThat(stored).anyMatch(q -> "POLICE_GESTURE".equals(q.getSpecialTopic())
                && q.getImageUrl() != null && q.getImageUrl().startsWith("/signs/gesture-"));
        assertThat(stored).extracting(BizQuestion::getRegionCode).contains("HB", "BJ", "GD", "SH");

        verify(c1).clear();
        verify(c2).clear();
        verify(c3).clear();

        // Second run is 100% idempotent
        SeedBuiltinResultVO second = service.seedBuiltinQuestions();
        assertThat(second.getInsertedCount()).isZero();
        assertThat(second.getSkippedCount()).isEqualTo(first.getTotalSeeds());
    }

    @Test
    void startupEventRunsOnlyWhenBothSeedAndFlywayEnabledAndCatchesDbFailuresNonFatally() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);

        // Disabled when flyway is false
        MockEnvironment envNoFlyway = new MockEnvironment()
                .withProperty("app.questions.builtin-seed-enabled", "true")
                .withProperty("spring.flyway.enabled", "false");
        new MultiLicenseQuestionSeedService(mapper, envNoFlyway, (CacheManager) null)
                .onApplicationEvent(mock(ApplicationReadyEvent.class));
        verify(mapper, never()).selectList(any());

        // Disabled when builtin-seed-enabled is false
        MockEnvironment envNoSeed = new MockEnvironment()
                .withProperty("app.questions.builtin-seed-enabled", "false")
                .withProperty("spring.flyway.enabled", "true");
        new MultiLicenseQuestionSeedService(mapper, envNoSeed, (CacheManager) null)
                .onApplicationEvent(mock(ApplicationReadyEvent.class));
        verify(mapper, never()).selectList(any());

        // Enabled when both true, and non-fatal on DataAccessException / NullPointerException
        MockEnvironment envEnabled = new MockEnvironment()
                .withProperty("app.questions.builtin-seed-enabled", "true")
                .withProperty("spring.flyway.enabled", "true");
        doThrow(new DataAccessResourceFailureException("unmigrated")).when(mapper).selectList(any());
        assertThatCode(() -> new MultiLicenseQuestionSeedService(mapper, envEnabled, (CacheManager) null)
                .onApplicationEvent(mock(ApplicationReadyEvent.class))).doesNotThrowAnyException();

        doThrow(new NullPointerException("mock datasource")).when(mapper).selectList(any());
        assertThatCode(() -> new MultiLicenseQuestionSeedService(mapper, envEnabled, (CacheManager) null)
                .onApplicationEvent(mock(ApplicationReadyEvent.class))).doesNotThrowAnyException();
    }
}
