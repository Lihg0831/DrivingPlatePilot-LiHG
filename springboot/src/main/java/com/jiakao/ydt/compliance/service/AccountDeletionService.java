package com.jiakao.ydt.compliance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.AccountDeletionRequest;
import com.jiakao.ydt.compliance.dto.AccountDeletionStatusVO;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeRequest;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeVO;
import com.jiakao.ydt.compliance.entity.BizAccountDeletionRequest;
import com.jiakao.ydt.compliance.mapper.BizAccountDeletionRequestMapper;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.insurance.entity.BizInsuranceClaim;
import com.jiakao.ydt.insurance.mapper.BizInsuranceClaimMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.sms.dto.SmsSendVO;
import com.jiakao.ydt.sms.service.SmsOtpService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * PIPL 合规中心 — 账号注销、7 天冷静期与到期不可逆匿名化擦除服务（FEAT-04 / AG-5）。
 */
@Slf4j
@Service
public class AccountDeletionService {

    public static final String STATUS_NONE = "NONE";
    public static final String STATUS_PENDING_COOLDOWN = "PENDING_COOLDOWN";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_COMPLETED = "COMPLETED";

    public static final String CHANNEL_SMS_OTP = "SMS_OTP";
    public static final String CHANNEL_EMAIL_OTP = "EMAIL_OTP";

    private static final String EMAIL_CODE_PREFIX = "sec:compliance:del:email:";
    private static final String EMAIL_ATT_PREFIX = "sec:compliance:del:email:att:";
    private static final String EMAIL_COOLDOWN_PREFIX = "rl:compliance:del:cd:";

    private final BizAccountDeletionRequestMapper deletionRequestMapper;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    @Nullable
    private final BizTuitionOrderMapper tuitionOrderMapper;
    @Nullable
    private final BizTuitionBillMapper tuitionBillMapper;
    @Nullable
    private final BizRefundRequestMapper refundRequestMapper;
    @Nullable
    private final BizSchoolLedgerMapper schoolLedgerMapper;
    @Nullable
    private final BizInsuranceClaimMapper insuranceClaimMapper;
    @Nullable
    private final BizChatMessageMapper chatMessageMapper;
    @Nullable
    private final SmsOtpService smsOtpService;
    @Nullable
    private final VerificationChannelRouter verificationChannelRouter;
    private final SecurityStateStore stateStore;
    @Nullable
    private final RefreshTokenService refreshTokenService;
    @Nullable
    private final ChatSessionEvictor chatSessionEvictor;
    private final PasswordEncoder passwordEncoder;
    private final ComplianceProperties complianceProperties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public AccountDeletionService(
            BizAccountDeletionRequestMapper deletionRequestMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            ObjectProvider<BizTuitionOrderMapper> tuitionOrderMapperProvider,
            ObjectProvider<BizTuitionBillMapper> tuitionBillMapperProvider,
            ObjectProvider<BizRefundRequestMapper> refundRequestMapperProvider,
            ObjectProvider<BizSchoolLedgerMapper> schoolLedgerMapperProvider,
            ObjectProvider<BizInsuranceClaimMapper> insuranceClaimMapperProvider,
            ObjectProvider<BizChatMessageMapper> chatMessageMapperProvider,
            ObjectProvider<SmsOtpService> smsOtpServiceProvider,
            ObjectProvider<VerificationChannelRouter> verificationChannelRouterProvider,
            ObjectProvider<SecurityStateStore> stateStoreProvider,
            ObjectProvider<RefreshTokenService> refreshTokenServiceProvider,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            PasswordEncoder passwordEncoder,
            ComplianceProperties complianceProperties) {
        this(
                deletionRequestMapper, userMapper, studentMapper, coachMapper, schoolMapper, enrollmentMapper,
                tuitionOrderMapperProvider == null ? null : tuitionOrderMapperProvider.getIfAvailable(),
                tuitionBillMapperProvider == null ? null : tuitionBillMapperProvider.getIfAvailable(),
                refundRequestMapperProvider == null ? null : refundRequestMapperProvider.getIfAvailable(),
                schoolLedgerMapperProvider == null ? null : schoolLedgerMapperProvider.getIfAvailable(),
                insuranceClaimMapperProvider == null ? null : insuranceClaimMapperProvider.getIfAvailable(),
                chatMessageMapperProvider == null ? null : chatMessageMapperProvider.getIfAvailable(),
                smsOtpServiceProvider == null ? null : smsOtpServiceProvider.getIfAvailable(),
                verificationChannelRouterProvider == null ? null : verificationChannelRouterProvider.getIfAvailable(),
                stateStoreProvider != null && stateStoreProvider.getIfAvailable() != null
                        ? stateStoreProvider.getIfAvailable() : new SecurityStateStore(),
                refreshTokenServiceProvider == null ? null : refreshTokenServiceProvider.getIfAvailable(),
                chatSessionEvictorProvider == null ? null : chatSessionEvictorProvider.getIfAvailable(),
                passwordEncoder,
                complianceProperties,
                Clock.system(LegalDocumentService.SHANGHAI_ZONE)
        );
    }

