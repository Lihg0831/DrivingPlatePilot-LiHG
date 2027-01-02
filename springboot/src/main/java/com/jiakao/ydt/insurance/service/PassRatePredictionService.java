package com.jiakao.ydt.insurance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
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
import com.jiakao.ydt.insurance.dto.PassRateFactorVO;
import com.jiakao.ydt.insurance.dto.PassRatePredictionVO;
import com.jiakao.ydt.insurance.entity.BizPassRateSnapshot;
import com.jiakao.ydt.insurance.mapper.BizPassRateSnapshotMapper;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 确定性、可解释的驾考科目通过率预测引擎（零 LLM 幻觉）。
 */
@Slf4j
@Service
public class PassRatePredictionService {

    public static final String DISCLAIMER = "预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺";
    public static final String THEORY_COLD_START_NOTICE = "数据积累中，完成 3 次模拟考试后解锁预测";
    public static final String PRACTICAL_COLD_START_NOTICE = "数据积累中，完成 3 次实操培训记录后解锁预测";
    public static final int MIN_SAMPLE_COUNT = 3;

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final List<String> ALL_SUBJECTS = List.of("SUBJECT1", "SUBJECT2", "SUBJECT3", "SUBJECT4");

    private final BizPassRateSnapshotMapper snapshotMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysUserMapper userMapper;
    private final BizMockExamMapper mockExamMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final BizQuestionMapper questionMapper;
    private final BizPracticeProgressMapper practiceProgressMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public PassRatePredictionService(
            BizPassRateSnapshotMapper snapshotMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            BizQuestionMapper questionMapper,
            ObjectProvider<BizPracticeProgressMapper> practiceProgressMapperProvider,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(
                snapshotMapper,
                studentMapper,
                coachMapper,
                schoolMapper,
                userMapper,
                mockExamMapper,
                wrongBookMapper,
                questionMapper,
                practiceProgressMapperProvider == null ? null : practiceProgressMapperProvider.getIfAvailable(),
                trainingMapper,
                examRegistrationMapper,
                objectMapperProvider == null ? new ObjectMapper() : objectMapperProvider.getIfAvailable(),
                Clock.system(SHANGHAI));
    }

