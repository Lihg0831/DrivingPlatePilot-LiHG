package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.StudentTransferCreateRequest;
import com.jiakao.ydt.dto.StudentTransferHandleRequest;
import com.jiakao.ydt.dto.StudentTransferVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizStudentTransferRequest;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizStudentTransferRequestMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 学员换教练与退学审批流转核心服务（包 2 §6.1 / AC-S2-09）。
 */
@Slf4j
@Service
public class StudentTransferService {

    public static final String TYPE_CHANGE_COACH = "CHANGE_COACH";
    public static final String TYPE_WITHDRAW = "WITHDRAW";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    public static final String WITHDRAW_STATUS_WITHDRAWN = "WITHDRAWN";

    private static final int MIN_REASON_LEN = 2;
    private static final int MAX_REASON_LEN = 512;
    private static final int MAX_REMARK_LEN = 255;

    private final BizStudentTransferRequestMapper transferMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final AlertNotificationService alertNotificationService;
    private final StudentWithdrawalBillingHook withdrawalBillingHook;

    @Autowired
    public StudentTransferService(
            BizStudentTransferRequestMapper transferMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizAppointmentMapper appointmentMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider,
            ObjectProvider<StudentWithdrawalBillingHook> withdrawalBillingHookProvider) {
        this(
                transferMapper,
                studentMapper,
                userMapper,
                coachMapper,
                schoolMapper,
                appointmentMapper,
                examRegistrationMapper,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                alertNotificationServiceProvider != null ? alertNotificationServiceProvider.getIfAvailable() : null,
                withdrawalBillingHookProvider != null ? withdrawalBillingHookProvider.getIfAvailable() : null);
    }

    public StudentTransferService(
            BizStudentTransferRequestMapper transferMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizAppointmentMapper appointmentMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            ApplicationEventPublisher eventPublisher,
            AlertNotificationService alertNotificationService) {
        this(transferMapper, studentMapper, userMapper, coachMapper, schoolMapper,
                appointmentMapper, examRegistrationMapper, eventPublisher, alertNotificationService, null);
    }

    public StudentTransferService(
            BizStudentTransferRequestMapper transferMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizAppointmentMapper appointmentMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            ApplicationEventPublisher eventPublisher,
            AlertNotificationService alertNotificationService,
            StudentWithdrawalBillingHook withdrawalBillingHook) {
        this.transferMapper = transferMapper;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.appointmentMapper = appointmentMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.eventPublisher = eventPublisher;
        this.alertNotificationService = alertNotificationService;
        this.withdrawalBillingHook = withdrawalBillingHook;
    }

