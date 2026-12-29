package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.SchoolController;
import com.jiakao.ydt.controller.UserController;
import com.jiakao.ydt.dto.RegisterCoachRequest;
import com.jiakao.ydt.dto.RegisterResultVO;
import com.jiakao.ydt.dto.RegisterSchoolRequest;
import com.jiakao.ydt.dto.UserListVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.storage.MediaStorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OnboardingQualificationUploadTest {

    private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizReviewMapper reviewMapper;
    private MediaStorageService mediaStorageService;
    private AuthService authService;

    @BeforeAll
    static void initTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "qual-upload-test");
        assistant.setCurrentNamespace(OnboardingQualificationUploadTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
    }

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        mediaStorageService = mock(MediaStorageService.class);
        PasswordEncoder encoder = new BCryptPasswordEncoder();
        JwtUtils jwtUtils = new JwtUtils(TEST_JWT_SECRET, 120);
        authService = new AuthService(
                userMapper, schoolMapper, studentMapper, coachMapper, reviewMapper, encoder, jwtUtils);
        ReflectionTestUtils.setField(authService, "mediaStorageService", mediaStorageService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void registerSchoolWithQualificationAttachmentBindsAtomicallyAndPersistsFileId() {
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(101L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(201L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));
        when(mediaStorageService.bindPendingQualification(9001L, "tok-school-1", "SCHOOL", 201L))
                .thenReturn(new SysMediaFile());

        RegisterSchoolRequest req = new RegisterSchoolRequest();
        req.setCity("武汉");
        req.setName("远航驾校有限公司");
        req.setShortName("远航驾校");
        req.setLicenseNo("91420100MA4K998877");
        req.setUsername("sch_qual");
        req.setPassword("pass1234");
        req.setLicenseAttachmentFileId(9001L);
        req.setLicenseAttachmentBindToken("tok-school-1");

        RegisterResultVO res = authService.registerSchool(req);
        assertThat(res.isPendingReview()).isTrue();

        ArgumentCaptor<SysSchool> captor = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).insert(captor.capture());
        assertThat(captor.getValue().getLicenseAttachmentFileId()).isEqualTo(9001L);
        verify(mediaStorageService).bindPendingQualification(9001L, "tok-school-1", "SCHOOL", 201L);
    }

    @Test
    void registerCoachWithQualificationAttachmentBindsAtomicallyAndRejectsInvalidToken() {
        SysSchool school = new SysSchool();
        school.setId(10L);
        school.setStatus(1);
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(301L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysCoach) inv.getArgument(0)).setId(401L);
            return 1;
        }).when(coachMapper).insert(any(SysCoach.class));
        when(mediaStorageService.bindPendingQualification(9002L, "tok-coach-ok", "COACH", 401L))
                .thenReturn(new SysMediaFile());

        RegisterCoachRequest valid = new RegisterCoachRequest();
        valid.setUsername("coach_qual");
        valid.setPassword("pass1234");
        valid.setSchoolId(10L);
        valid.setLicenseNo("JLZ-202601");
        valid.setLicenseAttachmentFileId(9002L);
        valid.setLicenseAttachmentBindToken("tok-coach-ok");

        RegisterResultVO res = authService.registerCoach(valid);
        assertThat(res.isPendingReview()).isTrue();

        ArgumentCaptor<SysCoach> coachCaptor = ArgumentCaptor.forClass(SysCoach.class);
        verify(coachMapper).insert(coachCaptor.capture());
        assertThat(coachCaptor.getValue().getLicenseAttachmentFileId()).isEqualTo(9002L);
        verify(mediaStorageService).bindPendingQualification(9002L, "tok-coach-ok", "COACH", 401L);

        // Tampered or missing bindToken throws 403/400
        when(mediaStorageService.bindPendingQualification(9003L, "bad-tok", "COACH", 401L))
                .thenThrow(new BusinessException(403, "资质附件绑定凭证无效或已过期"));
        RegisterCoachRequest bad = new RegisterCoachRequest();
        bad.setUsername("coach_bad_tok");
        bad.setPassword("pass1234");
        bad.setSchoolId(10L);
        bad.setLicenseAttachmentFileId(9003L);
        bad.setLicenseAttachmentBindToken("bad-tok");

        assertThatThrownBy(() -> authService.registerCoach(bad))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void omittingQualificationAttachmentStaysBackwardCompatibleEvenWithoutMediaService() {
        ReflectionTestUtils.setField(authService, "mediaStorageService", null);
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(110L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(210L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));

        RegisterSchoolRequest req = new RegisterSchoolRequest();
        req.setCity("杭州");
        req.setName("清风驾校有限公司");
        req.setShortName("清风驾校");
        req.setLicenseNo("91330100MA2K112233");
        req.setUsername("sch_no_attach");
        req.setPassword("pass1234");

        RegisterResultVO res = authService.registerSchool(req);
        assertThat(res.isPendingReview()).isTrue();
    }

    @Test
    void controllersHydrateSignedLicenseAttachmentUrlAndJsonOmitsInternalFileId() throws Exception {
        // 1) SysSchool / SysCoach @JsonIgnore verification
        SysSchool sampleSchool = new SysSchool();
        sampleSchool.setId(5L);
        sampleSchool.setName("测试驾校");
        sampleSchool.setLicenseAttachmentFileId(9001L);
        sampleSchool.setLicenseAttachmentUrl("/api/files/private/9001?exp=100&sig=xyz");
        ObjectMapper om = new ObjectMapper().findAndRegisterModules();
        String json = om.writeValueAsString(sampleSchool);
        assertThat(json).doesNotContain("licenseAttachmentFileId");
        assertThat(json).contains("licenseAttachmentUrl");

        // 2) SchoolController.page hydrates licenseAttachmentUrl
        SchoolController schoolController = new SchoolController(
                schoolMapper, mock(SchoolQueryService.class), mock(SchoolCommandService.class));
        ReflectionTestUtils.setField(schoolController, "mediaStorageService", mediaStorageService);

        SysSchool withFile = new SysSchool();
        withFile.setId(201L);
        withFile.setName("有证驾校");
        withFile.setLicenseAttachmentFileId(9001L);
        SysSchool withoutFile = new SysSchool();
        withoutFile.setId(202L);
        withoutFile.setName("无证驾校");

        Page<SysSchool> schoolPage = new Page<>(1, 10, 2);
        schoolPage.setRecords(List.of(withFile, withoutFile));
        when(schoolMapper.selectPage(any(), any())).thenReturn(schoolPage);
        when(mediaStorageService.buildSignedPrivateUrl(9001L))
                .thenReturn("/api/files/private/9001?exp=100&sig=sch");

        R<Page<SysSchool>> schoolResp = schoolController.page(1, 10, "PENDING_REVIEW");
        assertThat(schoolResp.getData().getRecords()).hasSize(2);
        assertThat(schoolResp.getData().getRecords().get(0).getLicenseAttachmentUrl())
                .isEqualTo("/api/files/private/9001?exp=100&sig=sch");
        assertThat(schoolResp.getData().getRecords().get(1).getLicenseAttachmentUrl()).isNull();

        // 3) UserController.page hydrates coach licenseAttachmentUrl for ADMIN/SCHOOL
        UserController userController = new UserController(userMapper, studentMapper, mock(UserCommandService.class));
        ReflectionTestUtils.setField(userController, "coachMapper", coachMapper);
        ReflectionTestUtils.setField(userController, "schoolMapper", schoolMapper);
        ReflectionTestUtils.setField(userController, "mediaStorageService", mediaStorageService);

        SecurityUser schoolActor = new SecurityUser(50L, "sch_admin", "", Roles.SCHOOL, 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolActor, null, schoolActor.getAuthorities()));

        SysUser coachUser = new SysUser();
        coachUser.setId(301L);
        coachUser.setUsername("coach_qual");
        coachUser.setRoleCode(Roles.COACH);
        coachUser.setSchoolId(10L);
        Page<SysUser> userPage = new Page<>(1, 10, 1);
        userPage.setRecords(List.of(coachUser));
        when(userMapper.selectPage(any(), any())).thenReturn(userPage);

        SysCoach coachRow = new SysCoach();
        coachRow.setId(401L);
        coachRow.setUserId(301L);
        coachRow.setSchoolId(10L);
        coachRow.setAuditStatus(OnboardingAuditService.STATUS_PENDING_REVIEW);
        coachRow.setLicenseAttachmentFileId(9002L);
        when(coachMapper.selectList(any())).thenReturn(List.of(coachRow));
        when(mediaStorageService.buildSignedPrivateUrl(9002L))
                .thenReturn("/api/files/private/9002?exp=200&sig=coach");

        R<Page<UserListVO>> userResp = userController.page(1, 10, Roles.COACH, null, null);
        assertThat(userResp.getData().getRecords()).hasSize(1);
        assertThat(userResp.getData().getRecords().get(0).getLicenseAttachmentUrl())
                .isEqualTo("/api/files/private/9002?exp=200&sig=coach");
    }
}
