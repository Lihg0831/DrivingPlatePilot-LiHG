package com.jiakao.ydt.feedback;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.dto.FeedbackCreateRequest;
import com.jiakao.ydt.feedback.dto.FeedbackReplyRequest;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedbackReply;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackReplyMapper;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PlatformFeedbackServiceTest {

    private BizPlatformFeedbackMapper feedbackMapper;
    private BizPlatformFeedbackReplyMapper replyMapper;
    private SysUserMapper userMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private AlertNotificationService alertService;
    private ChatRealtimeBroadcaster broadcaster;
    private ObjectMapper objectMapper;
    private PlatformFeedbackService service;

    @BeforeAll
    static void initMybatisLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                BizPlatformFeedback.class);
    }

    @BeforeEach
    void setUp() {
        feedbackMapper = mock(BizPlatformFeedbackMapper.class);
        replyMapper = mock(BizPlatformFeedbackReplyMapper.class);
        userMapper = mock(SysUserMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        alertService = mock(AlertNotificationService.class);
        broadcaster = mock(ChatRealtimeBroadcaster.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        service = new PlatformFeedbackService(
                feedbackMapper, replyMapper, userMapper, studentMapper, coachMapper,
                schoolMapper, alertService, broadcaster, objectMapper);
    }

    @Test
    void submitterCreatesFeedbackWithRoleCategoryRedactedSnapshotAndNotifiesAdmins() {
        SecurityUser studentSu = new SecurityUser(10L, "stu1", "p", Roles.STUDENT, 1L, true);
        SysUser stuUser = user(10L, Roles.STUDENT, "学员甲", "13800138000");
        SysStudent st = new SysStudent();
        st.setId(100L);
        st.setUserId(10L);
        st.setSchoolId(1L);
        st.setCoachId(200L);
        st.setLearningStage(2);
        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setShortName("蓝天驾校");
        SysUser adminUser = user(1L, Roles.ADMIN, "平台管理员", null);

        when(userMapper.selectById(10L)).thenReturn(stuUser);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(schoolMapper.selectById(1L)).thenReturn(school);
        when(userMapper.selectList(any())).thenReturn(List.of(adminUser));
        doAnswer(inv -> {
            BizPlatformFeedback fb = inv.getArgument(0);
            fb.setId(700L);
            return 1;
        }).when(feedbackMapper).insert(any(BizPlatformFeedback.class));

        FeedbackCreateRequest req = new FeedbackCreateRequest(
                "QUESTION_AI", "URGENT", "科目一交规解析有笔误",
                "我在刷第 88 题时发现解析年份旧了，手机号 13800138000 绑定正常");
        var detail = service.submit(studentSu, req);

        assertThat(detail.id()).isEqualTo(700L);
        assertThat(detail.status()).isEqualTo("SUBMITTED");
        assertThat(detail.content()).contains("13800138000"); // verbatim user text (3A)
        assertThat(detail.contextSnapshot()).doesNotContainKey("phone");
        assertThat(detail.contextSnapshot()).containsEntry("schoolName", "蓝天驾校");
        verify(alertService).publishPlatformFeedbackAlert(
                eq(1L), eq(Roles.ADMIN), eq(10L), eq(Roles.STUDENT), eq(1L),
                anyString(), anyString(), contains("/app/messages?tab=feedback&feedbackId=700"), eq("HIGH"));
        verify(broadcaster).sendToIdentity(eq("USER:1"), any());
    }

    @Test
    void adminCannotSubmitFeedbackAndOtherUsersCannotViewFeedback() {
        SecurityUser adminSu = new SecurityUser(1L, "admin", "p", Roles.ADMIN, null, true);
        assertThatThrownBy(() -> service.submit(adminSu,
                new FeedbackCreateRequest("PRODUCT_SUGGESTION", "NORMAL", "标题", "正文")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        BizPlatformFeedback fb = new BizPlatformFeedback();
        fb.setId(700L);
        fb.setSubmitterUserId(10L);
        fb.setSubmitterRole(Roles.STUDENT);
        when(feedbackMapper.selectById(700L)).thenReturn(fb);

        SecurityUser otherStu = new SecurityUser(11L, "stu2", "p", Roles.STUDENT, 1L, true);
        assertThatThrownBy(() -> service.getDetail(otherStu, 700L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void adminReplyAndSubmitterFollowUpAndResolveFollowStateMachine() {
        BizPlatformFeedback fb = new BizPlatformFeedback();
        fb.setId(700L);
        fb.setSubmitterUserId(10L);
        fb.setSubmitterRole(Roles.STUDENT);
        fb.setSchoolId(1L);
        fb.setCategory("QUESTION_AI");
        fb.setUrgency("NORMAL");
        fb.setTitle("题库纠错");
        fb.setContent("正文");
        fb.setStatus("SUBMITTED");
        fb.setCreateTime(LocalDateTime.now());
        when(feedbackMapper.selectById(700L)).thenReturn(fb);
        when(replyMapper.selectList(any())).thenReturn(List.of());
        when(userMapper.selectById(1L)).thenReturn(user(1L, Roles.ADMIN, "平台管理员", null));
        when(userMapper.selectById(10L)).thenReturn(user(10L, Roles.STUDENT, "学员甲", null));
        when(userMapper.selectList(any())).thenReturn(List.of(user(1L, Roles.ADMIN, "平台管理员", null)));

        SecurityUser adminSu = new SecurityUser(1L, "admin", "p", Roles.ADMIN, null, true);
        service.addReply(adminSu, 700L, new FeedbackReplyRequest("已核实并修正该题解析，感谢反馈！", "REPLIED"));
        assertThat(fb.getStatus()).isEqualTo("REPLIED");
        assertThat(fb.getUnreadBySubmitter()).isEqualTo(1);
        verify(alertService).publishPlatformFeedbackAlert(
                eq(10L), eq(Roles.STUDENT), eq(1L), eq(Roles.ADMIN), eq(1L),
                anyString(), anyString(), contains("feedbackId=700"), eq("INFO"));
        verify(broadcaster).sendToIdentity(eq("USER:10"), any());

        // Submitter follows up -> reopens to IN_PROGRESS
        SecurityUser studentSu = new SecurityUser(10L, "stu1", "p", Roles.STUDENT, 1L, true);
        service.addReply(studentSu, 700L, new FeedbackReplyRequest("顺便还有一道类似题也可以看下", null));
        assertThat(fb.getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(fb.getUnreadByAdmin()).isEqualTo(1);

        // Submitter resolves
        service.resolve(studentSu, 700L);
        assertThat(fb.getStatus()).isEqualTo("RESOLVED");
        assertThat(fb.getResolvedAt()).isNotNull();
    }

    @Test
    void aiTriageIsVisibleOnlyToAdminAndHiddenFromSubmitterAcrossAllReadPaths() {
        BizPlatformFeedback fb = new BizPlatformFeedback();
        fb.setId(801L);
        fb.setSubmitterUserId(10L);
        fb.setSubmitterRole(Roles.STUDENT);
        fb.setCategory("QUESTION_AI");
        fb.setUrgency("NORMAL");
        fb.setTitle("解析年份旧");
        fb.setContent("希望更新为新规解析");
        fb.setStatus("SUBMITTED");
        fb.setUnreadByAdmin(1);
        fb.setUnreadBySubmitter(0);
        fb.setAiSentiment("FRUSTRATED");
        fb.setAiUrgency("HIGH");
        fb.setAiClusterKey("QUESTION_AI:题目解析纠错");
        fb.setAiSummary("学员反馈题目解析需更新");
        fb.setAiTriageSource("LLM");
        fb.setAiTriagedAt(LocalDateTime.of(2026, 12, 26, 12, 0));
        fb.setCreateTime(LocalDateTime.of(2026, 12, 26, 11, 0));

        BizPlatformFeedback peer = new BizPlatformFeedback();
        peer.setId(802L);
        peer.setTitle("另一题解析错误");
        peer.setStatus("IN_PROGRESS");
        peer.setUrgency("URGENT");
        peer.setAiUrgency("HIGH");
        peer.setAiClusterKey("QUESTION_AI:题目解析纠错");
        peer.setCreateTime(LocalDateTime.of(2026, 12, 26, 10, 0));

        when(feedbackMapper.selectById(801L)).thenReturn(fb);
        when(replyMapper.selectList(any())).thenReturn(List.of());
        when(userMapper.selectById(10L)).thenReturn(user(10L, Roles.STUDENT, "学员甲", null));
        when(feedbackMapper.selectList(any())).thenReturn(List.of(fb, peer));

        SecurityUser studentSu = new SecurityUser(10L, "stu1", "p", Roles.STUDENT, 1L, true);
        SecurityUser adminSu = new SecurityUser(1L, "admin", "p", Roles.ADMIN, null, true);

        // Non-admin detail MUST hide aiTriage
        var stuDetail = service.getDetail(studentSu, 801L);
        assertThat(stuDetail.aiTriage()).isNull();

        // Admin detail exposes aiTriage with urgencyMismatch & similarFeedbacks
        var adminDetail = service.getDetail(adminSu, 801L);
        assertThat(adminDetail.aiTriage()).isNotNull();
        assertThat(adminDetail.aiTriage().aiUrgency()).isEqualTo("HIGH");
        assertThat(adminDetail.aiTriage().urgencyMismatch()).isTrue();
        assertThat(adminDetail.aiTriage().similarCount()).isEqualTo(1);
        assertThat(adminDetail.aiTriage().similarFeedbacks()).hasSize(1);
        assertThat(adminDetail.aiTriage().similarFeedbacks().get(0).id()).isEqualTo(802L);

        // Admin inbox populates batch similarCount (excluding self) while myFeedbacks hides aiTriage
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<BizPlatformFeedback> p =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20, 1);
        p.setRecords(List.of(fb));
        when(feedbackMapper.selectPage(any(), any())).thenReturn(p);

        var adminPage = service.listAdminInbox(adminSu, null, null, null, null, "QUESTION_AI:题目解析纠错", 1, 20);
        assertThat(adminPage.getRecords()).hasSize(1);
        assertThat(adminPage.getRecords().get(0).aiTriage()).isNotNull();
        assertThat(adminPage.getRecords().get(0).aiTriage().similarCount()).isEqualTo(1);
        assertThat(adminPage.getRecords().get(0).aiTriage().similarFeedbacks()).isEmpty();

        var myPage = service.listMyFeedbacks(studentSu, 1, 20);
        assertThat(myPage.getRecords()).hasSize(1);
        assertThat(myPage.getRecords().get(0).aiTriage()).isNull();
    }

    private static SysUser user(Long id, String role, String nick, String phone) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername("u" + id);
        u.setNickname(nick);
        u.setPhone(phone);
        u.setRoleCode(role);
        u.setStatus(1);
        return u;
    }
}
