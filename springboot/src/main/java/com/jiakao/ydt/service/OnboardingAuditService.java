package com.jiakao.ydt.service;

import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.OnboardingAuditRequest;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import com.jiakao.ydt.security.verify.VerificationMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;

/**
 * 驾校与教练入驻审批状态机服务（§3.2 / AC-S1-02 / AC-S1-03）：
 * 允许流转：PENDING_REVIEW -> APPROVED | REJECTED，及线下复核后 REJECTED -> APPROVED。
 */
@Slf4j
@Service
public class OnboardingAuditService {

    public static final String STATUS_PENDING_REVIEW = "PENDING_REVIEW";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    public static final String DECISION_APPROVE = "APPROVE";
    public static final String DECISION_REJECT = "REJECT";

    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final CacheManager cacheManager;
    private final ApplicationEventPublisher eventPublisher;
    private final VerificationChannelRouter verificationChannelRouter;

    @Autowired
    public OnboardingAuditService(
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<VerificationChannelRouter> verificationChannelRouterProvider) {
        this(schoolMapper, coachMapper, userMapper,
                cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable(),
                eventPublisherProvider == null ? null : eventPublisherProvider.getIfAvailable(),
                verificationChannelRouterProvider == null ? null : verificationChannelRouterProvider.getIfAvailable());
    }

    public OnboardingAuditService(
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            CacheManager cacheManager,
            ApplicationEventPublisher eventPublisher,
            VerificationChannelRouter verificationChannelRouter) {
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.cacheManager = cacheManager;
        this.eventPublisher = eventPublisher;
        this.verificationChannelRouter = verificationChannelRouter;
    }

