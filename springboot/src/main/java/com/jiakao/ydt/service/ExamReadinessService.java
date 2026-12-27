package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.ExamReadinessDto;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 学员考前资格与备考充分度自检服务（12123 站内约考协同工作台）。
 */
@Service
public class ExamReadinessService {

    private static final int RETEST_COOLDOWN_DAYS = 10;
    private static final int DEFAULT_LEAD_DAYS = 3;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static final Map<String, Integer> SUBJECT_STAGE = Map.of(
            "SUBJECT1", 1,
            "SUBJECT2", 2,
            "SUBJECT3", 3,
            "SUBJECT4", 4
    );

    private static final Map<String, String> SUBJECT_LABEL = Map.of(
            "SUBJECT1", "科目一",
            "SUBJECT2", "科目二",
            "SUBJECT3", "科目三",
            "SUBJECT4", "科目四"
    );

    private final SysStudentMapper studentMapper;
    private final BizExamRegistrationMapper registrationMapper;
    private final BizMockExamMapper mockExamMapper;
    private final BizTrainingMapper trainingMapper;
    private final Clock clock;

    @Autowired
    public ExamReadinessService(
            SysStudentMapper studentMapper,
            BizExamRegistrationMapper registrationMapper,
            BizMockExamMapper mockExamMapper,
            BizTrainingMapper trainingMapper) {
        this(studentMapper, registrationMapper, mockExamMapper, trainingMapper, Clock.system(SHANGHAI));
    }

