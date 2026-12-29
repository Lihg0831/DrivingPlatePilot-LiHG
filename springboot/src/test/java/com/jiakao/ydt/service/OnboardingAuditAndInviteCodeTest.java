package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.SchoolController;
import com.jiakao.ydt.controller.UserController;
import com.jiakao.ydt.dto.CreateInviteCodeRequest;
import com.jiakao.ydt.dto.LoginRequest;
import com.jiakao.ydt.dto.OnboardingAuditRequest;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterResultVO;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.UserListVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysSchoolInviteCode;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.verify.VerificationChannelRouter;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OnboardingAuditAndInviteCodeTest {

    private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizReviewMapper reviewMapper;
    private SysSchoolInviteCodeMapper inviteCodeMapper;
    private ApplicationEventPublisher eventPublisher;
    private CacheManager cacheManager;
    private Cache listCache;
    private Cache rankingsCache;
    private Cache detailCache;
    private VerificationChannelRouter mailRouter;
    private PasswordEncoder passwordEncoder;
    private JwtUtils jwtUtils;
    private SchoolInviteCodeService inviteCodeService;
    private OnboardingAuditService auditService;
    private AuthService authService;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "onboarding-test");
        assistant.setCurrentNamespace(OnboardingAuditAndInviteCodeTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysSchoolInviteCode.class);
    }

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        inviteCodeMapper = mock(SysSchoolInviteCodeMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        cacheManager = mock(CacheManager.class);
        listCache = mock(Cache.class);
        rankingsCache = mock(Cache.class);
        detailCache = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_LIST)).thenReturn(listCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS)).thenReturn(rankingsCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL)).thenReturn(detailCache);
        mailRouter = mock(VerificationChannelRouter.class);
        passwordEncoder = new BCryptPasswordEncoder();
        jwtUtils = new JwtUtils(TEST_JWT_SECRET, 120);

        inviteCodeService = new SchoolInviteCodeService(inviteCodeMapper, schoolMapper);
        auditService = new OnboardingAuditService(schoolMapper, coachMapper, userMapper, cacheManager, eventPublisher, mailRouter);
        authService = new AuthService(
                userMapper, schoolMapper, studentMapper, coachMapper, reviewMapper,
                passwordEncoder, jwtUtils, eventPublisher, null, null, inviteCodeService, null, true);
        ReflectionTestUtils.setField(authService, "cacheManager", cacheManager);
    }

    @Test
    void auditLogAnnotationsPresentOnAuditAndInviteCodeMutations() throws Exception {
        Method m1 = OnboardingAuditService.class.getMethod("auditSchool", SecurityUser.class, Long.class, OnboardingAuditRequest.class);
        Method m2 = OnboardingAuditService.class.getMethod("auditCoach", SecurityUser.class, Long.class, OnboardingAuditRequest.class);
        Method m3 = SchoolInviteCodeService.class.getMethod("createCode", SecurityUser.class, CreateInviteCodeRequest.class);
        Method m4 = SchoolInviteCodeService.class.getMethod("revokeCode", SecurityUser.class, Long.class);

        assertThat(m1.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(m2.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(m3.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(m4.getAnnotation(AuditLog.class)).isNotNull();
    }

    @Test
    void schoolRegistrationRequiresValidLicenseNoEntersPendingReviewAndSkipsGroupEvent() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

        RegisterSchoolRequest missingLicense = new RegisterSchoolRequest();
        missingLicense.setCity("武汉");
        missingLicense.setName("星辰驾校有限公司");
        missingLicense.setShortName("星辰驾校");
        missingLicense.setUsername("sch_pending");
        missingLicense.setPassword("pass1234");
        assertThat(validator.validate(missingLicense)).isNotEmpty();

        missingLicense.setLicenseNo("12345"); // < 6 chars
        assertThat(validator.validate(missingLicense)).isNotEmpty();

        RegisterSchoolRequest validReq = new RegisterSchoolRequest();
        validReq.setCity("武汉");
        validReq.setName("星辰驾校有限公司");
        validReq.setShortName("星辰驾校");
        validReq.setLicenseNo("91420100MA4K12345X");
        validReq.setContactName("王校长");
        validReq.setContactPhone("13800138000");
        validReq.setEmail("school@qq.com");
        validReq.setUsername("sch_pending");
        validReq.setPassword("pass1234");
        assertThat(validator.validate(validReq)).isEmpty();

        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(101L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(201L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));

        RegisterResultVO res = authService.registerSchool(validReq);
        assertThat(res.isPendingReview()).isTrue();
        assertThat(res.getMessage()).contains("审核");

        ArgumentCaptor<SysUser> userCaptor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(userCaptor.capture());
        assertThat(userCaptor.getValue().getStatus()).isEqualTo(0);
        assertThat(userCaptor.getValue().getEmail()).isEqualTo("school@qq.com");

        ArgumentCaptor<SysSchool> schoolCaptor = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).insert(schoolCaptor.capture());
        assertThat(schoolCaptor.getValue().getStatus()).isEqualTo(0);
        assertThat(schoolCaptor.getValue().getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_PENDING_REVIEW);
        assertThat(schoolCaptor.getValue().getLicenseNo()).isEqualTo("91420100MA4K12345X");
        assertThat(schoolCaptor.getValue().getContactEmail()).isEqualTo("school@qq.com");

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void adminApproveSchoolActivatesEntitiesEvictsCachePublishesEventAndAllowsRejectedReapproval() {
        SysSchool school = new SysSchool();
        school.setId(201L);
        school.setName("星辰驾校");
        school.setUserId(101L);
        school.setStatus(0);
        school.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);
        school.setContactEmail("school@qq.com");

        SysUser schoolUser = new SysUser();
        schoolUser.setId(101L);
        schoolUser.setUsername("sch_pending");
        schoolUser.setRoleCode(Roles.SCHOOL);
        schoolUser.setStatus(0);

        when(schoolMapper.selectById(201L)).thenReturn(school);
        when(userMapper.selectById(101L)).thenReturn(schoolUser);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);

        // First reject
        OnboardingAuditRequest rejectReq = new OnboardingAuditRequest();
        rejectReq.setDecision("REJECT");
        rejectReq.setRemark("营业执照号模糊");
        auditService.auditSchool(admin, 201L, rejectReq);
        assertThat(school.getStatus()).isEqualTo(0);
        assertThat(school.getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_REJECTED);
        assertThat(school.getAuditRemark()).isEqualTo("营业执照号模糊");
        verifyNoInteractions(eventPublisher);

        // Then re-approve REJECTED -> APPROVED
        OnboardingAuditRequest approveReq = new OnboardingAuditRequest();
        approveReq.setDecision("APPROVE");
        approveReq.setRemark("线下复核通过");
        auditService.auditSchool(admin, 201L, approveReq);

        assertThat(school.getStatus()).isEqualTo(1);
        assertThat(school.getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_APPROVED);
        assertThat(schoolUser.getStatus()).isEqualTo(1);
        verify(listCache).clear();
        verify(rankingsCache).clear();
        verify(detailCache).clear();
        verify(eventPublisher).publishEvent(ChatRelationshipEvent.schoolCreated(201L));
        verify(mailRouter).sendNotificationSilently(any());

        // Admin direct creation sets APPROVED
        SchoolCommandService commandService = new SchoolCommandService(schoolMapper, userMapper, passwordEncoder);
        SchoolController.CreateSchoolBody body = new SchoolController.CreateSchoolBody();
        body.setName("直建驾校");
        body.setUsername("sch_direct");
        body.setPassword("pass1234");
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(102L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(202L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));
        commandService.create(body);

        ArgumentCaptor<SysSchool> createdSchool = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).insert(createdSchool.capture());
        assertThat(createdSchool.getValue().getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_APPROVED);
        assertThat(createdSchool.getValue().getStatus()).isEqualTo(1);
    }

    @Test
    void coachRegistrationWithoutInviteCodeIsPendingAndWithValidCodeActivatesAtomically() {
        SysSchool activeSchool = new SysSchool();
        activeSchool.setId(10L);
        activeSchool.setStatus(1);
        when(schoolMapper.selectById(10L)).thenReturn(activeSchool);
        when(userMapper.selectCount(any())).thenReturn(0L);

        // Path B: without invite code -> PENDING_REVIEW, NO coachCreated event
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(301L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysCoach) inv.getArgument(0)).setId(401L);
            return 1;
        }).when(coachMapper).insert(any(SysCoach.class));

        RegisterCoachRequest pathB = new RegisterCoachRequest();
        pathB.setUsername("coach_pending");
        pathB.setPassword("pass1234");
        pathB.setSchoolId(10L);
        pathB.setLicenseNo("JZ-1001");
        RegisterResultVO resB = authService.registerCoach(pathB);

        assertThat(resB.isPendingReview()).isTrue();
        ArgumentCaptor<SysCoach> coachCapB = ArgumentCaptor.forClass(SysCoach.class);
        verify(coachMapper).insert(coachCapB.capture());
        assertThat(coachCapB.getValue().getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_PENDING_REVIEW);
        verifyNoInteractions(eventPublisher);
        verify(detailCache, never()).clear();

        // Path A: valid invite code -> locks row, atomic increment, APPROVED, publishes coachCreated & evicts school detail cache
        SysSchoolInviteCode validCode = new SysSchoolInviteCode();
        validCode.setId(9L);
        validCode.setSchoolId(10L);
        validCode.setCode("ABCD2345");
        validCode.setMaxUses(5);
        validCode.setUsedCount(1);
        validCode.setStatus(1);
        validCode.setExpiresAt(LocalDateTime.now().plusDays(3));
        when(inviteCodeMapper.selectByCodeForUpdate("ABCD2345")).thenReturn(validCode);
        when(inviteCodeMapper.incrementUsedCountIfAvailable(eq(9L), any())).thenReturn(1);

        RegisterCoachRequest pathA = new RegisterCoachRequest();
        pathA.setUsername("coach_invited");
        pathA.setPassword("pass1234");
        pathA.setSchoolId(10L);
        pathA.setInviteCode(" abcd2345 ");
        RegisterResultVO resA = authService.registerCoach(pathA);

        assertThat(resA.isPendingReview()).isFalse();
        verify(inviteCodeMapper).selectByCodeForUpdate("ABCD2345");
        verify(inviteCodeMapper).incrementUsedCountIfAvailable(eq(9L), any());
        verify(eventPublisher).publishEvent(ChatRelationshipEvent.coachCreated(10L, 401L, 301L));
        verify(detailCache).clear();

        // Invalid codes rejected: expired, revoked, wrong school, maxed out
        SysSchoolInviteCode expired = new SysSchoolInviteCode();
        expired.setId(10L);
        expired.setSchoolId(10L);
        expired.setCode("EXPIRED1");
        expired.setStatus(1);
        expired.setMaxUses(5);
        expired.setUsedCount(0);
        expired.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(inviteCodeMapper.selectByCodeForUpdate("EXPIRED1")).thenReturn(expired);
        assertThatThrownBy(() -> inviteCodeService.consumeValidCode(10L, "EXPIRED1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("过期");

        SysSchoolInviteCode wrongSchool = new SysSchoolInviteCode();
        wrongSchool.setId(11L);
        wrongSchool.setSchoolId(99L);
        wrongSchool.setCode("WRONG999");
        wrongSchool.setStatus(1);
        wrongSchool.setMaxUses(5);
        wrongSchool.setUsedCount(0);
        when(inviteCodeMapper.selectByCodeForUpdate("WRONG999")).thenReturn(wrongSchool);
        assertThatThrownBy(() -> inviteCodeService.consumeValidCode(10L, "WRONG999"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不属于");

        SysSchoolInviteCode revoked = new SysSchoolInviteCode();
        revoked.setId(12L);
        revoked.setSchoolId(10L);
        revoked.setCode("REVOKED1");
        revoked.setStatus(0);
        revoked.setMaxUses(5);
        revoked.setUsedCount(0);
        when(inviteCodeMapper.selectByCodeForUpdate("REVOKED1")).thenReturn(revoked);
        assertThatThrownBy(() -> inviteCodeService.consumeValidCode(10L, "REVOKED1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("作废");

        SysSchoolInviteCode maxed = new SysSchoolInviteCode();
        maxed.setId(13L);
        maxed.setSchoolId(10L);
        maxed.setCode("MAXED001");
        maxed.setStatus(1);
        maxed.setMaxUses(2);
        maxed.setUsedCount(2);
        when(inviteCodeMapper.selectByCodeForUpdate("MAXED001")).thenReturn(maxed);
        assertThatThrownBy(() -> inviteCodeService.consumeValidCode(10L, "MAXED001"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最大使用次数");
    }

    @Test
    void schoolRoleCannotAuditOtherSchoolCoachOrManageOtherSchoolInviteCodes() {
        SysCoach otherCoach = new SysCoach();
        otherCoach.setId(500L);
        otherCoach.setSchoolId(20L);
        otherCoach.setUserId(600L);
        otherCoach.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);
        when(coachMapper.selectById(500L)).thenReturn(otherCoach);

        SecurityUser school10 = new SecurityUser(70L, "sch10", "", Roles.SCHOOL, 10L, true);
        OnboardingAuditRequest approve = new OnboardingAuditRequest();
        approve.setDecision("APPROVE");

        assertThatThrownBy(() -> auditService.auditCoach(school10, 500L, approve))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        CreateInviteCodeRequest crossSchoolReq = new CreateInviteCodeRequest();
        crossSchoolReq.setSchoolId(20L);
        assertThatThrownBy(() -> inviteCodeService.createCode(school10, crossSchoolReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        SysSchoolInviteCode otherCode = new SysSchoolInviteCode();
        otherCode.setId(88L);
        otherCode.setSchoolId(20L);
        when(inviteCodeMapper.selectById(88L)).thenReturn(otherCode);
        assertThatThrownBy(() -> inviteCodeService.revokeCode(school10, 88L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
    }

    @Test
    void loginVerifiesPasswordBeforeRevealingPendingOrRejectedStatus() {
        SysUser pendingUser = new SysUser();
        pendingUser.setId(701L);
        pendingUser.setUsername("coach_p");
        pendingUser.setPassword(passwordEncoder.encode("CorrectPass1"));
        pendingUser.setRoleCode(Roles.COACH);
        pendingUser.setStatus(0);

        SysCoach pendingCoach = new SysCoach();
        pendingCoach.setId(801L);
        pendingCoach.setUserId(701L);
        pendingCoach.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);

        when(userMapper.selectOne(any())).thenReturn(pendingUser);
        when(coachMapper.selectOne(any())).thenReturn(pendingCoach);

        // Wrong password -> 401 generic error (does NOT reveal PENDING_REVIEW!)
        LoginRequest wrongPwd = new LoginRequest();
        wrongPwd.setUsername("coach_p");
        wrongPwd.setPassword("WrongPass");
        assertThatThrownBy(() -> authService.login(wrongPwd, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("用户名或密码错误")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(401));

        // Right password + PENDING_REVIEW -> friendly pending message
        LoginRequest rightPwd = new LoginRequest();
        rightPwd.setUsername("coach_p");
        rightPwd.setPassword("CorrectPass1");
        assertThatThrownBy(() -> authService.login(rightPwd, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("您的入驻申请正在审核中，审核通过后即可登录");

        // Right password + REJECTED -> includes remark
        pendingCoach.setAuditStatus(OnboardingAuditService.STATUS_REJECTED);
        pendingCoach.setAuditRemark("请补充有效教练证号");
        assertThatThrownBy(() -> authService.login(rightPwd, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("您的入驻申请未通过审核：请补充有效教练证号");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void userAndSchoolControllersExposeAuditStatusFilterAndCoachAuditFields() {
        SecurityUser schoolAdmin = new SecurityUser(70L, "sch10", "", Roles.SCHOOL, 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolAdmin, null, schoolAdmin.getAuthorities()));

        SysCoach coach = new SysCoach();
        coach.setId(901L);
        coach.setUserId(801L);
        coach.setSchoolId(10L);
        coach.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);
        coach.setAuditRemark("待驾校确认");
        coach.setInvitedByCode("ABCD2345");

        SysUser coachUser = new SysUser();
        coachUser.setId(801L);
        coachUser.setUsername("coach801");
        coachUser.setRoleCode(Roles.COACH);
        coachUser.setSchoolId(10L);
        coachUser.setStatus(0);

        when(coachMapper.selectList(any())).thenReturn(List.of(coach));
        Page<SysUser> userPage = new Page<>(1, 10, 1);
        userPage.setRecords(List.of(coachUser));
        when(userMapper.selectPage(any(), any())).thenReturn(userPage);

        UserController userController = new UserController(userMapper, studentMapper, mock(UserCommandService.class));
        ReflectionTestUtils.setField(userController, "coachMapper", coachMapper);
        ReflectionTestUtils.setField(userController, "schoolMapper", schoolMapper);
        ReflectionTestUtils.setField(userController, "onboardingAuditService", auditService);

        R<Page<UserListVO>> resp = userController.page(1, 10, Roles.COACH, null, "PENDING_REVIEW");
        assertThat(resp.getData().getRecords()).hasSize(1);
        UserListVO row = resp.getData().getRecords().get(0);
        assertThat(row.getCoachId()).isEqualTo(901L);
        assertThat(row.getAuditStatus()).isEqualTo(OnboardingAuditService.STATUS_PENDING_REVIEW);
        assertThat(row.getAuditRemark()).isEqualTo("待驾校确认");
        assertThat(row.getInvitedByCode()).isEqualTo("ABCD2345");

        // SchoolController normalizes historical null auditStatus to APPROVED
        SysSchool legacySchool = new SysSchool();
        legacySchool.setId(10L);
        legacySchool.setName("历史驾校");
        legacySchool.setAuditStatus(null);
        Page<SysSchool> schoolPage = new Page<>(1, 10, 1);
        schoolPage.setRecords(List.of(legacySchool));
        when(schoolMapper.selectPage(any(), any())).thenReturn(schoolPage);

        SchoolController schoolController = new SchoolController(
                schoolMapper, mock(SchoolQueryService.class), mock(SchoolCommandService.class));
        R<Page<SysSchool>> sResp = schoolController.page(1, 10, "APPROVED");
        assertThat(sResp.getData().getRecords()).hasSize(1);
        assertThat(sResp.getData().getRecords().get(0).getAuditStatus())
                .isEqualTo(OnboardingAuditService.STATUS_APPROVED);
    }
}
