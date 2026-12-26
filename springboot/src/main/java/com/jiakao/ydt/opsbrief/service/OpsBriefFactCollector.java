package com.jiakao.ydt.opsbrief.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO.BriefFactItem;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO.BriefReviewTagsVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.service.ReviewTrendService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 100% 确定性自然日两周期环比 Fact-ID 权威账本采集器（#10B）。
 *
 * <p>严格遵循统一自然日左闭右开两周期口径：
 * 本周期 {@code [startDate 00:00:00, endDate+1 00:00:00)}，
 * 上周期 {@code [startDate-days 00:00:00, startDate 00:00:00)}；
 * {@code BizMockExam} 强制列投影跳过 {@code detail_json} 且 {@code SCHOOL} 范围经 {@code sys_student}
 * 投影后按 500 批分片 {@code IN} 查询；{@code ADMIN} 平台口碑走 {@link ReviewInsightService#getPlatformInsightReadOnly()}
 * 确保 0 写库、0 LLM 副作用。</p>
 */
@Component
public class OpsBriefFactCollector {

    private static final int USER_ID_BATCH_SIZE = 500;
    private static final int MIN_VALID_ANALYSIS_LENGTH = 10;

    private final BizEnrollmentMapper enrollmentMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final BizMockExamMapper mockExamMapper;
    private final SysStudentMapper studentMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysUserMapper userMapper;
    private final BizPlatformFeedbackMapper feedbackMapper;
    private final BizQuestionMapper questionMapper;
    private final ReviewTrendService reviewTrendService;
    @Nullable
    private final ReviewInsightService reviewInsightService;

    @Autowired
    public OpsBriefFactCollector(
            BizEnrollmentMapper enrollmentMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizMockExamMapper mockExamMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            BizPlatformFeedbackMapper feedbackMapper,
            BizQuestionMapper questionMapper,
            ReviewTrendService reviewTrendService,
            ObjectProvider<ReviewInsightService> reviewInsightServiceProvider) {
        this(
                enrollmentMapper,
                appointmentMapper,
                trainingMapper,
                examRegistrationMapper,
                mockExamMapper,
                studentMapper,
                schoolMapper,
                userMapper,
                feedbackMapper,
                questionMapper,
                reviewTrendService,
                reviewInsightServiceProvider == null ? null : reviewInsightServiceProvider.getIfAvailable());
    }

    public OpsBriefFactCollector(
            BizEnrollmentMapper enrollmentMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizMockExamMapper mockExamMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            BizPlatformFeedbackMapper feedbackMapper,
            BizQuestionMapper questionMapper,
            ReviewTrendService reviewTrendService,
            @Nullable ReviewInsightService reviewInsightService) {
        this.enrollmentMapper = Objects.requireNonNull(enrollmentMapper, "enrollmentMapper");
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.trainingMapper = Objects.requireNonNull(trainingMapper, "trainingMapper");
        this.examRegistrationMapper = Objects.requireNonNull(examRegistrationMapper, "examRegistrationMapper");
        this.mockExamMapper = Objects.requireNonNull(mockExamMapper, "mockExamMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.feedbackMapper = Objects.requireNonNull(feedbackMapper, "feedbackMapper");
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.reviewTrendService = Objects.requireNonNull(reviewTrendService, "reviewTrendService");
        this.reviewInsightService = reviewInsightService;
    }

    public CollectedLedger collect(
            String scopeType,
            @Nullable Long schoolId,
            String scopeName,
            String periodType,
            LocalDateTime now) {
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        int days = OpsBriefRequest.PERIOD_MONTHLY.equals(periodType) ? 30 : 7;
        String periodLabel = OpsBriefRequest.PERIOD_MONTHLY.equals(periodType) ? "近 30 天月度经营简报" : "近 7 天周度经营简报";

        LocalDate endDate = effectiveNow.toLocalDate();
        LocalDate startDate = endDate.minusDays(days - 1L);
        LocalDate prevEndDate = startDate.minusDays(1L);
        LocalDate prevStartDate = startDate.minusDays(days);

        LocalDateTime curStartDt = startDate.atStartOfDay();
        LocalDateTime curEndExclusiveDt = endDate.plusDays(1L).atStartOfDay();
        LocalDateTime prevStartDt = prevStartDate.atStartOfDay();
        LocalDateTime prevEndExclusiveDt = curStartDt;

        boolean isAdmin = OpsBriefVO.SCOPE_ADMIN.equals(scopeType);
        Long effectiveSchoolId = isAdmin ? null : schoolId;

        List<BriefFactItem> facts = new ArrayList<>(isAdmin ? 9 : 6);
        List<MetricSignal> signals = new ArrayList<>();

        // F1: Enrollment
        F1Stats f1Cur = queryEnrollments(effectiveSchoolId, curStartDt, curEndExclusiveDt);
        F1Stats f1Prev = queryEnrollments(effectiveSchoolId, prevStartDt, prevEndExclusiveDt);
        facts.add(buildF1(f1Cur, f1Prev));
        signals.add(new MetricSignal("F1", "新增报名", f1Cur.total(), f1Prev.total(), f1Cur.pending()));

        // F2: Appointment
        F2Stats f2Cur = queryAppointments(effectiveSchoolId, curStartDt, curEndExclusiveDt);
        F2Stats f2Prev = queryAppointments(effectiveSchoolId, prevStartDt, prevEndExclusiveDt);
        facts.add(buildF2(f2Cur, f2Prev));
        signals.add(new MetricSignal("F2", "练车预约", f2Cur.total(), f2Prev.total(), f2Cur.cancelled()));

        // F3: Training
        F3Stats f3Cur = queryTrainings(effectiveSchoolId, startDate, endDate);
        F3Stats f3Prev = queryTrainings(effectiveSchoolId, prevStartDate, prevEndDate);
        facts.add(buildF3(f3Cur, f3Prev));
        signals.add(new MetricSignal("F3", "实车培训", f3Cur.count(), f3Prev.count(), 0));

        // F4: Exam Registration (by non-null createTime)
        F4Stats f4Cur = queryExamRegistrations(effectiveSchoolId, curStartDt, curEndExclusiveDt);
        F4Stats f4Prev = queryExamRegistrations(effectiveSchoolId, prevStartDt, prevEndExclusiveDt);
        facts.add(buildF4(f4Cur, f4Prev));
        signals.add(new MetricSignal("F4", "考场报考", f4Cur.total(), f4Prev.total(), f4Cur.failed()));

        // F5: Mock Exam (projected columns, skip detail_json; SCHOOL batched IN <= 500)
        F5Stats f5Cur = queryMockExams(effectiveSchoolId, curStartDt, curEndExclusiveDt);
        F5Stats f5Prev = queryMockExams(effectiveSchoolId, prevStartDt, prevEndExclusiveDt);
        facts.add(buildF5(f5Cur, f5Prev));
        signals.add(new MetricSignal("F5", "理论模考", f5Cur.count(), f5Prev.count(), 0));

        // F6: Reviews (reuse ReviewTrendService + read-only ReviewInsightService)
        AiReviewTrendVO curTrend = reviewTrendService.buildScopedTrend(
                effectiveSchoolId, scopeName, "", days, effectiveNow);
        AiReviewTrendVO prevTrend = reviewTrendService.buildScopedTrend(
                effectiveSchoolId, scopeName, "", days, prevEndDate.atTime(23, 59, 59));
        BriefReviewTagsVO reviewTags = loadReadOnlyReviewTags(isAdmin, effectiveSchoolId, curTrend);
        facts.add(buildF6(curTrend, prevTrend));
        signals.add(new MetricSignal("F6", "学员评价", curTrend.totalReviews(), prevTrend.totalReviews(), curTrend.lowStarCount()));

        // F7-F9: ADMIN only
        if (isAdmin) {
            F7Stats f7 = queryPlatformScale(curStartDt, curEndExclusiveDt, prevStartDt, prevEndExclusiveDt);
            facts.add(buildF7(f7));
            signals.add(new MetricSignal("F7", "平台活跃规模", f7.newUsersCur(), f7.newUsersPrev(), 0));

            F8Stats f8 = queryPlatformFeedbacks(curStartDt, curEndExclusiveDt, prevStartDt, prevEndExclusiveDt);
            facts.add(buildF8(f8));
            signals.add(new MetricSignal("F8", "平台反馈治理", f8.newCur(), f8.newPrev(), f8.highOpen()));

            F9Stats f9 = queryQuestionQuality();
            facts.add(buildF9(f9));
            signals.add(new MetricSignal("F9", "题库解析完备度", f9.total(), f9.total(), f9.missingAnalysis()));
        }

        String fingerprint = computeFingerprint(scopeType, effectiveSchoolId, periodType, startDate, endDate, facts, reviewTags);
        return new CollectedLedger(
                scopeType,
                scopeName,
                periodType,
                days,
                periodLabel,
                startDate,
                endDate,
                facts,
                reviewTags,
                signals,
                fingerprint);
    }

    private F1Stats queryEnrollments(@Nullable Long schoolId, LocalDateTime start, LocalDateTime endExclusive) {
        LambdaQueryWrapper<BizEnrollment> q = new LambdaQueryWrapper<BizEnrollment>()
                .select(BizEnrollment::getId, BizEnrollment::getStatus, BizEnrollment::getCreateTime)
                .ge(BizEnrollment::getCreateTime, start)
                .lt(BizEnrollment::getCreateTime, endExclusive);
        if (schoolId != null) {
            q.eq(BizEnrollment::getSchoolId, schoolId);
        }
        List<BizEnrollment> rows = safeList(enrollmentMapper.selectList(q));
        long total = 0;
        long pending = 0;
        long approved = 0;
        for (BizEnrollment e : rows) {
            if (e == null) continue;
            total++;
            if ("PENDING".equalsIgnoreCase(e.getStatus())) pending++;
            else if ("APPROVED".equalsIgnoreCase(e.getStatus())) approved++;
        }
        return new F1Stats(total, pending, approved);
    }

    private F2Stats queryAppointments(@Nullable Long schoolId, LocalDateTime start, LocalDateTime endExclusive) {
        LambdaQueryWrapper<BizAppointment> q = new LambdaQueryWrapper<BizAppointment>()
                .select(BizAppointment::getId, BizAppointment::getStatus, BizAppointment::getAppointmentTime)
                .ge(BizAppointment::getAppointmentTime, start)
                .lt(BizAppointment::getAppointmentTime, endExclusive);
        if (schoolId != null) {
            q.eq(BizAppointment::getSchoolId, schoolId);
        }
        List<BizAppointment> rows = safeList(appointmentMapper.selectList(q));
        long total = 0;
        long completedOrCheckedIn = 0;
        long cancelled = 0;
        for (BizAppointment a : rows) {
            if (a == null) continue;
            total++;
            if ("COMPLETED".equalsIgnoreCase(a.getStatus()) || "CHECKED_IN".equalsIgnoreCase(a.getStatus())) {
                completedOrCheckedIn++;
            } else if ("CANCELLED".equalsIgnoreCase(a.getStatus())) {
                cancelled++;
            }
        }
        double completionRate = total == 0 ? 0.0 : round2((completedOrCheckedIn * 100.0) / total);
        return new F2Stats(total, completedOrCheckedIn, cancelled, completionRate);
    }

    private F3Stats queryTrainings(@Nullable Long schoolId, LocalDate startDate, LocalDate endDate) {
        LambdaQueryWrapper<BizTraining> q = new LambdaQueryWrapper<BizTraining>()
                .select(BizTraining::getId, BizTraining::getDurationHours, BizTraining::getScore, BizTraining::getTrainingDate)
                .ge(BizTraining::getTrainingDate, startDate)
                .le(BizTraining::getTrainingDate, endDate);
        if (schoolId != null) {
            q.eq(BizTraining::getSchoolId, schoolId);
        }
        List<BizTraining> rows = safeList(trainingMapper.selectList(q));
        long count = 0;
        BigDecimal hours = BigDecimal.ZERO;
        long scoreSum = 0;
        long scoreCnt = 0;
        for (BizTraining t : rows) {
            if (t == null) continue;
            count++;
            if (t.getDurationHours() != null) {
                hours = hours.add(t.getDurationHours());
            }
            if (t.getScore() != null) {
                scoreSum += t.getScore();
                scoreCnt++;
            }
        }
        double totalHours = hours.setScale(2, RoundingMode.HALF_UP).doubleValue();
        double avgScore = scoreCnt == 0 ? 0.0 : round2((double) scoreSum / scoreCnt);
        return new F3Stats(count, totalHours, avgScore, scoreCnt > 0);
    }

    private F4Stats queryExamRegistrations(@Nullable Long schoolId, LocalDateTime start, LocalDateTime endExclusive) {
        LambdaQueryWrapper<BizExamRegistration> q = new LambdaQueryWrapper<BizExamRegistration>()
                .select(BizExamRegistration::getId, BizExamRegistration::getStatus, BizExamRegistration::getCreateTime)
                .ge(BizExamRegistration::getCreateTime, start)
                .lt(BizExamRegistration::getCreateTime, endExclusive);
        if (schoolId != null) {
            q.eq(BizExamRegistration::getSchoolId, schoolId);
        }
        List<BizExamRegistration> rows = safeList(examRegistrationMapper.selectList(q));
        long total = 0;
        long passed = 0;
        long failed = 0;
        for (BizExamRegistration r : rows) {
            if (r == null) continue;
            total++;
            if ("PASSED".equalsIgnoreCase(r.getStatus())) passed++;
            else if ("FAILED".equalsIgnoreCase(r.getStatus())) failed++;
        }
        long graded = passed + failed;
        double passRate = graded == 0 ? 0.0 : round2((passed * 100.0) / graded);
        return new F4Stats(total, passed, failed, graded, passRate);
    }

    private F5Stats queryMockExams(@Nullable Long schoolId, LocalDateTime start, LocalDateTime endExclusive) {
        List<BizMockExam> exams;
        if (schoolId == null) {
            exams = safeList(mockExamMapper.selectList(
                    new LambdaQueryWrapper<BizMockExam>()
                            .select(BizMockExam::getScore, BizMockExam::getCreateTime)
                            .ge(BizMockExam::getCreateTime, start)
                            .lt(BizMockExam::getCreateTime, endExclusive)));
        } else {
            List<SysStudent> students = safeList(studentMapper.selectList(
                    new LambdaQueryWrapper<SysStudent>()
                            .select(SysStudent::getUserId)
                            .eq(SysStudent::getSchoolId, schoolId)));
            Set<Long> uniqueUserIds = new LinkedHashSet<>();
            for (SysStudent st : students) {
                if (st != null && st.getUserId() != null) {
                    uniqueUserIds.add(st.getUserId());
                }
            }
            if (uniqueUserIds.isEmpty()) {
                return new F5Stats(0L, 0.0);
            }
            List<Long> allIds = new ArrayList<>(uniqueUserIds);
            exams = new ArrayList<>();
            for (int from = 0; from < allIds.size(); from += USER_ID_BATCH_SIZE) {
                int to = Math.min(allIds.size(), from + USER_ID_BATCH_SIZE);
                List<Long> batch = allIds.subList(from, to);
                exams.addAll(safeList(mockExamMapper.selectList(
                        new LambdaQueryWrapper<BizMockExam>()
                                .select(BizMockExam::getScore, BizMockExam::getCreateTime)
                                .in(BizMockExam::getUserId, batch)
                                .ge(BizMockExam::getCreateTime, start)
                                .lt(BizMockExam::getCreateTime, endExclusive))));
            }
        }
        long count = 0;
        long scoreSum = 0;
        long scoreCnt = 0;
        for (BizMockExam e : exams) {
            if (e == null) continue;
            count++;
            if (e.getScore() != null) {
                scoreSum += e.getScore();
                scoreCnt++;
            }
        }
        double avgScore = scoreCnt == 0 ? 0.0 : round2((double) scoreSum / scoreCnt);
        return new F5Stats(count, avgScore);
    }

    private BriefReviewTagsVO loadReadOnlyReviewTags(
            boolean isAdmin,
            @Nullable Long schoolId,
            AiReviewTrendVO curTrend) {
        ReviewInsightVO insight = null;
        if (reviewInsightService != null) {
            try {
                if (isAdmin) {
                    insight = reviewInsightService.getPlatformInsightReadOnly();
                } else if (schoolId != null && schoolId > 0) {
                    Map<Long, ReviewInsightVO> batch = reviewInsightService.getPublicBatch("SCHOOL", List.of(schoolId));
                    insight = batch == null ? null : batch.get(schoolId);
                }
            } catch (RuntimeException ignored) {
                insight = null;
            }
        }
        boolean hasMeaningfulInsight = insight != null
                && (!ReviewInsightVO.STATUS_EMPTY.equalsIgnoreCase(insight.status())
                        || curTrend.totalReviews() == 0);
        if (hasMeaningfulInsight) {
            List<String> pros = insight.pros().stream().map(InsightTagVO::label).limit(4).toList();
            List<String> cons = insight.cons().stream().map(InsightTagVO::label).limit(4).toList();
            return new BriefReviewTagsVO(
                    round2(insight.avgStars()),
                    insight.reviewCount(),
                    pros,
                    cons,
                    insight.summaryText() == null ? "" : insight.summaryText());
        }
        double fallbackStars = curTrend.totalReviews() == 0
                ? 0.0
                : round2((curTrend.avgSchoolStars() + curTrend.avgCoachStars()) / 2.0);
        return new BriefReviewTagsVO(fallbackStars, (int) Math.min(Integer.MAX_VALUE, curTrend.totalReviews()),
                List.of(), List.of(), curTrend.totalReviews() == 0 ? "本周期暂无学员文字评价" : "本周期共收到 " + curTrend.totalReviews() + " 条评价");
    }

    private F7Stats queryPlatformScale(
            LocalDateTime curStart,
            LocalDateTime curEndExclusive,
            LocalDateTime prevStart,
            LocalDateTime prevEndExclusive) {
        long activeSchools = safeCount(schoolMapper.selectCount(
                new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getStatus, 1)));
        long enabledUsers = safeCount(userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getStatus, 1)));
        long newUsersCur = safeCount(userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>()
                        .ge(SysUser::getCreateTime, curStart)
                        .lt(SysUser::getCreateTime, curEndExclusive)));
        long newUsersPrev = safeCount(userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>()
                        .ge(SysUser::getCreateTime, prevStart)
                        .lt(SysUser::getCreateTime, prevEndExclusive)));
        return new F7Stats(activeSchools, enabledUsers, newUsersCur, newUsersPrev);
    }

    private F8Stats queryPlatformFeedbacks(
            LocalDateTime curStart,
            LocalDateTime curEndExclusive,
            LocalDateTime prevStart,
            LocalDateTime prevEndExclusive) {
        long newCur = safeCount(feedbackMapper.selectCount(
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .ge(BizPlatformFeedback::getCreateTime, curStart)
                        .lt(BizPlatformFeedback::getCreateTime, curEndExclusive)));
        long newPrev = safeCount(feedbackMapper.selectCount(
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .ge(BizPlatformFeedback::getCreateTime, prevStart)
                        .lt(BizPlatformFeedback::getCreateTime, prevEndExclusive)));
        List<BizPlatformFeedback> openRows = safeList(feedbackMapper.selectList(
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .select(BizPlatformFeedback::getId,
                                BizPlatformFeedback::getStatus,
                                BizPlatformFeedback::getUrgency,
                                BizPlatformFeedback::getAiUrgency)
                        .ne(BizPlatformFeedback::getStatus, PlatformFeedbackService.STATUS_RESOLVED)));
        long openTotal = 0;
        long highOpen = 0;
        for (BizPlatformFeedback fb : openRows) {
            if (fb == null) continue;
            openTotal++;
            String aiUrgency = fb.getAiUrgency();
            if (aiUrgency != null && !aiUrgency.isBlank()) {
                if (FeedbackAiTriageVO.URGENCY_HIGH.equalsIgnoreCase(aiUrgency)
                        || FeedbackAiTriageVO.URGENCY_CRITICAL.equalsIgnoreCase(aiUrgency)) {
                    highOpen++;
                }
            } else if ("URGENT".equalsIgnoreCase(fb.getUrgency())) {
                highOpen++;
            }
        }
        return new F8Stats(newCur, newPrev, openTotal, highOpen);
    }

    private F9Stats queryQuestionQuality() {
        List<BizQuestion> rows = safeList(questionMapper.selectList(
                new LambdaQueryWrapper<BizQuestion>()
                        .select(BizQuestion::getId, BizQuestion::getAnalysis)));
        long total = 0;
        long missing = 0;
        for (BizQuestion q : rows) {
            if (q == null) continue;
            total++;
            int len = q.getAnalysis() == null ? 0 : q.getAnalysis().trim().length();
            if (len < MIN_VALID_ANALYSIS_LENGTH) {
                missing++;
            }
        }
        double completeRate = total == 0 ? 100.0 : round2(((total - missing) * 100.0) / total);
        return new F9Stats(total, missing, completeRate);
    }

    private static BriefFactItem buildF1(F1Stats cur, F1Stats prev) {
        DeltaInfo delta = countDelta(cur.total(), prev.total());
        String detail = "待审核 " + cur.pending() + " 人，已通过 " + cur.approved() + " 人";
        return new BriefFactItem("F1", "新增报名", cur.total() + " 人", prev.total() + " 人",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF2(F2Stats cur, F2Stats prev) {
        DeltaInfo delta = countDelta(cur.total(), prev.total());
        String detail = "完成/签到 " + cur.completedOrCheckedIn() + " 次（履约率 " + fmt2(cur.completionRate())
                + "%），取消 " + cur.cancelled() + " 次";
        return new BriefFactItem("F2", "练车预约", cur.total() + " 次", prev.total() + " 次",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF3(F3Stats cur, F3Stats prev) {
        DeltaInfo delta = countDelta(cur.count(), prev.count());
        String scoreText = cur.hasScores() ? "平均评分 " + fmt2(cur.avgScore()) + " 分" : "暂无评分";
        String detail = "累计学时 " + fmt2(cur.totalHours()) + " 小时，" + scoreText;
        return new BriefFactItem("F3", "实车培训", cur.count() + " 次", prev.count() + " 次",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF4(F4Stats cur, F4Stats prev) {
        DeltaInfo delta = countDelta(cur.total(), prev.total());
        String passText = cur.graded() == 0
                ? "暂无成绩"
                : "通过 " + cur.passed() + " / 未过 " + cur.failed() + "（通过率 " + fmt2(cur.passRate()) + "%）";
        return new BriefFactItem("F4", "考场报考", cur.total() + " 人次", prev.total() + " 人次",
                delta.text(), delta.trend(), passText);
    }

    private static BriefFactItem buildF5(F5Stats cur, F5Stats prev) {
        DeltaInfo delta = countDelta(cur.count(), prev.count());
        String detail = cur.count() == 0 ? "本周期暂无理论模考记录" : "平均得分 " + fmt2(cur.avgScore()) + " 分";
        return new BriefFactItem("F5", "理论模考", cur.count() + " 次", prev.count() + " 次",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF6(AiReviewTrendVO cur, AiReviewTrendVO prev) {
        DeltaInfo delta = countDelta(cur.totalReviews(), prev.totalReviews());
        double curStars = cur.totalReviews() == 0 ? 0.0 : round2((cur.avgSchoolStars() + cur.avgCoachStars()) / 2.0);
        String detail = cur.totalReviews() == 0
                ? "本周期暂无新增评价"
                : "综合星级 " + fmt2(curStars) + " 星，好评率 " + fmt2(cur.positiveRatePct())
                + "%，低星预警 " + cur.lowStarCount() + " 条";
        return new BriefFactItem("F6", "学员评价", cur.totalReviews() + " 条", prev.totalReviews() + " 条",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF7(F7Stats f7) {
        DeltaInfo delta = countDelta(f7.newUsersCur(), f7.newUsersPrev());
        String detail = "在营驾校 " + f7.activeSchools() + " 所，启用账号 " + f7.enabledUsers()
                + " 个，本周期新注册 " + f7.newUsersCur() + " 人";
        return new BriefFactItem("F7", "平台规模与拉新", f7.newUsersCur() + " 新注册", f7.newUsersPrev() + " 新注册",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF8(F8Stats f8) {
        DeltaInfo delta = countDelta(f8.newCur(), f8.newPrev());
        String detail = "当前未解决反馈 " + f8.openTotal() + " 条，其中高危/紧急 " + f8.highOpen() + " 条";
        return new BriefFactItem("F8", "平台反馈治理", f8.newCur() + " 条新增", f8.newPrev() + " 条新增",
                delta.text(), delta.trend(), detail);
    }

    private static BriefFactItem buildF9(F9Stats f9) {
        String detail = "缺失/过短解析 " + f9.missingAnalysis() + " 题（解析完备率 " + fmt2(f9.completeRate()) + "%）";
        String trend = f9.missingAnalysis() == 0 ? BriefFactItem.TREND_FLAT : BriefFactItem.TREND_NONE;
        return new BriefFactItem("F9", "题库解析完备度", f9.total() + " 题", "-",
                "缺解析 " + f9.missingAnalysis() + " 题", trend, detail);
    }

    private static DeltaInfo countDelta(long cur, long prev) {
        if (cur == 0 && prev == 0) {
            return new DeltaInfo("持平", BriefFactItem.TREND_FLAT);
        }
        if (prev == 0) {
            return new DeltaInfo("较上周期 +" + cur, BriefFactItem.TREND_UP);
        }
        long diff = cur - prev;
        if (diff == 0) {
            return new DeltaInfo("持平 0.00%", BriefFactItem.TREND_FLAT);
        }
        double pct = round2((diff * 100.0) / prev);
        String sign = diff > 0 ? "+" : "";
        String trend = diff > 0 ? BriefFactItem.TREND_UP : BriefFactItem.TREND_DOWN;
        return new DeltaInfo(sign + fmt2(pct) + "%（" + sign + diff + "）", trend);
    }

    private static String computeFingerprint(
            String scopeType,
            @Nullable Long schoolId,
            String periodType,
            LocalDate startDate,
            LocalDate endDate,
            List<BriefFactItem> facts,
            BriefReviewTagsVO reviewTags) {
        StringBuilder sb = new StringBuilder();
        sb.append(scopeType).append('|').append(schoolId).append('|').append(periodType)
                .append('|').append(startDate).append('|').append(endDate).append('|');
        for (BriefFactItem f : facts) {
            sb.append(f.factId()).append('=').append(f.currentValue()).append('/')
                    .append(f.previousValue()).append('/').append(f.detail()).append(';');
        }
        sb.append("tags=").append(reviewTags.avgStars()).append('/')
                .append(reviewTags.reviewCount()).append('/').append(reviewTags.pros()).append('/').append(reviewTags.cons());
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            return Integer.toHexString(sb.toString().hashCode());
        }
    }

    private static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static String fmt2(double value) {
        return BigDecimal.valueOf(round2(value)).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static long safeCount(@Nullable Long value) {
        return value == null ? 0L : value;
    }

    private static <T> List<T> safeList(@Nullable List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    public record MetricSignal(String factId, String label, long current, long previous, long alertCount) {
    }

    public record CollectedLedger(
            String scopeType,
            String scopeName,
            String periodType,
            int periodDays,
            String periodLabel,
            LocalDate startDate,
            LocalDate endDate,
            List<BriefFactItem> facts,
            BriefReviewTagsVO reviewTags,
            List<MetricSignal> signals,
            String factFingerprint) {

        public Set<String> validFactIds() {
            Set<String> ids = new LinkedHashSet<>();
            for (BriefFactItem f : facts) {
                ids.add(f.factId());
            }
            return ids;
        }
    }

    private record DeltaInfo(String text, String trend) {
    }

    private record F1Stats(long total, long pending, long approved) {
    }

    private record F2Stats(long total, long completedOrCheckedIn, long cancelled, double completionRate) {
    }

    private record F3Stats(long count, double totalHours, double avgScore, boolean hasScores) {
    }

    private record F4Stats(long total, long passed, long failed, long graded, double passRate) {
    }

    private record F5Stats(long count, double avgScore) {
    }

    private record F7Stats(long activeSchools, long enabledUsers, long newUsersCur, long newUsersPrev) {
    }

    private record F8Stats(long newCur, long newPrev, long openTotal, long highOpen) {
    }

    private record F9Stats(long total, long missingAnalysis, double completeRate) {
    }
}
