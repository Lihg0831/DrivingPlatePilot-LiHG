package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.LoginRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterResultVO;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.RegisterStudentRequest;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.audit.AuditLogService;
import com.jiakao.ydt.security.auth.LoginProtectionService;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.storage.MediaStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 登录、注销、Refresh Token 轮换与三端自助注册（§3.2 / §4.1 / §4.2）。
 */
@Slf4j
@Service
public class AuthService {

    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final BizReviewMapper bizReviewMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;
    private final ApplicationEventPublisher eventPublisher;
    private final LoginProtectionService loginProtectionService;
    private final RefreshTokenService refreshTokenService;
    private final SchoolInviteCodeService schoolInviteCodeService;
    private final ChatSessionEvictor chatSessionEvictor;
    private final boolean onboardingAuditEnabled;
    @Autowired(required = false)
    private CacheManager cacheManager;
    @Autowired(required = false)
    private MediaStorageService mediaStorageService;
    @Autowired(required = false)
    private OcrService ocrService;

    @Autowired
    public AuthService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizReviewMapper bizReviewMapper,
            PasswordEncoder passwordEncoder,
            JwtUtils jwtUtils,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<LoginProtectionService> loginProtectionServiceProvider,
            ObjectProvider<RefreshTokenService> refreshTokenServiceProvider,
            ObjectProvider<SchoolInviteCodeService> schoolInviteCodeServiceProvider,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            @Value("${app.security.onboarding-audit-enabled:true}") boolean onboardingAuditEnabled) {
        this(userMapper, schoolMapper, studentMapper, coachMapper, bizReviewMapper,
                passwordEncoder, jwtUtils,
                eventPublisherProvider == null ? null : eventPublisherProvider.getIfAvailable(),
                loginProtectionServiceProvider == null ? null : loginProtectionServiceProvider.getIfAvailable(),
                refreshTokenServiceProvider == null ? null : refreshTokenServiceProvider.getIfAvailable(),
                schoolInviteCodeServiceProvider == null ? null : schoolInviteCodeServiceProvider.getIfAvailable(),
                chatSessionEvictorProvider == null ? null : chatSessionEvictorProvider.getIfAvailable(),
                onboardingAuditEnabled);
    }

    /** Backwards-compatible 7-arg constructor for existing unit tests (e.g. UserProfileCommandServiceTest). */
    public AuthService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizReviewMapper bizReviewMapper,
            PasswordEncoder passwordEncoder,
            JwtUtils jwtUtils) {
        this(userMapper, schoolMapper, studentMapper, coachMapper, bizReviewMapper,
                passwordEncoder, jwtUtils,
                (ApplicationEventPublisher) null,
                (LoginProtectionService) null,
                (RefreshTokenService) null,
                (SchoolInviteCodeService) null,
                (ChatSessionEvictor) null,
                true);
    }

    /** Direct constructor for focused unit tests. */
    public AuthService(
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            BizReviewMapper bizReviewMapper,
            PasswordEncoder passwordEncoder,
            JwtUtils jwtUtils,
            ApplicationEventPublisher eventPublisher,
            LoginProtectionService loginProtectionService,
            RefreshTokenService refreshTokenService,
            SchoolInviteCodeService schoolInviteCodeService,
            ChatSessionEvictor chatSessionEvictor,
            boolean onboardingAuditEnabled) {
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.bizReviewMapper = bizReviewMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtils = jwtUtils;
        this.eventPublisher = eventPublisher;
        this.loginProtectionService = loginProtectionService;
        this.refreshTokenService = refreshTokenService;
        this.schoolInviteCodeService = schoolInviteCodeService;
        this.chatSessionEvictor = chatSessionEvictor;
        this.onboardingAuditEnabled = onboardingAuditEnabled;
    }

    /** Backwards-compatible single-arg login overload. */
    public LoginResponse login(LoginRequest req) {
        return login(req, AuditLogService.resolveCurrentClientIp());
    }

    public LoginResponse login(LoginRequest req, String clientIp) {
        if (loginProtectionService != null) {
            loginProtectionService.assertAllowedAndVerifyCaptcha(
                    req.getUsername(), clientIp, req.getCaptchaId(), req.getCaptchaCode());
        }

        SysUser u = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));

        // Review Focus #3: 严格先验密再区分待审核/驳回/停用状态，防用户名与审核状态枚举
        if (u == null || !passwordEncoder.matches(req.getPassword(), u.getPassword())) {
            boolean locked = loginProtectionService != null
                    && loginProtectionService.recordFailure(req.getUsername(), clientIp);
            if (locked) {
                throw new BusinessException(ResultCode.ACCOUNT_LOCKED.getCode(),
                        loginProtectionService.lockoutMessage());
            }
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "用户名或密码错误");
        }

        if (u.getStatus() != null && u.getStatus() == 0) {
            throw buildDisabledOrAuditException(u);
        }

        if (loginProtectionService != null) {
            loginProtectionService.clearFailures(req.getUsername(), clientIp);
        }

        Long jwtSchoolId = resolveJwtSchoolId(u);
        String token = jwtUtils.createToken(u.getId(), u.getRoleCode(), jwtSchoolId, u.getTokenVersion());
        String refreshToken = refreshTokenService == null
                ? null
                : refreshTokenService.issueFamily(u.getId(), clientIp);
        return new LoginResponse(token, buildProfile(u), refreshToken);
    }

    public LoginResponse refreshByToken(String rawRefreshToken, String clientIp) {
        if (refreshTokenService == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "会话刷新服务未启用，请重新登录");
        }
        RefreshTokenService.RotatedToken rotated = refreshTokenService.rotate(rawRefreshToken, clientIp);
        SysUser u = userMapper.selectById(rotated.userId());
        if (u == null || (u.getStatus() != null && u.getStatus() == 0)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "用户不存在或已禁用，请重新登录");
        }
        Long jwtSchoolId = resolveJwtSchoolId(u);
        String token = jwtUtils.createToken(u.getId(), u.getRoleCode(), jwtSchoolId, u.getTokenVersion());
        return new LoginResponse(token, buildProfile(u), rotated.refreshToken());
    }

    public LoginResponse refreshLogin(Long userId) {
        SysUser u = userMapper.selectById(userId);
        if (u == null || (u.getStatus() != null && u.getStatus() == 0)) {
            throw new BusinessException("用户不存在或已禁用");
        }
        Long jwtSchoolId = resolveJwtSchoolId(u);
        String token = jwtUtils.createToken(u.getId(), u.getRoleCode(), jwtSchoolId, u.getTokenVersion());
        String refreshToken = refreshTokenService == null
                ? null
                : refreshTokenService.issueFamily(u.getId(), AuditLogService.resolveCurrentClientIp());
        return new LoginResponse(token, buildProfile(u), refreshToken);
    }

    @Transactional(rollbackFor = Exception.class)
    public void logout(Long userId, String rawRefreshToken) {
        if (userId == null) {
            return;
        }
        SysUser u = userMapper.selectById(userId);
        if (u != null) {
            int nextVersion = (u.getTokenVersion() == null ? 0 : u.getTokenVersion()) + 1;
            u.setTokenVersion(nextVersion);
            userMapper.updateById(u);
        }
        if (refreshTokenService != null) {
            if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
                refreshTokenService.revokeFamilyByRawToken(userId, rawRefreshToken);
            } else {
                refreshTokenService.revokeAllForUser(userId);
            }
        }
        if (chatSessionEvictor != null) {
            try {
                chatSessionEvictor.evictIdentity("USER:" + userId, "账号已退出登录");
            } catch (RuntimeException ex) {
                log.warn("logout_evict_ws_failed userId={} errorType={}", userId, ex.getClass().getSimpleName());
            }
        }
    }

    private BusinessException buildDisabledOrAuditException(SysUser u) {
        if (Roles.SCHOOL.equals(u.getRoleCode())) {
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, u.getId()));
            if (school == null && u.getSchoolId() != null) {
                school = schoolMapper.selectById(u.getSchoolId());
            }
            if (school != null) {
                String st = OnboardingAuditService.normalizeAuditStatus(school.getAuditStatus());
                if (OnboardingAuditService.STATUS_PENDING_REVIEW.equals(st)) {
                    return new BusinessException("您的入驻申请正在审核中，审核通过后即可登录");
                }
                if (OnboardingAuditService.STATUS_REJECTED.equals(st)) {
                    String remark = trimToNull(school.getAuditRemark());
                    return new BusinessException("您的入驻申请未通过审核" + (remark != null ? "：" + remark : ""));
                }
            }
        } else if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, u.getId()));
            if (coach != null) {
                String st = OnboardingAuditService.normalizeAuditStatus(coach.getAuditStatus());
                if (OnboardingAuditService.STATUS_PENDING_REVIEW.equals(st)) {
                    return new BusinessException("您的入驻申请正在审核中，审核通过后即可登录");
                }
                if (OnboardingAuditService.STATUS_REJECTED.equals(st)) {
                    String remark = trimToNull(coach.getAuditRemark());
                    return new BusinessException("您的入驻申请未通过审核" + (remark != null ? "：" + remark : ""));
                }
            }
        }
        return new BusinessException("账号已被禁用，请联系管理员");
    }

    private Long resolveJwtSchoolId(SysUser u) {
        if (Roles.ADMIN.equals(u.getRoleCode())) {
            return null;
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())) {
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, u.getId()));
            return school != null ? school.getId() : u.getSchoolId();
        }
        return u.getSchoolId();
    }

    @Transactional(rollbackFor = Exception.class)
    public RegisterResultVO registerStudent(RegisterStudentRequest req) {
        assertUsernameAvailable(req.getUsername());
        SysUser u = new SysUser();
        u.setUsername(req.getUsername().trim());
        u.setPassword(passwordEncoder.encode(req.getPassword()));
        u.setNickname(req.getUsername().trim());
        u.setEmail(trimToNull(req.getEmail()));
        u.setRoleCode(Roles.STUDENT);
        u.setStatus(1);
        u.setTokenVersion(0);
        userMapper.insert(u);

        SysStudent st = new SysStudent();
        st.setUserId(u.getId());
        st.setSchoolId(null);
        st.setLearningStage(1);
        studentMapper.insert(st);
        return new RegisterResultVO(false, "注册成功");
    }

    @Transactional(rollbackFor = Exception.class)
    public RegisterResultVO registerCoach(RegisterCoachRequest req) {
        assertUsernameAvailable(req.getUsername());
        SysSchool school = schoolMapper.selectById(req.getSchoolId());
        if (school == null || (school.getStatus() != null && school.getStatus() == 0)) {
            throw new BusinessException("驾校不存在或已停用");
        }

        String rawInviteCode = trimToNull(req.getInviteCode());
        String consumedCode = null;
        boolean approvedImmediately;
        if (rawInviteCode != null) {
            if (schoolInviteCodeService == null) {
                throw new BusinessException("驾校邀请码服务未启用");
            }
            consumedCode = schoolInviteCodeService.consumeValidCode(req.getSchoolId(), rawInviteCode);
            approvedImmediately = true;
        } else {
            approvedImmediately = !onboardingAuditEnabled;
        }
        validateOnboardingOcrTaskIfPresent(
                req.getOcrTaskId(), "COACH_LICENSE", req.getLicenseAttachmentFileId(), req.getLicenseAttachmentBindToken());

        SysUser u = new SysUser();
        u.setUsername(req.getUsername().trim());
        u.setPassword(passwordEncoder.encode(req.getPassword()));
        u.setNickname(req.getUsername().trim());
        u.setEmail(trimToNull(req.getEmail()));
        u.setRoleCode(Roles.COACH);
        u.setSchoolId(req.getSchoolId());
        u.setStatus(approvedImmediately ? 1 : 0);
        u.setTokenVersion(0);
        userMapper.insert(u);

        SysCoach c = new SysCoach();
        c.setUserId(u.getId());
        c.setSchoolId(req.getSchoolId());
        c.setLicenseNo(trimToNull(req.getLicenseNo()));
        c.setAuditStatus(approvedImmediately
                ? OnboardingAuditService.STATUS_APPROVED
                : OnboardingAuditService.STATUS_PENDING_REVIEW);
        c.setInvitedByCode(consumedCode);
        if (req.getLicenseAttachmentFileId() != null) {
            c.setLicenseAttachmentFileId(req.getLicenseAttachmentFileId());
        }
        if (req.getOcrTaskId() != null) {
            c.setOcrTaskId(req.getOcrTaskId());
        }
        coachMapper.insert(c);
        bindQualificationAttachmentIfPresent(
                req.getLicenseAttachmentFileId(), req.getLicenseAttachmentBindToken(), "COACH", c.getId());
        if (ocrService != null && req.getOcrTaskId() != null) {
            java.util.Map<String, String> submitted = new java.util.LinkedHashMap<>();
            submitted.put("licenseNo", trimToNull(req.getLicenseNo()));
            ocrService.recordSubmissionDiff(
                    null,
                    req.getOcrTaskId(),
                    "COACH_LICENSE",
                    req.getLicenseAttachmentFileId(),
                    java.util.Set.of(req.getLicenseAttachmentFileId()),
                    submitted);
        }

        // Review Focus #2: 仅免审/有效邀请码激活时发布 coachCreated 并驱逐驾校详情缓存，待审教练严禁进教练群
        if (approvedImmediately) {
            evictSchoolDetailCache();
            if (eventPublisher != null) {
                eventPublisher.publishEvent(ChatRelationshipEvent.coachCreated(req.getSchoolId(), c.getId(), u.getId()));
            }
        }
        if (approvedImmediately) {
            return new RegisterResultVO(false, "注册成功");
        }
        return new RegisterResultVO(true, "教练入驻申请已提交，等待所属驾校或管理员审核通过后登录");
    }

    private void evictSchoolDetailCache() {
        if (cacheManager == null) {
            return;
        }
        try {
            Cache cache = cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL);
            if (cache != null) {
                cache.clear();
            }
        } catch (RuntimeException ex) {
            log.warn("register_coach_evict_cache_failed errorType={}", ex.getClass().getSimpleName());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_LIST, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL, allEntries = true)
    })
    public RegisterResultVO registerSchool(RegisterSchoolRequest req) {
        assertUsernameAvailable(req.getUsername());
        boolean approvedImmediately = !onboardingAuditEnabled;
        String email = trimToNull(req.getEmail());
        String contactPhone = trimToNull(req.getContactPhone());
        String contactName = trimToNull(req.getContactName());
        if (contactName == null) {
            contactName = req.getShortName().trim();
        }
        validateOnboardingOcrTaskIfPresent(
                req.getOcrTaskId(), "BUSINESS_LICENSE", req.getLicenseAttachmentFileId(), req.getLicenseAttachmentBindToken());

        SysUser u = new SysUser();
        u.setUsername(req.getUsername().trim());
        u.setPassword(passwordEncoder.encode(req.getPassword()));
        u.setNickname(req.getShortName().trim());
        u.setEmail(email);
        u.setPhone(contactPhone);
        u.setRoleCode(Roles.SCHOOL);
        u.setStatus(approvedImmediately ? 1 : 0);
        u.setTokenVersion(0);
        userMapper.insert(u);

        SysSchool s = new SysSchool();
        s.setName(req.getName().trim());
        s.setShortName(req.getShortName().trim());
        s.setCity(req.getCity().trim());
        s.setLicenseNo(req.getLicenseNo().trim());
        s.setContactName(contactName);
        s.setContactPhone(contactPhone);
        s.setContactEmail(email);
        s.setUserId(u.getId());
        s.setStatus(approvedImmediately ? 1 : 0);
        s.setAuditStatus(approvedImmediately
                ? OnboardingAuditService.STATUS_APPROVED
                : OnboardingAuditService.STATUS_PENDING_REVIEW);
        if (req.getLicenseAttachmentFileId() != null) {
            s.setLicenseAttachmentFileId(req.getLicenseAttachmentFileId());
        }
        if (req.getOcrTaskId() != null) {
            s.setOcrTaskId(req.getOcrTaskId());
        }
        schoolMapper.insert(s);
        bindQualificationAttachmentIfPresent(
                req.getLicenseAttachmentFileId(), req.getLicenseAttachmentBindToken(), "SCHOOL", s.getId());
        if (ocrService != null && req.getOcrTaskId() != null) {
            java.util.Map<String, String> submitted = new java.util.LinkedHashMap<>();
            submitted.put("companyName", trimToNull(req.getName()));
            submitted.put("creditCode", trimToNull(req.getLicenseNo()));
            ocrService.recordSubmissionDiff(
                    null,
                    req.getOcrTaskId(),
                    "BUSINESS_LICENSE",
                    req.getLicenseAttachmentFileId(),
                    java.util.Set.of(req.getLicenseAttachmentFileId()),
                    submitted);
        }

        u.setSchoolId(s.getId());
        userMapper.updateById(u);

        if (approvedImmediately && eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.schoolCreated(s.getId()));
        }
        if (approvedImmediately) {
            return new RegisterResultVO(false, "驾校注册成功");
        }
        return new RegisterResultVO(true, "驾校入驻申请已提交，请等待平台管理员审核通过后登录");
    }

    private void validateOnboardingOcrTaskIfPresent(
            Long ocrTaskId, String expectedDocType, Long attachmentFileId, String attachmentBindToken) {
        if (ocrTaskId == null) {
            return;
        }
        if (ocrService == null) {
            throw new BusinessException(503, "OCR 服务暂不可用");
        }
        if (attachmentFileId == null || trimToNull(attachmentBindToken) == null) {
            throw new BusinessException(403, "入驻申请关联 OCR 识别记录时必须附带资质证件及绑定凭证");
        }
        ocrService.validateSubmissionOcrTask(
                null,
                ocrTaskId,
                expectedDocType,
                attachmentFileId,
                java.util.Set.of(attachmentFileId));
    }

    private void bindQualificationAttachmentIfPresent(
            Long fileId, String bindToken, String ownerRefType, Long ownerRefId) {
        String normalizedToken = trimToNull(bindToken);
        if (fileId == null && normalizedToken == null) {
            return;
        }
        if (mediaStorageService == null) {
            throw new BusinessException(503, "媒体存储服务暂不可用");
        }
        mediaStorageService.bindPendingQualification(fileId, normalizedToken, ownerRefType, ownerRefId);
    }

    private void assertUsernameAvailable(String username) {
        String normalized = username == null ? "" : username.trim();
        Long c = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, normalized));
        if (c != null && c > 0) {
            throw new BusinessException("用户名已存在");
        }
    }

    public UserProfileVO profile(Long userId) {
        SysUser u = userMapper.selectById(userId);
        if (u == null) {
            throw new BusinessException("用户不存在");
        }
        return buildProfile(u);
    }

    private UserProfileVO buildProfile(SysUser u) {
        UserProfileVO vo = new UserProfileVO();
        vo.setId(u.getId());
        vo.setUsername(u.getUsername());
        vo.setNickname(u.getNickname());
        vo.setPhone(u.getPhone());
        vo.setEmail(u.getEmail());
        vo.setAvatar(u.getAvatar());
        vo.setCreateTime(u.getCreateTime());
        vo.setRoleCode(u.getRoleCode());
        vo.setSchoolId(resolveJwtSchoolId(u));
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, u.getId()));
            if (st != null) {
                vo.setStudentId(st.getId());
                vo.setSchoolId(st.getSchoolId());
                vo.setLearningStage(st.getLearningStage());
                vo.setEnrollDate(st.getEnrollDate());
                String masked = trimToNull(st.getIdCardMasked());
                vo.setIdCardMasked(masked != null ? masked : maskIdCard(st.getIdCardNo()));
                boolean en = st.getSchoolId() != null;
                vo.setEnrolled(en);
                boolean submitted = bizReviewMapper.countByStudentUserId(u.getId()) > 0;
                vo.setReviewSubmitted(submitted);
                vo.setCanSubmitReview(Boolean.TRUE.equals(en) && !submitted);
                if (st.getSchoolId() != null) {
                    SysSchool school = schoolMapper.selectById(st.getSchoolId());
                    if (school != null) {
                        vo.setSchoolName(school.getName());
                    }
                }
                if (st.getCoachId() != null) {
                    SysCoach coach = coachMapper.selectById(st.getCoachId());
                    if (coach != null && coach.getUserId() != null) {
                        SysUser coachUser = userMapper.selectById(coach.getUserId());
                        if (coachUser != null) {
                            vo.setCoachName(coachUser.getNickname() != null && !coachUser.getNickname().isBlank()
                                    ? coachUser.getNickname() : coachUser.getUsername());
                        }
                    }
                }
            }
        }
        if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, u.getId()));
            if (c != null) {
                vo.setCoachId(c.getId());
                vo.setSchoolId(c.getSchoolId());
                vo.setCoachLicenseNo(c.getLicenseNo());
                vo.setCoachSpecialty(c.getSpecialty());
                vo.setCoachIntro(c.getIntro());
                if (c.getSchoolId() != null) {
                    SysSchool school = schoolMapper.selectById(c.getSchoolId());
                    if (school != null) {
                        vo.setSchoolName(school.getName());
                    }
                }
            }
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())) {
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, u.getId()));
            if (school == null && u.getSchoolId() != null) {
                school = schoolMapper.selectById(u.getSchoolId());
            }
            if (school != null) {
                vo.setSchoolId(school.getId());
                vo.setSchoolName(school.getName());
                UserProfileVO.SchoolProfileVO sp = new UserProfileVO.SchoolProfileVO();
                sp.setName(school.getName());
                sp.setShortName(school.getShortName());
                sp.setCity(school.getCity());
                sp.setLicenseNo(school.getLicenseNo());
                sp.setAddress(school.getAddress());
                sp.setContactName(school.getContactName());
                sp.setContactPhone(school.getContactPhone());
                sp.setContactEmail(school.getContactEmail());
                sp.setWorkHours(school.getWorkHours());
                sp.setPriceC1(school.getPriceC1());
                sp.setPriceC2(school.getPriceC2());
                vo.setSchoolProfile(sp);
            }
        }
        return vo;
    }

    public static String maskIdCard(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        int len = trimmed.length();
        if (len >= 8) {
            return trimmed.substring(0, 4) + "*".repeat(len - 8) + trimmed.substring(len - 4);
        }
        if (len >= 4) {
            return trimmed.substring(0, 2) + "****" + trimmed.substring(len - 2);
        }
        return "****";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