    @Transactional(rollbackFor = Exception.class)
    public StudentTransferVO createRequest(SecurityUser su, StudentTransferCreateRequest req) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员可提交换教练或退学申请");
        }
        if (req == null) {
            throw new BusinessException(400, "申请参数不能为空");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId()));
        if (st == null || st.getSchoolId() == null || WITHDRAW_STATUS_WITHDRAWN.equalsIgnoreCase(st.getWithdrawStatus())) {
            throw new BusinessException(400, "请先完成驾校报名后再提交学籍异动申请");
        }

        String requestType = normalizeRequestType(req.getRequestType());
        String reason = sanitizeText(req.getReason(), MAX_REASON_LEN);
        if (reason == null || reason.length() < MIN_REASON_LEN) {
            throw new BusinessException(400, "请填写至少 2 字的申请原因");
        }

        Long pendingCount = transferMapper.selectCount(new LambdaQueryWrapper<BizStudentTransferRequest>()
                .eq(BizStudentTransferRequest::getStudentId, st.getId())
                .eq(BizStudentTransferRequest::getStatus, STATUS_PENDING));
        if (pendingCount != null && pendingCount > 0) {
            throw new BusinessException(400, "您已有待审批的换教练或退学申请，请等待驾校处理或先撤销原申请");
        }

        int stage = st.getLearningStage() == null ? 1 : st.getLearningStage();
        Long toCoachId = null;
        if (TYPE_CHANGE_COACH.equals(requestType)) {
            if (stage >= 5) {
                throw new BusinessException(400, "已结业学员无需更换带教教练");
            }
            if (req.getToCoachId() == null || req.getToCoachId() <= 0) {
                throw new BusinessException(400, "请选择需要更换的目标教练");
            }
            if (Objects.equals(req.getToCoachId(), st.getCoachId())) {
                throw new BusinessException(400, "目标教练不能与当前绑定教练相同");
            }
            assertCoachAvailableInSchool(req.getToCoachId(), st.getSchoolId());
            toCoachId = req.getToCoachId();
        } else {
            if (stage >= 5) {
                throw new BusinessException(400, "已结业学员不可申请退学");
            }
        }

        LocalDateTime now = LocalDateTime.now();
        BizStudentTransferRequest entity = new BizStudentTransferRequest();
        entity.setSchoolId(st.getSchoolId());
        entity.setStudentId(st.getId());
        entity.setStudentUserId(su.getId());
        entity.setRequestType(requestType);
        entity.setFromCoachId(st.getCoachId());
        entity.setToCoachId(toCoachId);
        entity.setReason(reason);
        entity.setStatus(STATUS_PENDING);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        transferMapper.insert(entity);

        SysSchool school = schoolMapper != null ? schoolMapper.selectById(st.getSchoolId()) : null;
        if (school != null && school.getUserId() != null) {
            String typeLabel = TYPE_CHANGE_COACH.equals(requestType) ? "更换教练" : "退学";
            notifySafely(
                    st.getSchoolId(),
                    school.getUserId(),
                    Roles.SCHOOL,
                    "STUDENT_TRANSFER_SUBMITTED",
                    AlertNotificationService.SEVERITY_MEDIUM,
                    "STUDENT_TRANSFER",
                    entity.getId(),
                    resolveUserDisplayName(su.getId(), "学员"),
                    "收到新的学员" + typeLabel + "申请",
                    "学员提交了" + typeLabel + "申请，请前往招生与学籍异动审批页及时核实处理。",
                    "/app/enrollments",
                    "TRANSFER_SUBMIT:" + entity.getId());
        }

        return toVo(entity);
    }

    public Page<StudentTransferVO> listRequests(
            SecurityUser su, String status, String requestType, long current, long size) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizStudentTransferRequest> q = new LambdaQueryWrapper<>();
        String role = su.getRoleCode();
        if (Roles.STUDENT.equals(role)) {
            q.eq(BizStudentTransferRequest::getStudentUserId, su.getId());
        } else if (Roles.SCHOOL.equals(role)) {
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "驾校账号未绑定组织范围");
            }
            q.eq(BizStudentTransferRequest::getSchoolId, su.getSchoolId());
        } else if (Roles.COACH.equals(role)) {
            SysCoach myCoach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, su.getId()));
            if (myCoach == null) {
                return new Page<>(safeCurrent, safeSize, 0L);
            }
            q.and(w -> w.eq(BizStudentTransferRequest::getFromCoachId, myCoach.getId())
                    .or().eq(BizStudentTransferRequest::getToCoachId, myCoach.getId()));
        } else if (!Roles.ADMIN.equals(role)) {
            throw new BusinessException(403, "无权查看学籍异动申请");
        }

        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizStudentTransferRequest::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (requestType != null && !requestType.isBlank() && !"ALL".equalsIgnoreCase(requestType.trim())) {
            q.eq(BizStudentTransferRequest::getRequestType, requestType.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizStudentTransferRequest::getCreateTime).orderByDesc(BizStudentTransferRequest::getId);

        Page<BizStudentTransferRequest> rawPage = transferMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizStudentTransferRequest> records = rawPage == null || rawPage.getRecords() == null
                ? List.of() : rawPage.getRecords();

        Page<StudentTransferVO> out = new Page<>(
                rawPage == null ? safeCurrent : rawPage.getCurrent(),
                rawPage == null ? safeSize : rawPage.getSize(),
                rawPage == null ? 0L : rawPage.getTotal());
        out.setRecords(enrichList(records));
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public StudentTransferVO cancelRequest(SecurityUser su, Long id) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可撤销申请");
        }
        if (id == null || id <= 0) {
            throw new BusinessException(400, "申请编号无效");
        }
        BizStudentTransferRequest existing = transferMapper.selectByIdForUpdate(id);
        if (existing == null) {
            throw new BusinessException(404, "学籍异动申请不存在");
        }
        if (!Objects.equals(existing.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "仅可撤销本人提交的学籍异动申请");
        }
        if (!STATUS_PENDING.equalsIgnoreCase(existing.getStatus())) {
            throw new BusinessException(400, "仅待审批的申请支持撤销");
        }
        existing.setStatus(STATUS_CANCELLED);
        existing.setUpdateTime(LocalDateTime.now());
        transferMapper.updateById(existing);
        return toVo(existing);
    }

    @AuditLog(
            module = "STUDENT_OPS",
            action = "STUDENT_TRANSFER_HANDLE",
            resourceType = "STUDENT_TRANSFER",
            resourceIdSpel = "#id",
            summarySpel = "'审批学员异动 #' + #id + ' decision=' + (#req != null ? #req.decision : '')")
    @Transactional(rollbackFor = Exception.class)
    public StudentTransferVO handleRequest(SecurityUser su, Long id, StudentTransferHandleRequest req) {
        if (su == null || (!Roles.SCHOOL.equals(su.getRoleCode()) && !Roles.ADMIN.equals(su.getRoleCode()))) {
            throw new BusinessException(403, "仅驾校或平台管理员可审批学员换教练/退学申请");
        }
        if (id == null || id <= 0 || req == null) {
            throw new BusinessException(400, "审批参数不完整");
        }
        String decision = normalizeDecision(req.getDecision());
        BizStudentTransferRequest record = transferMapper.selectByIdForUpdate(id);
        if (record == null) {
            throw new BusinessException(404, "学籍异动申请不存在");
        }
        if (Roles.SCHOOL.equals(su.getRoleCode())
                && (su.getSchoolId() == null || !Objects.equals(su.getSchoolId(), record.getSchoolId()))) {
            throw new BusinessException(403, "无权审批其他驾校的学员异动申请");
        }
        if (!STATUS_PENDING.equalsIgnoreCase(record.getStatus())) {
            throw new BusinessException(400, "该申请已处理，请勿重复审批");
        }

        LocalDateTime now = LocalDateTime.now();
        String remark = sanitizeText(req.getHandleRemark(), MAX_REMARK_LEN);

        if (STATUS_REJECTED.equals(decision)) {
            record.setStatus(STATUS_REJECTED);
            record.setHandlerUserId(su.getId());
            record.setHandleRemark(remark);
            record.setHandledAt(now);
            record.setUpdateTime(now);
            transferMapper.updateById(record);

            String typeLabel = TYPE_CHANGE_COACH.equals(record.getRequestType()) ? "更换教练" : "退学";
            notifySafely(
                    record.getSchoolId(),
                    record.getStudentUserId(),
                    Roles.STUDENT,
                    "STUDENT_TRANSFER_REJECTED",
                    AlertNotificationService.SEVERITY_INFO,
                    "STUDENT_TRANSFER",
                    record.getId(),
                    typeLabel + "申请",
                    "您的" + typeLabel + "申请未通过审核",
                    remark != null ? "审批说明：" + remark : "请联系驾校进一步确认。",
                    "/app/my-driving",
                    "TRANSFER_REJECT:" + record.getId());
            return toVo(record);
        }

        SysStudent st = studentMapper.selectById(record.getStudentId());
        if (st == null) {
            throw new BusinessException(404, "学员档案不存在");
        }
        if (!Objects.equals(st.getSchoolId(), record.getSchoolId())) {
            throw new BusinessException(400, "学员当前所属驾校已变更，无法执行该审批");
        }

        int cancelledAppointments = 0;
        int closedExamRegs = 0;

        if (TYPE_CHANGE_COACH.equals(record.getRequestType())) {
            assertCoachAvailableInSchool(record.getToCoachId(), record.getSchoolId());
            Long oldCoachId = st.getCoachId() != null ? st.getCoachId() : record.getFromCoachId();
            st.setCoachId(record.getToCoachId());
            studentMapper.updateById(st);

            record.setStatus(STATUS_APPROVED);
            record.setHandlerUserId(su.getId());
            record.setHandleRemark(remark);
            record.setHandledAt(now);
            record.setUpdateTime(now);
            transferMapper.updateById(record);

            if (eventPublisher != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.studentCoachChanged(
                        record.getSchoolId(), oldCoachId, record.getToCoachId(), st.getId(), st.getUserId()));
            }
            notifyCoachChangedParticipants(record, oldCoachId, st.getUserId());
        } else if (TYPE_WITHDRAW.equals(record.getRequestType())) {
            int stage = st.getLearningStage() == null ? 1 : st.getLearningStage();
            if (stage >= 5) {
                throw new BusinessException(400, "已结业学员不可办理退学");
            }
            Long oldSchoolId = st.getSchoolId();
            Long oldCoachId = st.getCoachId() != null ? st.getCoachId() : record.getFromCoachId();

            cancelledAppointments = appointmentMapper.update(null, new LambdaUpdateWrapper<BizAppointment>()
                    .eq(BizAppointment::getStudentId, st.getId())
                    .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                    .set(BizAppointment::getStatus, "CANCELLED")
                    .set(BizAppointment::getUpdateTime, now));

            closedExamRegs = examRegistrationMapper.update(null, new LambdaUpdateWrapper<BizExamRegistration>()
                    .eq(BizExamRegistration::getStudentId, st.getId())
                    .eq(BizExamRegistration::getStatus, "SUBMITTED")
                    .set(BizExamRegistration::getStatus, "REJECTED")
                    .set(BizExamRegistration::getRemark, "学员退学系统自动关闭")
                    .set(BizExamRegistration::getUpdateTime, now));

            // 严守 Review Focus #4：必须通过 LambdaUpdateWrapper 显式将可空归属列置 NULL
            studentMapper.update(null, new LambdaUpdateWrapper<SysStudent>()
                    .eq(SysStudent::getId, st.getId())
                    .set(SysStudent::getSchoolId, null)
                    .set(SysStudent::getCoachId, null)
                    .set(SysStudent::getWithdrawStatus, WITHDRAW_STATUS_WITHDRAWN)
                    .set(SysStudent::getWithdrawnAt, now));

            userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                    .eq(SysUser::getId, st.getUserId())
                    .set(SysUser::getSchoolId, null)
                    .set(SysUser::getUpdateTime, now));

            record.setStatus(STATUS_APPROVED);
            record.setHandlerUserId(su.getId());
            record.setHandleRemark(remark);
            record.setHandledAt(now);
            record.setUpdateTime(now);
            transferMapper.updateById(record);

            if (withdrawalBillingHook != null) {
                withdrawalBillingHook.onStudentWithdrawn(st.getUserId(), oldSchoolId, record.getId());
            }

            if (eventPublisher != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.studentWithdrawn(
                        oldSchoolId, oldCoachId, st.getId(), st.getUserId()));
            }
            notifyWithdrawnParticipants(record, oldSchoolId, oldCoachId, st.getUserId(), cancelledAppointments, closedExamRegs);
        } else {
            throw new BusinessException(400, "不支持的异动类型：" + record.getRequestType());
        }

        StudentTransferVO vo = toVo(record);
        vo.setCancelledAppointmentCount(cancelledAppointments);
        vo.setClosedExamRegistrationCount(closedExamRegs);
        return vo;
    }

    private void assertCoachAvailableInSchool(Long coachId, Long schoolId) {
        if (coachId == null) {
            throw new BusinessException(400, "目标教练不能为空");
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null || !Objects.equals(coach.getSchoolId(), schoolId)) {
            throw new BusinessException(400, "目标教练不存在或不属于当前驾校");
        }
        if (coach.getAuditStatus() != null && !"APPROVED".equalsIgnoreCase(coach.getAuditStatus())) {
            throw new BusinessException(400, "目标教练尚未通过入驻审核，暂不可选");
        }
        if (coach.getUserId() != null && userMapper != null) {
            SysUser coachUser = userMapper.selectById(coach.getUserId());
            if (coachUser != null && Integer.valueOf(0).equals(coachUser.getStatus())) {
                throw new BusinessException(400, "目标教练账号已停用，暂不可选");
            }
        }
    }

    private void notifyCoachChangedParticipants(BizStudentTransferRequest record, Long oldCoachId, Long studentUserId) {
        String studentName = resolveUserDisplayName(studentUserId, "学员");
        notifySafely(
                record.getSchoolId(),
                studentUserId,
                Roles.STUDENT,
                "STUDENT_COACH_CHANGED",
                AlertNotificationService.SEVERITY_INFO,
                "STUDENT_TRANSFER",
                record.getId(),
                "更换教练",
                "您的更换教练申请已通过",
                "驾校已为您切换至新教练，相关练车群与沟通会话将自动完成同步。",
                "/app/my-driving",
                "TRANSFER_APPROVE_STU:" + record.getId());

        if (record.getToCoachId() != null) {
            SysCoach newCoach = coachMapper.selectById(record.getToCoachId());
            if (newCoach != null && newCoach.getUserId() != null) {
                notifySafely(
                        record.getSchoolId(),
                        newCoach.getUserId(),
                        Roles.COACH,
                        "STUDENT_COACH_ASSIGNED",
                        AlertNotificationService.SEVERITY_INFO,
                        "STUDENT",
                        record.getStudentId(),
                        studentName,
                        "有新学员转入您的名下",
                        "学员 " + studentName + " 已通过驾校审批转入您的带教列表，并自动加入您的练车群。",
                        "/app/my-students",
                        "TRANSFER_TO_COACH:" + record.getId());
            }
        }
        if (oldCoachId != null) {
            SysCoach oldCoach = coachMapper.selectById(oldCoachId);
            if (oldCoach != null && oldCoach.getUserId() != null) {
                notifySafely(
                        record.getSchoolId(),
                        oldCoach.getUserId(),
                        Roles.COACH,
                        "STUDENT_COACH_LEFT",
                        AlertNotificationService.SEVERITY_INFO,
                        "STUDENT",
                        record.getStudentId(),
                        studentName,
                        "学员已更换其他带教教练",
                        "学员 " + studentName + " 已通过驾校审批转出至其他教练。",
                        "/app/my-students",
                        "TRANSFER_FROM_COACH:" + record.getId());
            }
        }
    }

    private void notifyWithdrawnParticipants(
            BizStudentTransferRequest record,
            Long oldSchoolId,
            Long oldCoachId,
            Long studentUserId,
            int cancelledAppointments,
            int closedExamRegs) {
        String studentName = resolveUserDisplayName(studentUserId, "学员");
        notifySafely(
                oldSchoolId,
                studentUserId,
                Roles.STUDENT,
                "STUDENT_WITHDRAWN",
                AlertNotificationService.SEVERITY_INFO,
                "STUDENT_TRANSFER",
                record.getId(),
                "退学办理",
                "您的退学申请已审核通过",
                "系统已自动取消 " + cancelledAppointments + " 条未开始练车预约、关闭 " + closedExamRegs + " 条待审报考，原群聊与私聊已转为只读归档。",
                "/app/my-driving",
                "TRANSFER_WITHDRAW_STU:" + record.getId());

        if (oldCoachId != null) {
            SysCoach oldCoach = coachMapper.selectById(oldCoachId);
            if (oldCoach != null && oldCoach.getUserId() != null) {
                notifySafely(
                        oldSchoolId,
                        oldCoach.getUserId(),
                        Roles.COACH,
                        "STUDENT_WITHDRAWN_COACH",
                        AlertNotificationService.SEVERITY_INFO,
                        "STUDENT",
                        record.getStudentId(),
                        studentName,
                        "名下学员已办理退学",
                        "学员 " + studentName + " 的退学申请已通过驾校审批，其未开始预约已自动取消并退出练车群。",
                        "/app/my-students",
                        "TRANSFER_WITHDRAW_COACH:" + record.getId());
            }
        }
    }

    private void notifySafely(
            Long schoolId,
            Long recipientUserId,
            String recipientRole,
            String ruleCode,
            String severity,
            String targetType,
            Long targetId,
            String targetName,
            String title,
            String content,
            String actionPath,
            String dedupKey) {
        if (alertNotificationService == null || recipientUserId == null) {
            return;
        }
        try {
            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    schoolId, recipientUserId, recipientRole, ruleCode, severity,
                    targetType, targetId, targetName, title, content, actionPath, dedupKey,
                    null, null, null, null, null));
        } catch (Throwable ex) {
            log.warn("transfer_alert_emit_failed recipientUserId={} ruleCode={} errorType={}",
                    recipientUserId, ruleCode, ex.getClass().getSimpleName());
        }
    }

    private StudentTransferVO toVo(BizStudentTransferRequest record) {
        List<StudentTransferVO> enriched = enrichList(List.of(record));
        return enriched.isEmpty() ? StudentTransferVO.from(record, null, null, null, null, null, null) : enriched.get(0);
    }

    private List<StudentTransferVO> enrichList(List<BizStudentTransferRequest> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> studentIds = new LinkedHashSet<>();
        Set<Long> coachIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BizStudentTransferRequest r : records) {
            if (r.getSchoolId() != null) schoolIds.add(r.getSchoolId());
            if (r.getStudentId() != null) studentIds.add(r.getStudentId());
            if (r.getStudentUserId() != null) userIds.add(r.getStudentUserId());
            if (r.getFromCoachId() != null) coachIds.add(r.getFromCoachId());
            if (r.getToCoachId() != null) coachIds.add(r.getToCoachId());
            if (r.getHandlerUserId() != null) userIds.add(r.getHandlerUserId());
        }

        Map<Long, String> schoolNames = new HashMap<>();
        if (schoolMapper != null && !schoolIds.isEmpty()) {
            List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
            if (schools != null) {
                for (SysSchool s : schools) {
                    if (s != null && s.getId() != null) {
                        schoolNames.put(s.getId(),
                                s.getShortName() != null && !s.getShortName().isBlank() ? s.getShortName().trim() : s.getName());
                    }
                }
            }
        }

        Map<Long, Integer> studentStages = new HashMap<>();
        if (studentMapper != null && !studentIds.isEmpty()) {
            List<SysStudent> students = studentMapper.selectBatchIds(studentIds);
            if (students != null) {
                for (SysStudent s : students) {
                    if (s != null && s.getId() != null) {
                        studentStages.put(s.getId(), s.getLearningStage());
                    }
                }
            }
        }

        Map<Long, Long> coachUserIdMap = new HashMap<>();
        if (coachMapper != null && !coachIds.isEmpty()) {
            List<SysCoach> coaches = coachMapper.selectBatchIds(coachIds);
            if (coaches != null) {
                for (SysCoach c : coaches) {
                    if (c != null && c.getId() != null && c.getUserId() != null) {
                        coachUserIdMap.put(c.getId(), c.getUserId());
                        userIds.add(c.getUserId());
                    }
                }
            }
        }

        Map<Long, String> userNames = new HashMap<>();
        if (userMapper != null && !userIds.isEmpty()) {
            List<SysUser> users = userMapper.selectBatchIds(userIds);
            if (users != null) {
                for (SysUser u : users) {
                    if (u != null && u.getId() != null) {
                        String label = (u.getNickname() != null && !u.getNickname().isBlank())
                                ? u.getNickname().trim() : u.getUsername();
                        userNames.put(u.getId(), label);
                    }
                }
            }
        }

        return records.stream().map(r -> {
            String fromCoachName = r.getFromCoachId() != null
                    ? userNames.get(coachUserIdMap.get(r.getFromCoachId())) : null;
            String toCoachName = r.getToCoachId() != null
                    ? userNames.get(coachUserIdMap.get(r.getToCoachId())) : null;
            return StudentTransferVO.from(
                    r,
                    r.getSchoolId() != null ? schoolNames.get(r.getSchoolId()) : null,
                    r.getStudentUserId() != null ? userNames.get(r.getStudentUserId()) : null,
                    r.getStudentId() != null ? studentStages.get(r.getStudentId()) : null,
                    fromCoachName,
                    toCoachName,
                    r.getHandlerUserId() != null ? userNames.get(r.getHandlerUserId()) : null);
        }).toList();
    }

    private String resolveUserDisplayName(Long userId, String fallback) {
        if (userMapper == null || userId == null) {
            return fallback;
        }
        SysUser u = userMapper.selectById(userId);
        if (u == null) {
            return fallback;
        }
        if (u.getNickname() != null && !u.getNickname().isBlank()) {
            return u.getNickname().trim();
        }
        return u.getUsername() != null && !u.getUsername().isBlank() ? u.getUsername().trim() : fallback;
    }

    private static String normalizeRequestType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择申请类型（CHANGE_COACH 或 WITHDRAW）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (TYPE_CHANGE_COACH.equals(upper) || TYPE_WITHDRAW.equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "不支持的学籍异动类型：" + raw);
    }

    private static String normalizeDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择审批结果（APPROVE 或 REJECT）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("APPROVE".equals(upper) || STATUS_APPROVED.equals(upper)) {
            return STATUS_APPROVED;
        }
        if ("REJECT".equals(upper) || STATUS_REJECTED.equals(upper)) {
            return STATUS_REJECTED;
        }
        throw new BusinessException(400, "不支持的审批结论：" + raw);
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