    @AuditLog(
            module = "SCHOOL",
            action = "SCHOOL_AUDIT",
            resourceType = "SCHOOL",
            resourceIdSpel = "#schoolId",
            summarySpel = "'驾校入驻审核: schoolId=' + #schoolId + ', decision=' + (#req?.decision ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public SysSchool auditSchool(SecurityUser operator, Long schoolId, OnboardingAuditRequest req) {
        if (operator == null || !Roles.ADMIN.equals(operator.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可审核驾校入驻申请");
        }
        String decision = normalizeDecision(req);
        String remark = trimToNull(req.getRemark());

        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw new BusinessException(404, "驾校不存在");
        }
        String currentStatus = normalizeAuditStatus(school.getAuditStatus());
        validateTransition(currentStatus, decision, "驾校");

        LocalDateTime now = LocalDateTime.now();
        school.setAuditedBy(operator.getId());
        school.setAuditedAt(now);
        school.setAuditRemark(remark);

        if (DECISION_APPROVE.equals(decision)) {
            school.setStatus(1);
            school.setAuditStatus(STATUS_APPROVED);
            schoolMapper.updateById(school);

            SysUser linkedUser = school.getUserId() == null ? null : userMapper.selectById(school.getUserId());
            if (linkedUser != null) {
                linkedUser.setStatus(1);
                if (linkedUser.getSchoolId() == null) {
                    linkedUser.setSchoolId(school.getId());
                }
                userMapper.updateById(linkedUser);
            }

            evictPublicSchoolCaches();
            if (eventPublisher != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.schoolCreated(school.getId()));
            }
            String notifyEmail = trimToNull(school.getContactEmail());
            if (notifyEmail == null && linkedUser != null) {
                notifyEmail = trimToNull(linkedUser.getEmail());
            }
            sendApprovedEmailSilently(
                    notifyEmail,
                    "【驾考直通车】驾校入驻审核通过通知",
                    "驾校入驻审核已通过",
                    "恭喜，您提交的驾校「" + (school.getName() == null ? "" : school.getName()) + "」入驻申请已审核通过，账号现已启用，您可直接登录工作台开展招生与带教管理。");
        } else {
            school.setStatus(0);
            school.setAuditStatus(STATUS_REJECTED);
            schoolMapper.updateById(school);
        }
        return school;
    }

    @AuditLog(
            module = "USER",
            action = "COACH_AUDIT",
            resourceType = "COACH",
            resourceIdSpel = "#coachId",
            summarySpel = "'教练入驻审核: coachId=' + #coachId + ', decision=' + (#req?.decision ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public SysCoach auditCoach(SecurityUser operator, Long coachId, OnboardingAuditRequest req) {
        if (operator == null || (!Roles.ADMIN.equals(operator.getRoleCode()) && !Roles.SCHOOL.equals(operator.getRoleCode()))) {
            throw new BusinessException(403, "无权限审核教练入驻申请");
        }
        String decision = normalizeDecision(req);
        String remark = trimToNull(req.getRemark());

        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null) {
            throw new BusinessException(404, "教练档案不存在");
        }
        if (Roles.SCHOOL.equals(operator.getRoleCode())
                && (operator.getSchoolId() == null || !Objects.equals(operator.getSchoolId(), coach.getSchoolId()))) {
            throw new BusinessException(403, "无权审核其他驾校的教练入驻申请");
        }

        String currentStatus = normalizeAuditStatus(coach.getAuditStatus());
        validateTransition(currentStatus, decision, "教练");

        LocalDateTime now = LocalDateTime.now();
        coach.setAuditedBy(operator.getId());
        coach.setAuditedAt(now);
        coach.setAuditRemark(remark);

        if (DECISION_APPROVE.equals(decision)) {
            coach.setAuditStatus(STATUS_APPROVED);
            coachMapper.updateById(coach);

            SysUser coachUser = coach.getUserId() == null ? null : userMapper.selectById(coach.getUserId());
            if (coachUser != null) {
                coachUser.setStatus(1);
                userMapper.updateById(coachUser);
            }

            evictPublicSchoolCaches();
            if (eventPublisher != null && coach.getSchoolId() != null && coach.getUserId() != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.coachCreated(
                        coach.getSchoolId(), coach.getId(), coach.getUserId()));
            }
            if (coachUser != null) {
                sendApprovedEmailSilently(
                        trimToNull(coachUser.getEmail()),
                        "【驾考直通车】教练入驻审核通过通知",
                        "教练入驻审核已通过",
                        "恭喜，您的教练入驻申请已审核通过，账号现已激活并加入所属驾校教练群，欢迎登录工作台开始带教。");
            }
        } else {
            coach.setAuditStatus(STATUS_REJECTED);
            coachMapper.updateById(coach);
            SysUser coachUser = coach.getUserId() == null ? null : userMapper.selectById(coach.getUserId());
            if (coachUser != null && !Objects.equals(coachUser.getStatus(), 0)) {
                coachUser.setStatus(0);
                userMapper.updateById(coachUser);
            }
        }
        return coach;
    }

    public static String normalizeAuditStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return STATUS_APPROVED;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeDecision(OnboardingAuditRequest req) {
        if (req == null || req.getDecision() == null || req.getDecision().isBlank()) {
            throw new BusinessException(400, "审核结论不能为空");
        }
        String upper = req.getDecision().trim().toUpperCase(Locale.ROOT);
        if (!DECISION_APPROVE.equals(upper) && !DECISION_REJECT.equals(upper)) {
            throw new BusinessException(400, "审核结论仅支持 APPROVE 或 REJECT");
        }
        return upper;
    }

    private static void validateTransition(String currentStatus, String decision, String label) {
        if (STATUS_APPROVED.equals(currentStatus)) {
            throw new BusinessException(400, "该" + label + "已通过审核，无需重复操作");
        }
        if (STATUS_REJECTED.equals(currentStatus) && DECISION_REJECT.equals(decision)) {
            throw new BusinessException(400, "该" + label + "已处于驳回状态，如需放行请选择审核通过");
        }
    }

    private void evictPublicSchoolCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : new String[]{
                RedisCacheConfig.SCHOOLS_PUBLIC_LIST,
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL
        }) {
            try {
                Cache cache = cacheManager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            } catch (RuntimeException ex) {
                log.warn("onboarding_audit_evict_cache_failed cache={} errorType={}",
                        name, ex.getClass().getSimpleName());
            }
        }
    }

    private void sendApprovedEmailSilently(String email, String subject, String title, String body) {
        if (email == null || verificationChannelRouter == null) {
            return;
        }
        verificationChannelRouter.sendNotificationSilently(VerificationMessage.notification(
                email, VerificationMessage.SCENE_ONBOARDING_APPROVED, subject, title, body));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
