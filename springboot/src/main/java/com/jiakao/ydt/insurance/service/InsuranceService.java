package com.jiakao.ydt.insurance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.event.TuitionOrderRefundedEvent;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.insurance.dto.InsuranceClaimCreateRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimReviewRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimSubmitRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimVO;
import com.jiakao.ydt.insurance.dto.InsurancePolicyCreateRequest;
import com.jiakao.ydt.insurance.dto.InsurancePolicyVO;
import com.jiakao.ydt.insurance.dto.InsuranceQuoteVO;
import com.jiakao.ydt.insurance.dto.MyInsuranceOverviewVO;
import com.jiakao.ydt.insurance.entity.BizInsuranceClaim;
import com.jiakao.ydt.insurance.entity.BizInsurancePolicy;
import com.jiakao.ydt.insurance.mapper.BizInsuranceClaimMapper;
import com.jiakao.ydt.insurance.mapper.BizInsurancePolicyMapper;
import com.jiakao.ydt.insurance.spi.ExamInsuranceGateway;
import com.jiakao.ydt.insurance.spi.LocalMockInsuranceGateway;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.storage.MediaStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 「不过包赔」考试险投保、订单支付联动签发、挂科自动理赔待办与理赔审核服务。
 */
@Slf4j
@Service
public class InsuranceService {

    public static final String POLICY_ACTIVE = "ACTIVE";
    public static final String POLICY_CLAIMED = "CLAIMED";
    public static final String POLICY_EXPIRED = "EXPIRED";
    public static final String POLICY_CANCELLED = "CANCELLED";

    public static final String CLAIM_TODO = "TODO";
    public static final String CLAIM_SUBMITTED = "SUBMITTED";
    public static final String CLAIM_APPROVED = "APPROVED";
    public static final String CLAIM_PAID = "PAID";
    public static final String CLAIM_REJECTED = "REJECTED";

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final String INSURANCE_DISCLAIMER = "考试险为自愿加购第三方/平台增值保障服务，绝不默认勾选；赔付按保单条款审核执行。";

    private final BizInsurancePolicyMapper policyMapper;
    private final BizInsuranceClaimMapper claimMapper;
    private final ExamInsuranceGateway insuranceGateway;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    @Nullable
    private final BizTuitionOrderMapper tuitionOrderMapper;
    @Nullable
    private final BizTrainingPackageMapper trainingPackageMapper;
    @Nullable
    private final SysMediaFileMapper mediaFileMapper;
    @Nullable
    private final MediaStorageService mediaStorageService;
    @Nullable
    private final AlertNotificationService alertNotificationService;
    private final Clock clock;

    @Autowired
    public InsuranceService(
            BizInsurancePolicyMapper policyMapper,
            BizInsuranceClaimMapper claimMapper,
            ExamInsuranceGateway insuranceGateway,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            ObjectProvider<BizTuitionOrderMapper> tuitionOrderMapperProvider,
            ObjectProvider<BizTrainingPackageMapper> trainingPackageMapperProvider,
            ObjectProvider<SysMediaFileMapper> mediaFileMapperProvider,
            ObjectProvider<MediaStorageService> mediaStorageServiceProvider,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider) {
        this(
                policyMapper,
                claimMapper,
                insuranceGateway,
                studentMapper,
                userMapper,
                examRegistrationMapper,
                tuitionOrderMapperProvider == null ? null : tuitionOrderMapperProvider.getIfAvailable(),
                trainingPackageMapperProvider == null ? null : trainingPackageMapperProvider.getIfAvailable(),
                mediaFileMapperProvider == null ? null : mediaFileMapperProvider.getIfAvailable(),
                mediaStorageServiceProvider == null ? null : mediaStorageServiceProvider.getIfAvailable(),
                alertNotificationServiceProvider == null ? null : alertNotificationServiceProvider.getIfAvailable(),
                Clock.system(SHANGHAI));
    }

