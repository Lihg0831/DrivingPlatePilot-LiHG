package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.controller.AppointmentController;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 练车预约写路径服务（SPEC-02B FR-2B-02）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AppointmentCommandService {

    private static final Set<String> APPT_STATUS_SET = Set.of("BOOKED", "CHECKED_IN", "COMPLETED", "CANCELLED");

    private final BizAppointmentMapper appointmentMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final BizTrainingMapper trainingMapper;
    private final IntegrationProperties integrationProperties;
    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    @Transactional(rollbackFor = Exception.class)
    public void create(SecurityUser u, AppointmentController.ApptBody body) {
        validateBody(body);
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
        if (st == null) {
            throw new BusinessException("学员档案不存在");
        }
        if (st.getSchoolId() == null) {
            throw new BusinessException("请先报名驾校");
        }
        SysCoach coach = coachMapper.selectById(body.getCoachId());
        if (coach == null || !st.getSchoolId().equals(coach.getSchoolId())) {
            throw new BusinessException("教练不存在或不属于本驾校");
        }
        List<BizAppointment> conflicts = appointmentMapper.selectList(new LambdaQueryWrapper<BizAppointment>()
                .eq(BizAppointment::getAppointmentTime, body.getAppointmentTime())
                .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                .and(w -> w.eq(BizAppointment::getCoachId, body.getCoachId())
                        .or().eq(BizAppointment::getStudentId, st.getId()))
                .last("FOR UPDATE"));
        if (conflicts != null && !conflicts.isEmpty()) {
            throw new BusinessException("预约时间冲突，请选择其他时间");
        }
        BizAppointment a = new BizAppointment();
        a.setSchoolId(st.getSchoolId());
        a.setStudentId(st.getId());
        a.setCoachId(body.getCoachId());
        a.setSubjectType(body.getSubjectType());
        a.setAppointmentTime(body.getAppointmentTime());
        a.setStatus("BOOKED");
        a.setRemark(body.getRemark());
        if (appointmentMapper.insert(a) != 1) {
            throw new BusinessException("预约创建失败，请稍后重试");
        }
        if (eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.appointmentChanged(st.getId(), body.getCoachId()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(SecurityUser u, Long id, String status) {
        BizAppointment a = appointmentMapper.selectByIdForUpdate(id);
        if (a == null) {
            throw new BusinessException("预约不存在");
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())
                && (u.getSchoolId() == null || !u.getSchoolId().equals(a.getSchoolId()))) {
            throw new BusinessException("无权限");
        }
        if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (coach == null || !coach.getId().equals(a.getCoachId())) {
                throw new BusinessException("无权限");
            }
        }
        String targetStatus = normalizeStatus(status);
        if (!APPT_STATUS_SET.contains(targetStatus)) {
            throw new BusinessException("非法状态");
        }
        String currentStatus = normalizeStatus(a.getStatus());
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
            if (st == null || !st.getId().equals(a.getStudentId())) {
                throw new BusinessException(403, "无权限操作他人预约");
            }
            if (!"CANCELLED".equals(targetStatus)) {
                throw new BusinessException(403, "学员仅可取消自己的未开始预约");
            }
            if (!"BOOKED".equals(currentStatus)) {
                throw new BusinessException("仅待练预约支持取消");
            }
        }
        if (currentStatus.equals(targetStatus)) {
            throw new BusinessException("状态已更新，无需重复操作");
        }
        if (!isAllowedApptTransition(currentStatus, targetStatus)) {
            throw new BusinessException("非法状态流转");
        }
        a.setStatus(targetStatus);
        if (appointmentMapper.updateById(a) != 1) {
            throw new BusinessException("预约状态更新失败，请稍后重试");
        }
        try {
            if ("COMPLETED".equals(targetStatus)
                    && Boolean.TRUE.equals(integrationProperties.isAutoCreateTrainingOnAppointmentComplete())) {
                BizTraining exist = trainingMapper.selectOne(
                        new LambdaQueryWrapper<BizTraining>().eq(BizTraining::getAppointmentId, a.getId()));
                if (exist == null) {
                    BizTraining t = new BizTraining();
                    t.setAppointmentId(a.getId());
                    t.setSchoolId(a.getSchoolId());
                    t.setStudentId(a.getStudentId());
                    t.setCoachId(a.getCoachId());
                    t.setSubjectType(a.getSubjectType());
                    if (a.getAppointmentTime() != null) {
                        t.setTrainingDate(a.getAppointmentTime().toLocalDate());
                        t.setCheckInTime(a.getAppointmentTime());
                    } else {
                        t.setTrainingDate(LocalDate.now());
                        t.setCheckInTime(LocalDateTime.now());
                    }
                    t.setDurationHours(new BigDecimal("2"));
                    t.setScore(100);
                    t.setContent("练车预约完成自动登记");
                    trainingMapper.insert(t);
                }
            }
        } catch (RuntimeException ex) {
            log.error("自动生成培训记录失败，事务将回滚，appointmentId={}", a.getId(), ex);
            throw new BusinessException("自动生成培训记录失败，请稍后重试");
        }
        if (eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.appointmentChanged(a.getStudentId(), a.getCoachId()));
        }
    }

    public static String normalizeStatus(String status) {
        if (status == null) {
            return "";
        }
        return status.trim().toUpperCase();
    }

    private void validateBody(AppointmentController.ApptBody body) {
        if (body == null || body.getCoachId() == null || body.getAppointmentTime() == null) {
            throw new BusinessException("教练和预约时间不能为空");
        }
        if (!Set.of("SUBJECT2", "SUBJECT3").contains(normalizeStatus(body.getSubjectType()))) {
            throw new BusinessException("subjectType 只能是 SUBJECT2 或 SUBJECT3");
        }
        if (!body.getAppointmentTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException("预约时间必须晚于当前时间");
        }
        if (body.getRemark() != null && body.getRemark().length() > 255) {
            throw new BusinessException("备注不能超过255个字符");
        }
    }

    private boolean isAllowedApptTransition(String from, String to) {
        if ("BOOKED".equals(from)) {
            return "CHECKED_IN".equals(to) || "COMPLETED".equals(to) || "CANCELLED".equals(to);
        }
        if ("CHECKED_IN".equals(from)) {
            return "COMPLETED".equals(to) || "CANCELLED".equals(to);
        }
        return false;
    }
}