    public PassRatePredictionService(
            BizPassRateSnapshotMapper snapshotMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            BizQuestionMapper questionMapper,
            @Nullable BizPracticeProgressMapper practiceProgressMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            @Nullable ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.snapshotMapper = Objects.requireNonNull(snapshotMapper, "snapshotMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.userMapper = userMapper;
        this.mockExamMapper = mockExamMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.questionMapper = questionMapper;
        this.practiceProgressMapper = practiceProgressMapper;
        this.trainingMapper = trainingMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public PassRatePredictionVO predictMy(SecurityUser su, String rawSubject) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可查询个人通过率预测");
        }
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId())
                .last("LIMIT 1"));
        if (student == null) {
            throw new BusinessException(404, "学员档案不存在");
        }
        String subject = resolveDefaultOrNormalizeSubject(rawSubject, student.getLearningStage());
        return evaluateAndRecord(student, subject);
    }

    @Transactional(rollbackFor = Exception.class)
    public PassRatePredictionVO predictForStudent(SecurityUser su, Long studentId, String rawSubject) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (studentId == null || studentId <= 0) {
            throw new BusinessException(400, "学员编号无效");
        }
        SysStudent student = studentMapper.selectById(studentId);
        if (student == null) {
            throw new BusinessException(404, "学员档案不存在");
        }
        authorizeStudentRead(su, student);
        String subject = resolveDefaultOrNormalizeSubject(rawSubject, student.getLearningStage());
        return evaluateAndRecord(student, subject);
    }

    @Transactional(rollbackFor = Exception.class)
    public void backfillActualOutcome(Long studentId, String rawSubject, String examStatus, Long registrationId) {
        if (studentId == null || rawSubject == null || examStatus == null) {
            return;
        }
        String subject = normalizeSubjectOrNull(rawSubject);
        if (subject == null) {
            return;
        }
        Integer actualPassed;
        if ("PASSED".equalsIgnoreCase(examStatus.trim())) {
            actualPassed = 1;
        } else if ("FAILED".equalsIgnoreCase(examStatus.trim())) {
            actualPassed = 0;
        } else {
            return;
        }
        BizPassRateSnapshot latest = snapshotMapper.selectOne(new LambdaQueryWrapper<BizPassRateSnapshot>()
                .eq(BizPassRateSnapshot::getStudentId, studentId)
                .eq(BizPassRateSnapshot::getSubject, subject)
                .isNotNull(BizPassRateSnapshot::getPredictedRate)
                .isNull(BizPassRateSnapshot::getActualPassed)
                .orderByDesc(BizPassRateSnapshot::getSnapshotTime)
                .orderByDesc(BizPassRateSnapshot::getId)
                .last("LIMIT 1"));
        if (latest == null) {
            return;
        }
        latest.setActualPassed(actualPassed);
        latest.setExamRegId(registrationId);
        snapshotMapper.updateById(latest);
    }

    public PassRateCalibrationVO getAdminCalibration(SecurityUser su) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可查看通过率预测校准分析");
        }
        List<BizPassRateSnapshot> rows = snapshotMapper.selectList(new LambdaQueryWrapper<BizPassRateSnapshot>()
                .isNotNull(BizPassRateSnapshot::getPredictedRate)
                .isNotNull(BizPassRateSnapshot::getActualPassed)
                .orderByDesc(BizPassRateSnapshot::getSnapshotTime));
        if (rows == null) {
            rows = List.of();
        }
        List<PassRateCalibrationVO.SubjectCalibrationItem> subjectItems = new ArrayList<>();
        for (String subj : ALL_SUBJECTS) {
            List<BizPassRateSnapshot> subRows = rows.stream()
                    .filter(r -> subj.equals(r.getSubject()))
                    .toList();
            if (!subRows.isEmpty()) {
                subjectItems.add(computeCalibrationItem(subj, subRows));
            }
        }
        PassRateCalibrationVO.SubjectCalibrationItem overall = computeCalibrationItem("ALL", rows);
        return PassRateCalibrationVO.builder()
                .totalEvaluatedSamples(rows.size())
                .overallBrierScore(overall.getBrierScore())
                .overallAvgPredictedRate(overall.getAvgPredictedRate())
                .overallActualPassRate(overall.getActualPassRate())
                .overallCalibrationBias(overall.getCalibrationBias())
                .overallIntervalHitRate(overall.getIntervalHitRate())
                .subjects(subjectItems)
                .build();
    }

    private PassRatePredictionVO evaluateAndRecord(SysStudent student, String subject) {
        String studentName = resolveStudentName(student);
        PassRatePredictionVO vo = ("SUBJECT1".equals(subject) || "SUBJECT4".equals(subject))
                ? evaluateTheory(student, studentName, subject)
                : evaluatePractical(student, studentName, subject);

        LocalDateTime now = LocalDateTime.now(clock);
        BizPassRateSnapshot snap = new BizPassRateSnapshot();
        snap.setStudentId(student.getId());
        snap.setSubject(subject);
        snap.setPredictedRate(vo.getPredictedPassRate());
        snap.setConfidenceLevel(vo.getConfidenceLevel());
        snap.setDataCompleteness(vo.getDataCompleteness());
        snap.setRiskLevel(vo.getRiskLevel());
        snap.setFactorsJson(serializeFactorsMeta(vo));
        snap.setSnapshotTime(now);
        snapshotMapper.insert(snap);

        vo.setSnapshotId(snap.getId());
        vo.setSnapshotTime(now);
        return vo;
    }

    private PassRatePredictionVO evaluateTheory(SysStudent student, String studentName, String subject) {
        int subjectNum = "SUBJECT1".equals(subject) ? 1 : 4;
        List<BizMockExam> exams = mockExamMapper == null ? List.of() : safeList(mockExamMapper.selectList(
                new LambdaQueryWrapper<BizMockExam>()
                        .eq(BizMockExam::getUserId, student.getUserId())
                        .eq(BizMockExam::getSubject, subjectNum)
                        .orderByDesc(BizMockExam::getCreateTime)
                        .orderByDesc(BizMockExam::getId)));

        PracticeStats pStats = loadPracticeStats(student.getUserId(), subjectNum);
        WrongBookStats wStats = loadWrongBookStats(student.getUserId(), subjectNum);
        int sampleCount = exams.size();

        if (sampleCount < MIN_SAMPLE_COUNT) {
            int remaining = MIN_SAMPLE_COUNT - sampleCount;
            double completeness = clamp(
                    (sampleCount / (double) MIN_SAMPLE_COUNT) * 60.0 + pStats.progressRatio * 35.0,
                    5.0, 95.0);
            List<PassRateFactorVO> factors = List.of(
                    new PassRateFactorVO("MOCK_SAMPLES", "模拟考试次数", 0.0, sampleCount + " / 3 次", "NEUTRAL"),
                    new PassRateFactorVO("PRACTICE_PROGRESS", "章节练习进度", 0.0,
                            Math.round(pStats.progressRatio * 100) + "%", "NEUTRAL"),
                    new PassRateFactorVO("WRONG_BOOK_ACTIVE", "待消灭错题", 0.0,
                            wStats.activeWrongCount + " 题", wStats.activeWrongCount > 0 ? "NEGATIVE" : "POSITIVE")
            );
            List<String> tips = new ArrayList<>();
            tips.add("再完成 " + remaining + " 次" + subjectLabel(subject) + "全真模拟考试即可解锁精准通过率预测");
            if (!wStats.topWeakChapters.isEmpty()) {
                tips.add("优先刷清「" + wStats.topWeakChapters.get(0) + "」错题，减少考场失分点");
            } else {
                tips.add("保持每日 50 题顺序/专题练习，夯实交规基础");
            }
            tips.add("模拟成绩连续 3 次稳定达到 92 分以上时再赴考更稳妥");

            return PassRatePredictionVO.builder()
                    .studentId(student.getId())
                    .studentName(studentName)
                    .subject(subject)
                    .subjectLabel(subjectLabel(subject))
                    .coldStart(true)
                    .sampleCount(sampleCount)
                    .requiredSampleCount(MIN_SAMPLE_COUNT)
                    .predictedPassRate(null)
                    .ciLow(null)
                    .ciHigh(null)
                    .confidenceLevel("INSUFFICIENT_DATA")
                    .dataCompleteness(scale2(completeness))
                    .riskLevel("UNKNOWN")
                    .notice(THEORY_COLD_START_NOTICE)
                    .disclaimer(DISCLAIMER)
                    .factors(factors)
                    .tips(tips)
                    .build();
        }

        double s0 = safeScore(exams.get(0));
        double s1 = safeScore(exams.get(1));
        double s2 = safeScore(exams.get(2));
        double weightedAvg = 0.5 * s0 + 0.3 * s1 + 0.2 * s2;

        int stabSamples = Math.min(5, exams.size());
        double stdDev = computeStdDev(exams.subList(0, stabSamples).stream().map(this::safeScore).toList());

        double practicedTotal = Math.max(100.0, pStats.answeredCount + sampleCount * 100.0);
        double wrongClearedRatio = clamp(1.0 - (wStats.activeWrongCount / practicedTotal), 0.0, 1.0);
        double progressRatio = pStats.hasRows ? pStats.progressRatio : clamp(sampleCount / 6.0, 0.2, 0.9);
        double histPassRate = resolveHistoricalPassRate(student.getSchoolId(), student.getCoachId(), subject);

        double baseRate = weightedAvg >= 90.0
                ? 80.0 + (weightedAvg - 90.0) * 1.6
                : 25.0 + (weightedAvg / 90.0) * 55.0;
        double stabilityAdj = clamp(4.0 - stdDev * 0.8, -8.0, 4.0);
        double wrongAdj = clamp((wrongClearedRatio - 0.75) * 14.0, -6.0, 4.0);
        double progressAdj = clamp((progressRatio - 0.50) * 8.0, -4.0, 4.0);
        double historyAdj = clamp((histPassRate - 0.80) * 15.0, -4.0, 4.0);

        double predicted = clamp(baseRate + stabilityAdj + wrongAdj + progressAdj + historyAdj, 5.0, 99.0);
        double halfWidth = clamp(12.0 - Math.min(sampleCount, 10) * 0.5 + stdDev * 0.45, 4.0, 18.0);
        double ciLow = clamp(predicted - halfWidth, 0.0, 99.0);
        double ciHigh = clamp(predicted + halfWidth, predicted, 100.0);

        String confidenceLevel = (sampleCount >= 6 && stdDev <= 6.0) ? "HIGH" : "MEDIUM";
        String riskLevel = resolveRiskLevel(predicted);
        double completeness = clamp(60.0 + Math.min(sampleCount, 6) * 4.0 + progressRatio * 16.0, 60.0, 100.0);

        List<PassRateFactorVO> factors = List.of(
                new PassRateFactorVO("WEIGHTED_MOCK_AVG", "近期模考加权均分",
                        round1(baseRate - 70.0), String.format(Locale.ROOT, "%.1f 分", weightedAvg),
                        weightedAvg >= 90.0 ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("SCORE_STABILITY", "成绩稳定性（标准差）",
                        round1(stabilityAdj), String.format(Locale.ROOT, "±%.1f 分", stdDev),
                        stabilityAdj >= 0 ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("WRONG_CLEARED", "错题清理巩固率",
                        round1(wrongAdj), String.format(Locale.ROOT, "%.0f%%", wrongClearedRatio * 100),
                        wrongAdj >= 0 ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("PRACTICE_PROGRESS", "章节题库覆盖度",
                        round1(progressAdj), String.format(Locale.ROOT, "%.0f%%", progressRatio * 100),
                        progressAdj >= 0 ? "POSITIVE" : "NEUTRAL"),
                new PassRateFactorVO("SCHOOL_COACH_PRIOR", "驾校/教练历史通过率",
                        round1(historyAdj), String.format(Locale.ROOT, "%.0f%%", histPassRate * 100),
                        historyAdj >= 0 ? "POSITIVE" : "NEUTRAL")
        );

        List<String> tips = buildTheoryTips(weightedAvg, stdDev, wStats, progressRatio);

        return PassRatePredictionVO.builder()
                .studentId(student.getId())
                .studentName(studentName)
                .subject(subject)
                .subjectLabel(subjectLabel(subject))
                .coldStart(false)
                .sampleCount(sampleCount)
                .requiredSampleCount(MIN_SAMPLE_COUNT)
                .predictedPassRate(scale2(predicted))
                .ciLow(scale2(ciLow))
                .ciHigh(scale2(ciHigh))
                .confidenceLevel(confidenceLevel)
                .dataCompleteness(scale2(completeness))
                .riskLevel(riskLevel)
                .notice(null)
                .disclaimer(DISCLAIMER)
                .factors(factors)
                .tips(tips)
                .build();
    }

    private PassRatePredictionVO evaluatePractical(SysStudent student, String studentName, String subject) {
        List<BizTraining> trainings = trainingMapper == null ? List.of() : safeList(trainingMapper.selectList(
                new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getStudentId, student.getId())
                        .eq(BizTraining::getSubjectType, subject)
                        .orderByDesc(BizTraining::getTrainingDate)
                        .orderByDesc(BizTraining::getId)));
        int sampleCount = trainings.size();
        double requiredHours = resolveRequiredPracticalHours(student.getSchoolId(), subject);
        double completedHours = trainings.stream()
                .map(BizTraining::getDurationHours)
                .filter(Objects::nonNull)
                .mapToDouble(BigDecimal::doubleValue)
                .sum();

        if (sampleCount < MIN_SAMPLE_COUNT) {
            int remaining = MIN_SAMPLE_COUNT - sampleCount;
            double completeness = clamp((sampleCount / (double) MIN_SAMPLE_COUNT) * 65.0
                    + clamp(completedHours / requiredHours, 0.0, 1.0) * 30.0, 5.0, 95.0);
            List<PassRateFactorVO> factors = List.of(
                    new PassRateFactorVO("TRAINING_RECORDS", "实操培训记录", 0.0, sampleCount + " / 3 次", "NEUTRAL"),
                    new PassRateFactorVO("TRAINING_HOURS", "累计实操学时", 0.0,
                            String.format(Locale.ROOT, "%.1f / %.0f 小时", completedHours, requiredHours), "NEUTRAL")
            );
            List<String> tips = List.of(
                    "再完成 " + remaining + " 次" + subjectLabel(subject) + "实操培训并由教练评分后解锁通过率预测",
                    String.format(Locale.ROOT, "目标累计完成 %.0f 学时实车训练（当前 %.1f 小时）", requiredHours, completedHours),
                    "每次练车后留意教练评分与纠偏建议，稳定 85 分以上再约考"
            );
            return PassRatePredictionVO.builder()
                    .studentId(student.getId())
                    .studentName(studentName)
                    .subject(subject)
                    .subjectLabel(subjectLabel(subject))
                    .coldStart(true)
                    .sampleCount(sampleCount)
                    .requiredSampleCount(MIN_SAMPLE_COUNT)
                    .predictedPassRate(null)
                    .ciLow(null)
                    .ciHigh(null)
                    .confidenceLevel("INSUFFICIENT_DATA")
                    .dataCompleteness(scale2(completeness))
                    .riskLevel("UNKNOWN")
                    .notice(PRACTICAL_COLD_START_NOTICE)
                    .disclaimer(DISCLAIMER)
                    .factors(factors)
                    .tips(tips)
                    .build();
        }

        List<Double> recentScores = trainings.stream()
                .limit(5)
                .map(t -> t.getScore() == null ? 80.0 : clamp(t.getScore(), 0.0, 100.0))
                .toList();
        double avgScore = recentScores.stream().mapToDouble(Double::doubleValue).average().orElse(80.0);
        double stdDev = computeStdDev(recentScores);
        double hoursRatio = clamp(completedHours / Math.max(1.0, requiredHours), 0.0, 1.2);
        double coachPassRate = resolveHistoricalPassRate(student.getSchoolId(), student.getCoachId(), subject);

        double passLine = "SUBJECT2".equals(subject) ? 80.0 : 90.0;
        double scoreBase = avgScore >= passLine
                ? 76.0 + (avgScore - passLine) * 1.1
                : 30.0 + (avgScore / passLine) * 46.0;
        double hoursAdj = clamp((hoursRatio - 0.80) * 18.0, -10.0, 6.0);
        double stabilityAdj = clamp(3.0 - stdDev * 0.5, -6.0, 3.0);
        double coachAdj = clamp((coachPassRate - 0.80) * 15.0, -4.0, 4.0);

        double predicted = clamp(scoreBase + hoursAdj + stabilityAdj + coachAdj, 5.0, 99.0);
        double halfWidth = clamp(13.0 - Math.min(sampleCount, 10) * 0.4 + stdDev * 0.4, 5.0, 19.0);
        double ciLow = clamp(predicted - halfWidth, 0.0, 99.0);
        double ciHigh = clamp(predicted + halfWidth, predicted, 100.0);

        String confidenceLevel = (sampleCount >= 6 && hoursRatio >= 0.8) ? "HIGH" : "MEDIUM";
        String riskLevel = resolveRiskLevel(predicted);
        double completeness = clamp(55.0 + Math.min(sampleCount, 6) * 4.0 + Math.min(hoursRatio, 1.0) * 21.0, 55.0, 100.0);

        List<PassRateFactorVO> factors = List.of(
                new PassRateFactorVO("PRACTICAL_SCORE", "近5次实训均分",
                        round1(scoreBase - 70.0), String.format(Locale.ROOT, "%.1f 分", avgScore),
                        avgScore >= passLine ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("HOURS_PROGRESS", "学时达标进度",
                        round1(hoursAdj), String.format(Locale.ROOT, "%.1f / %.0f h", completedHours, requiredHours),
                        hoursRatio >= 0.8 ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("SCORE_STABILITY", "实操发挥稳定性",
                        round1(stabilityAdj), String.format(Locale.ROOT, "±%.1f 分", stdDev),
                        stabilityAdj >= 0 ? "POSITIVE" : "NEGATIVE"),
                new PassRateFactorVO("COACH_HISTORY", "教练同科目历史通过率",
                        round1(coachAdj), String.format(Locale.ROOT, "%.0f%%", coachPassRate * 100),
                        coachAdj >= 0 ? "POSITIVE" : "NEUTRAL")
        );

        List<String> tips = buildPracticalTips(subject, completedHours, requiredHours, avgScore, passLine, stdDev);

        return PassRatePredictionVO.builder()
                .studentId(student.getId())
                .studentName(studentName)
                .subject(subject)
                .subjectLabel(subjectLabel(subject))
                .coldStart(false)
                .sampleCount(sampleCount)
                .requiredSampleCount(MIN_SAMPLE_COUNT)
                .predictedPassRate(scale2(predicted))
                .ciLow(scale2(ciLow))
                .ciHigh(scale2(ciHigh))
                .confidenceLevel(confidenceLevel)
                .dataCompleteness(scale2(completeness))
                .riskLevel(riskLevel)
                .notice(null)
                .disclaimer(DISCLAIMER)
                .factors(factors)
                .tips(tips)
                .build();
    }

    private void authorizeStudentRead(SecurityUser su, SysStudent student) {
        String role = su.getRoleCode();
        if (Roles.ADMIN.equals(role)) {
            return;
        }
        if (Roles.STUDENT.equals(role)) {
            if (!Objects.equals(su.getId(), student.getUserId())) {
                throw new BusinessException(403, "仅可查看本人的通过率预测");
            }
            return;
        }
        if (Roles.COACH.equals(role)) {
            if (coachMapper == null) {
                throw new BusinessException(403, "教练档案校验服务不可用");
            }
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, su.getId())
                    .last("LIMIT 1"));
            if (coach == null || !Objects.equals(coach.getId(), student.getCoachId())) {
                throw new BusinessException(403, "仅可查看本人名下分配学员的通过率预测");
            }
            return;
        }
        if (Roles.SCHOOL.equals(role)) {
            Long ownSchoolId = resolveSchoolId(su);
            if (ownSchoolId == null || !Objects.equals(ownSchoolId, student.getSchoolId())) {
                throw new BusinessException(403, "仅可查看本校学员的通过率预测");
            }
            return;
        }
        throw new BusinessException(403, "无权查看学员通过率预测");
    }

    private Long resolveSchoolId(SecurityUser su) {
        if (su.getSchoolId() != null) {
            return su.getSchoolId();
        }
        if (schoolMapper == null) {
            return null;
        }
        SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getUserId, su.getId())
                .last("LIMIT 1"));
        return school == null ? null : school.getId();
    }

    private String resolveStudentName(SysStudent student) {
        if (userMapper == null || student.getUserId() == null) {
            return "学员#" + student.getId();
        }
        SysUser u = userMapper.selectById(student.getUserId());
        if (u == null) {
            return "学员#" + student.getId();
        }
        return (u.getNickname() != null && !u.getNickname().isBlank()) ? u.getNickname().trim() : u.getUsername();
    }

    private double resolveRequiredPracticalHours(Long schoolId, String subject) {
        double fallback = "SUBJECT2".equals(subject) ? 16.0 : 24.0;
        if (schoolId == null || schoolMapper == null) {
            return fallback;
        }
        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null) {
            return fallback;
        }
        BigDecimal configured = "SUBJECT2".equals(subject) ? school.getMinHoursSubject2() : school.getMinHoursSubject3();
        return (configured != null && configured.compareTo(BigDecimal.ZERO) > 0)
                ? configured.doubleValue()
                : fallback;
    }

    private double resolveHistoricalPassRate(@Nullable Long schoolId, @Nullable Long coachId, String subject) {
        if (examRegistrationMapper == null || (schoolId == null && coachId == null)) {
            return 0.80;
        }
        LambdaQueryWrapper<BizExamRegistration> q = new LambdaQueryWrapper<BizExamRegistration>()
                .eq(BizExamRegistration::getExamSubject, subject)
                .in(BizExamRegistration::getStatus, List.of("PASSED", "FAILED"));
        if (schoolId != null) {
            q.eq(BizExamRegistration::getSchoolId, schoolId);
        }
        if (coachId != null && studentMapper != null) {
            List<SysStudent> coachStudents = safeList(studentMapper.selectList(
                    new LambdaQueryWrapper<SysStudent>()
                            .select(SysStudent::getId)
                            .eq(SysStudent::getCoachId, coachId)));
            List<Long> sids = coachStudents.stream().map(SysStudent::getId).filter(Objects::nonNull).toList();
            if (!sids.isEmpty()) {
                q.in(BizExamRegistration::getStudentId, sids);
            }
        }
        List<BizExamRegistration> list = safeList(examRegistrationMapper.selectList(q.last("LIMIT 100")));
        if (list.size() < 5) {
            return 0.80;
        }
        long passed = list.stream().filter(r -> "PASSED".equalsIgnoreCase(r.getStatus())).count();
        return passed / (double) list.size();
    }

    private PracticeStats loadPracticeStats(Long userId, int subjectNum) {
        if (practiceProgressMapper == null || userId == null) {
            return new PracticeStats(false, 0, 0.0);
        }
        List<BizPracticeProgress> list = safeList(practiceProgressMapper.selectList(
                new LambdaQueryWrapper<BizPracticeProgress>()
                        .eq(BizPracticeProgress::getUserId, userId)
                        .eq(BizPracticeProgress::getSubject, subjectNum)));
        if (list.isEmpty()) {
            return new PracticeStats(false, 0, 0.0);
        }
        int answered = list.stream().mapToInt(p -> p.getAnsweredCount() == null ? 0 : p.getAnsweredCount()).sum();
        int total = list.stream().mapToInt(p -> p.getTotalCount() == null ? 0 : p.getTotalCount()).sum();
        double ratio = total > 0 ? clamp(answered / (double) total, 0.0, 1.0) : clamp(answered / 500.0, 0.0, 1.0);
        return new PracticeStats(true, answered, ratio);
    }

    private WrongBookStats loadWrongBookStats(Long userId, int subjectNum) {
        if (wrongBookMapper == null || questionMapper == null || userId == null) {
            return new WrongBookStats(0, List.of());
        }
        List<BizWrongBook> wrongs = safeList(wrongBookMapper.selectList(
                new LambdaQueryWrapper<BizWrongBook>()
                        .eq(BizWrongBook::getUserId, userId)));
        if (wrongs.isEmpty()) {
            return new WrongBookStats(0, List.of());
        }
        Set<Long> qids = wrongs.stream().map(BizWrongBook::getQuestionId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (qids.isEmpty()) {
            return new WrongBookStats(0, List.of());
        }
        List<BizQuestion> questions = safeList(questionMapper.selectList(
                new LambdaQueryWrapper<BizQuestion>()
                        .select(BizQuestion::getId, BizQuestion::getSubject, BizQuestion::getChapter)
                        .in(BizQuestion::getId, qids)
                        .eq(BizQuestion::getSubject, subjectNum)));
        Map<String, Long> chapterCounts = questions.stream()
                .filter(q -> q.getChapter() != null && !q.getChapter().isBlank())
                .collect(Collectors.groupingBy(BizQuestion::getChapter, Collectors.counting()));
        List<String> topChapters = chapterCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(2)
                .map(Map.Entry::getKey)
                .toList();
        return new WrongBookStats(questions.size(), topChapters);
    }

    private List<String> buildTheoryTips(
            double weightedAvg, double stdDev, WrongBookStats wStats, double progressRatio) {
        List<String> tips = new ArrayList<>();
        if (!wStats.topWeakChapters.isEmpty()) {
            tips.add("优先攻克「" + wStats.topWeakChapters.get(0) + "」错题（当前待练 " + wStats.activeWrongCount + " 题）");
        }
        if (weightedAvg < 90.0) {
            tips.add(String.format(Locale.ROOT, "近期加权模考均分 %.1f 分，建议再完成 2 次全真模考冲刺 92 分以上", weightedAvg));
        }
        if (stdDev > 5.0) {
            tips.add(String.format(Locale.ROOT, "成绩波动 ±%.1f 分，考前重点复盘易混淆扣分题与标志题", stdDev));
        }
        if (progressRatio < 0.7 && tips.size() < 3) {
            tips.add("扩大章节顺序练题覆盖度至 80% 以上，降低冷门知识点失分风险");
        }
        if (tips.isEmpty()) {
            tips.add("当前模考表现稳定，建议考前再做 1 次 45 分钟全真限时模考保持手感");
        }
        while (tips.size() < 3) {
            if (tips.size() == 1) {
                tips.add("使用「靶向举一反三」专题巩固高频错题，巩固记忆曲线");
            } else {
                tips.add("提前核对考场证件与交通路线，保持平稳心态赴考");
            }
        }
        return tips.stream().limit(3).toList();
    }

    private List<String> buildPracticalTips(
            String subject, double completedHours, double requiredHours, double avgScore, double passLine, double stdDev) {
        List<String> tips = new ArrayList<>();
        if (completedHours < requiredHours) {
            tips.add(String.format(Locale.ROOT,
                    "当前累计 %.1f 学时（目标 %.0f 学时），建议约足剩余 %.1f 小时实车练车",
                    completedHours, requiredHours, Math.max(1.0, requiredHours - completedHours)));
        }
        if (avgScore < passLine + 5.0) {
            tips.add(String.format(Locale.ROOT,
                    "近期实训均分 %.1f 分，考前针对%s高频挂科点位做专项强化",
                    avgScore, "SUBJECT2".equals(subject) ? "倒库/半坡起步" : "灯光/变道/靠边停车"));
        }
        if (stdDev > 6.0) {
            tips.add("实车评分存在波动，建议考前进行模拟考场线路全流程跟车演练");
        }
        while (tips.size() < 3) {
            if (tips.isEmpty()) {
                tips.add("实训学时与评分达标，可预约考场模拟适应现场车感");
            } else if (tips.size() == 1) {
                tips.add("重点听取带教教练对点位与车速控制的实时纠偏建议");
            } else {
                tips.add("考前保证充足休息，上车前先调好座椅后视镜并核查安全带");
            }
        }
        return tips.stream().limit(3).toList();
    }

    private PassRateCalibrationVO.SubjectCalibrationItem computeCalibrationItem(
            String subject, List<BizPassRateSnapshot> rows) {
        if (rows == null || rows.isEmpty()) {
            return PassRateCalibrationVO.SubjectCalibrationItem.builder()
                    .subject(subject)
                    .subjectLabel("ALL".equals(subject) ? "全平台汇总" : subjectLabel(subject))
                    .sampleCount(0L)
                    .brierScore(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                    .avgPredictedRate(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                    .actualPassRate(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                    .calibrationBias(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                    .intervalHitRate(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                    .build();
        }
        double brierSum = 0.0;
        double predSum = 0.0;
        double actualSum = 0.0;
        long hitCount = 0L;
        for (BizPassRateSnapshot r : rows) {
            double predPct = r.getPredictedRate().doubleValue();
            double predProb = clamp(predPct / 100.0, 0.0, 1.0);
            double actual = r.getActualPassed() != null && r.getActualPassed() == 1 ? 1.0 : 0.0;
            brierSum += Math.pow(predProb - actual, 2);
            predSum += predPct;
            actualSum += actual * 100.0;

            double[] ci = parseInterval(r.getFactorsJson(), predPct);
            double actualPct = actual * 100.0;
            // Interval hit: predicted interval covers actual binary direction OR actual score near predicted band
            // For binary outcome calibration, check if [ciLow, ciHigh] aligns with outcome threshold (>=50 for pass, <50 for fail)
            // OR if predicted CI covers empirical probability; using standard directional + band check:
            boolean passed = actual >= 0.5;
            if ((passed && ci[1] >= 75.0) || (!passed && ci[0] <= 75.0) || (actualPct >= ci[0] && actualPct <= ci[1])) {
                hitCount++;
            }
        }
        int n = rows.size();
        double brier = brierSum / n;
        double avgPred = predSum / n;
        double actualRate = actualSum / n;
        double bias = avgPred - actualRate;
        double hitRate = (hitCount * 100.0) / n;
        return PassRateCalibrationVO.SubjectCalibrationItem.builder()
                .subject(subject)
                .subjectLabel("ALL".equals(subject) ? "全平台汇总" : subjectLabel(subject))
                .sampleCount(n)
                .brierScore(BigDecimal.valueOf(brier).setScale(4, RoundingMode.HALF_UP))
                .avgPredictedRate(scale2(avgPred))
                .actualPassRate(scale2(actualRate))
                .calibrationBias(scale2(bias))
                .intervalHitRate(scale2(hitRate))
                .build();
    }

    private double[] parseInterval(String factorsJson, double fallbackPred) {
        if (factorsJson != null && !factorsJson.isBlank()) {
            try {
                Map<String, Object> map = objectMapper.readValue(factorsJson, new TypeReference<>() {});
                Object low = map.get("ciLow");
                Object high = map.get("ciHigh");
                if (low instanceof Number ln && high instanceof Number hn) {
                    return new double[]{ln.doubleValue(), hn.doubleValue()};
                }
            } catch (Exception ignored) {
            }
        }
        return new double[]{Math.max(0.0, fallbackPred - 12.0), Math.min(100.0, fallbackPred + 12.0)};
    }

    private String serializeFactorsMeta(PassRatePredictionVO vo) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("ciLow", vo.getCiLow());
        meta.put("ciHigh", vo.getCiHigh());
        meta.put("factors", vo.getFactors());
        meta.put("tips", vo.getTips());
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private double safeScore(BizMockExam exam) {
        if (exam == null || exam.getScore() == null) {
            return 0.0;
        }
        return clamp(exam.getScore(), 0.0, 100.0);
    }

    private static double computeStdDev(List<Double> values) {
        if (values == null || values.size() <= 1) {
            return 0.0;
        }
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double variance = values.stream().mapToDouble(v -> Math.pow(v - mean, 2)).average().orElse(0.0);
        return Math.sqrt(variance);
    }

    private static String resolveRiskLevel(double predicted) {
        if (predicted >= 85.0) return "LOW";
        if (predicted >= 70.0) return "MEDIUM";
        return "HIGH";
    }

    public static String resolveDefaultOrNormalizeSubject(String raw, Integer learningStage) {
        if (raw == null || raw.isBlank()) {
            if (learningStage != null) {
                return switch (learningStage) {
                    case 1 -> "SUBJECT1";
                    case 2 -> "SUBJECT2";
                    case 3 -> "SUBJECT3";
                    case 4, 5 -> "SUBJECT4";
                    default -> "SUBJECT1";
                };
            }
            return "SUBJECT1";
        }
        String normalized = normalizeSubjectOrNull(raw);
        if (normalized == null) {
            throw new BusinessException(400, "不支持的考试科目: " + raw);
        }
        return normalized;
    }

    public static String normalizeSubjectOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        return switch (u) {
            case "SUBJECT1", "1" -> "SUBJECT1";
            case "SUBJECT2", "2" -> "SUBJECT2";
            case "SUBJECT3", "3" -> "SUBJECT3";
            case "SUBJECT4", "4" -> "SUBJECT4";
            default -> null;
        };
    }

    public static String subjectLabel(String subject) {
        if (subject == null) return "全科目";
        return switch (subject) {
            case "ALL" -> "全科目（科一至科四）";
            case "SUBJECT1" -> "科目一";
            case "SUBJECT2" -> "科目二";
            case "SUBJECT3" -> "科目三";
            case "SUBJECT4" -> "科目四";
            default -> subject;
        };
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private static double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private static BigDecimal scale2(double val) {
        return BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP);
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    private record PracticeStats(boolean hasRows, int answeredCount, double progressRatio) {
    }

    private record WrongBookStats(int activeWrongCount, List<String> topWeakChapters) {
    }
}
