package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.StudentEnrollRequest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * DEF-03 验收测试：门户学员报名同步生成 biz_enrollment 记录。
 */
class StudentPortalServiceTest {

    private static final String TEST_PII_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private BizReviewMapper bizReviewMapper;
    private BizEnrollmentMapper enrollmentMapper;
    private AuthService authService;
    private PiiCryptoService piiCryptoService;
    private ContentModerationService moderationService;
    private StudentPortalService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        bizReviewMapper = mock(BizReviewMapper.class);
        enrollmentMapper = mock(BizEnrollmentMapper.class);
        authService = mock(AuthService.class);
        piiCryptoService = new PiiCryptoService(TEST_PII_MASTER_KEY, false);
        moderationService = new ContentModerationService(true, "");
        // Keep backwards-compatible 7-arg constructor verified
        assertThat(new StudentPortalService(
                userMapper, schoolMapper, coachMapper, studentMapper,
                bizReviewMapper, enrollmentMapper, authService)).isNotNull();
        service = new StudentPortalService(
                userMapper, schoolMapper, coachMapper, studentMapper,
                bizReviewMapper, enrollmentMapper, authService, null,
                piiCryptoService, moderationService);
    }

    @Test
    void enrollSynchronizesApprovedBizEnrollmentRecordWithStudentAndSchool() {
        SysUser user = new SysUser();
        user.setId(521L);
        user.setUsername("stu_portal_1");
        user.setNickname("林同学");
        user.setRoleCode(Roles.STUDENT);
        when(userMapper.selectById(521L)).thenReturn(user);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("武汉南湖驾校");
        school.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        SysCoach coach = new SysCoach();
        coach.setId(2L);
        coach.setSchoolId(1L);
        when(coachMapper.selectById(2L)).thenReturn(coach);

        SysStudent student = new SysStudent();
        student.setId(88L);
        student.setUserId(521L);
        student.setIdCardNo("420100200001011234");
        when(studentMapper.selectOne(any())).thenReturn(student);

        LoginResponse refreshed = new LoginResponse();
        refreshed.setToken("jwt-token");
        when(authService.refreshLogin(521L)).thenReturn(refreshed);

        StudentEnrollRequest req = new StudentEnrollRequest();
        req.setSchoolId(1L);
        req.setCoachId(2L);
        req.setPhone("13911112222");
        req.setEmail("lin@example.com");

        LoginResponse response = service.enroll(521L, req);

        assertThat(response.getToken()).isEqualTo("jwt-token");
        assertThat(student.getSchoolId()).isEqualTo(1L);
        assertThat(student.getCoachId()).isEqualTo(2L);
        assertThat(student.getLearningStage()).isEqualTo(1);
        verify(userMapper).updateById(user);
        verify(studentMapper).updateById(student);

        ArgumentCaptor<BizEnrollment> captor = ArgumentCaptor.forClass(BizEnrollment.class);
        verify(enrollmentMapper).insert(captor.capture());
        BizEnrollment synced = captor.getValue();
        assertThat(synced.getSchoolId()).isEqualTo(1L);
        assertThat(synced.getApplicantName()).isEqualTo("林同学");
        assertThat(synced.getPhone()).isEqualTo("13911112222");
        assertThat(synced.getIdCard()).isEqualTo("4201**********1234");
        assertThat(synced.getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(synced.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(synced.getIdCardHash()).hasSize(64);
        assertThat(piiCryptoService.decryptIdCard(synced.getIdCardCipher(), PiiCryptoService.AAD_ENROLLMENT))
                .isEqualTo("420100200001011234");
        assertThat(student.getIdCardNo()).isEqualTo("4201**********1234");
        assertThat(student.getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(student.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(student.getIdCardHash()).hasSize(64);
        assertThat(synced.getSource()).isEqualTo("门户在线报名");
        assertThat(synced.getStatus()).isEqualTo("APPROVED");
        assertThat(synced.getRemark()).contains("stu_portal_1");
    }

    @Test
    void enrollDoesNotInsertBizEnrollmentWhenAlreadyEnrolled() {
        SysUser user = new SysUser();
        user.setId(521L);
        user.setUsername("stu_done");
        user.setRoleCode(Roles.STUDENT);
        when(userMapper.selectById(521L)).thenReturn(user);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        SysCoach coach = new SysCoach();
        coach.setId(2L);
        coach.setSchoolId(1L);
        when(coachMapper.selectById(2L)).thenReturn(coach);

        SysStudent enrolledStudent = new SysStudent();
        enrolledStudent.setId(88L);
        enrolledStudent.setUserId(521L);
        enrolledStudent.setSchoolId(1L);
        when(studentMapper.selectOne(any())).thenReturn(enrolledStudent);

        StudentEnrollRequest req = new StudentEnrollRequest();
        req.setSchoolId(1L);
        req.setCoachId(2L);
        req.setPhone("13911112222");

        assertThatThrownBy(() -> service.enroll(521L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无需重复报名");
        verify(enrollmentMapper, never()).insert(any());
    }

    @Test
    void submitReviewBlocksFraudKeywordsAndExposedPhoneWhileAllowingNormalReview() {
        SysUser user = new SysUser();
        user.setId(521L);
        user.setUsername("stu_review");
        user.setRoleCode(Roles.STUDENT);
        when(userMapper.selectById(521L)).thenReturn(user);

        SysStudent student = new SysStudent();
        student.setId(88L);
        student.setUserId(521L);
        student.setSchoolId(1L);
        student.setCoachId(2L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(bizReviewMapper.countByStudentUserId(521L)).thenReturn(0L);

        StudentReviewRequest fraudReq = new StudentReviewRequest();
        fraudReq.setSchoolStars(5);
        fraudReq.setCoachStars(5);
        fraudReq.setContent("交包过费可以内部关系免考，加微信私下转账");
        assertThatThrownBy(() -> service.submitReview(521L, fraudReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("违规");
        verify(bizReviewMapper, never()).insert(any());

        StudentReviewRequest phoneReq = new StudentReviewRequest();
        phoneReq.setSchoolStars(5);
        phoneReq.setCoachStars(5);
        phoneReq.setContent("教练不错，报名联系我 13800138000");
        assertThatThrownBy(() -> service.submitReview(521L, phoneReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("联系方式");
        verify(bizReviewMapper, never()).insert(any());

        StudentReviewRequest okReq = new StudentReviewRequest();
        okReq.setSchoolStars(5);
        okReq.setCoachStars(5);
        okReq.setContent("教练耐心细致，讲解清晰，一把过！");
        service.submitReview(521L, okReq);

        ArgumentCaptor<BizReview> reviewCaptor = ArgumentCaptor.forClass(BizReview.class);
        verify(bizReviewMapper).insert(reviewCaptor.capture());
        assertThat(reviewCaptor.getValue().getHidden()).isEqualTo(0);
    }
}