    public InsuranceService(
            BizInsurancePolicyMapper policyMapper,
            BizInsuranceClaimMapper claimMapper,
            ExamInsuranceGateway insuranceGateway,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            @Nullable BizTuitionOrderMapper tuitionOrderMapper,
            @Nullable BizTrainingPackageMapper trainingPackageMapper,
            @Nullable SysMediaFileMapper mediaFileMapper,
            @Nullable MediaStorageService mediaStorageService,
            @Nullable AlertNotificationService alertNotificationService,
            @Nullable Clock clock) {
        this.policyMapper = Objects.requireNonNull(policyMapper, "policyMapper");
        this.claimMapper = Objects.requireNonNull(claimMapper, "claimMapper");
        this.insuranceGateway = Objects.requireNonNull(insuranceGateway, "insuranceGateway");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.userMapper = userMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.tuitionOrderMapper = tuitionOrderMapper;
        this.trainingPackageMapper = trainingPackageMapper;
        this.mediaFileMapper = mediaFileMapper;
        this.mediaStorageService = mediaStorageService;
        this.alertNotificationService = alertNotificationService;
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    public InsuranceQuoteVO getQuote(@Nullable SecurityUser su, String rawSubject) {
        String subject = normalizePolicySubject(rawSubject, "ALL");
        Long studentId = null;
        if (su != null && Roles.STUDENT.equals(su.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, su.getId())
                    .last("LIMIT 1"));
            studentId = st == null ? null : st.getId();
        }
        ExamInsuranceGateway.InsuranceQuote q = insuranceGateway.quote(
                new ExamInsuranceGateway.InsuranceQuoteRequest(subject, studentId, null, null));
        return InsuranceQuoteVO.builder()
                .providerCode(q.providerCode())
                .subject(q.subject())
                .subjectLabel(PassRatePredictionService.subjectLabel(q.subject()))
                .premiumCents(q.premiumCents())
                .premiumYuan(centsToYuan(q.premiumCents()))
                .coverageCents(q.coverageCents())
                .coverageYuan(centsToYuan(q.coverageCents()))
                .validDays(q.validDays())
                .waitingDays(q.waitingDays())
                .termsSummary(q.termsSummary())
                .disclaimer(INSURANCE_DISCLAIMER)
                .build();
    }