    public AccountDeletionService(
            BizAccountDeletionRequestMapper deletionRequestMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            @Nullable BizTuitionOrderMapper tuitionOrderMapper,
            @Nullable BizTuitionBillMapper tuitionBillMapper,
            @Nullable BizRefundRequestMapper refundRequestMapper,
            @Nullable BizSchoolLedgerMapper schoolLedgerMapper,
            @Nullable BizInsuranceClaimMapper insuranceClaimMapper,
            @Nullable BizChatMessageMapper chatMessageMapper,
            @Nullable SmsOtpService smsOtpService,
            @Nullable VerificationChannelRouter verificationChannelRouter,
            SecurityStateStore stateStore,
            @Nullable RefreshTokenService refreshTokenService,
            @Nullable ChatSessionEvictor chatSessionEvictor,
            PasswordEncoder passwordEncoder,
            ComplianceProperties complianceProperties,
            Clock clock) {
        this.deletionRequestMapper = Objects.requireNonNull(deletionRequestMapper, "deletionRequestMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.enrollmentMapper = Objects.requireNonNull(enrollmentMapper, "enrollmentMapper");
        this.tuitionOrderMapper = tuitionOrderMapper;
        this.tuitionBillMapper = tuitionBillMapper;
        this.refundRequestMapper = refundRequestMapper;
        this.schoolLedgerMapper = schoolLedgerMapper;
        this.insuranceClaimMapper = insuranceClaimMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.smsOtpService = smsOtpService;
        this.verificationChannelRouter = verificationChannelRouter;
        this.stateStore = stateStore == null ? new SecurityStateStore() : stateStore;
        this.refreshTokenService = refreshTokenService;
        this.chatSessionEvictor = chatSessionEvictor;
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder");
        this.complianceProperties = complianceProperties == null ? new ComplianceProperties() : complianceProperties;
        this.clock = clock == null ? Clock.system(LegalDocumentService.SHANGHAI_ZONE) : clock;
    }

    public DeletionSendCodeVO sendDeletionCode(Long userId, DeletionSendCodeRequest req, String clientIp) {
        SysUser user = requireActiveUser(userId);
        assertRoleAndBindingAllowed(user);

        String channel = normalizeChannel(req == null ? null : req.getChannel());
        if (CHANNEL_SMS_OTP.equals(channel)) {
            if (isBlank(user.getPhone())) {
                throw new BusinessException(400, "您的账号尚未绑定手机号，请先在个人资料绑定手机号或改用邮箱验证");
            }
            if (smsOtpService == null) {
                throw new BusinessException(503, "短信验证码服务暂不可用");
            }
            SmsSendVO sendVO = smsOtpService.issueAndSendOtpAfterCaptcha("ACCOUNT_DELETE", user.getPhone(), clientIp);
            return new DeletionSendCodeVO(CHANNEL_SMS_OTP, sendVO.maskedPhone(), sendVO.cooldownSeconds(), sendVO.degraded());
        }

        if (isBlank(user.getEmail())) {
            throw new BusinessException(400, "您的账号尚未绑定邮箱，请先在个人资料绑定邮箱或改用手机短信验证");
        }
        if (verificationChannelRouter == null) {
            throw new BusinessException(503, "邮箱验证码服务暂不可用");
        }
        String cdKey = EMAIL_COOLDOWN_PREFIX + userId;
        if (stateStore.get(cdKey).isPresent()) {
            throw new BusinessException(429, "验证码发送过于频繁，请 60 秒后再试");
        }

        String email = user.getEmail().trim();
        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        int ttlSeconds = Math.max(60, complianceProperties.getDeletionCodeTtlSeconds());
        String codeKey = EMAIL_CODE_PREFIX + userId;
        String attKey = EMAIL_ATT_PREFIX + userId;

        stateStore.put(cdKey, "1", Duration.ofSeconds(60));
        stateStore.put(codeKey, RefreshTokenService.sha256Hex(code), Duration.ofSeconds(ttlSeconds));
        stateStore.delete(attKey);

        int expireMinutes = Math.max(1, (ttlSeconds + 59) / 60);
        try {
            verificationChannelRouter.sendEmailCode(new VerificationMessage(
                    email,
                    code,
                    "ACCOUNT_DELETE",
                    "【驾考直通车】账号注销安全验证码",
                    "账号注销安全验证",
                    "您正在申请注销驾考直通车账号（提交后将进入 7 天冷静期）。请输入以下 6 位一次性验证码确认操作：",
                    expireMinutes
            ));
        } catch (RuntimeException ex) {
            stateStore.delete(codeKey);
            stateStore.delete(cdKey);
            throw ex;
        }
        return new DeletionSendCodeVO(CHANNEL_EMAIL_OTP, DevLogVerificationChannel.maskEmail(email), 60, false);
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "ACCOUNT_DELETION_REQUEST",
            resourceType = "ACCOUNT_DELETION",
            resourceIdSpel = "#result?.requestId",
            summary = "通过二次校验并提交账号注销申请（进入冷静期）")
    @Transactional(rollbackFor = Exception.class)
    public AccountDeletionStatusVO requestDeletion(Long userId, AccountDeletionRequest req) {
        if (req == null) {
            throw new BusinessException(400, "注销申请参数不能为空");
        }
        SysUser user = requireActiveUser(userId);
        assertRoleAndBindingAllowed(user);
        assertSchoolSettledAndNoActiveStudents(user);

        BizAccountDeletionRequest existingPending = findPendingCooldown(userId);
        if (existingPending != null) {
            throw new BusinessException(409, "您已有处于冷静期中的注销申请，可在到期前随时撤销");
        }

        String channel = normalizeChannel(req.getChannel());
        verifyOtpForDeletion(user, channel, req.getCode());
        assertNoBlockingObligations(userId);

        LocalDateTime now = LocalDateTime.now(clock);
        int cooldownDays = Math.max(1, complianceProperties.getDeletionCooldownDays());
        BizAccountDeletionRequest entity = new BizAccountDeletionRequest();
        entity.setUserId(userId);
        entity.setStatus(STATUS_PENDING_COOLDOWN);
        entity.setCooldownUntil(now.plusDays(cooldownDays));
        entity.setReason(truncate(req.getReason(), 255));
        entity.setVerifiedByChannel(channel);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        deletionRequestMapper.insert(entity);

        return toStatusVO(user, entity);
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "ACCOUNT_DELETION_CANCEL",
            resourceType = "ACCOUNT_DELETION",
            resourceIdSpel = "#result?.requestId",
            summary = "用户在冷静期内撤销账号注销申请")
    @Transactional(rollbackFor = Exception.class)
    public AccountDeletionStatusVO cancelDeletion(Long userId) {
        SysUser user = requireActiveUser(userId);
        BizAccountDeletionRequest pending = findPendingCooldown(userId);
        if (pending == null) {
            throw new BusinessException(404, "当前没有可撤销的注销申请");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        pending.setStatus(STATUS_CANCELLED);
        pending.setUpdatedAt(now);
        deletionRequestMapper.updateById(pending);
        return toStatusVO(user, pending);
    }

    public AccountDeletionStatusVO getDeletionStatus(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(404, "用户不存在");
        }
        BizAccountDeletionRequest latest = deletionRequestMapper.selectOne(
                new LambdaQueryWrapper<BizAccountDeletionRequest>()
                        .eq(BizAccountDeletionRequest::getUserId, userId)
                        .orderByDesc(BizAccountDeletionRequest::getCreatedAt)
                        .orderByDesc(BizAccountDeletionRequest::getId)
                        .last("LIMIT 1"));
        return toStatusVO(user, latest);
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "ACCOUNT_DELETION_EXECUTE",
            resourceType = "USER",
            resourceIdSpel = "#request?.userId",
            summary = "冷静期届满执行账号不可逆匿名化擦除")
    @Transactional(rollbackFor = Exception.class)
    public boolean anonymizeUserAccount(BizAccountDeletionRequest request) {
        if (request == null || request.getId() == null || request.getUserId() == null) {
            return false;
        }
        BizAccountDeletionRequest current = deletionRequestMapper.selectById(request.getId());
        if (current == null || !STATUS_PENDING_COOLDOWN.equals(current.getStatus())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (current.getCooldownUntil() != null && current.getCooldownUntil().isAfter(now)) {
            return false;
        }

        Long userId = current.getUserId();
        SysUser user = userMapper.selectById(userId);
        String oldPhone = user == null ? null : user.getPhone();

        SysStudent student = studentMapper.selectOne(
                new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, userId));
        String oldIdCardHash = student == null ? null : student.getIdCardHash();

        if (user != null) {
            int nextVersion = (user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1;
            userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                    .eq(SysUser::getId, userId)
                    .set(SysUser::getUsername, "deleted_user_" + userId)
                    .set(SysUser::getNickname, "已注销用户#" + userId)
                    .set(SysUser::getPhone, null)
                    .set(SysUser::getEmail, null)
                    .set(SysUser::getAvatar, null)
                    .set(SysUser::getPassword, passwordEncoder.encode(UUID.randomUUID().toString()))
                    .set(SysUser::getStatus, 0)
                    .set(SysUser::getTokenVersion, nextVersion)
                    .set(SysUser::getUpdateTime, now));
        }

        if (student != null) {
            studentMapper.update(null, new LambdaUpdateWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, userId)
                    .set(SysStudent::getIdCardNo, null)
                    .set(SysStudent::getIdCardCipher, null)
                    .set(SysStudent::getIdCardHash, null)
                    .set(SysStudent::getIdCardMasked, null));
        }

        coachMapper.update(null, new LambdaUpdateWrapper<SysCoach>()
                .eq(SysCoach::getUserId, userId)
                .set(SysCoach::getLicenseNo, null));

        // 保留财务订单金额与流水号，仅抹除个人联系信息
        Set<Long> enrollmentIds = new LinkedHashSet<>();
        Set<Long> orderIds = new LinkedHashSet<>();
        if (tuitionOrderMapper != null) {
            List<BizTuitionOrder> orders = tuitionOrderMapper.selectList(
                    new LambdaQueryWrapper<BizTuitionOrder>()
                            .eq(BizTuitionOrder::getStudentUserId, userId));
            if (orders != null) {
                for (BizTuitionOrder o : orders) {
                    if (o == null) continue;
                    if (o.getId() != null) orderIds.add(o.getId());
                    if (o.getEnrollmentId() != null) enrollmentIds.add(o.getEnrollmentId());
                }
            }
            tuitionOrderMapper.update(null, new LambdaUpdateWrapper<BizTuitionOrder>()
                    .eq(BizTuitionOrder::getStudentUserId, userId)
                    .set(BizTuitionOrder::getApplicantName, "已注销用户")
                    .set(BizTuitionOrder::getPhone, null)
                    .set(BizTuitionOrder::getEmail, null)
                    .set(BizTuitionOrder::getUpdateTime, now));
        }

        anonymizeEnrollments(enrollmentIds, orderIds, oldPhone, oldIdCardHash, now);

        if (chatMessageMapper != null) {
            chatMessageMapper.update(null, new LambdaUpdateWrapper<BizChatMessage>()
                    .eq(BizChatMessage::getSenderUserId, userId)
                    .set(BizChatMessage::getSenderNameSnapshot, "已注销用户"));
        }

        current.setStatus(STATUS_COMPLETED);
        current.setExecutedAt(now);
        current.setUpdatedAt(now);
        deletionRequestMapper.updateById(current);

        if (refreshTokenService != null) {
            refreshTokenService.revokeAllForUser(userId);
        }
        if (chatSessionEvictor != null) {
            try {
                chatSessionEvictor.evictIdentity("USER:" + userId, "账号已注销");
            } catch (RuntimeException ex) {
                log.warn("deletion_evict_ws_failed userId={} err={}", userId, ex.getClass().getSimpleName());
            }
        }
        return true;
    }

