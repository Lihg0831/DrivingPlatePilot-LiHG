package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.event.AppointmentConfirmedEvent;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 练车预约写路径服务（SPEC-02B FR-2B-02 + 包 2 §5.1 SQL 区间防重叠、教练行锁、排班请假与车辆联动）。
 */
@Service
@Slf4j
public class AppointmentCommandService {

    private static final Set<String> APPT_STATUS_SET = Set.of("BOOKED", "CHECKED_IN", "COMPLETED", "CANCELLED");

    private final BizAppointmentMapper appointmentMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final BizTrainingMapper trainingMapper;
    private final IntegrationProperties integrationProperties;
    @Nullable
    private final ApplicationEventPublisher eventPublisher;
    @Nullable
    private final CoachScheduleService coachScheduleService;
    @Nullable
    private final VehicleService vehicleService;

    @Autowired
    public AppointmentCommandService(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizTrainingMapper trainingMapper,
            IntegrationProperties integrationProperties,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<CoachScheduleService> coachScheduleServiceProvider,
            ObjectProvider<VehicleService> vehicleServiceProvider) {
        this(
                appointmentMapper,
                studentMapper,
                coachMapper,
                trainingMapper,
                integrationProperties,
                eventPublisherProvider == null ? null : eventPublisherProvider.getIfAvailable(),
                coachScheduleServiceProvider == null ? null : coachScheduleServiceProvider.getIfAvailable(),
                vehicleServiceProvider == null ? null : vehicleServiceProvider.getIfAvailable());
    }

    /** Backwards-compatible 5-arg constructor for existing unit tests. */
    public AppointmentCommandService(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizTrainingMapper trainingMapper,
            IntegrationProperties integrationProperties) {
        this(appointmentMapper, studentMapper, coachMapper, trainingMapper, integrationProperties,
                (ApplicationEventPublisher) null, (CoachScheduleService) null, (VehicleService) null);
    }

    public AppointmentCommandService(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizTrainingMapper trainingMapper,
            IntegrationProperties integrationProperties,
            @Nullable ApplicationEventPublisher eventPublisher,
            @Nullable CoachScheduleService coachScheduleService,
            @Nullable VehicleService vehicleService) {
        this.appointmentMapper = appointmentMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.trainingMapper = trainingMapper;
        this.integrationProperties = integrationProperties;
        this.eventPublisher = eventPublisher;
        this.coachScheduleService = coachScheduleService;
        this.vehicleService = vehicleService;
    }

    @Transactional(rollbackFor = Exception.class)
    public void create(SecurityUser u, AppointmentController.ApptBody body) {
        int durationMinutes = validateBodyAndDuration(body);
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
        if (st == null) {
            throw new BusinessException("学员档案不存在");
        }
        if (st.getWithdrawStatus() != null && !st.getWithdrawStatus().isBlank()) {
            throw new BusinessException(400, "您已办理退学，无法预约练车，请重新报名驾校");
        }
        if (st.getSchoolId() == null) {
            throw new BusinessException("请先报名驾校");
        }

        // 先对教练行加 FOR UPDATE 锁串行化同教练并发预约，防止无存量行时的幻读双约（回退 selectById 保持存量单测 mock 兼容）
        SysCoach coach = coachMapper.selectByIdForUpdate(body.getCoachId());
        if (coach == null) {
            coach = coachMapper.selectById(body.getCoachId());
        }
        if (coach == null || !st.getSchoolId().equals(coach.getSchoolId())) {
            throw new BusinessException("教练不存在或不属于本驾校");
        }

        LocalDateTime startTime = body.getAppointmentTime();
        LocalDateTime endTime = startTime.plusMinutes(durationMinutes);

        if (coachScheduleService != null) {
            coachScheduleService.assertBookableByScheduleAndLeave(coach.getId(), startTime, endTime);
        }

        Long assignedVehicleId = body.getVehicleId();
        if (vehicleService != null) {
            assignedVehicleId = vehicleService.resolveAndValidateVehicleForBooking(
                    st.getSchoolId(), coach.getId(), body.getVehicleId(), startTime, endTime);
        }

        final Long effectiveVehicleId = assignedVehicleId;
        List<BizAppointment> conflicts = appointmentMapper.selectList(new LambdaQueryWrapper<BizAppointment>()
                .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                .lt(BizAppointment::getAppointmentTime, endTime)
                .apply("COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > {0}", startTime)
                .and(w -> {
                    w.eq(BizAppointment::getCoachId, body.getCoachId())
                            .or().eq(BizAppointment::getStudentId, st.getId());
                    if (effectiveVehicleId != null) {
                        w.or().eq(BizAppointment::getVehicleId, effectiveVehicleId);
                    }
                })
                .last("FOR UPDATE"));
        if (conflicts != null && !conflicts.isEmpty()) {
            throw new BusinessException(400, "预约时间冲突，请选择其他时间");
        }

        BizAppointment a = new BizAppointment();
        a.setSchoolId(st.getSchoolId());
        a.setStudentId(st.getId());
        a.setCoachId(body.getCoachId());
        a.setSubjectType(normalizeStatus(body.getSubjectType()));
        a.setAppointmentTime(startTime);
        a.setDurationMinutes(durationMinutes);
        a.setAppointmentEndTime(endTime);
        a.setVehicleId(effectiveVehicleId);
        a.setStatus("BOOKED");
        a.setRemark(body.getRemark());
        if (appointmentMapper.insert(a) != 1) {
            throw new BusinessException("预约创建失败，请稍后重试");
        }
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new AppointmentConfirmedEvent(
                    a.getId(), a.getSchoolId(), st.getId(), body.getCoachId(),
                    a.getSubjectType(), startTime));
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
                    int mins = (a.getDurationMinutes() != null && a.getDurationMinutes() > 0)
                            ? a.getDurationMinutes()
                            : CoachScheduleService.DEFAULT_DURATION_MINUTES;
                    BigDecimal hours = BigDecimal.valueOf(mins)
                            .divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
                    t.setDurationHours(hours);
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

    /** 半开区间 [s1, e1) 与 [s2, e2) 重叠判定（紧邻边界 e1 == s2 返回 false）。 */
    public static boolean intervalsOverlap(
            LocalDateTime s1, LocalDateTime e1, LocalDateTime s2, LocalDateTime e2) {
        if (s1 == null || e1 == null || s2 == null || e2 == null) {
            return false;
        }
        return s1.isBefore(e2) && e1.isAfter(s2);
    }

    public static String normalizeStatus(String status) {
        if (status == null) {
            return "";
        }
        return status.trim().toUpperCase();
    }

    private int validateBodyAndDuration(AppointmentController.ApptBody body) {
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
        return CoachScheduleService.normalizeDuration(body.getDurationMinutes());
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