    @AuditLog(
            module = "INSURANCE",
            action = "POLICY_ISSUE",
            resourceType = "INSURANCE_POLICY",
            resourceIdSpel = "#result?.id",
            summarySpel = "'学员投保考试险 subject=' + (#req?.subject ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public InsurancePolicyVO purchasePolicy(SecurityUser su, InsurancePolicyCreateRequest req) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可购买考试险");
        }
        if (req == null || !Boolean.TRUE.equals(req.getAgreedToTerms())) {
            throw new BusinessException(400, "请先阅读并手动勾选同意「不过包赔」考试险条款");
        }
        if (!Boolean.TRUE.equals(req.getPaymentConfirmed())) {
            throw new BusinessException(400, "请先完成保费支付确认后再签发保单");
        }

        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId())
                .last("LIMIT 1"));
        if (student == null) {
            throw new BusinessException(404, "学员档案不存在");
        }

        String idempotencyKey = (req.getIdempotencyKey() == null || req.getIdempotencyKey().isBlank())
                ? "STND_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                : req.getIdempotencyKey().trim();

        BizInsurancePolicy existingByKey = policyMapper.selectOne(new LambdaQueryWrapper<BizInsurancePolicy>()
                .eq(BizInsurancePolicy::getIdempotencyKey, idempotencyKey)
                .last("LIMIT 1"));
        if (existingByKey != null) {
            if (!Objects.equals(existingByKey.getStudentUserId(), su.getId())) {
                throw new BusinessException(400, "投保幂等键冲突，请刷新后重试");
            }
            return toPolicyVO(existingByKey);
        }

        String subject = normalizePolicySubject(req.getSubject(), null);
        Long examRegId = req.getExamRegId();
        if (examRegId != null) {
            if (examRegistrationMapper == null) {
                throw new BusinessException(500, "报考核验服务不可用");
            }
            BizExamRegistration reg = examRegistrationMapper.selectById(examRegId);
            if (reg == null) {
                throw new BusinessException(404, "关联报考记录不存在");
            }
            if (!Objects.equals(reg.getStudentId(), student.getId())) {
                throw new BusinessException(403, "无权为他人报考记录购买考试险");
            }
            String st = reg.getStatus() == null ? "" : reg.getStatus().trim().toUpperCase(Locale.ROOT);
            if ("PASSED".equals(st) || "FAILED".equals(st) || "REJECTED".equals(st)) {
                throw new BusinessException(400, "该报考记录已结束或已出成绩，不允许追溯补购考试险");
            }
            Long dupExamPolicy = policyMapper.selectCount(new LambdaQueryWrapper<BizInsurancePolicy>()
                    .eq(BizInsurancePolicy::getExamRegId, examRegId)
                    .eq(BizInsurancePolicy::getStatus, POLICY_ACTIVE));
            if (dupExamPolicy != null && dupExamPolicy > 0) {
                throw new BusinessException(400, "该场报考记录已存在生效中的考试险保单，请勿重复投保");
            }
            if (subject == null) {
                subject = normalizePolicySubject(reg.getExamSubject(), "SUBJECT2");
            }
        }
        if (subject == null) {
            subject = "SUBJECT2";
        }

        ExamInsuranceGateway.InsuranceQuote quote = insuranceGateway.quote(
                new ExamInsuranceGateway.InsuranceQuoteRequest(subject, student.getId(), null, null));
        ExamInsuranceGateway.InsurancePolicyIssueResult issueRes = insuranceGateway.issuePolicy(
                new ExamInsuranceGateway.InsuranceIssueRequest(
                        student.getId(), su.getId(), subject,
                        quote.premiumCents(), quote.coverageCents(), idempotencyKey, null, examRegId));
        if (issueRes == null || !issueRes.success()) {
            throw new BusinessException(502, issueRes != null && issueRes.errorMessage() != null
                    ? issueRes.errorMessage() : "保险网关签单失败");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BizInsurancePolicy policy = new BizInsurancePolicy();
        policy.setPolicyNo(issueRes.policyNo());
        policy.setStudentId(student.getId());
        policy.setStudentUserId(su.getId());
        policy.setOrderId(null);
        policy.setExamRegId(examRegId);
        policy.setProvider(issueRes.providerCode() != null ? issueRes.providerCode() : insuranceGateway.providerCode());
        policy.setSubject(subject);
        policy.setPremiumCents(quote.premiumCents());
        policy.setCoverageCents(quote.coverageCents());
        policy.setStatus(POLICY_ACTIVE);
        policy.setIdempotencyKey(idempotencyKey);
        policy.setIssuedAt(issueRes.issuedAt() != null ? issueRes.issuedAt() : now);
        policy.setExpiresAt(issueRes.expiresAt() != null ? issueRes.expiresAt() : now.plusDays(180));
        policy.setCreateTime(now);

        try {
            policyMapper.insert(policy);
        } catch (DuplicateKeyException dup) {
            BizInsurancePolicy raceExisting = policyMapper.selectOne(new LambdaQueryWrapper<BizInsurancePolicy>()
                    .eq(BizInsurancePolicy::getIdempotencyKey, idempotencyKey)
                    .last("LIMIT 1"));
            if (raceExisting != null && Objects.equals(raceExisting.getStudentUserId(), su.getId())) {
                return toPolicyVO(raceExisting);
            }
            throw new BusinessException(400, "重复投保请求，请刷新查看已生效保单");
        }
        return toPolicyVO(policy);
    }

    @Transactional(rollbackFor = Exception.class)
    public void issuePolicyFromPaidOrder(TuitionOrderPaidEvent event) {
        if (event == null || !Integer.valueOf(1).equals(event.insuranceSelected()) || event.orderId() == null) {
            return;
        }
        String idempotencyKey = "ORDER_" + event.orderId();
        BizInsurancePolicy existing = policyMapper.selectOne(new LambdaQueryWrapper<BizInsurancePolicy>()
                .eq(BizInsurancePolicy::getIdempotencyKey, idempotencyKey)
                .last("LIMIT 1"));
        if (existing != null) {
            linkOrderPolicyIfNeeded(event.orderId(), existing.getId());
            return;
        }

        Long studentId = event.studentId();
        if (studentId == null && event.studentUserId() != null) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, event.studentUserId())
                    .last("LIMIT 1"));
            if (st != null) {
                studentId = st.getId();
            }
        }
        if (studentId == null || event.studentUserId() == null) {
            log.warn("insurance_issue_from_order_skipped_missing_student orderId={}", event.orderId());
            return;
        }

        int premiumCents = LocalMockInsuranceGateway.DEFAULT_PREMIUM_CENTS;
        int coverageCents = LocalMockInsuranceGateway.DEFAULT_COVERAGE_CENTS;
        if (trainingPackageMapper != null && event.packageId() != null) {
            BizTrainingPackage pkg = trainingPackageMapper.selectById(event.packageId());
            if (pkg != null) {
                if (pkg.getInsurancePremiumCents() != null && pkg.getInsurancePremiumCents() >= 0) {
                    premiumCents = pkg.getInsurancePremiumCents();
                }
                if (pkg.getInsuranceCoverageCents() != null && pkg.getInsuranceCoverageCents() > 0) {
                    coverageCents = pkg.getInsuranceCoverageCents();
                }
            }
        } else if (event.insurancePremiumYuan() != null && event.insurancePremiumYuan().compareTo(BigDecimal.ZERO) > 0) {
            premiumCents = event.insurancePremiumYuan().multiply(BigDecimal.valueOf(100)).intValue();
        }

        ExamInsuranceGateway.InsurancePolicyIssueResult issueRes = insuranceGateway.issuePolicy(
                new ExamInsuranceGateway.InsuranceIssueRequest(
                        studentId, event.studentUserId(), "ALL",
                        premiumCents, coverageCents, idempotencyKey, event.orderId(), null));
        if (issueRes == null || !issueRes.success()) {
            log.warn("insurance_gateway_issue_failed orderId={}", event.orderId());
            return;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BizInsurancePolicy policy = new BizInsurancePolicy();
        policy.setPolicyNo(issueRes.policyNo());
        policy.setStudentId(studentId);
        policy.setStudentUserId(event.studentUserId());
        policy.setOrderId(event.orderId());
        policy.setExamRegId(null);
        policy.setProvider(issueRes.providerCode() != null ? issueRes.providerCode() : insuranceGateway.providerCode());
        policy.setSubject("ALL");
        policy.setPremiumCents(premiumCents);
        policy.setCoverageCents(coverageCents);
        policy.setStatus(POLICY_ACTIVE);
        policy.setIdempotencyKey(idempotencyKey);
        policy.setIssuedAt(issueRes.issuedAt() != null ? issueRes.issuedAt() : now);
        policy.setExpiresAt(issueRes.expiresAt() != null ? issueRes.expiresAt() : now.plusDays(180));
        policy.setCreateTime(now);
        try {
            policyMapper.insert(policy);
        } catch (DuplicateKeyException dup) {
            BizInsurancePolicy race = policyMapper.selectOne(new LambdaQueryWrapper<BizInsurancePolicy>()
                    .eq(BizInsurancePolicy::getIdempotencyKey, idempotencyKey)
                    .last("LIMIT 1"));
            if (race != null) {
                linkOrderPolicyIfNeeded(event.orderId(), race.getId());
            }
            return;
        }

        linkOrderPolicyIfNeeded(event.orderId(), policy.getId());
        emitAlertSafely(
                event.schoolId(),
                event.studentUserId(),
                Roles.STUDENT,
                "INSURANCE_POLICY_ISSUED",
                AlertNotificationService.SEVERITY_INFO,
                "INSURANCE_POLICY",
                policy.getId(),
                policy.getPolicyNo(),
                "「不过包赔」考试险保单已生效",
                "订单 " + event.orderNo() + " 支付成功，考试险保单 " + policy.getPolicyNo() + " 已生效（最高保障 ¥"
                        + centsToYuan(policy.getCoverageCents()).toPlainString() + "）。",
                "/app/exam-reg",
                "INS_POL_ISSUED:" + policy.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelPolicyFromOrderRefund(TuitionOrderRefundedEvent event) {
        if (event == null || !event.fullRefund() || event.orderId() == null) {
            return;
        }
        BizInsurancePolicy policy = policyMapper.selectOne(new LambdaQueryWrapper<BizInsurancePolicy>()
                .eq(BizInsurancePolicy::getOrderId, event.orderId())
                .eq(BizInsurancePolicy::getStatus, POLICY_ACTIVE)
                .last("LIMIT 1"));
        if (policy == null) {
            return;
        }
        long activeClaims = claimMapper.selectCount(new LambdaQueryWrapper<BizInsuranceClaim>()
                .eq(BizInsuranceClaim::getPolicyId, policy.getId())
                .in(BizInsuranceClaim::getStatus, List.of(CLAIM_APPROVED, CLAIM_PAID)));
        if (activeClaims > 0) {
            return;
        }
        policy.setStatus(POLICY_CANCELLED);
        policyMapper.updateById(policy);
    }

    @Transactional(rollbackFor = Exception.class)
    public void handleFailedExamAutoClaim(ExamResultRecordedEvent event) {
        if (event == null || !"FAILED".equalsIgnoreCase(event.status())
                || event.studentId() == null || event.registrationId() == null) {
            return;
        }
        SysStudent student = studentMapper.selectById(event.studentId());
        if (student == null || student.getUserId() == null) {
            return;
        }
        String subject = PassRatePredictionService.normalizeSubjectOrNull(event.examSubject());
        if (subject == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<BizInsurancePolicy> activePolicies = policyMapper.selectList(
                new LambdaQueryWrapper<BizInsurancePolicy>()
                        .eq(BizInsurancePolicy::getStudentUserId, student.getUserId())
                        .eq(BizInsurancePolicy::getStatus, POLICY_ACTIVE)
                        .gt(BizInsurancePolicy::getExpiresAt, now)
                        .in(BizInsurancePolicy::getSubject, List.of("ALL", subject))
                        .orderByDesc(BizInsurancePolicy::getIssuedAt)
                        .orderByDesc(BizInsurancePolicy::getId));
        if (activePolicies == null || activePolicies.isEmpty()) {
            return;
        }

        BizInsurancePolicy matched = activePolicies.stream()
                .filter(p -> Objects.equals(event.registrationId(), p.getExamRegId()))
                .findFirst()
                .orElseGet(() -> activePolicies.stream()
                        .filter(p -> subject.equals(p.getSubject()))
                        .findFirst()
                        .orElse(activePolicies.get(0)));

        BizInsuranceClaim existing = claimMapper.selectOne(new LambdaQueryWrapper<BizInsuranceClaim>()
                .eq(BizInsuranceClaim::getPolicyId, matched.getId())
                .eq(BizInsuranceClaim::getFailExamRegId, event.registrationId())
                .last("LIMIT 1"));
        if (existing != null) {
            return;
        }

        BizInsuranceClaim claim = new BizInsuranceClaim();
        claim.setClaimNo(generateNo("CLM", now));
        claim.setPolicyId(matched.getId());
        claim.setStudentId(student.getId());
        claim.setStudentUserId(student.getUserId());
        claim.setFailExamRegId(event.registrationId());
        claim.setClaimCents(matched.getCoverageCents());
        claim.setStatus(CLAIM_TODO);
        claim.setCreatedAt(now);
        claim.setUpdatedAt(now);
        try {
            claimMapper.insert(claim);
        } catch (DuplicateKeyException ignored) {
            return;
        }

        emitAlertSafely(
                event.schoolId(),
                student.getUserId(),
                Roles.STUDENT,
                "INSURANCE_CLAIM_TODO",
                AlertNotificationService.SEVERITY_MEDIUM,
                "INSURANCE_CLAIM",
                claim.getId(),
                matched.getPolicyNo(),
                "检测到未通过考试，已自动生成「不过包赔」理赔待办",
                PassRatePredictionService.subjectLabel(subject) + " 考试结果登记为未通过，保单 "
                        + matched.getPolicyNo() + " 已生成理赔待办 " + claim.getClaimNo()
                        + "（可赔付 ¥" + centsToYuan(claim.getClaimCents()).toPlainString()
                        + "），请前往考场报考或账单中心上传补考缴费凭证发起理赔。",
                "/app/exam-reg",
                "INS_CLAIM_TODO:" + matched.getId() + ":" + event.registrationId());
    }

    public MyInsuranceOverviewVO getMyOverview(SecurityUser su) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可查看个人考试险保单");
        }
        List<BizInsurancePolicy> policies = policyMapper.selectList(
                new LambdaQueryWrapper<BizInsurancePolicy>()
                        .eq(BizInsurancePolicy::getStudentUserId, su.getId())
                        .orderByDesc(BizInsurancePolicy::getCreateTime)
                        .orderByDesc(BizInsurancePolicy::getId));
        List<BizInsuranceClaim> claims = claimMapper.selectList(
                new LambdaQueryWrapper<BizInsuranceClaim>()
                        .eq(BizInsuranceClaim::getStudentUserId, su.getId())
                        .orderByDesc(BizInsuranceClaim::getCreatedAt)
                        .orderByDesc(BizInsuranceClaim::getId));
        List<InsurancePolicyVO> policyVOs = policies == null ? List.of() : policies.stream().map(this::toPolicyVO).toList();
        List<InsuranceClaimVO> claimVOs = enrichClaims(claims == null ? List.of() : claims);
        return new MyInsuranceOverviewVO(policyVOs, claimVOs);
    }

    public List<InsuranceClaimVO> listClaims(SecurityUser su, String status) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        LambdaQueryWrapper<BizInsuranceClaim> q = new LambdaQueryWrapper<>();
        if (Roles.STUDENT.equals(su.getRoleCode())) {
            q.eq(BizInsuranceClaim::getStudentUserId, su.getId());
        } else if (!Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "无权查看考试险理赔列表");
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizInsuranceClaim::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizInsuranceClaim::getCreatedAt).orderByDesc(BizInsuranceClaim::getId);
        List<BizInsuranceClaim> list = claimMapper.selectList(q);
        return enrichClaims(list == null ? List.of() : list);
    }

    @AuditLog(
            module = "INSURANCE",
            action = "CLAIM_SUBMIT",
            resourceType = "INSURANCE_CLAIM",
            resourceIdSpel = "#claimId",
            summarySpel = "'学员提交考试险理赔凭证 claimId=' + #claimId")
    @Transactional(rollbackFor = Exception.class)
    public InsuranceClaimVO submitClaim(SecurityUser su, Long claimId, InsuranceClaimSubmitRequest req) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可提交理赔凭证");
        }
        if (claimId == null || claimId <= 0) {
            throw new BusinessException(400, "理赔单编号无效");
        }
        BizInsuranceClaim claim = claimMapper.selectById(claimId);
        if (claim == null) {
            throw new BusinessException(404, "理赔记录不存在");
        }
        if (!Objects.equals(claim.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "无权操作他人理赔单");
        }
        if (!CLAIM_TODO.equals(claim.getStatus()) && !CLAIM_REJECTED.equals(claim.getStatus())) {
            throw new BusinessException(400, "当前理赔单状态不支持提交（" + claim.getStatus() + "）");
        }
        if (req == null || req.getEvidenceMediaId() == null) {
            throw new BusinessException(400, "请先上传补考费或未通过成绩凭证图片");
        }
        verifyEvidenceOwnership(su.getId(), req.getEvidenceMediaId());

        BizInsurancePolicy policy = policyMapper.selectById(claim.getPolicyId());
        if (policy == null || POLICY_CANCELLED.equals(policy.getStatus())) {
            throw new BusinessException(400, "关联保单不存在或已注销");
        }

        ExamInsuranceGateway.InsuranceClaimSubmitResult gwRes = insuranceGateway.submitClaim(
                new ExamInsuranceGateway.InsuranceClaimGatewayRequest(
                        policy.getPolicyNo(), claim.getClaimNo(),
                        claim.getFailExamRegId(), claim.getClaimCents(), req.getEvidenceMediaId()));
        if (gwRes == null || !gwRes.accepted()) {
            throw new BusinessException(502, gwRes != null && gwRes.message() != null
                    ? gwRes.message() : "理赔网关受理失败");
        }

        claim.setEvidenceMediaId(req.getEvidenceMediaId());
        claim.setStatus(CLAIM_SUBMITTED);
        if (req.getNote() != null && !req.getNote().isBlank()) {
            claim.setReviewerNote(sanitize(req.getNote(), 255));
        }
        claim.setUpdatedAt(LocalDateTime.now(clock));
        claimMapper.updateById(claim);
        return enrichClaims(List.of(claim)).get(0);
    }

    @AuditLog(
            module = "INSURANCE",
            action = "CLAIM_SUBMIT",
            resourceType = "INSURANCE_CLAIM",
            resourceIdSpel = "#result?.id",
            summarySpel = "'学员发起考试险理赔 policyId=' + (#req?.policyId ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public InsuranceClaimVO createAndSubmitClaim(SecurityUser su, InsuranceClaimCreateRequest req) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可发起考试险理赔");
        }
        if (req == null || req.getPolicyId() == null || req.getFailExamRegId() == null) {
            throw new BusinessException(400, "保单编号与未通过报考记录不能为空");
        }
        BizInsurancePolicy policy = policyMapper.selectById(req.getPolicyId());
        if (policy == null) {
            throw new BusinessException(404, "保单不存在");
        }
        if (!Objects.equals(policy.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "无权使用他人保单发起理赔");
        }
        if (!POLICY_ACTIVE.equals(policy.getStatus())) {
            throw new BusinessException(400, "当前保单状态不允许理赔（" + policy.getStatus() + "）");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (policy.getExpiresAt() != null && !policy.getExpiresAt().isAfter(now)) {
            throw new BusinessException(400, "保单已过期，无法发起理赔");
        }

        if (examRegistrationMapper == null) {
            throw new BusinessException(500, "报考核验服务不可用");
        }
        BizExamRegistration failReg = examRegistrationMapper.selectById(req.getFailExamRegId());
        if (failReg == null) {
            throw new BusinessException(404, "关联报考记录不存在");
        }
        if (!Objects.equals(failReg.getStudentId(), policy.getStudentId())) {
            throw new BusinessException(403, "报考记录与当前保单持有人不匹配");
        }
        if (!"FAILED".equalsIgnoreCase(failReg.getStatus())) {
            throw new BusinessException(400, "仅已登记考试未通过（FAILED）的报考记录支持申请理赔");
        }
        String regSubject = PassRatePredictionService.normalizeSubjectOrNull(failReg.getExamSubject());
        if (!"ALL".equals(policy.getSubject()) && !Objects.equals(policy.getSubject(), regSubject)) {
            throw new BusinessException(400, "该保单保障科目与未通过考试科目不匹配");
        }

        BizInsuranceClaim existing = claimMapper.selectOne(new LambdaQueryWrapper<BizInsuranceClaim>()
                .eq(BizInsuranceClaim::getPolicyId, policy.getId())
                .eq(BizInsuranceClaim::getFailExamRegId, failReg.getId())
                .last("LIMIT 1"));
        if (existing != null) {
            if (CLAIM_TODO.equals(existing.getStatus()) && req.getEvidenceMediaId() != null) {
                InsuranceClaimSubmitRequest sub = new InsuranceClaimSubmitRequest();
                sub.setEvidenceMediaId(req.getEvidenceMediaId());
                sub.setNote(req.getNote());
                return submitClaim(su, existing.getId(), sub);
            }
            throw new BusinessException(400, "该保单针对此场未通过考试已存在理赔记录，请勿重复申请");
        }

        if (req.getEvidenceMediaId() == null) {
            throw new BusinessException(400, "请先上传补考费或未通过成绩凭证图片");
        }
        verifyEvidenceOwnership(su.getId(), req.getEvidenceMediaId());

        String claimNo = generateNo("CLM", now);
        ExamInsuranceGateway.InsuranceClaimSubmitResult gwRes = insuranceGateway.submitClaim(
                new ExamInsuranceGateway.InsuranceClaimGatewayRequest(
                        policy.getPolicyNo(), claimNo,
                        failReg.getId(), policy.getCoverageCents(), req.getEvidenceMediaId()));
        if (gwRes == null || !gwRes.accepted()) {
            throw new BusinessException(502, "理赔网关受理失败");
        }

        BizInsuranceClaim claim = new BizInsuranceClaim();
        claim.setClaimNo(claimNo);
        claim.setPolicyId(policy.getId());
        claim.setStudentId(policy.getStudentId());
        claim.setStudentUserId(su.getId());
        claim.setFailExamRegId(failReg.getId());
        claim.setEvidenceMediaId(req.getEvidenceMediaId());
        claim.setClaimCents(policy.getCoverageCents());
        claim.setStatus(CLAIM_SUBMITTED);
        claim.setReviewerNote(sanitize(req.getNote(), 255));
        claim.setCreatedAt(now);
        claim.setUpdatedAt(now);
        try {
            claimMapper.insert(claim);
        } catch (DuplicateKeyException dup) {
            throw new BusinessException(400, "该保单针对此场未通过考试已存在理赔记录，请勿重复申请");
        }
        return enrichClaims(List.of(claim)).get(0);
    }

    @AuditLog(
            module = "INSURANCE",
            action = "CLAIM_REVIEW",
            resourceType = "INSURANCE_CLAIM",
            resourceIdSpel = "#claimId",
            summarySpel = "'审核考试险理赔 #' + #claimId + ' -> ' + (#req?.decision ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public InsuranceClaimVO reviewClaim(SecurityUser su, Long claimId, InsuranceClaimReviewRequest req) {
        if (su == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可审核考试险理赔");
        }
        if (claimId == null || req == null) {
            throw new BusinessException(400, "审核参数不完整");
        }
        BizInsuranceClaim claim = claimMapper.selectById(claimId);
        if (claim == null) {
            throw new BusinessException(404, "理赔记录不存在");
        }
        String targetStatus = normalizeClaimDecision(req.getDecision());
        String current = claim.getStatus();
        boolean allowed = (CLAIM_SUBMITTED.equals(current)
                && (CLAIM_APPROVED.equals(targetStatus) || CLAIM_PAID.equals(targetStatus) || CLAIM_REJECTED.equals(targetStatus)))
                || (CLAIM_APPROVED.equals(current) && CLAIM_PAID.equals(targetStatus));
        if (!allowed) {
            throw new BusinessException(400, "当前理赔状态（" + current + "）不允许流转至 " + targetStatus);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        claim.setStatus(targetStatus);
        claim.setReviewerUserId(su.getId());
        claim.setReviewerNote(sanitize(req.getReviewerNote(), 255));
        claim.setUpdatedAt(now);
        claimMapper.updateById(claim);

        if (CLAIM_APPROVED.equals(targetStatus) || CLAIM_PAID.equals(targetStatus)) {
            BizInsurancePolicy policy = policyMapper.selectById(claim.getPolicyId());
            if (policy != null && POLICY_ACTIVE.equals(policy.getStatus())) {
                policy.setStatus(POLICY_CLAIMED);
                policyMapper.updateById(policy);
            }
        }

        emitAlertSafely(
                null,
                claim.getStudentUserId(),
                Roles.STUDENT,
                "INSURANCE_CLAIM_REVIEWED",
                CLAIM_REJECTED.equals(targetStatus)
                        ? AlertNotificationService.SEVERITY_MEDIUM : AlertNotificationService.SEVERITY_INFO,
                "INSURANCE_CLAIM",
                claim.getId(),
                claim.getClaimNo(),
                CLAIM_REJECTED.equals(targetStatus) ? "考试险理赔申请未通过审核" : "考试险理赔已审核通过",
                "理赔单 " + claim.getClaimNo() + " 最新状态：" + targetStatus
                        + (claim.getReviewerNote() != null ? "（" + claim.getReviewerNote() + "）" : ""),
                "/app/exam-reg",
                "INS_CLAIM_REV:" + claim.getId() + ":" + targetStatus);

        return enrichClaims(List.of(claim)).get(0);
    }

    private void verifyEvidenceOwnership(Long studentUserId, Long mediaFileId) {
        if (mediaFileMapper == null) {
            return;
        }
        SysMediaFile file = mediaFileMapper.selectById(mediaFileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BusinessException(404, "理赔凭证图片不存在或已删除");
        }
        if (!Objects.equals(studentUserId, file.getUploaderUserId())) {
            throw new BusinessException(403, "无权引用他人上传的理赔凭证");
        }
        String mime = file.getMimeType() == null ? "" : file.getMimeType().toLowerCase(Locale.ROOT);
        if (!mime.startsWith("image/")) {
            throw new BusinessException(400, "理赔凭证仅支持图片文件（JPG/PNG/WEBP）");
        }
    }

    private void linkOrderPolicyIfNeeded(Long orderId, Long policyId) {
        if (tuitionOrderMapper == null || orderId == null || policyId == null) {
            return;
        }
        tuitionOrderMapper.update(null, new LambdaUpdateWrapper<BizTuitionOrder>()
                .eq(BizTuitionOrder::getId, orderId)
                .isNull(BizTuitionOrder::getInsurancePolicyId)
                .set(BizTuitionOrder::getInsurancePolicyId, policyId));
    }

    private InsurancePolicyVO toPolicyVO(BizInsurancePolicy p) {
        return InsurancePolicyVO.builder()
                .id(p.getId())
                .policyNo(p.getPolicyNo())
                .studentId(p.getStudentId())
                .studentUserId(p.getStudentUserId())
                .orderId(p.getOrderId())
                .examRegId(p.getExamRegId())
                .provider(p.getProvider())
                .subject(p.getSubject())
                .subjectLabel(PassRatePredictionService.subjectLabel(p.getSubject()))
                .premiumCents(p.getPremiumCents())
                .premiumYuan(centsToYuan(p.getPremiumCents()))
                .coverageCents(p.getCoverageCents())
                .coverageYuan(centsToYuan(p.getCoverageCents()))
                .status(p.getStatus())
                .issuedAt(p.getIssuedAt())
                .expiresAt(p.getExpiresAt())
                .createTime(p.getCreateTime())
                .build();
    }

    private List<InsuranceClaimVO> enrichClaims(List<BizInsuranceClaim> claims) {
        if (claims == null || claims.isEmpty()) {
            return List.of();
        }
        Set<Long> policyIds = claims.stream().map(BizInsuranceClaim::getPolicyId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> regIds = claims.stream().map(BizInsuranceClaim::getFailExamRegId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> userIds = claims.stream().map(BizInsuranceClaim::getStudentUserId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, BizInsurancePolicy> policyMap = new HashMap<>();
        if (!policyIds.isEmpty()) {
            List<BizInsurancePolicy> ps = policyMapper.selectBatchIds(policyIds);
            if (ps != null) ps.forEach(p -> { if (p != null) policyMap.put(p.getId(), p); });
        }
        Map<Long, BizExamRegistration> regMap = new HashMap<>();
        if (examRegistrationMapper != null && !regIds.isEmpty()) {
            List<BizExamRegistration> rs = examRegistrationMapper.selectBatchIds(regIds);
            if (rs != null) rs.forEach(r -> { if (r != null) regMap.put(r.getId(), r); });
        }
        Map<Long, String> userNameMap = new HashMap<>();
        if (userMapper != null && !userIds.isEmpty()) {
            List<SysUser> us = userMapper.selectBatchIds(userIds);
            if (us != null) {
                us.forEach(u -> {
                    if (u != null && u.getId() != null) {
                        userNameMap.put(u.getId(),
                                (u.getNickname() != null && !u.getNickname().isBlank()) ? u.getNickname().trim() : u.getUsername());
                    }
                });
            }
        }

        return claims.stream().map(c -> {
            BizInsurancePolicy p = policyMap.get(c.getPolicyId());
            BizExamRegistration r = regMap.get(c.getFailExamRegId());
            String evidenceUrl = (c.getEvidenceMediaId() != null && mediaStorageService != null)
                    ? mediaStorageService.buildSignedPrivateUrl(c.getEvidenceMediaId())
                    : null;
            return InsuranceClaimVO.builder()
                    .id(c.getId())
                    .claimNo(c.getClaimNo())
                    .policyId(c.getPolicyId())
                    .policyNo(p == null ? null : p.getPolicyNo())
                    .studentId(c.getStudentId())
                    .studentUserId(c.getStudentUserId())
                    .studentName(userNameMap.get(c.getStudentUserId()))
                    .failExamRegId(c.getFailExamRegId())
                    .examSubject(r == null ? null : r.getExamSubject())
                    .examSubjectLabel(r == null ? null : PassRatePredictionService.subjectLabel(r.getExamSubject()))
                    .examDate(r == null ? null : r.getExamDate())
                    .evidenceMediaId(c.getEvidenceMediaId())
                    .evidenceUrl(evidenceUrl)
                    .claimCents(c.getClaimCents())
                    .claimYuan(centsToYuan(c.getClaimCents()))
                    .status(c.getStatus())
                    .reviewerUserId(c.getReviewerUserId())
                    .reviewerNote(c.getReviewerNote())
                    .createdAt(c.getCreatedAt())
                    .updatedAt(c.getUpdatedAt())
                    .build();
        }).toList();
    }

    private void emitAlertSafely(
            Long schoolId, Long recipientUserId, String recipientRole, String ruleCode,
            String severity, String targetType, Long targetId, String targetName,
            String title, String content, String actionPath, String dedupKey) {
        if (alertNotificationService == null || recipientUserId == null) {
            return;
        }
        try {
            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    schoolId, recipientUserId, recipientRole, ruleCode, severity,
                    targetType, targetId, targetName, title, content, actionPath, dedupKey,
                    null, null, null, null, null));
        } catch (Throwable ex) {
            log.warn("insurance_alert_emit_failed recipient={} rule={} err={}",
                    recipientUserId, ruleCode, ex.getClass().getSimpleName());
        }
    }

    private static String normalizePolicySubject(String raw, String defaultVal) {
        if (raw == null || raw.isBlank()) {
            return defaultVal;
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(u)) {
            return "ALL";
        }
        String subj = PassRatePredictionService.normalizeSubjectOrNull(u);
        if (subj == null) {
            throw new BusinessException(400, "不支持的投保科目: " + raw);
        }
        return subj;
    }

    private static String normalizeClaimDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "审核结论不能为空");
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        return switch (u) {
            case "APPROVE", "APPROVED" -> CLAIM_APPROVED;
            case "PAY", "PAID" -> CLAIM_PAID;
            case "REJECT", "REJECTED" -> CLAIM_REJECTED;
            default -> throw new BusinessException(400, "不支持的理赔审核结论: " + raw);
        };
    }

    private static BigDecimal centsToYuan(Integer cents) {
        if (cents == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        }
        return BigDecimal.valueOf(cents).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private static String sanitize(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String generateNo(String prefix, LocalDateTime now) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
        return prefix + NO_TIME_FMT.format(now) + suffix;
    }
}