    private void anonymizeEnrollments(
            Set<Long> enrollmentIds,
            Set<Long> orderIds,
            @Nullable String oldPhone,
            @Nullable String oldIdCardHash,
            LocalDateTime now) {
        if (!enrollmentIds.isEmpty()) {
            enrollmentMapper.update(null, new LambdaUpdateWrapper<BizEnrollment>()
                    .in(BizEnrollment::getId, enrollmentIds)
                    .set(BizEnrollment::getApplicantName, "已注销用户")
                    .set(BizEnrollment::getPhone, null)
                    .set(BizEnrollment::getIdCard, null)
                    .set(BizEnrollment::getIdCardCipher, null)
                    .set(BizEnrollment::getIdCardHash, null)
                    .set(BizEnrollment::getIdCardMasked, null)
                    .set(BizEnrollment::getUpdateTime, now));
        }
        if (!orderIds.isEmpty()) {
            enrollmentMapper.update(null, new LambdaUpdateWrapper<BizEnrollment>()
                    .in(BizEnrollment::getOrderId, orderIds)
                    .set(BizEnrollment::getApplicantName, "已注销用户")
                    .set(BizEnrollment::getPhone, null)
                    .set(BizEnrollment::getIdCard, null)
                    .set(BizEnrollment::getIdCardCipher, null)
                    .set(BizEnrollment::getIdCardHash, null)
                    .set(BizEnrollment::getIdCardMasked, null)
                    .set(BizEnrollment::getUpdateTime, now));
        }
        if (!isBlank(oldPhone)) {
            enrollmentMapper.update(null, new LambdaUpdateWrapper<BizEnrollment>()
                    .eq(BizEnrollment::getPhone, oldPhone.trim())
                    .set(BizEnrollment::getApplicantName, "已注销用户")
                    .set(BizEnrollment::getPhone, null)
                    .set(BizEnrollment::getIdCard, null)
                    .set(BizEnrollment::getIdCardCipher, null)
                    .set(BizEnrollment::getIdCardHash, null)
                    .set(BizEnrollment::getIdCardMasked, null)
                    .set(BizEnrollment::getUpdateTime, now));
        }
        if (!isBlank(oldIdCardHash)) {
            enrollmentMapper.update(null, new LambdaUpdateWrapper<BizEnrollment>()
                    .eq(BizEnrollment::getIdCardHash, oldIdCardHash.trim())
                    .set(BizEnrollment::getApplicantName, "已注销用户")
                    .set(BizEnrollment::getPhone, null)
                    .set(BizEnrollment::getIdCard, null)
                    .set(BizEnrollment::getIdCardCipher, null)
                    .set(BizEnrollment::getIdCardHash, null)
                    .set(BizEnrollment::getIdCardMasked, null)
                    .set(BizEnrollment::getUpdateTime, now));
        }
    }

