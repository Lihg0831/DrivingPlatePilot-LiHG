package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AvailableSlotVO;
import com.jiakao.ydt.dto.CoachLeaveRequest;
import com.jiakao.ydt.dto.CoachLeaveReviewRequest;
import com.jiakao.ydt.dto.CoachScheduleSlotRequest;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizCoachLeave;
import com.jiakao.ydt.entity.BizCoachSchedule;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizCoachLeaveMapper;
import com.jiakao.ydt.mapper.BizCoachScheduleMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 教练周排班模板、请假调休审批与空闲时段推荐服务（包 2 §5.2）。
 */
@Service
public class CoachScheduleService {

    public static final Set<Integer> ALLOWED_DURATIONS = Set.of(60, 90, 120, 180);
    public static final int DEFAULT_DURATION_MINUTES = 120;
    private static final int MAX_LEAVE_DAYS = 30;
    private static final LocalTime DEFAULT_OPEN_TIME = LocalTime.of(8, 0);
    private static final LocalTime DEFAULT_CLOSE_TIME = LocalTime.of(20, 0);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter HM_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final BizCoachScheduleMapper scheduleMapper;
    private final BizCoachLeaveMapper leaveMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    @Nullable
    private final SysUserMapper userMapper;
    @Nullable
    private final AlertNotificationService alertNotificationService;

    @Autowired
    public CoachScheduleService(
            BizCoachScheduleMapper scheduleMapper,
            BizCoachLeaveMapper leaveMapper,
            BizAppointmentMapper appointmentMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            ObjectProvider<SysUserMapper> userMapperProvider,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider) {
        this(
                scheduleMapper,
                leaveMapper,
                appointmentMapper,
                coachMapper,
                studentMapper,
                userMapperProvider == null ? null : userMapperProvider.getIfAvailable(),
                alertNotificationServiceProvider == null ? null : alertNotificationServiceProvider.getIfAvailable());
    }

    public CoachScheduleService(
            BizCoachScheduleMapper scheduleMapper,
            BizCoachLeaveMapper leaveMapper,
            BizAppointmentMapper appointmentMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            @Nullable SysUserMapper userMapper,
            @Nullable AlertNotificationService alertNotificationService) {
        this.scheduleMapper = scheduleMapper;
        this.leaveMapper = leaveMapper;
        this.appointmentMapper = appointmentMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.alertNotificationService = alertNotificationService;
    }

    public record LeaveReviewResult(BizCoachLeave leave, int affectedAppointmentCount) {
    }

