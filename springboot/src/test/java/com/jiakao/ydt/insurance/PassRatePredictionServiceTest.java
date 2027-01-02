package com.jiakao.ydt.insurance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.insurance.dto.PassRateCalibrationVO;
import com.jiakao.ydt.insurance.dto.PassRatePredictionVO;
import com.jiakao.ydt.insurance.entity.BizPassRateSnapshot;
import com.jiakao.ydt.insurance.mapper.BizPassRateSnapshotMapper;
import com.jiakao.ydt.insurance.service.PassRatePredictionService;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.studyplus.entity.BizPracticeProgress;
import com.jiakao.ydt.studyplus.mapper.BizPracticeProgressMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PassRatePredictionServiceTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T06:00:00Z");

    private BizPassRateSnapshotMapper snapshotMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private SysUserMapper userMapper;
    private BizMockExamMapper mockExamMapper;
    private BizWrongBookMapper wrongBookMapper;
    private BizQuestionMapper questionMapper;
    private BizPracticeProgressMapper practiceProgressMapper;
    private BizTrainingMapper trainingMapper;
    private BizExamRegistrationMapper examRegistrationMapper;
    private PassRatePredictionService service;

    @BeforeAll
    static void initMybatisTables() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, BizPassRateSnapshot.class);
        TableInfoHelper.initTableInfo(assistant, BizMockExam.class);
        TableInfoHelper.initTableInfo(assistant, BizTraining.class);
        TableInfoHelper.initTableInfo(assistant, BizQuestion.class);
        TableInfoHelper.initTableInfo(assistant, BizWrongBook.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
        TableInfoHelper.initTableInfo(assistant, BizPracticeProgress.class);
    }

    @BeforeEach
    void setUp() {
        snapshotMapper = mock(BizPassRateSnapshotMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        userMapper = mock(SysUserMapper.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        wrongBookMapper = mock(BizWrongBookMapper.class);
        questionMapper = mock(BizQuestionMapper.class);
        practiceProgressMapper = mock(BizPracticeProgressMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        examRegistrationMapper = mock(BizExamRegistrationMapper.class);

        AtomicLong idGen = new AtomicLong(100L);
        doAnswer(inv -> {
            BizPassRateSnapshot s = inv.getArgument(0);
            s.setId(idGen.incrementAndGet());
            return 1;
        }).when(snapshotMapper).insert(any(BizPassRateSnapshot.class));

        service = new PassRatePredictionService(
                snapshotMapper,
                studentMapper,
                coachMapper,
                schoolMapper,
                userMapper,
                mockExamMapper,
                wrongBookMapper,
                questionMapper,
                practiceProgressMapper,
                trainingMapper,
                examRegistrationMapper,
                new ObjectMapper(),
                Clock.fixed(FIXED_NOW, SHANGHAI));
    }

    @Test
    void theoryColdStartWhenFewerThanThreeMockExamsReturnsNullRateAndExplicitNotice() {
        SysStudent student = makeStudent(10L, 1001L, 5L, 3L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(mockExamMapper.selectList(any())).thenReturn(List.of(
                mockExam(94), mockExam(90)));
        when(practiceProgressMapper.selectList(any())).thenReturn(List.of());
        when(wrongBookMapper.selectList(any())).thenReturn(List.of());

        SecurityUser stuActor = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        PassRatePredictionVO vo = service.predictMy(stuActor, "SUBJECT1");

        assertThat(vo.isColdStart()).isTrue();
        assertThat(vo.getPredictedPassRate()).isNull();
        assertThat(vo.getCiLow()).isNull();
        assertThat(vo.getCiHigh()).isNull();
        assertThat(vo.getConfidenceLevel()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(vo.getNotice()).isEqualTo("数据积累中，完成 3 次模拟考试后解锁预测");
        assertThat(vo.getDisclaimer()).isEqualTo("预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺");
        assertThat(vo.getTips()).hasSize(3);

        ArgumentCaptor<BizPassRateSnapshot> cap = ArgumentCaptor.forClass(BizPassRateSnapshot.class);
        verify(snapshotMapper).insert(cap.capture());
        assertThat(cap.getValue().getPredictedRate()).isNull();
        assertThat(cap.getValue().getConfidenceLevel()).isEqualTo("INSUFFICIENT_DATA");
    }

    @Test
    void theoryPredictionComputesWeightedRateConfidenceIntervalFactorsAndTipsWhenSamplesReady() {
        SysStudent student = makeStudent(10L, 1001L, 5L, 3L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(mockExamMapper.selectList(any())).thenReturn(List.of(
                mockExam(96), mockExam(94), mockExam(92), mockExam(91)));
        BizPracticeProgress prog = new BizPracticeProgress();
        prog.setAnsweredCount(420);
        prog.setTotalCount(500);
        when(practiceProgressMapper.selectList(any())).thenReturn(List.of(prog));

        BizWrongBook wb = new BizWrongBook();
        wb.setQuestionId(77L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wb));
        BizQuestion q = new BizQuestion();
        q.setId(77L);
        q.setSubject(1);
        q.setChapter("高速公路驾驶");
        when(questionMapper.selectList(any())).thenReturn(List.of(q));
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());

        SecurityUser stuActor = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        PassRatePredictionVO vo = service.predictMy(stuActor, "SUBJECT1");

        assertThat(vo.isColdStart()).isFalse();
        assertThat(vo.getPredictedPassRate()).isBetween(new BigDecimal("80.00"), new BigDecimal("99.00"));
        assertThat(vo.getCiLow()).isLessThan(vo.getPredictedPassRate());
        assertThat(vo.getCiHigh()).isGreaterThanOrEqualTo(vo.getPredictedPassRate());
        assertThat(vo.getRiskLevel()).isEqualTo("LOW");
        assertThat(vo.getFactors()).hasSize(5);
        assertThat(vo.getTips()).hasSize(3);
        assertThat(vo.getTips().get(0)).contains("高速公路驾驶");
        assertThat(vo.getDisclaimer()).contains("仅供参考");
    }

    @Test
    void practicalColdStartAndReadyPredictionWorkCorrectly() {
        SysStudent student = makeStudent(10L, 1001L, 5L, 3L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(trainingMapper.selectList(any())).thenReturn(List.of(makeTraining(82, "4.0")));

        SecurityUser stuActor = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        PassRatePredictionVO cold = service.predictMy(stuActor, "SUBJECT2");
        assertThat(cold.isColdStart()).isTrue();
        assertThat(cold.getPredictedPassRate()).isNull();
        assertThat(cold.getNotice()).isEqualTo("数据积累中，完成 3 次实操培训记录后解锁预测");

        when(trainingMapper.selectList(any())).thenReturn(List.of(
                makeTraining(88, "5.0"),
                makeTraining(86, "6.0"),
                makeTraining(84, "5.0")));
        SysSchool school = new SysSchool();
        school.setId(5L);
        school.setMinHoursSubject2(new BigDecimal("16.0"));
        when(schoolMapper.selectById(5L)).thenReturn(school);
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());

        PassRatePredictionVO ready = service.predictMy(stuActor, "SUBJECT2");
        assertThat(ready.isColdStart()).isFalse();
        assertThat(ready.getPredictedPassRate()).isNotNull();
        assertThat(ready.getTips()).hasSize(3);
    }

    @Test
    void rbacStrictlyEnforcesCoachOwnershipViaSysCoachUserIdLookup() {
        SysStudent student = makeStudent(10L, 1001L, 5L, 33L);
        when(studentMapper.selectById(10L)).thenReturn(student);

        // Coach whose SysCoach.id = 33 (NOT userId 33) can access
        SysCoach ownCoach = new SysCoach();
        ownCoach.setId(33L);
        ownCoach.setUserId(999L);
        when(coachMapper.selectOne(any())).thenReturn(ownCoach);
        when(trainingMapper.selectList(any())).thenReturn(List.of());
        SecurityUser coachActor = new SecurityUser(999L, "coach999", "", Roles.COACH, 5L, true);

        PassRatePredictionVO ok = service.predictForStudent(coachActor, 10L, "SUBJECT2");
        assertThat(ok.getStudentId()).isEqualTo(10L);

        // Another coach (SysCoach.id = 44) is rejected with 403
        SysCoach otherCoach = new SysCoach();
        otherCoach.setId(44L);
        otherCoach.setUserId(888L);
        when(coachMapper.selectOne(any())).thenReturn(otherCoach);
        SecurityUser otherCoachActor = new SecurityUser(888L, "coach888", "", Roles.COACH, 5L, true);

        assertThatThrownBy(() -> service.predictForStudent(otherCoachActor, 10L, "SUBJECT2"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // Another student is rejected with 403
        SecurityUser otherStudent = new SecurityUser(2002L, "stu2", "", Roles.STUDENT, 5L, true);
        assertThatThrownBy(() -> service.predictForStudent(otherStudent, 10L, "SUBJECT2"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
    }

    @Test
    void backfillUpdatesLatestNonNullSnapshotAndAdminCalibrationComputesBrierScore() {
        BizPassRateSnapshot pendingSnap = new BizPassRateSnapshot();
        pendingSnap.setId(55L);
        pendingSnap.setStudentId(10L);
        pendingSnap.setSubject("SUBJECT2");
        pendingSnap.setPredictedRate(new BigDecimal("85.00"));
        pendingSnap.setActualPassed(null);
        when(snapshotMapper.selectOne(any())).thenReturn(pendingSnap);

        service.backfillActualOutcome(10L, "SUBJECT2", "PASSED", 901L);
        assertThat(pendingSnap.getActualPassed()).isEqualTo(1);
        assertThat(pendingSnap.getExamRegId()).isEqualTo(901L);
        verify(snapshotMapper).updateById(pendingSnap);

        // Admin calibration
        BizPassRateSnapshot eval1 = new BizPassRateSnapshot();
        eval1.setSubject("SUBJECT2");
        eval1.setPredictedRate(new BigDecimal("80.00"));
        eval1.setActualPassed(1);
        eval1.setFactorsJson("{\"ciLow\":70.0,\"ciHigh\":90.0}");

        BizPassRateSnapshot eval2 = new BizPassRateSnapshot();
        eval2.setSubject("SUBJECT2");
        eval2.setPredictedRate(new BigDecimal("60.00"));
        eval2.setActualPassed(0);
        eval2.setFactorsJson("{\"ciLow\":48.0,\"ciHigh\":72.0}");

        when(snapshotMapper.selectList(any())).thenReturn(List.of(eval1, eval2));

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        PassRateCalibrationVO calib = service.getAdminCalibration(admin);
        assertThat(calib.getTotalEvaluatedSamples()).isEqualTo(2L);
        // ((0.8-1)^2 + (0.6-0)^2) / 2 = (0.04 + 0.36) / 2 = 0.2000
        assertThat(calib.getOverallBrierScore()).isEqualByComparingTo("0.2000");
        assertThat(calib.getOverallActualPassRate()).isEqualByComparingTo("50.00");
        assertThat(calib.getSubjects()).hasSize(1);

        SecurityUser stu = new SecurityUser(1001L, "stu1", "", Roles.STUDENT, 5L, true);
        assertThatThrownBy(() -> service.getAdminCalibration(stu))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
    }

    private static SysStudent makeStudent(Long id, Long userId, Long schoolId, Long coachId) {
        SysStudent st = new SysStudent();
        st.setId(id);
        st.setUserId(userId);
        st.setSchoolId(schoolId);
        st.setCoachId(coachId);
        st.setLearningStage(2);
        return st;
    }

    private static BizMockExam mockExam(int score) {
        BizMockExam e = new BizMockExam();
        e.setScore(score);
        e.setCreateTime(LocalDateTime.of(2027, 1, 1, 12, 0));
        return e;
    }

    private static BizTraining makeTraining(int score, String hours) {
        BizTraining t = new BizTraining();
        t.setScore(score);
        t.setDurationHours(new BigDecimal(hours));
        t.setTrainingDate(LocalDate.of(2027, 1, 1));
        return t;
    }
}