    private SysUser requireActiveUser(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null || !Objects.equals(user.getStatus(), 1)) {
            throw new BusinessException(404, "账号不存在或已停用");
        }
        return user;
    }

    private void assertRoleAndBindingAllowed(SysUser user) {
        if (Roles.ADMIN.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(400, "管理员账号不支持自助注销，请联系系统负责人处理");
        }
        if (isBlank(user.getPhone()) && isBlank(user.getEmail())) {
            throw new BusinessException(400, "您的账号尚未绑定手机号或邮箱，请先在个人资料绑定后再申请注销");
        }
    }

    private void assertSchoolSettledAndNoActiveStudents(SysUser user) {
        if (!Roles.SCHOOL.equalsIgnoreCase(user.getRoleCode())) {
            return;
        }
        SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getUserId, user.getId()));
        Long schoolId = school != null ? school.getId() : user.getSchoolId();
        if (schoolId == null) {
            return;
        }
        if (schoolLedgerMapper != null) {
            Long unsettledCount = schoolLedgerMapper.selectCount(
                    new LambdaQueryWrapper<BizSchoolLedger>()
                            .eq(BizSchoolLedger::getSchoolId, schoolId)
                            .ne(BizSchoolLedger::getSettlementStatus, "SETTLED"));
            if (unsettledCount != null && unsettledCount > 0) {
                throw new BusinessException(400, "驾校尚有未结清的分账台账，请结清后再申请注销");
            }
        }
        Long activeStudents = studentMapper.selectCount(
                new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getSchoolId, schoolId)
                        .and(w -> w.isNull(SysStudent::getWithdrawStatus)
                                .or().ne(SysStudent::getWithdrawStatus, "WITHDRAWN"))
                        .and(w -> w.isNull(SysStudent::getLearningStage)
                                .or().lt(SysStudent::getLearningStage, 5)));
        if (activeStudents != null && activeStudents > 0) {
            throw new BusinessException(400, "驾校名下仍有在读未结业学员，暂无法注销账号");
        }
    }

    private void assertNoBlockingObligations(Long userId) {
        if (tuitionBillMapper != null) {
            Long unpaidBills = tuitionBillMapper.selectCount(
                    new LambdaQueryWrapper<BizTuitionBill>()
                            .eq(BizTuitionBill::getStudentUserId, userId)
                            .in(BizTuitionBill::getStatus, List.of("UNPAID", "PAYING")));
            if (unpaidBills != null && unpaidBills > 0) {
                throw new BusinessException(400, "您存在未支付的学费账单，请先结清或取消订单后再申请注销");
            }
        }
        if (refundRequestMapper != null) {
            Long activeRefunds = refundRequestMapper.selectCount(
                    new LambdaQueryWrapper<BizRefundRequest>()
                            .eq(BizRefundRequest::getStudentUserId, userId)
                            .in(BizRefundRequest::getStatus, List.of("PENDING", "APPROVED", "REFUNDING")));
            if (activeRefunds != null && activeRefunds > 0) {
                throw new BusinessException(400, "您有正在处理中的退款申请，请等待退款完成后再申请注销");
            }
        }
        if (insuranceClaimMapper != null) {
            Long activeClaims = insuranceClaimMapper.selectCount(
                    new LambdaQueryWrapper<BizInsuranceClaim>()
                            .eq(BizInsuranceClaim::getStudentUserId, userId)
                            .in(BizInsuranceClaim::getStatus, List.of("TODO", "SUBMITTED", "APPROVED")));
            if (activeClaims != null && activeClaims > 0) {
                throw new BusinessException(400, "您有待处理或审核中的考试险理赔单，请等待结案后再申请注销");
            }
        }
    }

    private void verifyOtpForDeletion(SysUser user, String channel, String submittedCode) {
        if (isBlank(submittedCode)) {
            throw new BusinessException(400, "验证码不能为空");
        }
        if (CHANNEL_SMS_OTP.equals(channel)) {
            if (isBlank(user.getPhone())) {
                throw new BusinessException(400, "您的账号尚未绑定手机号，请先绑定后再使用短信验证");
            }
            if (smsOtpService == null) {
                throw new BusinessException(503, "短信验证码服务暂不可用");
            }
            smsOtpService.verifyAndConsumeOtp("ACCOUNT_DELETE", user.getPhone(), submittedCode);
            return;
        }

        if (isBlank(user.getEmail())) {
            throw new BusinessException(400, "您的账号尚未绑定邮箱，请先绑定后再使用邮箱验证");
        }
        String codeKey = EMAIL_CODE_PREFIX + user.getId();
        String attKey = EMAIL_ATT_PREFIX + user.getId();
        Optional<String> expectedOpt = stateStore.get(codeKey);
        if (expectedOpt.isEmpty()) {
            throw new BusinessException(400, "邮箱验证码无效或已过期，请重新获取");
        }
        String submittedHash = RefreshTokenService.sha256Hex(submittedCode.trim());
        boolean matched = MessageDigest.isEqual(
                expectedOpt.get().getBytes(StandardCharsets.UTF_8),
                submittedHash.getBytes(StandardCharsets.UTF_8));
        if (!matched) {
            int ttl = Math.max(60, complianceProperties.getDeletionCodeTtlSeconds());
            int maxAtt = Math.max(1, complianceProperties.getDeletionCodeMaxAttempts());
            long attempts = stateStore.incrementWithWindow(attKey, Duration.ofSeconds(ttl));
            if (attempts >= maxAtt) {
                stateStore.delete(codeKey);
                stateStore.delete(attKey);
                throw new BusinessException(400, "邮箱验证码错误次数过多，已作废，请重新获取");
            }
            throw new BusinessException(400, "邮箱验证码错误，请核对后重试");
        }
        stateStore.delete(codeKey);
        stateStore.delete(attKey);
    }

    private BizAccountDeletionRequest findPendingCooldown(Long userId) {
        return deletionRequestMapper.selectOne(
                new LambdaQueryWrapper<BizAccountDeletionRequest>()
                        .eq(BizAccountDeletionRequest::getUserId, userId)
                        .eq(BizAccountDeletionRequest::getStatus, STATUS_PENDING_COOLDOWN)
                        .orderByDesc(BizAccountDeletionRequest::getCreatedAt)
                        .last("LIMIT 1"));
    }

    private AccountDeletionStatusVO toStatusVO(SysUser user, @Nullable BizAccountDeletionRequest req) {
        boolean phoneBound = !isBlank(user.getPhone());
        boolean emailBound = !isBlank(user.getEmail());
        String maskedPhone = phoneBound ? DevLogVerificationChannel.maskPhone(user.getPhone()) : null;
        String maskedEmail = emailBound ? DevLogVerificationChannel.maskEmail(user.getEmail()) : null;

        if (req == null) {
            return new AccountDeletionStatusVO(
                    STATUS_NONE, null, null, null, null, null, null,
                    false, phoneBound, emailBound, maskedPhone, maskedEmail
            );
        }
        return new AccountDeletionStatusVO(
                req.getStatus(),
                req.getId(),
                req.getCooldownUntil(),
                req.getVerifiedByChannel(),
                req.getReason(),
                req.getExecutedAt(),
                req.getCreatedAt(),
                STATUS_PENDING_COOLDOWN.equals(req.getStatus()),
                phoneBound,
                emailBound,
                maskedPhone,
                maskedEmail
        );
    }

    private static String normalizeChannel(String raw) {
        String c = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if ("SMS".equals(c) || CHANNEL_SMS_OTP.equals(c)) {
            return CHANNEL_SMS_OTP;
        }
        if ("EMAIL".equals(c) || CHANNEL_EMAIL_OTP.equals(c)) {
            return CHANNEL_EMAIL_OTP;
        }
        throw new BusinessException(400, "不支持的二次核验通道，仅支持 SMS_OTP 或 EMAIL_OTP");
    }

    private static boolean isBlank(@Nullable String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String truncate(@Nullable String s, int maxLen) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= maxLen ? t : t.substring(0, maxLen);
    }
}