    public List<BizCoachSchedule> listSchedules(SecurityUser actor, Long coachId) {
        LambdaQueryWrapper<BizCoachSchedule> q = new LambdaQueryWrapper<>();
        String role = actor.getRoleCode();
        if (Roles.COACH.equals(role)) {
            SysCoach own = requireOwnCoach(actor);
            if (coachId != null && !Objects.equals(own.getId(), coachId)) {
                throw new BusinessException(403, "仅可查看本人排班");
            }
            q.eq(BizCoachSchedule::getCoachId, own.getId());
        } else if (Roles.SCHOOL.equals(role)) {
            if (actor.getSchoolId() == null) {
                return List.of();
            }
            q.eq(BizCoachSchedule::getSchoolId, actor.getSchoolId());
            if (coachId != null) {
                requireCoachInSchool(coachId, actor.getSchoolId());
                q.eq(BizCoachSchedule::getCoachId, coachId);
            }
        } else if (Roles.STUDENT.equals(role)) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, actor.getId()));
            if (st == null || st.getSchoolId() == null) {
                return List.of();
            }
            if (coachId == null) {
                throw new BusinessException(400, "学员查询排班时必须指定 coachId");
            }
            requireCoachInSchool(coachId, st.getSchoolId());
            q.eq(BizCoachSchedule::getCoachId, coachId).eq(BizCoachSchedule::getEnabled, 1);
        } else if (Roles.ADMIN.equals(role)) {
            if (coachId != null) {
                q.eq(BizCoachSchedule::getCoachId, coachId);
            }
        } else {
            throw new BusinessException(403, "无权限查看排班");
        }
        q.orderByAsc(BizCoachSchedule::getDayOfWeek).orderByAsc(BizCoachSchedule::getStartTime);
        List<BizCoachSchedule> rows = scheduleMapper.selectList(q);
        return rows == null ? List.of() : rows;
    }

    @AuditLog(
            module = "TEACHING",
            action = "COACH_SCHEDULE_UPDATE",
            resourceType = "COACH",
            resourceIdSpel = "#coachId != null ? #coachId : ''",
            summary = "更新教练周排班模板")
    @Transactional(rollbackFor = Exception.class)
    public List<BizCoachSchedule> replaceSchedules(
            SecurityUser actor, Long coachId, List<CoachScheduleSlotRequest> slots) {
        SysCoach targetCoach = resolveWritableCoach(actor, coachId);
        List<CoachScheduleSlotRequest> safeSlots = slots == null ? List.of() : slots;

        Map<Integer, List<CoachScheduleSlotRequest>> byDow = new HashMap<>();
        for (CoachScheduleSlotRequest s : safeSlots) {
            if (s == null || s.getDayOfWeek() == null || s.getDayOfWeek() < 1 || s.getDayOfWeek() > 7) {
                throw new BusinessException(400, "星期必须在 1（周一）到 7（周日）之间");
            }
            if (s.getStartTime() == null || s.getEndTime() == null || !s.getStartTime().isBefore(s.getEndTime())) {
                throw new BusinessException(400, "排班开始时间必须早于结束时间");
            }
            int slotMin = normalizeDuration(s.getSlotMinutes());
            s.setSlotMinutes(slotMin);
            byDow.computeIfAbsent(s.getDayOfWeek(), k -> new ArrayList<>()).add(s);
        }

        for (Map.Entry<Integer, List<CoachScheduleSlotRequest>> entry : byDow.entrySet()) {
            List<CoachScheduleSlotRequest> dayList = entry.getValue();
            dayList.sort(Comparator.comparing(CoachScheduleSlotRequest::getStartTime));
            for (int i = 1; i < dayList.size(); i++) {
                CoachScheduleSlotRequest prev = dayList.get(i - 1);
                CoachScheduleSlotRequest curr = dayList.get(i);
                if (prev.getEndTime().isAfter(curr.getStartTime())) {
                    throw new BusinessException(400, "同一星期存在重叠的排班时段，请调整后重试");
                }
            }
        }

        scheduleMapper.delete(new LambdaQueryWrapper<BizCoachSchedule>()
                .eq(BizCoachSchedule::getCoachId, targetCoach.getId()));

        List<BizCoachSchedule> saved = new ArrayList<>(safeSlots.size());
        for (CoachScheduleSlotRequest s : safeSlots) {
            BizCoachSchedule entity = new BizCoachSchedule();
            entity.setSchoolId(targetCoach.getSchoolId());
            entity.setCoachId(targetCoach.getId());
            entity.setDayOfWeek(s.getDayOfWeek());
            entity.setStartTime(s.getStartTime());
            entity.setEndTime(s.getEndTime());
            entity.setSlotMinutes(s.getSlotMinutes());
            entity.setEnabled(Integer.valueOf(0).equals(s.getEnabled()) ? 0 : 1);
            scheduleMapper.insert(entity);
            saved.add(entity);
        }
        return saved;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizCoachLeave submitLeave(SecurityUser actor, CoachLeaveRequest req) {
        if (req == null || req.getLeaveStart() == null || req.getLeaveEnd() == null) {
            throw new BusinessException(400, "请假起止时间不能为空");
        }
        if (!req.getLeaveStart().isBefore(req.getLeaveEnd())) {
            throw new BusinessException(400, "请假开始时间必须早于结束时间");
        }
        if (req.getLeaveEnd().isAfter(req.getLeaveStart().plusDays(MAX_LEAVE_DAYS))) {
            throw new BusinessException(400, "单次请假时长不能超过 " + MAX_LEAVE_DAYS + " 天");
        }
        String reason = req.getReason() == null ? "" : req.getReason().trim();
        if (reason.isEmpty() || reason.length() > 255) {
            throw new BusinessException(400, "请假事由不能为空且不超过 255 字");
        }

        SysCoach targetCoach = resolveWritableCoach(actor, req.getCoachId());
        boolean directApprove = Roles.SCHOOL.equals(actor.getRoleCode()) || Roles.ADMIN.equals(actor.getRoleCode());
        LocalDateTime now = LocalDateTime.now();

        BizCoachLeave leave = new BizCoachLeave();
        leave.setSchoolId(targetCoach.getSchoolId());
        leave.setCoachId(targetCoach.getId());
        leave.setLeaveStart(req.getLeaveStart());
        leave.setLeaveEnd(req.getLeaveEnd());
        leave.setReason(reason);
        leave.setStatus(directApprove ? "APPROVED" : "PENDING");
        if (directApprove) {
            leave.setReviewerUserId(actor.getId());
            leave.setReviewRemark("驾校/管理员登记自动生效");
            leave.setReviewedAt(now);
        }
        leaveMapper.insert(leave);

        if (directApprove) {
            notifyAffectedStudentsForApprovedLeave(leave);
        }
        return leave;
    }

    public List<BizCoachLeave> listLeaves(SecurityUser actor, String status, Long coachId) {
        LambdaQueryWrapper<BizCoachLeave> q = new LambdaQueryWrapper<>();
        String role = actor.getRoleCode();
        if (Roles.COACH.equals(role)) {
            SysCoach own = requireOwnCoach(actor);
            if (coachId != null && !Objects.equals(own.getId(), coachId)) {
                throw new BusinessException(403, "仅可查看本人请假记录");
            }
            q.eq(BizCoachLeave::getCoachId, own.getId());
        } else if (Roles.SCHOOL.equals(role)) {
            if (actor.getSchoolId() == null) {
                return List.of();
            }
            q.eq(BizCoachLeave::getSchoolId, actor.getSchoolId());
            if (coachId != null) {
                requireCoachInSchool(coachId, actor.getSchoolId());
                q.eq(BizCoachLeave::getCoachId, coachId);
            }
        } else if (Roles.ADMIN.equals(role)) {
            if (coachId != null) {
                q.eq(BizCoachLeave::getCoachId, coachId);
            }
        } else {
            throw new BusinessException(403, "无权限查看请假列表");
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizCoachLeave::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizCoachLeave::getCreateTime).orderByDesc(BizCoachLeave::getId);
        List<BizCoachLeave> rows = leaveMapper.selectList(q);
        return rows == null ? List.of() : rows;
    }

    @AuditLog(
            module = "TEACHING",
            action = "COACH_LEAVE_REVIEW",
            resourceType = "COACH_LEAVE",
            resourceIdSpel = "#leaveId",
            summarySpel = "'审批教练请假 id=' + #leaveId + ' -> ' + (#req != null ? #req.decision : '')")
    @Transactional(rollbackFor = Exception.class)
    public LeaveReviewResult reviewLeave(SecurityUser actor, Long leaveId, CoachLeaveReviewRequest req) {
        if (!Roles.SCHOOL.equals(actor.getRoleCode()) && !Roles.ADMIN.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "仅驾校与管理员可审批教练请假");
        }
        BizCoachLeave leave = leaveMapper.selectById(leaveId);
        if (leave == null) {
            throw new BusinessException(404, "请假记录不存在");
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())
                && (actor.getSchoolId() == null || !actor.getSchoolId().equals(leave.getSchoolId()))) {
            throw new BusinessException(403, "无权审批其他驾校教练的请假申请");
        }
        if (!"PENDING".equalsIgnoreCase(leave.getStatus())) {
            throw new BusinessException(400, "仅待审批的请假申请支持审批操作");
        }
        String rawDecision = req == null || req.getDecision() == null
                ? "" : req.getDecision().trim().toUpperCase(Locale.ROOT);
        String targetStatus;
        if ("APPROVE".equals(rawDecision) || "APPROVED".equals(rawDecision)) {
            targetStatus = "APPROVED";
        } else if ("REJECT".equals(rawDecision) || "REJECTED".equals(rawDecision)) {
            targetStatus = "REJECTED";
        } else {
            throw new BusinessException(400, "审批决定仅支持 APPROVE 或 REJECT");
        }

        leave.setStatus(targetStatus);
        leave.setReviewerUserId(actor.getId());
        leave.setReviewRemark(req.getReviewRemark() != null ? req.getReviewRemark().trim() : null);
        leave.setReviewedAt(LocalDateTime.now());
        leaveMapper.updateById(leave);

        int affected = 0;
        if ("APPROVED".equals(targetStatus)) {
            affected = notifyAffectedStudentsForApprovedLeave(leave);
        }
        return new LeaveReviewResult(leave, affected);
    }

    @Transactional(rollbackFor = Exception.class)
    public BizCoachLeave cancelLeave(SecurityUser actor, Long leaveId) {
        BizCoachLeave leave = leaveMapper.selectById(leaveId);
        if (leave == null) {
            throw new BusinessException(404, "请假记录不存在");
        }
        if (Roles.COACH.equals(actor.getRoleCode())) {
            SysCoach own = requireOwnCoach(actor);
            if (!Objects.equals(own.getId(), leave.getCoachId())) {
                throw new BusinessException(403, "仅可撤销本人请假申请");
            }
        } else if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            if (actor.getSchoolId() == null || !actor.getSchoolId().equals(leave.getSchoolId())) {
                throw new BusinessException(403, "无权撤销其他驾校请假记录");
            }
        } else if (!Roles.ADMIN.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "无权限撤销请假");
        }
        String st = leave.getStatus() == null ? "" : leave.getStatus().trim().toUpperCase(Locale.ROOT);
        if (!"PENDING".equals(st) && !"APPROVED".equals(st)) {
            throw new BusinessException(400, "当前状态的请假记录不支持撤销");
        }
        if (leave.getLeaveStart() != null && !leave.getLeaveStart().isAfter(LocalDateTime.now())) {
            throw new BusinessException(400, "请假已开始或已结束，不支持撤销");
        }
        leave.setStatus("CANCELLED");
        leaveMapper.updateById(leave);
        return leave;
    }

    /**
     * 预约落库前校验教练已批请假与周排班模板：未配置排班的存量教练平滑放行，一旦配置排班则强校落入窗口。
     */
    public void assertBookableByScheduleAndLeave(Long coachId, LocalDateTime start, LocalDateTime end) {
        if (coachId == null || start == null || end == null) {
            return;
        }
        List<BizCoachLeave> leaves = leaveMapper.selectList(new LambdaQueryWrapper<BizCoachLeave>()
                .eq(BizCoachLeave::getCoachId, coachId)
                .eq(BizCoachLeave::getStatus, "APPROVED")
                .lt(BizCoachLeave::getLeaveStart, end)
                .gt(BizCoachLeave::getLeaveEnd, start));
        if (leaves != null && !leaves.isEmpty()) {
            for (BizCoachLeave lv : leaves) {
                if (lv != null && AppointmentCommandService.intervalsOverlap(start, end, lv.getLeaveStart(), lv.getLeaveEnd())) {
                    throw new BusinessException(400, "该时段教练已请假/调休，请选择其他空闲时段");
                }
            }
        }

        List<BizCoachSchedule> enabledSchedules = scheduleMapper.selectList(new LambdaQueryWrapper<BizCoachSchedule>()
                .eq(BizCoachSchedule::getCoachId, coachId)
                .eq(BizCoachSchedule::getEnabled, 1));
        if (enabledSchedules == null || enabledSchedules.isEmpty()) {
            return;
        }
        if (!isWithinSchedules(enabledSchedules, start, end)) {
            throw new BusinessException(400, "该时段不在教练周排班时间内，请先查看可约空闲时段");
        }
    }

    /**
     * 非抛异常版本，供首页 AI Copilot 候选空闲时段过滤使用。
     */
    public boolean isIntervalBlockedByScheduleOrLeave(Long coachId, LocalDateTime start, LocalDateTime end) {
        if (coachId == null || start == null || end == null) {
            return false;
        }
        List<BizCoachLeave> leaves = leaveMapper.selectList(new LambdaQueryWrapper<BizCoachLeave>()
                .eq(BizCoachLeave::getCoachId, coachId)
                .eq(BizCoachLeave::getStatus, "APPROVED")
                .lt(BizCoachLeave::getLeaveStart, end)
                .gt(BizCoachLeave::getLeaveEnd, start));
        if (leaves != null) {
            for (BizCoachLeave lv : leaves) {
                if (lv != null && AppointmentCommandService.intervalsOverlap(start, end, lv.getLeaveStart(), lv.getLeaveEnd())) {
                    return true;
                }
            }
        }
        List<BizCoachSchedule> enabledSchedules = scheduleMapper.selectList(new LambdaQueryWrapper<BizCoachSchedule>()
                .eq(BizCoachSchedule::getCoachId, coachId)
                .eq(BizCoachSchedule::getEnabled, 1));
        if (enabledSchedules == null || enabledSchedules.isEmpty()) {
            return false;
        }
        return !isWithinSchedules(enabledSchedules, start, end);
    }

    /**
     * 查询某教练指定日期的可约/不可约时段列表（联动周排班、已批准请假、教练与学员已有活跃预约）。
     */
    public List<AvailableSlotVO> listAvailableSlots(
            SecurityUser actor, Long coachId, LocalDate date, Integer durationMinutes) {
        if (coachId == null || date == null) {
            throw new BusinessException(400, "教练和查询日期不能为空");
        }
        int duration = normalizeDuration(durationMinutes);
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null) {
            throw new BusinessException(404, "教练不存在");
        }

        Long studentId = null;
        if (Roles.STUDENT.equals(actor.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, actor.getId()));
            if (st == null || st.getSchoolId() == null || !Objects.equals(st.getSchoolId(), coach.getSchoolId())) {
                throw new BusinessException(403, "仅可查询所属驾校教练的空闲时段");
            }
            studentId = st.getId();
        } else if (Roles.SCHOOL.equals(actor.getRoleCode())
                && (actor.getSchoolId() == null || !actor.getSchoolId().equals(coach.getSchoolId()))) {
            throw new BusinessException(403, "无权查询其他驾校教练排期");
        } else if (Roles.COACH.equals(actor.getRoleCode())) {
            SysCoach own = requireOwnCoach(actor);
            if (!Objects.equals(own.getSchoolId(), coach.getSchoolId())) {
                throw new BusinessException(403, "无权查询其他驾校教练排期");
            }
        }

        List<BizCoachSchedule> allEnabled = scheduleMapper.selectList(new LambdaQueryWrapper<BizCoachSchedule>()
                .eq(BizCoachSchedule::getCoachId, coachId)
                .eq(BizCoachSchedule::getEnabled, 1)
                .orderByAsc(BizCoachSchedule::getStartTime));

        List<TimeWindow> windows = new ArrayList<>();
        if (allEnabled == null || allEnabled.isEmpty()) {
            windows.add(new TimeWindow(DEFAULT_OPEN_TIME, DEFAULT_CLOSE_TIME));
        } else {
            int dow = date.getDayOfWeek().getValue();
            for (BizCoachSchedule s : allEnabled) {
                if (s != null && Integer.valueOf(dow).equals(s.getDayOfWeek())
                        && s.getStartTime() != null && s.getEndTime() != null
                        && s.getStartTime().isBefore(s.getEndTime())) {
                    windows.add(new TimeWindow(s.getStartTime(), s.getEndTime()));
                }
            }
            windows.sort(Comparator.comparing(TimeWindow::start));
        }
        if (windows.isEmpty()) {
            return List.of();
        }

        LocalDateTime dayStart = date.atStartOfDay();
        LocalDateTime dayEnd = date.plusDays(1).atStartOfDay();
        LocalDateTime now = LocalDateTime.now();

        List<BizCoachLeave> leaves = safeList(leaveMapper.selectList(new LambdaQueryWrapper<BizCoachLeave>()
                .eq(BizCoachLeave::getCoachId, coachId)
                .eq(BizCoachLeave::getStatus, "APPROVED")
                .lt(BizCoachLeave::getLeaveStart, dayEnd)
                .gt(BizCoachLeave::getLeaveEnd, dayStart)));

        final Long currentStudentId = studentId;
        List<BizAppointment> appts = safeList(appointmentMapper.selectList(new LambdaQueryWrapper<BizAppointment>()
                .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                .lt(BizAppointment::getAppointmentTime, dayEnd)
                .apply("COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > {0}", dayStart)
                .and(w -> {
                    w.eq(BizAppointment::getCoachId, coachId);
                    if (currentStudentId != null) {
                        w.or().eq(BizAppointment::getStudentId, currentStudentId);
                    }
                })));

        List<AvailableSlotVO> result = new ArrayList<>();
        for (TimeWindow w : windows) {
            LocalDateTime cursor = date.atTime(w.start());
            LocalDateTime limit = date.atTime(w.end());
            while (!cursor.plusMinutes(duration).isAfter(limit)) {
                LocalDateTime slotEnd = cursor.plusMinutes(duration);
                String reason = evaluateUnavailableReason(cursor, slotEnd, now, leaves, appts, coachId, currentStudentId);
                result.add(new AvailableSlotVO(
                        DT_FMT.format(cursor),
                        DT_FMT.format(slotEnd),
                        HM_FMT.format(cursor) + " - " + HM_FMT.format(slotEnd),
                        duration,
                        reason == null,
                        reason));
                cursor = cursor.plusMinutes(duration);
            }
        }
        return result;
    }

    private String evaluateUnavailableReason(
            LocalDateTime slotStart,
            LocalDateTime slotEnd,
            LocalDateTime now,
            List<BizCoachLeave> leaves,
            List<BizAppointment> appts,
            Long coachId,
            @Nullable Long studentId) {
        if (!slotStart.isAfter(now)) {
            return "时段已过";
        }
        for (BizCoachLeave lv : leaves) {
            if (lv != null && AppointmentCommandService.intervalsOverlap(slotStart, slotEnd, lv.getLeaveStart(), lv.getLeaveEnd())) {
                return "教练请假";
            }
        }
        for (BizAppointment a : appts) {
            if (a == null || a.getAppointmentTime() == null) {
                continue;
            }
            LocalDateTime aEnd = resolveAppointmentEnd(a);
            if (!AppointmentCommandService.intervalsOverlap(slotStart, slotEnd, a.getAppointmentTime(), aEnd)) {
                continue;
            }
            if (Objects.equals(coachId, a.getCoachId())) {
                return "已约满";
            }
            if (studentId != null && Objects.equals(studentId, a.getStudentId())) {
                return "学员时段冲突";
            }
        }
        return null;
    }

    private int notifyAffectedStudentsForApprovedLeave(BizCoachLeave leave) {
        List<BizAppointment> affected = safeList(appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getCoachId, leave.getCoachId())
                        .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                        .lt(BizAppointment::getAppointmentTime, leave.getLeaveEnd())
                        .apply("COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > {0}", leave.getLeaveStart())));
        if (affected.isEmpty()) {
            return 0;
        }
        if (alertNotificationService != null) {
            String coachName = resolveCoachDisplayName(leave.getCoachId());
            for (BizAppointment appt : affected) {
                if (appt == null || appt.getStudentId() == null) {
                    continue;
                }
                SysStudent st = studentMapper.selectById(appt.getStudentId());
                if (st == null || st.getUserId() == null) {
                    continue;
                }
                String apptStr = appt.getAppointmentTime() != null ? DT_FMT.format(appt.getAppointmentTime()) : "";
                alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                        leave.getSchoolId(),
                        st.getUserId(),
                        Roles.STUDENT,
                        "COACH_LEAVE_CONFLICT",
                        AlertNotificationService.SEVERITY_HIGH,
                        "APPOINTMENT",
                        appt.getId(),
                        coachName,
                        "教练调休改约提醒",
                        coachName + "在您预约的 " + apptStr + " 时段已请假/调休，请及时前往练车预约页取消或改约其他时段。",
                        "/app/appointments",
                        "COACH_LEAVE_CONFLICT:L" + leave.getId() + ":A" + appt.getId(),
                        null, null, null, null, null));
            }
        }
        return affected.size();
    }

    private String resolveCoachDisplayName(Long coachId) {
        if (coachId == null) {
            return "带教教练";
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach != null && coach.getUserId() != null && userMapper != null) {
            SysUser u = userMapper.selectById(coach.getUserId());
            if (u != null && u.getNickname() != null && !u.getNickname().isBlank()) {
                return u.getNickname().trim();
            }
            if (u != null && u.getUsername() != null && !u.getUsername().isBlank()) {
                return u.getUsername().trim();
            }
        }
        return "教练#" + coachId;
    }

    private boolean isWithinSchedules(List<BizCoachSchedule> enabledSchedules, LocalDateTime start, LocalDateTime end) {
        if (!start.toLocalDate().equals(end.toLocalDate()) && !end.toLocalTime().equals(LocalTime.MIDNIGHT)) {
            return false;
        }
        int dow = start.getDayOfWeek().getValue();
        LocalTime st = start.toLocalTime();
        LocalTime et = end.toLocalDate().equals(start.toLocalDate()) ? end.toLocalTime() : LocalTime.MAX;
        for (BizCoachSchedule s : enabledSchedules) {
            if (s != null
                    && Integer.valueOf(dow).equals(s.getDayOfWeek())
                    && s.getStartTime() != null
                    && s.getEndTime() != null
                    && !st.isBefore(s.getStartTime())
                    && !et.isAfter(s.getEndTime())) {
                return true;
            }
        }
        return false;
    }

    private SysCoach resolveWritableCoach(SecurityUser actor, Long requestedCoachId) {
        if (Roles.COACH.equals(actor.getRoleCode())) {
            SysCoach own = requireOwnCoach(actor);
            if (requestedCoachId != null && !Objects.equals(own.getId(), requestedCoachId)) {
                throw new BusinessException(403, "教练仅可维护本人排班与请假");
            }
            return own;
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            if (actor.getSchoolId() == null) {
                throw new BusinessException(403, "驾校账号未绑定驾校");
            }
            if (requestedCoachId == null) {
                throw new BusinessException(400, "请选择目标教练");
            }
            return requireCoachInSchool(requestedCoachId, actor.getSchoolId());
        }
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            if (requestedCoachId == null) {
                throw new BusinessException(400, "请指定 coachId");
            }
            SysCoach coach = coachMapper.selectById(requestedCoachId);
            if (coach == null) {
                throw new BusinessException(404, "教练不存在");
            }
            return coach;
        }
        throw new BusinessException(403, "无权限操作教练排班或请假");
    }

    private SysCoach requireOwnCoach(SecurityUser actor) {
        SysCoach own = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getUserId, actor.getId()));
        if (own == null) {
            throw new BusinessException(404, "教练档案不存在");
        }
        return own;
    }

    private SysCoach requireCoachInSchool(Long coachId, Long schoolId) {
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null || !Objects.equals(schoolId, coach.getSchoolId())) {
            throw new BusinessException(403, "教练不存在或不属于本驾校");
        }
        return coach;
    }

    public static int normalizeDuration(Integer raw) {
        if (raw == null) {
            return DEFAULT_DURATION_MINUTES;
        }
        if (!ALLOWED_DURATIONS.contains(raw)) {
            throw new BusinessException(400, "预约时长仅支持 60、90、120 或 180 分钟");
        }
        return raw;
    }

    public static LocalDateTime resolveAppointmentEnd(BizAppointment appt) {
        if (appt.getAppointmentEndTime() != null) {
            return appt.getAppointmentEndTime();
        }
        int mins = (appt.getDurationMinutes() != null && appt.getDurationMinutes() > 0)
                ? appt.getDurationMinutes()
                : DEFAULT_DURATION_MINUTES;
        return appt.getAppointmentTime().plusMinutes(mins);
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private record TimeWindow(LocalTime start, LocalTime end) {
    }
}