    public ExamReadinessService(
            SysStudentMapper studentMapper,
            BizExamRegistrationMapper registrationMapper,
            BizMockExamMapper mockExamMapper,
            BizTrainingMapper trainingMapper,
            Clock clock) {
        this.studentMapper = studentMapper;
        this.registrationMapper = registrationMapper;
        this.mockExamMapper = mockExamMapper;
        this.trainingMapper = trainingMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    public ExamReadinessDto evaluate(SecurityUser user, String rawSubject) {
        String subject = normalizeSubject(rawSubject);
        String label = SUBJECT_LABEL.get(subject);
        int subjectOrder = SUBJECT_STAGE.get(subject);
        LocalDate today = LocalDate.now(clock);

        SysStudent student = studentMapper.selectOne(
                new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, user.getId()));
        boolean enrolled = student != null && student.getSchoolId() != null;
        int currentStage = (student == null || student.getLearningStage() == null) ? 1 : student.getLearningStage();

        List<BizExamRegistration> subjectRegs = student == null
                ? List.of()
                : safeList(registrationMapper.selectList(new LambdaQueryWrapper<BizExamRegistration>()
                .eq(BizExamRegistration::getStudentId, student.getId())
                .eq(BizExamRegistration::getExamSubject, subject)
                .orderByDesc(BizExamRegistration::getUpdateTime)
                .orderByDesc(BizExamRegistration::getId)));

        List<ExamReadinessDto.CheckItem> checks = new ArrayList<>(4);

        // 1. 驾校建档与科目进度顺序校验
        boolean alreadyPassed = currentStage > subjectOrder
                || subjectRegs.stream().anyMatch(r -> "PASSED".equalsIgnoreCase(r.getStatus()));
        if (!enrolled) {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ENROLLMENT_AND_STAGE",
                    "驾校建档与科目进度",
                    "BLOCK",
                    "尚未完成驾校报名建档，请先在首页或报名管理中绑定驾校后再提交报考。"));
        } else if (alreadyPassed) {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ENROLLMENT_AND_STAGE",
                    "驾校建档与科目进度",
                    "BLOCK",
                    label + "已通过（当前阶段为第 " + Math.min(currentStage, 5) + " 阶段），无需重复报考。"));
        } else if (currentStage < subjectOrder) {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ENROLLMENT_AND_STAGE",
                    "驾校建档与科目进度",
                    "WARN",
                    "当前系统学习阶段为「" + stageName(currentStage) + "」，建议优先按顺序完成前序科目后再报考" + label + "。"));
        } else {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ENROLLMENT_AND_STAGE",
                    "驾校建档与科目进度",
                    "PASS",
                    "已完成驾校建档，当前学车阶段与报考" + label + "一致。"));
        }

        // 2. 公安部 162 号令挂科 10 日冷却期校验
        int cooldownRemaining = 0;
        LocalDate earliestAfterFailure = null;
        for (BizExamRegistration reg : subjectRegs) {
            if (!"FAILED".equalsIgnoreCase(reg.getStatus())) {
                continue;
            }
            LocalDate failDate = reg.getExamDate() != null
                    ? reg.getExamDate()
                    : (reg.getUpdateTime() != null ? reg.getUpdateTime().toLocalDate() : null);
            if (failDate == null) {
                continue;
            }
            LocalDate unlockDate = failDate.plusDays(RETEST_COOLDOWN_DAYS);
            long diff = ChronoUnit.DAYS.between(today, unlockDate);
            if (diff > cooldownRemaining) {
                cooldownRemaining = (int) diff;
                earliestAfterFailure = unlockDate;
            }
        }
        if (cooldownRemaining > 0 && earliestAfterFailure != null) {
            checks.add(new ExamReadinessDto.CheckItem(
                    "RETEST_COOLDOWN",
                    "挂科 10 日重约冷却期",
                    "BLOCK",
                    "按公安部 162 号令，补考需间隔 10 日；距离上次" + label + "未通过还差 "
                            + cooldownRemaining + " 天，最早建议预约日期为 " + earliestAfterFailure + "。"));
        } else {
            checks.add(new ExamReadinessDto.CheckItem(
                    "RETEST_COOLDOWN",
                    "挂科 10 日重约冷却期",
                    "PASS",
                    "无 10 日内同科目未通过记录，满足重约时间间隔要求。"));
        }

        // 3. 进行中报考去重检查
        boolean hasActive = subjectRegs.stream().anyMatch(r ->
                "SUBMITTED".equalsIgnoreCase(r.getStatus()) || "APPROVED".equalsIgnoreCase(r.getStatus()));
        if (hasActive) {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ACTIVE_REGISTRATION",
                    "同科目进行中申报去重",
                    "BLOCK",
                    "已存在进行中的" + label + "报考记录（待审核或已通过待考），请先跟进当前记录避免重复提交。"));
        } else {
            checks.add(new ExamReadinessDto.CheckItem(
                    "ACTIVE_REGISTRATION",
                    "同科目进行中申报去重",
                    "PASS",
                    "暂无冲突的" + label + "进行中报考申请，可直接发起新申报。"));
        }

        // 4. 备考充分度建议（理论看模考 / 实操看培训）
        checks.add(buildPreparationCheck(user, student, subject, label));

        boolean blocked = checks.stream().anyMatch(c -> "BLOCK".equals(c.getStatus()));
        boolean hasWarn = checks.stream().anyMatch(c -> "WARN".equals(c.getStatus()));
        String overallLevel = blocked ? "BLOCKED" : (hasWarn ? "ADVISORY" : "READY");
        boolean readyToSubmit = !blocked;

        LocalDate defaultDate = today.plusDays(DEFAULT_LEAD_DAYS);
        LocalDate earliestRecommended = (earliestAfterFailure != null && earliestAfterFailure.isAfter(defaultDate))
                ? earliestAfterFailure
                : defaultDate;

        String summary = switch (overallLevel) {
            case "READY" -> label + "考前自检全部通过，可直接发起校内报考并在过审后前往交管 12123 完成实名约考。";
            case "ADVISORY" -> label + "基础资格满足，可提交校内报考；建议先留意上方提醒项以提升一次通过率。";
            default -> "当前暂不建议提交" + label + "新报考，请先处理下方阻断项后再申报。";
        };

        return new ExamReadinessDto(
                subject,
                label,
                enrolled,
                currentStage,
                readyToSubmit,
                overallLevel,
                summary,
                earliestRecommended,
                cooldownRemaining,
                hasActive,
                checks,
                buildChecklist(subject)
        );
    }

    private ExamReadinessDto.CheckItem buildPreparationCheck(
            SecurityUser user, SysStudent student, String subject, String label) {
        if ("SUBJECT1".equals(subject) || "SUBJECT4".equals(subject)) {
            int numSubject = "SUBJECT1".equals(subject) ? 1 : 4;
            List<BizMockExam> recent = safeList(mockExamMapper.selectList(new LambdaQueryWrapper<BizMockExam>()
                    .eq(BizMockExam::getUserId, user.getId())
                    .eq(BizMockExam::getSubject, numSubject)
                    .orderByDesc(BizMockExam::getCreateTime)
                    .orderByDesc(BizMockExam::getId)
                    .last("LIMIT 5")));
            if (recent.isEmpty()) {
                return new ExamReadinessDto.CheckItem(
                        "PREPARATION_EVIDENCE",
                        "理论模考达标自检",
                        "WARN",
                        "尚无" + label + "全真模拟成绩记录，建议考前至少连续 2 次模拟达到 90 分以上。");
            }
            int best = recent.stream().map(BizMockExam::getScore).filter(Objects::nonNull)
                    .mapToInt(Integer::intValue).max().orElse(0);
            double avg = recent.stream().map(BizMockExam::getScore).filter(Objects::nonNull)
                    .mapToInt(Integer::intValue).average().orElse(0d);
            long passCount = recent.stream().map(BizMockExam::getScore).filter(Objects::nonNull)
                    .filter(s -> s >= 90).count();
            String avgStr = BigDecimal.valueOf(avg).setScale(1, RoundingMode.HALF_UP).toPlainString();
            Integer latestScore = recent.get(0).getScore();
            boolean strong = passCount >= 2 || (latestScore != null && latestScore >= 90);
            if (strong) {
                return new ExamReadinessDto.CheckItem(
                        "PREPARATION_EVIDENCE",
                        "理论模考达标自检",
                        "PASS",
                        "近 " + recent.size() + " 次" + label + "模拟最高 " + best + " 分、均分 " + avgStr
                                + " 分（达标 " + passCount + " 次），备考状态良好。");
            }
            return new ExamReadinessDto.CheckItem(
                    "PREPARATION_EVIDENCE",
                    "理论模考达标自检",
                    "WARN",
                    "近 " + recent.size() + " 次" + label + "模拟最高 " + best + " 分、均分 " + avgStr
                            + " 分，建议再集中刷错题至 90 分以上更稳妥。");
        }

        // Practical SUBJECT2 / SUBJECT3
        List<BizTraining> trainings = student == null
                ? List.of()
                : safeList(trainingMapper.selectList(new LambdaQueryWrapper<BizTraining>()
                .eq(BizTraining::getStudentId, student.getId())
                .eq(BizTraining::getSubjectType, subject)));
        BigDecimal totalHours = trainings.stream()
                .map(BizTraining::getDurationHours)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(1, RoundingMode.HALF_UP);
        if (trainings.size() >= 2 || totalHours.compareTo(new BigDecimal("2.0")) >= 0) {
            return new ExamReadinessDto.CheckItem(
                    "PREPARATION_EVIDENCE",
                    "实操培训学时自检",
                    "PASS",
                    "已记录 " + trainings.size() + " 次" + label + "实操训练（累计 " + totalHours + " 学时），可与教练确认约考场次。");
        }
        return new ExamReadinessDto.CheckItem(
                "PREPARATION_EVIDENCE",
                "实操培训学时自检",
                "WARN",
                "当前仅记录 " + trainings.size() + " 次" + label + "训练（" + totalHours + " 学时），建议先与教练确认实操掌握度后再约考。");
    }

    private List<String> buildChecklist(String subject) {
        List<String> list = new ArrayList<>();
        list.add("携带本人有效二代居民身份证原件（严禁使用电子照片替代）");
        list.add("校内审核通过后，须由本人登录官方「交管 12123」App 或 122 官网完成实名考试预约");
        list.add("关注 12123 预约受理短信结果，按短信通知提前 30 分钟抵达对应考场候考");
        if ("SUBJECT2".equals(subject) || "SUBJECT3".equals(subject)) {
            list.add("实操考试请穿平底防滑鞋，切勿穿拖鞋或高跟鞋，提前核对考场线路要点");
        } else {
            list.add("机考入座前核对屏幕本人头像与身份信息，提交交卷前仔细复查多选题与判断题");
        }
        return list;
    }

    private static String normalizeSubject(String raw) {
        if (raw == null || raw.isBlank()) {
            return "SUBJECT1";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!SUBJECT_STAGE.containsKey(normalized)) {
            throw new BusinessException(400, "非法的考试科目：" + raw);
        }
        return normalized;
    }

    private static String stageName(int stage) {
        return switch (stage) {
            case 1 -> "科目一";
            case 2 -> "科目二";
            case 3 -> "科目三";
            case 4 -> "科目四";
            default -> "已结业";
        };
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
