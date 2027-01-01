package com.jiakao.ydt.studyplus;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.controller.QuestionController;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.service.QuestionSimilarityService;
import com.jiakao.ydt.examai.service.SmartDrillAssembler;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.QuestionBatchImportRequest;
import com.jiakao.ydt.studyplus.dto.SeedBuiltinResultVO;
import com.jiakao.ydt.studyplus.service.MultiLicenseQuestionSeedService;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.annotation.Caching;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MultiLicenseFilteringAndMockExamTest {

    @Test
    void normalizesLicenseTokensRegionAndSpecialTopicAndRejectsInvalidInputs() {
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter(null)).isEqualTo("ALL");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("a1")).isEqualTo("A");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("A2")).isEqualTo("A");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("A3")).isEqualTo("A");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("b1")).isEqualTo("B");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("B2")).isEqualTo("B");
        assertThat(QuestionQueryService.normalizeLicenseTypeFilter("d")).isEqualTo("D");

        assertThat(QuestionQueryService.normalizeLicenseTypesCsv("c1, A1, A2, b2, c1")).isEqualTo("C1,A,B");
        assertThat(QuestionQueryService.normalizeLicenseTypesCsv("  ")).isNull();
        assertThat(QuestionQueryService.normalizeRegionCodeValue(" hb ")).isEqualTo("HB");
        assertThat(QuestionQueryService.normalizeRegionCodeValue("ALL")).isNull();
        assertThat(QuestionQueryService.normalizeSpecialTopicValue("traffic_sign")).isEqualTo("TRAFFIC_SIGN");
        assertThat(QuestionQueryService.normalizeSpecialTopicValue("ALL")).isNull();

        assertThatThrownBy(() -> QuestionQueryService.normalizeLicenseTypeFilter("Z9"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("准驾车型");
        assertThatThrownBy(() -> QuestionQueryService.normalizeLicenseTypesCsv("C1,".repeat(30)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("licenseTypes");
        assertThatThrownBy(() -> QuestionQueryService.normalizeRegionCodeValue("X".repeat(33)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("regionCode");
        assertThatThrownBy(() -> QuestionQueryService.normalizeSpecialTopicValue("UNKNOWN_TOPIC"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("specialTopic");
    }

    @Test
    void filtersQuestionsByLicenseRegionAndSpecialTopicWithNullBackwardsCompatibility() {
        BizQuestion legacyNull = q(1L, 1, "普通交规题", "交通法规", null, null, null);
        BizQuestion truckA = q(2L, 1, "大型客车高速限速", "客货车法规", "A,B", null, null);
        BizQuestion motoD = q(3L, 1, "摩托车头盔规定", "摩托车法规", "D,E,F", null, null);
        BizQuestion hbRegion = q(4L, 1, "武汉过江桥梁限行", "地方交规", "C1,C2", "HB", null);
        BizQuestion bjRegion = q(5L, 1, "北京公交专用道", "地方交规", "C1,C2", "BJ", null);
        BizQuestion signByField = q(6L, 1, "限速图标", "安全行车", "C1,C2,A,D", null, "TRAFFIC_SIGN");
        BizQuestion gestureByKeyword = q(7L, 1, "交警左转弯手势信号", "指挥信号", "C1,C2", null, null);

        List<BizQuestion> pool = List.of(legacyNull, truckA, motoD, hbRegion, bjRegion, signByField, gestureByKeyword);

        // C1 includes NULL license_types + explicit C1, excludes A,B / D,E,F
        assertThat(QuestionQueryService.filterInMemory(pool, "C1", "ALL", "ALL"))
                .extracting(BizQuestion::getId)
                .containsExactly(1L, 4L, 5L, 6L, 7L);

        // A1 normalizes to A and matches only explicit A token
        assertThat(QuestionQueryService.filterInMemory(pool, "A1", "ALL", "ALL"))
                .extracting(BizQuestion::getId)
                .containsExactly(2L, 6L);

        // HB excludes BJ regional questions, keeps national NULL region
        assertThat(QuestionQueryService.filterInMemory(pool, "C1", "HB", "ALL"))
                .extracting(BizQuestion::getId)
                .containsExactly(1L, 4L, 6L, 7L);

        // TRAFFIC_SIGN matches specialTopic field
        assertThat(QuestionQueryService.filterInMemory(pool, "ALL", "ALL", "TRAFFIC_SIGN"))
                .extracting(BizQuestion::getId)
                .containsExactly(6L);

        // POLICE_GESTURE matches chapter/title keyword fallback
        assertThat(QuestionQueryService.filterInMemory(pool, "ALL", "ALL", "POLICE_GESTURE"))
                .extracting(BizQuestion::getId)
                .containsExactly(7L);
    }

    @Test
    void questionControllerSupportsFilteringValidationBatchImportAndSeedBuiltin() throws Exception {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        MultiLicenseQuestionSeedService seedService = mock(MultiLicenseQuestionSeedService.class);
        StudyPlusService studyPlusService = mock(StudyPlusService.class);
        QuestionController controller = new QuestionController(
                mapper, queryService, null, null, seedService, studyPlusService);

        when(mapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10));
        assertThat(controller.page(1, 10, 1, null, null, "A2", "HB", "TRAFFIC_SIGN").getCode()).isZero();
        verify(mapper).selectPage(any(), any());

        // Create normalizes A1,B2 -> A,B and trims/uppercases regionCode
        BizQuestion createQ = q(null, 1, "客货车高速限速", "专项", " a1 , b2 ", " hb ", "traffic_sign");
        createQ.setQType(1);
        createQ.setOptionA("A");
        createQ.setOptionB("B");
        createQ.setAnswer("A");
        when(mapper.insert(any())).thenReturn(1);
        controller.create(createQ);
        ArgumentCaptor<BizQuestion> insertedCaptor = ArgumentCaptor.forClass(BizQuestion.class);
        verify(mapper).insert(insertedCaptor.capture());
        assertThat(insertedCaptor.getValue().getLicenseTypes()).isEqualTo("A,B");
        assertThat(insertedCaptor.getValue().getRegionCode()).isEqualTo("HB");
        assertThat(insertedCaptor.getValue().getSpecialTopic()).isEqualTo("TRAFFIC_SIGN");

        // Update and delete evict StudyPlusService mnemonic cache
        when(mapper.selectById(77L)).thenReturn(q(77L, 1, "待改题", "章", "C1", null, null));
        when(mapper.updateById(any())).thenReturn(1);
        when(mapper.deleteById(77L)).thenReturn(1);
        BizQuestion updateBody = validBody("修改后题干", "C1");
        controller.update(77L, updateBody);
        controller.delete(77L);
        verify(studyPlusService, times(2)).evictMnemonicCache(77L);

        // Rejects oversized licenseTypes on create without inserting
        BizQuestion invalid = q(null, 1, "非法", "专项", "C1,".repeat(30), null, null);
        invalid.setQType(1);
        invalid.setOptionA("A");
        invalid.setOptionB("B");
        invalid.setAnswer("A");
        assertThatThrownBy(() -> controller.create(invalid))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("licenseTypes");

        // JSON batch import skips duplicates by (subject, title)
        BizQuestion existingTitle = q(10L, 1, "重复题干", "章", "C1", null, null);
        when(mapper.selectList(any())).thenReturn(List.of(existingTitle));
        QuestionBatchImportRequest jsonReq = new QuestionBatchImportRequest();
        jsonReq.setFormat("JSON");
        BizQuestion dup = validBody("重复题干", "C1");
        BizQuestion fresh = validBody("全新题干", "D,E");
        jsonReq.setItems(List.of(dup, fresh));
        var jsonRes = controller.batchImport(jsonReq);
        assertThat(jsonRes.getData().getImportedCount()).isEqualTo(1);
        assertThat(jsonRes.getData().getSkippedCount()).isEqualTo(1);

        // CSV batch import handles quoted commas and BOM
        QuestionBatchImportRequest csvReq = new QuestionBatchImportRequest();
        csvReq.setFormat("CSV");
        csvReq.setCsvContent("\uFEFFsubject,qType,title,optionA,optionB,answer,licenseTypes,regionCode,specialTopic\n"
                + "1,1,\"路口遇到，应当减速\",减速,加速,A,\"D,E\",hb,TRAFFIC_SIGN\n");
        when(mapper.selectList(any())).thenReturn(List.of());
        var csvRes = controller.batchImport(csvReq);
        assertThat(csvRes.getData().getImportedCount()).isEqualTo(1);
        verify(mapper, times(3)).insert(any());

        // Seed builtin delegates
        when(seedService.seedBuiltinQuestions()).thenReturn(new SeedBuiltinResultVO(28, 8, 36));
        var seedRes = controller.seedBuiltin();
        assertThat(seedRes.getData().getInsertedCount()).isEqualTo(28);

        // Verify annotations on batchImport and seedBuiltin
        Method batchMethod = QuestionController.class.getMethod("batchImport", QuestionBatchImportRequest.class);
        assertThat(batchMethod.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(batchMethod.getAnnotation(AuditLog.class).action()).isEqualTo("QUESTION_BATCH_IMPORT");
        assertThat(batchMethod.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(batchMethod.isAnnotationPresent(Caching.class)).isTrue();

        Method seedMethod = QuestionController.class.getMethod("seedBuiltin");
        assertThat(seedMethod.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(seedMethod.getAnnotation(AuditLog.class).action()).isEqualTo("QUESTION_SEED_BUILTIN");
    }

    @Test
    void mockExamServiceFiltersByLicenseRegionTopicAndBackfillsSimulationFromGenericC1C2() {
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        BizMockExamSessionMapper sessionMapper = mock(BizMockExamSessionMapper.class);
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        when(sessionMapper.insert(any())).thenAnswer(inv -> {
            BizMockExamSession s = inv.getArgument(0);
            s.setId(99L);
            return 1;
        });

        QuestionSimilarityService similarityService = new QuestionSimilarityService(
                new AiRagProperties(), new RagProperties(), new ExamAiProperties(), queryService, null, null,
                Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC));
        SmartDrillAssembler smartDrillAssembler = new SmartDrillAssembler(
                wrongBookMapper, actionMapper, similarityService, new ExamAiProperties(),
                Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC));

        MockExamService service = new MockExamService(
                queryService, mockExamMapper, wrongBookMapper, coachMapper, studentMapper,
                sessionMapper, new ObjectMapper(), actionMapper, null, smartDrillAssembler,
                Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC));

        // Build 5 D-license questions + 96 generic C1,C2 questions + 5 A-license questions
        List<BizQuestion> pool = new ArrayList<>();
        for (long i = 1; i <= 5; i++) {
            pool.add(q(i, 1, "摩托专有题" + i, "摩托车法规", "D,E,F", null, null));
        }
        for (long i = 6; i <= 101; i++) {
            pool.add(q(i, 1, "通用交规题" + i, "道路法规", null, null, null));
        }
        for (long i = 102; i <= 106; i++) {
            pool.add(q(i, 1, "大客专有题" + i, "客货车法规", "A", null, null));
        }
        when(queryService.listBySubject(1)).thenReturn(pool);

        // 1. RANDOM for D only returns D questions
        MockStartRequest randomD = new MockStartRequest();
        randomD.setSubject(1);
        randomD.setMode("RANDOM");
        randomD.setQuestionCount(10);
        randomD.setLicenseType("D");
        MockStartResponse randomRes = service.start(100L, randomD);
        assertThat(randomRes.getQuestions()).hasSize(5);
        assertThat(randomRes.getQuestions()).allMatch(vo -> vo.getId() >= 1L && vo.getId() <= 5L);

        // 2. SIMULATION for D backfills from generic C1,C2 up to 100 and guarantees all 5 D questions included
        MockStartRequest simD = new MockStartRequest();
        simD.setSubject(1);
        simD.setMode("SIMULATION");
        simD.setLicenseType("D");
        MockStartResponse simRes = service.start(100L, simD);
        assertThat(simRes.getQuestions()).hasSize(100);
        Set<Long> simIds = simRes.getQuestions().stream().map(vo -> vo.getId()).collect(java.util.stream.Collectors.toSet());
        assertThat(simIds).contains(1L, 2L, 3L, 4L, 5L);
        assertThat(simIds).doesNotContain(102L, 103L, 104L, 105L, 106L);

        // 3. wrongBook=true with license filter throws EXAM_WRONG_BOOK_EMPTY when wrong book only has A-license question
        BizWrongBook wrongA = new BizWrongBook();
        wrongA.setUserId(100L);
        wrongA.setQuestionId(102L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wrongA));
        MockStartRequest wrongD = new MockStartRequest();
        wrongD.setSubject(1);
        wrongD.setMode("RANDOM");
        wrongD.setWrongBook(true);
        wrongD.setLicenseType("D");
        assertThatThrownBy(() -> service.start(100L, wrongD))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_WRONG_BOOK_EMPTY");

        // 4. SMART_DRILL stays strictly within D boundary
        when(wrongBookMapper.selectList(any())).thenReturn(List.of());
        MockStartRequest drillD = new MockStartRequest();
        drillD.setSubject(1);
        drillD.setMode("SMART_DRILL");
        drillD.setLicenseType("D");
        drillD.setQuestionCount(10);
        MockStartResponse drillRes = service.start(100L, drillD);
        assertThat(drillRes.getQuestions()).hasSize(5);
        assertThat(drillRes.getQuestions()).allMatch(vo -> vo.getId() >= 1L && vo.getId() <= 5L);
    }

    private static BizQuestion validBody(String title, String licenseTypes) {
        BizQuestion q = q(null, 1, title, "章节", licenseTypes, null, null);
        q.setOptionA("A");
        q.setOptionB("B");
        q.setAnswer("A");
        return q;
    }

    private static BizQuestion q(
            Long id,
            int subject,
            String title,
            String chapter,
            String licenseTypes,
            String regionCode,
            String specialTopic) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setTitle(title);
        q.setOptionA("选项A");
        q.setOptionB("选项B");
        q.setAnswer("A");
        q.setAnalysis("解析");
        q.setChapter(chapter);
        q.setLicenseTypes(licenseTypes);
        q.setRegionCode(regionCode);
        q.setSpecialTopic(specialTopic);
        return q;
    }
}
