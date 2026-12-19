package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/**
 * 考场报考写路径服务（SPEC-02B FR-2B-02）。
 */
@Service
@RequiredArgsConstructor
public class ExamRegistrationCommandService {

    private static final Set<String> EXAM_STATUS_SET = Set.of("SUBMITTED", "APPROVED", "REJECTED", "PASSED");

    private final BizExamRegistrationMapper registrationMapper;
    private final SysStudentMapper studentMapper;
    private final BizExamVenueMapper venueMapper;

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

    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(SecurityUser u, Long id, String status) {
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
        r.setStatus(targetStatus);
        registrationMapper.updateById(r);
        if ("PASSED".equals(targetStatus)) {
            advanceLearningStageIfNeeded(r.getStudentId(), r.getExamSubject());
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
            return "PASSED".equals(to);
        }
        return false;
    }
}
