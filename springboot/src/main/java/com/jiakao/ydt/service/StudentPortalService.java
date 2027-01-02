package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.alert.event.CoachReviewSubmittedEvent;
import com.jiakao.ydt.alert.event.EnrollmentSucceededEvent;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.StudentEnrollRequest;
import com.jiakao.ydt.dto.StudentEnrollmentVO;
import com.jiakao.ydt.dto.StudentReviewRequest;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.moderation.ContentModerationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Service
public class StudentPortalService {

    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final BizReviewMapper bizReviewMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final AuthService authService;
    private final ApplicationEventPublisher eventPublisher;
    private final PiiCryptoService piiCryptoService;
    private final ContentModerationService contentModerationService;
    private StudentWithdrawalBillingHook withdrawalBillingHook;

    @Autowired(required = false)
    public void setWithdrawalBillingHook(StudentWithdrawalBillingHook withdrawalBillingHook) {
        this.withdrawalBillingHook = withdrawalBillingHook;
    }

    @Autowired
    public StudentPortalService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizReviewMapper bizReviewMapper,
            BizEnrollmentMapper enrollmentMapper,
            AuthService authService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<ContentModerationService> contentModerationServiceProvider) {
        this(userMapper, schoolMapper, coachMapper, studentMapper, bizReviewMapper, enrollmentMapper,
                authService, eventPublisher,
                piiCryptoServiceProvider != null ? piiCryptoServiceProvider.getIfAvailable() : null,
                contentModerationServiceProvider != null ? contentModerationServiceProvider.getIfAvailable() : null);
    }

    public StudentPortalService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizReviewMapper bizReviewMapper,
            BizEnrollmentMapper enrollmentMapper,
            AuthService authService,
            ApplicationEventPublisher eventPublisher,
            PiiCryptoService piiCryptoService,
            ContentModerationService contentModerationService) {
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.bizReviewMapper = bizReviewMapper;
        this.enrollmentMapper = enrollmentMapper;
        this.authService = authService;
        this.eventPublisher = eventPublisher;
        this.piiCryptoService = piiCryptoService;
        this.contentModerationService = contentModerationService;
    }

    public StudentPortalService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizReviewMapper bizReviewMapper,
            BizEnrollmentMapper enrollmentMapper,
            AuthService authService,
            ApplicationEventPublisher eventPublisher) {
        this(userMapper, schoolMapper, coachMapper, studentMapper, bizReviewMapper, enrollmentMapper,
                authService, eventPublisher, (PiiCryptoService) null, (ContentModerationService) null);
    }

    public StudentPortalService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizReviewMapper bizReviewMapper,
            BizEnrollmentMapper enrollmentMapper,
            AuthService authService) {
        this(userMapper, schoolMapper, coachMapper, studentMapper, bizReviewMapper, enrollmentMapper,
                authService, null, (PiiCryptoService) null, (ContentModerationService) null);
    }

    @Transactional(rollbackFor = Exception.class)
    public LoginResponse enroll(Long userId, StudentEnrollRequest req) {
        SysUser u = userMapper.selectById(userId);
        if (u == null || !Roles.STUDENT.equals(u.getRoleCode())) {
            throw new BusinessException("仅学员可报名驾校");
        }
        SysSchool school = schoolMapper.selectById(req.getSchoolId());
        if (school == null || school.getStatus() != null && school.getStatus() == 0) {
            throw new BusinessException("驾校不存在或已停用");
        }
        SysCoach coach = coachMapper.selectById(req.getCoachId());
        if (coach == null || !coach.getSchoolId().equals(req.getSchoolId())) {
            throw new BusinessException("教练不属于该驾校");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, userId));
        if (st == null) {
            throw new BusinessException("学员档案不存在");
        }
        if (st.getSchoolId() != null) {
            throw new BusinessException("您已报名驾校，无需重复报名");
        }

        String trimmedApplicantName = req.getApplicantName() != null ? req.getApplicantName().trim() : "";
        if (!trimmedApplicantName.isEmpty()
                && (u.getNickname() == null || u.getNickname().isBlank() || u.getNickname().equals(u.getUsername()))) {
            u.setNickname(trimmedApplicantName);
        }
        u.setPhone(req.getPhone());
        u.setEmail(req.getEmail());
        u.setSchoolId(req.getSchoolId());
        userMapper.updateById(u);

        String plainIdCard = resolveStudentPlainIdCard(st);
        PiiCryptoService crypto = effectivePiiCrypto();
        if (plainIdCard != null) {
            PiiCryptoService.ProtectedIdCard studentProtected =
                    crypto.protectIdCard(plainIdCard, PiiCryptoService.AAD_STUDENT);
            st.setIdCardNo(studentProtected.masked());
            st.setIdCardMasked(studentProtected.masked());
            if (studentProtected.cipher() != null) {
                st.setIdCardCipher(studentProtected.cipher());
                st.setIdCardHash(studentProtected.hash());
            }
        }

        boolean wasWithdrawn = st.getWithdrawStatus() != null || st.getWithdrawnAt() != null;
        st.setSchoolId(req.getSchoolId());
        st.setCoachId(req.getCoachId());
        st.setEnrollDate(LocalDate.now());
        st.setLearningStage(1);
        st.setWithdrawStatus(null);
        st.setWithdrawnAt(null);
        studentMapper.updateById(st);
        if (wasWithdrawn) {
            studentMapper.update(null, new LambdaUpdateWrapper<SysStudent>()
                    .eq(SysStudent::getId, st.getId())
                    .set(SysStudent::getWithdrawStatus, null)
                    .set(SysStudent::getWithdrawnAt, null));
        }

        BizEnrollment enrollment = new BizEnrollment();
        enrollment.setSchoolId(req.getSchoolId());
        String applicantName = !trimmedApplicantName.isEmpty()
                ? trimmedApplicantName
                : (u.getNickname() != null && !u.getNickname().isBlank()
                        ? u.getNickname().trim()
                        : u.getUsername());
        enrollment.setApplicantName(applicantName);
        enrollment.setPhone(req.getPhone());
        if (plainIdCard != null) {
            PiiCryptoService.ProtectedIdCard enrollProtected =
                    crypto.protectIdCard(plainIdCard, PiiCryptoService.AAD_ENROLLMENT);
            enrollment.setIdCard(enrollProtected.masked());
            enrollment.setIdCardMasked(enrollProtected.masked());
            enrollment.setIdCardCipher(enrollProtected.cipher());
            enrollment.setIdCardHash(enrollProtected.hash());
        } else {
            String masked = crypto.resolveMasked(st.getIdCardMasked(), st.getIdCardNo());
            enrollment.setIdCard(masked);
            enrollment.setIdCardMasked(masked);
            enrollment.setIdCardHash(st.getIdCardHash());
        }
        enrollment.setSource("门户在线报名");
        enrollment.setStatus("APPROVED");
        enrollment.setRemark("门户在线报名自动同步（账号：" + u.getUsername() + "）");
        enrollmentMapper.insert(enrollment);

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new EnrollmentSucceededEvent(
                    req.getSchoolId(), st.getId(), userId, enrollment.getId(),
                    school != null ? school.getName() : null));
            eventPublisher.publishEvent(new StudentCoachAssignedEvent(
                    req.getSchoolId(), req.getCoachId(), st.getId()));
        }
        if (withdrawalBillingHook != null) {
            withdrawalBillingHook.closeCompetingUnpaidOrders(userId, null);
        }

        return authService.refreshLogin(userId);
    }

    public StudentEnrollmentVO enrollmentInfo(Long userId) {
        SysUser u = userMapper.selectById(userId);
        StudentEnrollmentVO vo = new StudentEnrollmentVO();
        if (u == null || !Roles.STUDENT.equals(u.getRoleCode())) {
            vo.setEnrolled(false);
            return vo;
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, userId));
        if (st == null || st.getSchoolId() == null) {
            vo.setEnrolled(false);
            vo.setPhone(u.getPhone());
            vo.setEmail(u.getEmail());
            return vo;
        }
        SysSchool school = schoolMapper.selectById(st.getSchoolId());
        String coachName = null;
        if (st.getCoachId() != null) {
            SysCoach c = coachMapper.selectById(st.getCoachId());
            if (c != null) {
                SysUser cu = userMapper.selectById(c.getUserId());
                coachName = cu != null ? cu.getNickname() : null;
            }
        }
        vo.setEnrolled(true);
        vo.setSchoolId(st.getSchoolId());
        vo.setSchoolName(school != null ? school.getName() : null);
        vo.setCoachId(st.getCoachId());
        vo.setCoachName(coachName);
        vo.setEnrollDate(st.getEnrollDate());
        vo.setPhone(u.getPhone());
        vo.setEmail(u.getEmail());
        boolean submitted = bizReviewMapper.countByStudentUserId(userId) > 0;
        vo.setReviewSubmitted(submitted);
        vo.setCanSubmitReview(!submitted);
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.REVIEWS_PUBLIC_RECENT, allEntries = true)
    })
    public void submitReview(Long userId, StudentReviewRequest req) {
        SysUser u = userMapper.selectById(userId);
        if (u == null || !Roles.STUDENT.equals(u.getRoleCode())) {
            throw new BusinessException("仅学员可评价");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, userId));
        if (st == null || st.getSchoolId() == null || st.getCoachId() == null) {
            throw new BusinessException("请先完成报名");
        }
        if (bizReviewMapper.countByStudentUserId(userId) > 0) {
            throw new BusinessException("您已提交过评价");
        }
        if (contentModerationService != null) {
            contentModerationService.assertAllowed(ContentModerationService.ModerationScene.REVIEW, req.getContent());
        }
        BizReview r = new BizReview();
        r.setStudentUserId(userId);
        r.setSchoolId(st.getSchoolId());
        r.setCoachId(st.getCoachId());
        r.setSchoolStars(req.getSchoolStars());
        r.setCoachStars(req.getCoachStars());
        r.setContent(req.getContent());
        r.setHidden(0);
        bizReviewMapper.insert(r);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new CoachReviewSubmittedEvent(
                    r.getId(), st.getSchoolId(), st.getCoachId(),
                    req.getCoachStars(), req.getSchoolStars(), req.getContent()));
        }
    }

    private PiiCryptoService effectivePiiCrypto() {
        return piiCryptoService != null ? piiCryptoService : PiiCryptoService.noKeyFallback();
    }

    private String resolveStudentPlainIdCard(SysStudent st) {
        if (st == null) {
            return null;
        }
        if (st.getIdCardCipher() != null && !st.getIdCardCipher().isBlank()
                && effectivePiiCrypto().isMasterKeyConfigured()) {
            try {
                return effectivePiiCrypto().decryptIdCard(st.getIdCardCipher(), PiiCryptoService.AAD_STUDENT);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        String raw = st.getIdCardNo();
        if (raw != null && !raw.isBlank() && !PiiCryptoService.looksLikeMasked(raw)) {
            return raw.trim();
        }
        return null;
    }
}

