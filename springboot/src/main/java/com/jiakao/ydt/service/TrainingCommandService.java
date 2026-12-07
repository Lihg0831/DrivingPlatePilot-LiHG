package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.TrainingController;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/**
 * 培训 / 签到写路径服务（SPEC-02B FR-2B-02）。
 */
@Service
@RequiredArgsConstructor
public class TrainingCommandService {

    private final BizTrainingMapper trainingMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final BizAppointmentMapper appointmentMapper;

    @Transactional(rollbackFor = Exception.class)
    public void create(SecurityUser u, TrainingController.TrainingBody body) {
        validateBody(body);
        Long coachId = body.getCoachId();
        if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (c == null) {
                throw new BusinessException("教练档案不存在");
            }
            coachId = c.getId();
        }
        if (coachId == null) {
            throw new BusinessException("请指定教练");
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null) {
            throw new BusinessException("教练不存在");
        }
        SysStudent st = studentMapper.selectById(body.getStudentId());
        if (st == null) {
            throw new BusinessException("学员不存在");
        }
        if (st.getSchoolId() == null) {
            throw new BusinessException("学员尚未报名驾校");
        }
        if (!Objects.equals(coach.getSchoolId(), st.getSchoolId())) {
            throw new BusinessException("教练与学员不属于同一驾校");
        }
        if (Roles.COACH.equals(u.getRoleCode()) && (st.getCoachId() == null || !st.getCoachId().equals(coachId))) {
            throw new BusinessException("只能为本人名下学员登记培训");
        }
        assertSchool(u, st.getSchoolId());
        if (body.getAppointmentId() != null) {
            BizAppointment appt = appointmentMapper.selectByIdForUpdate(body.getAppointmentId());
            if (appt == null) {
                throw new BusinessException("预约不存在");
            }
            if (!Objects.equals(appt.getStudentId(), st.getId()) || !Objects.equals(appt.getCoachId(), coachId)) {
                throw new BusinessException("预约与学员或教练不匹配");
            }
            if (!"COMPLETED".equalsIgnoreCase(appt.getStatus())) {
                throw new BusinessException("只有已完成的预约才能登记培训");
            }
            BizTraining exist = trainingMapper.selectOne(
                    new LambdaQueryWrapper<BizTraining>().eq(BizTraining::getAppointmentId, body.getAppointmentId()));
            if (exist != null) {
                throw new BusinessException("该预约已登记培训");
            }
        }
        BizTraining t = new BizTraining();
        t.setAppointmentId(body.getAppointmentId());
        t.setSchoolId(st.getSchoolId());
        t.setStudentId(st.getId());
        t.setCoachId(coachId);
        t.setSubjectType(body.getSubjectType());
        t.setTrainingDate(body.getTrainingDate());
        t.setCheckInTime(body.getCheckInTime() != null ? body.getCheckInTime() : LocalDateTime.now());
        t.setDurationHours(body.getDurationHours());
        t.setContent(body.getContent());
        t.setScore(body.getScore());
        if (trainingMapper.insert(t) != 1) {
            throw new BusinessException("培训记录创建失败，请稍后重试");
        }
    }

    private void assertSchool(SecurityUser u, Long schoolId) {
        if (Roles.SCHOOL.equals(u.getRoleCode())
                && (u.getSchoolId() == null || !u.getSchoolId().equals(schoolId))) {
            throw new BusinessException("无权限");
        }
        if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (c == null || !Objects.equals(c.getSchoolId(), schoolId)) {
                throw new BusinessException("无权限");
            }
        }
    }

    private void validateBody(TrainingController.TrainingBody body) {
        if (body == null || body.getStudentId() == null || body.getSubjectType() == null
                || body.getTrainingDate() == null || body.getDurationHours() == null) {
            throw new BusinessException("studentId、subjectType、trainingDate、durationHours不能为空");
        }
        if (!Set.of("SUBJECT2", "SUBJECT3").contains(body.getSubjectType().trim().toUpperCase())) {
            throw new BusinessException("subjectType 只能是 SUBJECT2 或 SUBJECT3");
        }
        if (body.getTrainingDate().isAfter(LocalDate.now())) {
            throw new BusinessException("trainingDate 不能晚于当前日期");
        }
        if (body.getDurationHours().compareTo(BigDecimal.ZERO) <= 0
                || body.getDurationHours().compareTo(new BigDecimal("12.0")) > 0
                || body.getDurationHours().scale() > 1) {
            throw new BusinessException("durationHours 必须在 0 到 12 之间且最多保留1位小数");
        }
        if (body.getScore() != null && (body.getScore() < 0 || body.getScore() > 100)) {
            throw new BusinessException("score 必须在 0 到 100 之间");
        }
        if (body.getCheckInTime() != null && body.getCheckInTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException("checkInTime 不能晚于当前时间");
        }
        if (body.getContent() != null && body.getContent().length() > 512) {
            throw new BusinessException("培训内容不能超过512个字符");
        }
    }
}
