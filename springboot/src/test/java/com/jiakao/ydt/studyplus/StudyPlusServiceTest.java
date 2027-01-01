package com.jiakao.ydt.studyplus;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.OfflinePackVO;
import com.jiakao.ydt.studyplus.dto.OfflineSyncRequest;
import com.jiakao.ydt.studyplus.dto.OfflineSyncVO;
import com.jiakao.ydt.studyplus.dto.PracticeProgressRequest;
import com.jiakao.ydt.studyplus.dto.PracticeProgressVO;
import com.jiakao.ydt.studyplus.dto.StudyCatalogVO;
import com.jiakao.ydt.studyplus.dto.StudyCheckinRequest;
import com.jiakao.ydt.studyplus.dto.StudyHeatmapVO;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicRequest;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionPageVO;
import com.jiakao.ydt.studyplus.entity.BizPracticeProgress;
import com.jiakao.ydt.studyplus.entity.BizStudyCheckin;
import com.jiakao.ydt.studyplus.mapper.BizPracticeProgressMapper;
import com.jiakao.ydt.studyplus.mapper.BizStudyCheckinMapper;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudyPlusServiceTest {

    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-10T04:00:00Z"), CHINA);

    private QuestionQueryService questionQueryService;
    private BizMockExamSessionMapper sessionMapper;
    private BizPracticeProgressMapper progressMapper;
    private BizStudyCheckinMapper checkinMapper;
    private BizWrongBookMapper wrongBookMapper;
    private StudyPlusService service;
    private SecurityUser student;

    @BeforeEach
    void setUp() {
        questionQueryService = mock(QuestionQueryService.class);
        sessionMapper = mock(BizMockExamSessionMapper.class);
        progressMapper = mock(BizPracticeProgressMapper.class);
        checkinMapper = mock(BizStudyCheckinMapper.class);
        wrongBookMapper = mock(BizWrongBookMapper.class);
        service = new StudyPlusService(
                questionQueryService, sessionMapper, progressMapper, checkinMapper, wrongBookMapper,
                new ObjectMapper(), null, null, FIXED_CLOCK);
        student = new SecurityUser(88L, "stu88", "", "STUDENT", 1L, true);
    }

    @Test
    void catalogCountsSubjectLicenseAndTopicProperly() {
        BizQuestion q1 = question(1L, 1, "交通标志限速", "C1,C2", null, "TRAFFIC_SIGN");
        BizQuestion q2 = question(2L, 1, "大客车规定", "A", "HB", null);
        BizQuestion q3 = question(3L, 4, "交警停止手势", "C1,C2,D", null, "POLICE_GESTURE");
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(q1, q2));
        when(questionQueryService.listBySubject(4)).thenReturn(List.of(q3));

        StudyCatalogVO catalog = service.catalog();
        assertThat(catalog.getSubject1Total()).isEqualTo(2);
        assertThat(catalog.getSubject4Total()).isEqualTo(1);
        assertThat(catalog.getLicenses()).hasSize(7);
        assertThat(catalog.getRegions()).hasSize(8);
        assertThat(catalog.getSpecialTopics()).hasSize(3);
    }

    @Test
    void questionsRedactsOnlyItemsInsideActiveSimulationSession() {
        BizQuestion q1 = question(101L, 1, "模拟题101", "C1,C2", null, null);
        BizQuestion q2 = question(102L, 1, "非模拟题102", "C1,C2", null, null);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(q1, q2));

        BizMockExamSession sim = new BizMockExamSession();
        sim.setUserId(88L);
        sim.setStatus("ACTIVE");
        sim.setMode("SIMULATION");
        sim.setQuestionIdsJson("[101]");
        sim.setExpiresAt(LocalDateTime.now(FIXED_CLOCK).plusMinutes(30));
        when(sessionMapper.selectList(any())).thenReturn(List.of(sim));

        StudyQuestionPageVO page = service.questions(student, 1, "C1", "ALL", "ALL", "RECITE", 0, 20);
        assertThat(page.getTotal()).isEqualTo(2);
        assertThat(page.getItems().get(0).getAnswer()).isNull();
        assertThat(page.getItems().get(0).getAnalysis()).isNull();
        assertThat(page.getItems().get(0).getMnemonicHint()).isNull();
        assertThat(page.getItems().get(0).getRedactedBySimulation()).isTrue();

        assertThat(page.getItems().get(1).getAnswer()).isEqualTo("A");
        assertThat(page.getItems().get(1).getAnalysis()).isEqualTo("解析文本");
        assertThat(page.getItems().get(1).getMnemonicHint()).isNotBlank();
        assertThat(page.getItems().get(1).getRedactedBySimulation()).isNull();
    }

    @Test
    void mnemonicEnforcesAntiCheatStripsThinkTagsClamps36CharsAndCaches() {
        BizQuestion q1 = question(201L, 1, "高速能见度低于100米", "C1", null, null);
        when(questionQueryService.mapByIds(List.of(201L))).thenReturn(Map.of(201L, q1));

        // Active simulation blocks mnemonic
        BizMockExamSession sim = new BizMockExamSession();
        sim.setUserId(88L);
        sim.setStatus("ACTIVE");
        sim.setMode("SIMULATION");
        sim.setQuestionIdsJson("[201]");
        sim.setExpiresAt(LocalDateTime.now(FIXED_CLOCK).plusMinutes(20));
        when(sessionMapper.selectList(any())).thenReturn(List.of(sim));

        StudyMnemonicRequest req = new StudyMnemonicRequest();
        req.setQuestionId(201L);
        assertThatThrownBy(() -> service.mnemonic(student, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION");

        // No active simulation -> LLM response strips <think> & clamps to 36 chars, then caches
        when(sessionMapper.selectList(any())).thenReturn(List.of());
        HomeChatModelResolver resolver = mock(HomeChatModelResolver.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(resolver.resolveChatModel(any())).thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(null, chatModel));
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(
                        new AssistantMessage("<think>推理过程</think>二六一一四五五二零，记住雾天车速距离不丢分且非常容易记忆的口诀内容超级长")))));

        StudyPlusService llmService = new StudyPlusService(
                questionQueryService, sessionMapper, progressMapper, checkinMapper, wrongBookMapper,
                new ObjectMapper(), resolver, null, FIXED_CLOCK);
        StudyMnemonicVO first = llmService.mnemonic(student, req);
        assertThat(first.getSource()).isEqualTo("LLM");
        assertThat(first.getMnemonic()).doesNotContain("<think>");
        assertThat(first.getMnemonic().length()).isLessThanOrEqualTo(36);

        StudyMnemonicVO second = llmService.mnemonic(student, req);
        assertThat(second.getSource()).isEqualTo("CACHE");
        assertThat(second.getMnemonic()).isEqualTo(first.getMnemonic());

        // Rule fallback when resolver missing
        StudyMnemonicVO fallback = service.mnemonic(null, req);
        assertThat(fallback.getSource()).isEqualTo("RULE");
        assertThat(fallback.getMnemonic().length()).isLessThanOrEqualTo(36);
    }

    @Test
    void progressAndCheckinHeatmapWorkAccurately() {
        when(progressMapper.selectOne(any())).thenReturn(null);
        PracticeProgressVO empty = service.getProgress(88L, 1, "a1", "hb", "ALL", "SEQUENTIAL");
        assertThat(empty.getLicenseType()).isEqualTo("A");
        assertThat(empty.getRegionCode()).isEqualTo("HB");
        assertThat(empty.getLastIndex()).isZero();

        PracticeProgressRequest saveReq = new PracticeProgressRequest();
        saveReq.setSubject(1);
        saveReq.setLicenseType("B2");
        saveReq.setLastQuestionId(55L);
        saveReq.setLastIndex(12);
        saveReq.setTotalCount(100);
        saveReq.setAnsweredCount(13);
        saveReq.setCorrectCount(11);
        PracticeProgressVO saved = service.saveProgress(88L, saveReq);
        assertThat(saved.getLicenseType()).isEqualTo("B");
        verify(progressMapper).upsertProgress(eq(88L), eq(1), eq("B"), eq("ALL"), eq("ALL"),
                eq("SEQUENTIAL"), eq(55L), eq(12), eq(100), eq(13), eq(11), any());

        LocalDate today = LocalDate.now(FIXED_CLOCK);
        BizStudyCheckin d0 = checkinRow(today, 35, 30, 25);
        BizStudyCheckin d1 = checkinRow(today.minusDays(1), 15, 12, 10);
        BizStudyCheckin d3 = checkinRow(today.minusDays(3), 5, 4, 3);
        when(checkinMapper.selectList(any())).thenReturn(List.of(d3, d1, d0));

        StudyCheckinRequest checkinReq = new StudyCheckinRequest();
        checkinReq.setQuestionsCount(10);
        checkinReq.setCorrectCount(8);
        checkinReq.setStudyMinutes(5);
        StudyHeatmapVO heatmap = service.checkin(88L, checkinReq);
        verify(checkinMapper).upsertIncrement(eq(88L), eq(today), eq(10), eq(8), eq(5), eq(0), eq(0), any());
        assertThat(heatmap.getCurrentStreak()).isEqualTo(2);
        assertThat(heatmap.getLongestStreak()).isEqualTo(2);
        assertThat(heatmap.getActiveDays()).isEqualTo(3);
        assertThat(heatmap.isTodayCheckedIn()).isTrue();
        assertThat(heatmap.getCells()).hasSize(180);
        assertThat(heatmap.getCells().get(179).getLevel()).isEqualTo(4);
    }

    @Test
    void offlinePackBlocksActiveSimulationAndOfflineSyncValidatesQuestionIds() {
        BizMockExamSession sim = new BizMockExamSession();
        sim.setUserId(88L);
        sim.setStatus("ACTIVE");
        sim.setMode("SIMULATION");
        sim.setQuestionIdsJson("[1]");
        sim.setExpiresAt(LocalDateTime.now(FIXED_CLOCK).plusMinutes(10));
        when(sessionMapper.selectList(any())).thenReturn(List.of(sim));

        assertThatThrownBy(() -> service.offlinePack(student, 1, "C1", "ALL", 100))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION");

        when(sessionMapper.selectList(any())).thenReturn(List.of());
        BizQuestion q1 = question(1L, 1, "离线题1", "C1,C2", null, null);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(q1));
        OfflinePackVO pack = service.offlinePack(student, 1, "C1", "ALL", 50);
        assertThat(pack.getPackKey()).isEqualTo("S1:C1:ALL");
        assertThat(pack.getTotal()).isEqualTo(1);

        // Offline sync: question 1 exists, question 9999 does not
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(1L, q1));
        when(checkinMapper.selectList(any())).thenReturn(List.of(checkinRow(LocalDate.now(FIXED_CLOCK), 10, 8, 5)));

        OfflineSyncRequest syncReq = new OfflineSyncRequest();
        syncReq.setCheckinDate(LocalDate.now(FIXED_CLOCK));
        syncReq.setQuestionsAttempted(10);
        syncReq.setStudyMinutes(5);
        OfflineSyncRequest.WrongItem w1 = new OfflineSyncRequest.WrongItem();
        w1.setQuestionId(1L);
        w1.setUserAnswer("B");
        OfflineSyncRequest.WrongItem wMissing = new OfflineSyncRequest.WrongItem();
        wMissing.setQuestionId(9999L);
        wMissing.setUserAnswer("C");
        syncReq.setWrongItems(List.of(w1, wMissing));

        OfflineSyncVO syncRes = service.offlineSync(88L, syncReq);
        assertThat(syncRes.getSyncedWrongCount()).isEqualTo(1);
        assertThat(syncRes.getIgnoredCount()).isEqualTo(1);
        assertThat(syncRes.getTotalStreak()).isEqualTo(1);
        verify(wrongBookMapper, times(1)).upsertWrongBook(eq(88L), eq(1L), eq("B"), eq("A"), any());
        verify(wrongBookMapper, never()).upsertWrongBook(eq(88L), eq(9999L), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void evictMnemonicCacheClearsLocalAndRedisCacheSafelyAndUsesChinaDateUnderUtcClock() {
        BizQuestion q1 = question(301L, 1, "高速限速题", "C1", null, null);
        when(questionQueryService.mapByIds(List.of(301L))).thenReturn(Map.of(301L, q1));
        when(sessionMapper.selectList(any())).thenReturn(List.of());

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        // 2027-01-10T20:00:00Z is 2027-01-11 04:00 in Asia/Shanghai, 2027-01-10 in UTC
        Clock utcClock = Clock.fixed(Instant.parse("2027-01-10T20:00:00Z"), ZoneId.of("UTC"));
        StudyPlusService utcService = new StudyPlusService(
                questionQueryService, sessionMapper, progressMapper, checkinMapper, wrongBookMapper,
                new ObjectMapper(), null, redisTemplate, utcClock);

        StudyMnemonicRequest req = new StudyMnemonicRequest();
        req.setQuestionId(301L);
        StudyMnemonicVO first = utcService.mnemonic(student, req);
        assertThat(first.getSource()).isEqualTo("RULE");
        StudyMnemonicVO cached = utcService.mnemonic(student, req);
        assertThat(cached.getSource()).isEqualTo("CACHE");

        utcService.evictMnemonicCache(301L);
        verify(redisTemplate).delete("studyplus:mnemonic:v1:301");

        // After eviction, next call must recompute from RULE instead of stale CACHE
        StudyMnemonicVO afterEvict = utcService.mnemonic(student, req);
        assertThat(afterEvict.getSource()).isEqualTo("RULE");

        // Redis failure during evict does not throw
        when(redisTemplate.delete("studyplus:mnemonic:v1:301")).thenThrow(new RuntimeException("redis down"));
        utcService.evictMnemonicCache(301L);

        // Daily checkin still resolves Asia/Shanghai date (2027-01-11) even when Clock zone is UTC (2027-01-10)
        when(checkinMapper.selectList(any())).thenReturn(List.of());
        utcService.checkin(student.getId(), new StudyCheckinRequest());
        verify(checkinMapper).upsertIncrement(
                eq(88L), eq(LocalDate.of(2027, 1, 11)), eq(0), eq(0), eq(1), eq(0), eq(0), any());
    }

    @Test
    void entityMappingsAlignWithV20261233Columns() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");

        TableInfo progressInfo = TableInfoHelper.initTableInfo(assistant, BizPracticeProgress.class);
        assertThat(progressInfo.getTableName()).isEqualTo("biz_practice_progress");
        assertThat(progressInfo.getKeyColumn()).isEqualTo("id");
        Set<String> progressCols = progressInfo.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .collect(Collectors.toSet());
        assertThat(progressCols).containsExactlyInAnyOrder(
                "user_id",
                "subject",
                "license_type",
                "region_code",
                "special_topic",
                "practice_mode",
                "last_question_id",
                "last_index",
                "total_count",
                "answered_count",
                "correct_count",
                "create_time",
                "update_time");

        TableInfo checkinInfo = TableInfoHelper.initTableInfo(assistant, BizStudyCheckin.class);
        assertThat(checkinInfo.getTableName()).isEqualTo("biz_study_checkin");
        assertThat(checkinInfo.getKeyColumn()).isEqualTo("id");
        Set<String> checkinCols = checkinInfo.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .collect(Collectors.toSet());
        assertThat(checkinCols).containsExactlyInAnyOrder(
                "user_id",
                "checkin_date",
                "questions_count",
                "correct_count",
                "study_minutes",
                "audio_minutes",
                "sim_count",
                "create_time",
                "update_time");
    }

    private static BizQuestion question(
            Long id, int subject, String title, String licenseTypes, String regionCode, String specialTopic) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setTitle(title);
        q.setOptionA("A");
        q.setOptionB("B");
        q.setAnswer("A");
        q.setAnalysis("解析文本");
        q.setChapter("安全法规");
        q.setLicenseTypes(licenseTypes);
        q.setRegionCode(regionCode);
        q.setSpecialTopic(specialTopic);
        return q;
    }

    private static BizStudyCheckin checkinRow(LocalDate date, int qCount, int cCount, int minutes) {
        BizStudyCheckin c = new BizStudyCheckin();
        c.setUserId(88L);
        c.setCheckinDate(date);
        c.setQuestionsCount(qCount);
        c.setCorrectCount(cCount);
        c.setStudyMinutes(minutes);
        c.setAudioMinutes(0);
        c.setSimCount(0);
        return c;
    }
}
