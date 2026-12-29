package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;

/**
 * 考场报考写路径服务（SPEC-02B FR-2B-02 + Package 3 AC-AL-01）。
 */
@Service
public class ExamRegistrationCommandService {

    private static final Set<String> EXAM_STATUS_SET = Set.of("SUBMITTED", "APPROVED", "REJECTED", "PASSED", "FAILED");
    private static final Set<String> OFFICIAL_BOOKING_STATUS_SET = Set.of("NOT_BOOKED", "BOOKED", "CONFIRMED", "CANCELLED");
    private static final int MAX_RECEIPT_LENGTH = 64;

    private final BizExamRegistrationMapper registrationMapper;
    private final SysStudentMapper studentMapper;
    private final BizExamVenueMapper venueMapper;
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper,
            ApplicationEventPublisher eventPublisher) {
        this.registrationMapper = registrationMapper;
        this.studentMapper = studentMapper;
        this.venueMapper = venueMapper;
        this.eventPublisher = eventPublisher;
    }

    /** Backwards-compatible constructor for unit tests. */
    public ExamRegistrationCommandService(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            BizExamVenueMapper venueMapper) {
        this(registrationMapper, studentMapper, venueMapper, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void create(SecurityUser u, ExamRegistrationController.RegBody body) {
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
        if (st == null) {
            throw new BusinessException("学员档案不存在");
        }
        if (st.getSchoolId() == null) {
            throw new BusinessException("请先报名驾校");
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
        r.setExamSubject(body.getExamSubject());
        r.setExamDate(body.getExamDate());
        r.setStatus("SUBMITTED");
        r.setRemark(body.getRemark());
        registrationMapper.insert(r);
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
            advanceLearningStageIfNeeded(r.getStudentId(), r.getExamSubject());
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

    private void advanceLearningStageIfNeeded(Long studentId, String examSubject) {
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
