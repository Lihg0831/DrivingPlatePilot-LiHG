package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.ExamPolicyProperties;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 考场报考写路径服务（SPEC-02B FR-2B-02 + Package 3 AC-AL-01 + 包 2 公安部 162 号令合规硬守卫）。
 */
@Service
public class ExamRegistrationCommandService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Set<String> EXAM_STATUS_SET = Set.of("SUBMITTED", "APPROVED", "REJECTED", "PASSED", "FAILED");
    private static final Set<String> OFFICIAL_BOOKING_STATUS_SET = Set.of("NOT_BOOKED", "BOOKED", "CONFIRMED", "CANCELLED");
    private static final int MAX_RECEIPT_LENGTH = 64;

    private final BizExamRegistrationMapper registrationMapper;
    private final SysStudentMapper studentMapper;
    private final BizExamVenueMapper venueMapper;
    @Nullable
    private final ApplicationEventPublisher eventPublisher;
    @Nullable
    private final SysSchoolMapper schoolMapper;
    @Nullable
    private final BizTrainingMapper trainingMapper;
    private final ExamPolicyProperties examPolicyProperties;
    private final Clock clock;

    @Autowired
    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper,
            @Nullable ApplicationEventPublisher eventPublisher,
            ObjectProvider<SysSchoolMapper> schoolMapperProvider,
            ObjectProvider<BizTrainingMapper> trainingMapperProvider,
            ObjectProvider<ExamPolicyProperties> examPolicyPropertiesProvider) {
        this(
                registrationMapper,
                studentMapper,
                venueMapper,
                eventPublisher,
                schoolMapperProvider == null ? null : schoolMapperProvider.getIfAvailable(),
                trainingMapperProvider == null ? null : trainingMapperProvider.getIfAvailable(),
                examPolicyPropertiesProvider == null ? null : examPolicyPropertiesProvider.getIfAvailable(),
                Clock.system(SHANGHAI));
    }

    /** Backwards-compatible 4-arg constructor for unit tests. */
    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper,
            @Nullable ApplicationEventPublisher eventPublisher) {
        this(registrationMapper, studentMapper, venueMapper, eventPublisher, null, null, null, Clock.system(SHANGHAI));
    }

    /** Backwards-compatible 3-arg constructor for unit tests. */
    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper) {
        this(registrationMapper, studentMapper, venueMapper, null, null, null, null, Clock.system(SHANGHAI));
    }

    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper,
            @Nullable ApplicationEventPublisher eventPublisher,
            @Nullable SysSchoolMapper schoolMapper,
            @Nullable BizTrainingMapper trainingMapper,
            @Nullable ExamPolicyProperties examPolicyProperties,
            @Nullable Clock clock) {
        this.registrationMapper = registrationMapper;
        this.studentMapper = studentMapper;
        this.venueMapper = venueMapper;
        this.eventPublisher = eventPublisher;
        this.schoolMapper = schoolMapper;
        this.trainingMapper = trainingMapper;
        this.examPolicyProperties = examPolicyProperties == null ? new ExamPolicyProperties() : examPolicyProperties;
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public void create(SecurityUser u, ExamRegistrationController.RegBody body) {
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
        if (st == null) {
            throw new BusinessException("学员档案不存在");
        }
        if (st.getWithdrawStatus() != null && !st.getWithdrawStatus().isBlank()) {
            throw new BusinessException(400, "您已办理退学，无法提交报考申请，请重新报名驾校后再试");
        }
        if (st.getSchoolId() == null) {
            throw new BusinessException("请先报名驾校");
        }

        String subject = normalizeStatus(body.getExamSubject());
        if (examPolicyProperties.isDecree162EnforcementEnabled()) {
            enforceDecree162Compliance(st, subject);
        }

        Long venueId = body.getVenueId();
        if (venueId == null && body.getVenueName() != null && !body.getVenueName().isBlank()) {
            BizExamVenue venue = venueMapper.selectOne(new LambdaQueryWrapper<BizExamVenue>()
                    .eq(BizExamVenue::getName, body.getVenueName().trim())
                    .last("LIMIT 1"));
            if (venue == null) {
                throw new BusinessException("考场不存在，请从考场列表选择正确名称");
            }
            venueId = venue.getId();
        }
        if (venueId == null) {
            throw new BusinessException("请填写考场名称");
        }
        BizExamRegistration r = new BizExamRegistration();
        r.setSchoolId(st.getSchoolId());
        r.setStudentId(st.getId());
        r.setVenueId(venueId);
        r.setExamSubject(subject.isEmpty() ? body.getExamSubject() : subject);
        r.setExamDate(body.getExamDate());
        r.setStatus("SUBMITTED");
        r.setRemark(body.getRemark());
        registrationMapper.insert(r);
    }

    private void enforceDecree162Compliance(SysStudent st, String subject) {
        LocalDate today = LocalDate.now(clock);
        int validityYears = Math.max(1, examPolicyProperties.getPermitValidityYears());

        // 1. 学习驾驶证明 3 年有效期校验（科目二/三/四）
        if (!"SUBJECT1".equals(subject)) {
            LocalDate expireDate = st.getLearningPermitExpireDate();
            if (expireDate == null && st.getLearningPermitIssueDate() != null) {
                expireDate = st.getLearningPermitIssueDate().plusYears(validityYears);
            }
            if (expireDate != null && expireDate.isBefore(today)) {
                throw new BusinessException(400, "学习驾驶证明已于 " + expireDate + " 到期（超出公安部 162 号令 "
                        + validityYears + " 年有效期），无法继续报考，请联系驾校重新建档");
            }
        }

        // 2. 科目二/科目三 5 次约考上限校验
        if ("SUBJECT2".equals(subject) || "SUBJECT3".equals(subject)) {
            int maxAttempts = Math.max(1, examPolicyProperties.getMaxPracticalAttempts());
            Long failedCount = registrationMapper.selectCount(new LambdaQueryWrapper<BizExamRegistration>()
                    .eq(BizExamRegistration::getStudentId, st.getId())
                    .eq(BizExamRegistration::getExamSubject, subject)
                    .eq(BizExamRegistration::getStatus, "FAILED"));
            if (failedCount != null && failedCount >= maxAttempts) {
                throw new BusinessException(400, "按公安部 162 号令，该实操科目已累计未通过 " + failedCount
                        + " 次，已达 " + maxAttempts + " 次约考上限，无法继续提交报考");
            }

            // 3. 驾校严格学时门槛拦截（仅当驾校显式开启 strict_hours_enforcement=1 时阻断）
            if (schoolMapper != null && trainingMapper != null && st.getSchoolId() != null) {
                SysSchool school = schoolMapper.selectById(st.getSchoolId());
                if (school != null && Integer.valueOf(1).equals(school.getStrictHoursEnforcement())) {
                    BigDecimal requiredHours = resolveRequiredHours(school, subject);
                    List<BizTraining> trainings = trainingMapper.selectList(new LambdaQueryWrapper<BizTraining>()
                            .eq(BizTraining::getStudentId, st.getId())
                            .eq(BizTraining::getSubjectType, subject));
                    BigDecimal completedHours = (trainings == null ? List.<BizTraining>of() : trainings).stream()
                            .map(BizTraining::getDurationHours)
                            .filter(Objects::nonNull)
                            .reduce(BigDecimal.ZERO, BigDecimal::add)
                            .setScale(1, RoundingMode.HALF_UP);
                    if (completedHours.compareTo(requiredHours) < 0) {
                        throw new BusinessException(400, "驾校已开启严格实操学时门槛：该科目需累计至少 "
                                + requiredHours + " 学时，当前仅 " + completedHours + " 学时，请完成实操培训后再申报");
                    }
                }
            }
        }
    }

    private BigDecimal resolveRequiredHours(SysSchool school, String subject) {
        if ("SUBJECT2".equals(subject)) {
            if (school.getMinHoursSubject2() != null) {
                return school.getMinHoursSubject2().setScale(1, RoundingMode.HALF_UP);
            }
            BigDecimal def = examPolicyProperties.getDefaultMinHoursSubject2();
            return (def != null ? def : new BigDecimal("16.0")).setScale(1, RoundingMode.HALF_UP);
        }
        if (school.getMinHoursSubject3() != null) {
            return school.getMinHoursSubject3().setScale(1, RoundingMode.HALF_UP);
        }
        BigDecimal def = examPolicyProperties.getDefaultMinHoursSubject3();
        return (def != null ? def : new BigDecimal("24.0")).setScale(1, RoundingMode.HALF_UP);
    }

    @AuditLog(
            module = "EXAM",
            action = "LEARNING_PERMIT_UPDATE",
            resourceType = "STUDENT",
            resourceIdSpel = "#studentId",
            summarySpel = "'校准学员学习驾驶证明 studentId=' + #studentId")
    @Transactional(rollbackFor = Exception.class)
    public SysStudent updateLearningPermit(
            SecurityUser u, Long studentId, LocalDate issueDate, LocalDate expireDate) {
        if (studentId == null) {
            throw new BusinessException(400, "学员编号不能为空");
        }
        SysStudent st = studentMapper.selectById(studentId);
        if (st == null) {
            throw new BusinessException(404, "学员档案不存在");
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())
                && (u.getSchoolId() == null || !u.getSchoolId().equals(st.getSchoolId()))) {
            throw new BusinessException(403, "仅可校准本校学员的学习驾驶证明");
        }
        if (!Roles.SCHOOL.equals(u.getRoleCode()) && !Roles.ADMIN.equals(u.getRoleCode())) {
            throw new BusinessException(403, "无权校准学习驾驶证明");
        }
        if (issueDate == null) {
            throw new BusinessException(400, "学习驾驶证明签发日期不能为空");
        }
        int validityYears = Math.max(1, examPolicyProperties.getPermitValidityYears());
        LocalDate effectiveExpire = expireDate != null ? expireDate : issueDate.plusYears(validityYears);
        if (!effectiveExpire.isAfter(issueDate)) {
            throw new BusinessException(400, "学习驾驶证明到期日期必须晚于签发日期");
        }
        st.setLearningPermitIssueDate(issueDate);
        st.setLearningPermitExpireDate(effectiveExpire);
        studentMapper.updateById(st);
        return st;
    }

    @AuditLog(
            module = "EXAM",
            action = "EXAM_RESULT_UPDATE",
            resourceType = "EXAM_REGISTRATION",
            resourceIdSpel = "#id",
            summarySpel = "'修改报考状态 id=' + #id + ' -> ' + #status")
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(SecurityUser u, Long id, String status) {
        updateStatus(u, id, status, null);
    }

    @AuditLog(
            module = "EXAM",
            action = "EXAM_RESULT_UPDATE",
            resourceType = "EXAM_REGISTRATION",
            resourceIdSpel = "#id",
            summarySpel = "'修改报考结果 id=' + #id + ' -> ' + #status + (#examScore != null ? ' score=' + #examScore : '')")
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(SecurityUser u, Long id, String status, Integer examScore) {
        BizExamRegistration r = registrationMapper.selectById(id);
        if (r == null) {
            throw new BusinessException("记录不存在");
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())
                && (u.getSchoolId() == null || !u.getSchoolId().equals(r.getSchoolId()))) {
            throw new BusinessException("无权限");
        }
        String targetStatus = normalizeStatus(status);
        if (!EXAM_STATUS_SET.contains(targetStatus)) {
            throw new BusinessException("非法状态");
        }
        String currentStatus = normalizeStatus(r.getStatus());
        if (currentStatus.equals(targetStatus)) {
            throw new BusinessException("状态已更新，无需重复操作");
        }
        if (!isAllowedExamTransition(currentStatus, targetStatus)) {
            throw new BusinessException("非法状态流转");
        }
        if (examScore != null) {
            if (!"PASSED".equals(targetStatus) && !"FAILED".equals(targetStatus)) {
                throw new BusinessException(400, "仅录入考试结果（通过/未通过）时支持填写考试成绩");
            }
            validateExamScore(r.getExamSubject(), targetStatus, examScore);
            r.setExamScore(examScore);
        }
        r.setStatus(targetStatus);
        registrationMapper.updateById(r);
        if ("PASSED".equals(targetStatus)) {
            advanceLearningStageIfNeeded(r.getStudentId(), r.getExamSubject(), r.getExamDate());
        }
        if (("PASSED".equals(targetStatus) || "FAILED".equals(targetStatus)) && eventPublisher != null) {
            eventPublisher.publishEvent(new ExamResultRecordedEvent(
                    r.getId(), r.getSchoolId(), r.getStudentId(),
                    r.getExamSubject(), targetStatus, r.getExamScore(), r.getExamDate()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public BizExamRegistration syncOfficialBooking(
            SecurityUser u, Long id, String officialBookingStatus, String officialReceiptNo) {
        SysStudent st = studentMapper.selectOne(
                new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
        if (st == null) {
            throw new BusinessException(403, "学员档案不存在");
        }
        BizExamRegistration r = registrationMapper.selectById(id);
        if (r == null) {
            throw new BusinessException(404, "报考记录不存在");
        }
        if (!st.getId().equals(r.getStudentId())) {
            throw new BusinessException(403, "仅本人可登记交管 12123 约考回执");
        }
        if (!"APPROVED".equalsIgnoreCase(normalizeStatus(r.getStatus()))) {
            throw new BusinessException(400, "仅校内审核通过的报考记录可登记交管 12123 约考进度");
        }
        String normalizedBooking = normalizeStatus(officialBookingStatus);
        if (!OFFICIAL_BOOKING_STATUS_SET.contains(normalizedBooking)) {
            throw new BusinessException(400, "非法的交管 12123 约考状态");
        }
        String cleanReceipt = sanitizeReceiptNo(officialReceiptNo);
        if (cleanReceipt != null && cleanReceipt.length() > MAX_RECEIPT_LENGTH) {
            throw new BusinessException(400, "交管 12123 受理编号长度不能超过 " + MAX_RECEIPT_LENGTH + " 个字符");
        }
        r.setOfficialBookingStatus(normalizedBooking);
        r.setOfficialReceiptNo("NOT_BOOKED".equals(normalizedBooking) ? null : cleanReceipt);
        r.setOfficialBookedAt("NOT_BOOKED".equals(normalizedBooking) ? null : LocalDateTime.now());
        registrationMapper.updateById(r);
        return r;
    }

    private static String sanitizeReceiptNo(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\p{Cntrl}]", "").trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    public static int passThresholdForSubject(String examSubject) {
        if (examSubject != null && "SUBJECT2".equalsIgnoreCase(examSubject.trim())) {
            return 80;
        }
        return 90;
    }

    private void validateExamScore(String examSubject, String targetStatus, int examScore) {
        if (examScore < 0 || examScore > 100) {
            throw new BusinessException(400, "考试成绩必须在 0 到 100 之间");
        }
        int passLine = passThresholdForSubject(examSubject);
        if ("PASSED".equals(targetStatus) && examScore < passLine) {
            throw new BusinessException(400, "考试通过成绩不得低于及格线 " + passLine + " 分");
        }
        if ("FAILED".equals(targetStatus) && examScore >= passLine) {
            throw new BusinessException(400, "考试未通过成绩应低于及格线 " + passLine + " 分");
        }
    }

    /**
     * 单调推进学车阶段；严格仅在 {@code currentStage < targetStage} 分支内且首次通过科目一时自动签发 3 年学习驾驶证明。
     */
    private void advanceLearningStageIfNeeded(Long studentId, String examSubject, @Nullable LocalDate examDate) {
        if (studentId == null) {
            return;
        }
        Integer targetStage = nextStageAfterPass(examSubject);
        if (targetStage == null) {
            return;
        }
        SysStudent student = studentMapper.selectById(studentId);
        if (student == null) {
            return;
        }
        int currentStage = student.getLearningStage() == null ? 1 : student.getLearningStage();
        if (currentStage < targetStage) {
            student.setLearningStage(targetStage);
            if ("SUBJECT1".equalsIgnoreCase(examSubject == null ? "" : examSubject.trim())
                    && student.getLearningPermitIssueDate() == null) {
                LocalDate issueDate = examDate != null ? examDate : LocalDate.now(clock);
                int validityYears = Math.max(1, examPolicyProperties.getPermitValidityYears());
                student.setLearningPermitIssueDate(issueDate);
                student.setLearningPermitExpireDate(issueDate.plusYears(validityYears));
            }
            studentMapper.updateById(student);
            if (eventPublisher != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.studentStageChanged(studentId, targetStage));
            }
        }
    }

    private Integer nextStageAfterPass(String examSubject) {
        if (examSubject == null) {
            return null;
        }
        return switch (examSubject.trim().toUpperCase()) {
            case "SUBJECT1" -> 2;
            case "SUBJECT2" -> 3;
            case "SUBJECT3" -> 4;
            case "SUBJECT4" -> 5;
            default -> null;
        };
    }

    private String normalizeStatus(String status) {
        if (status == null) {
            return "";
        }
        return status.trim().toUpperCase();
    }

    private boolean isAllowedExamTransition(String from, String to) {
        if ("SUBMITTED".equals(from)) {
            return "APPROVED".equals(to) || "REJECTED".equals(to);
        }
        if ("APPROVED".equals(from)) {
            return "PASSED".equals(to) || "FAILED".equals(to);
        }
        return false;
    }
}
