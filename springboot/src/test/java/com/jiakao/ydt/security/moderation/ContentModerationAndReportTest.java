package com.jiakao.ydt.security.moderation;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageReactionMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatForwardPolicy;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.ContentModerationController;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.dto.ReviewPublicVO;
import com.jiakao.ydt.entity.BizContentReport;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.dto.FeedbackCreateRequest;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackReplyMapper;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.mapper.BizContentReportMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.reviewinsight.service.ReviewLexiconAnalyzer;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.audit.AuditLogService;
import com.jiakao.ydt.service.ReviewQueryService;
import com.jiakao.ydt.service.ReviewTrendService;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AC-S1-10: 内容风控中间件、举报处置闭环（REVIEW 屏蔽 + IM 撤回广播）与 8 处评价 hidden=0 全口径合约测试。
 */
class ContentModerationAndReportTest {

    private BizContentReportMapper reportMapper;
    private BizReviewMapper reviewMapper;
    private BizChatMessageMapper chatMessageMapper;
    private BizChatConversationMapper chatConversationMapper;
    private BizChatParticipantMapper chatParticipantMapper;
    private SysUserMapper userMapper;
    private SysSchoolMapper schoolMapper;
    private CacheManager cacheManager;
    private Cache reviewsCache;
    private Cache rankingsCache;
    private Cache detailCache;
    private ReviewInsightService reviewInsightService;
    private ChatRealtimeBroadcaster broadcaster;
    private ContentModerationReportService reportService;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "moderation-test");
        assistant.setCurrentNamespace(ContentModerationAndReportTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizContentReport.class);
        TableInfoHelper.initTableInfo(assistant, BizReview.class);
        TableInfoHelper.initTableInfo(assistant, BizChatMessage.class);
        TableInfoHelper.initTableInfo(assistant, BizChatConversation.class);
        TableInfoHelper.initTableInfo(assistant, BizChatParticipant.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @BeforeEach
    void setUp() {
        reportMapper = mock(BizContentReportMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        chatMessageMapper = mock(BizChatMessageMapper.class);
        chatConversationMapper = mock(BizChatConversationMapper.class);
        chatParticipantMapper = mock(BizChatParticipantMapper.class);
        userMapper = mock(SysUserMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        cacheManager = mock(CacheManager.class);
        reviewsCache = mock(Cache.class);
        rankingsCache = mock(Cache.class);
        detailCache = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.REVIEWS_PUBLIC_RECENT)).thenReturn(reviewsCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS)).thenReturn(rankingsCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL)).thenReturn(detailCache);

        reviewInsightService = mock(ReviewInsightService.class);
        broadcaster = mock(ChatRealtimeBroadcaster.class);
        reportService = new ContentModerationReportService(
                reportMapper, reviewMapper, chatMessageMapper, chatConversationMapper,
                chatParticipantMapper, userMapper, schoolMapper,
                cacheManager, reviewInsightService, broadcaster);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void moderationBlocksFraudAbuseAndExtraWordsAcrossScenesAndBlocksContactsOnlyInReviews() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        ContentModerationService service = new ContentModerationService(true, "黑中介, 暗箱操作", auditLogService);

        // Fraud & solicitation blocked across all scenes
        String[] fraudSamples = {
                "交包过费就行", "找人代考科一", "买卖驾照快速拿证",
                "内部关系免考直出", "加微信私下转账优惠500", "考前卖答案包稳",
                "加 微信 私下 转账", "遇到黑中介太坑了"
        };
        for (String sample : fraudSamples) {
            for (ContentModerationService.ModerationScene scene : ContentModerationService.ModerationScene.values()) {
                assertThatThrownBy(() -> service.assertAllowed(scene, sample))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("违规");
            }
        }
        verify(auditLogService, atLeastOnce()).recordEvent(
                eq("MODERATION"), eq("CONTENT_BLOCKED"), any(), isNull(), any(), eq(false), any());

        // Abuse blocked across all scenes
        assertThatThrownBy(() -> service.assertAllowed(ContentModerationService.ModerationScene.CHAT_MESSAGE, "你这个傻逼教练"))
                .isInstanceOf(BusinessException.class);

        // Exposed phone & WeChat blocked in REVIEW, allowed in CHAT_MESSAGE & FEEDBACK
        assertThatThrownBy(() -> service.assertAllowed(
                ContentModerationService.ModerationScene.REVIEW, "推荐联系手机号 13800138000"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("联系方式");
        assertThatThrownBy(() -> service.assertAllowed(
                ContentModerationService.ModerationScene.REVIEW, "加微信: coach_wx888 报名打折"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("联系方式");

        // Normal contact allowed in IM and Feedback
        service.assertAllowed(ContentModerationService.ModerationScene.CHAT_MESSAGE, "教练我到了，手机 13800138000");
        service.assertAllowed(ContentModerationService.ModerationScene.FEEDBACK, "手机号 13800138000 绑定正常，第 88 题答案年份旧了");
        service.assertAllowed(ContentModerationService.ModerationScene.REVIEW, "教练非常有耐心，讲解清晰，一把过！");

        // Disabled switch bypasses checks
        ContentModerationService disabled = new ContentModerationService(false, "");
        disabled.assertAllowed(ContentModerationService.ModerationScene.REVIEW, "包过费 13800138000");
    }

    @Test
    void submitReportSnapshotsContentAndSchoolAndBlocksNonParticipantOnChatMessage() {
        SecurityUser student = new SecurityUser(101L, "stu1", "", Roles.STUDENT, 10L, true);
        BizReview review = new BizReview();
        review.setId(501L);
        review.setSchoolId(10L);
        review.setCoachId(20L);
        review.setContent("疑似刷评违规广告");
        review.setHidden(0);
        when(reviewMapper.selectById(501L)).thenReturn(review);
        when(reportMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((BizContentReport) inv.getArgument(0)).setId(9001L);
            return 1;
        }).when(reportMapper).insert(any(BizContentReport.class));

        ContentModerationReportService.CreateContentReportRequest reviewReq =
                new ContentModerationReportService.CreateContentReportRequest();
        reviewReq.setTargetType("REVIEW");
        reviewReq.setTargetId(501L);
        reviewReq.setReasonCode("SPAM");
        reviewReq.setDetail("广告水军");

        BizContentReport saved = reportService.submitReport(student, reviewReq);
        assertThat(saved.getId()).isEqualTo(9001L);
        assertThat(saved.getTargetSchoolId()).isEqualTo(10L);
        assertThat(saved.getContentSnapshot()).isEqualTo("疑似刷评违规广告");
        assertThat(saved.getStatus()).isEqualTo(ContentModerationReportService.STATUS_PENDING);

        // Chat message report requires participant membership for non-admin
        BizChatMessage msg = new BizChatMessage();
        msg.setId(701L);
        msg.setConversationId(88L);
        msg.setContent("私聊广告内容");
        msg.setRecalled(0);
        when(chatMessageMapper.selectById(701L)).thenReturn(msg);
        when(chatParticipantMapper.selectCount(any())).thenReturn(0L);

        ContentModerationReportService.CreateContentReportRequest chatReq =
                new ContentModerationReportService.CreateContentReportRequest();
        chatReq.setTargetType("CHAT_MESSAGE");
        chatReq.setTargetId(701L);
        chatReq.setReasonCode("FRAUD_SOLICITATION");

        assertThatThrownBy(() -> reportService.submitReport(student, chatReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权举报");

        // Participant succeeds and resolves targetSchoolId from conversation
        when(chatParticipantMapper.selectCount(any())).thenReturn(1L);
        BizChatConversation conv = new BizChatConversation();
        conv.setId(88L);
        conv.setSchoolId(10L);
        when(chatConversationMapper.selectById(88L)).thenReturn(conv);

        BizContentReport chatSaved = reportService.submitReport(student, chatReq);
        assertThat(chatSaved.getTargetSchoolId()).isEqualTo(10L);
        assertThat(chatSaved.getContentSnapshot()).isEqualTo("私聊广告内容");
    }

    @Test
    void adminHideReviewSetsHiddenEvictsCachesRefreshesInsightsAndSchoolCannotHandle() throws Exception {
        SecurityUser schoolUser = new SecurityUser(30L, "school10", "", Roles.SCHOOL, 10L, true);
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);

        ContentModerationReportService.HandleContentReportRequest hideReq =
                new ContentModerationReportService.HandleContentReportRequest();
        hideReq.setDecision("RESOLVED_HIDDEN");
        hideReq.setHandleRemark("核实违规广告，已屏蔽");

        // SCHOOL cannot handle reports (read-only)
        assertThatThrownBy(() -> reportService.handleReport(schoolUser, 9001L, hideReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅平台管理员");

        // ADMIN handles REVIEW report -> hidden=1, evict caches, refresh ReviewInsightService
        BizContentReport report = new BizContentReport();
        report.setId(9001L);
        report.setTargetType("REVIEW");
        report.setTargetId(501L);
        report.setTargetSchoolId(10L);
        report.setStatus("PENDING");
        when(reportMapper.selectById(9001L)).thenReturn(report);

        BizReview review = new BizReview();
        review.setId(501L);
        review.setSchoolId(10L);
        review.setCoachId(20L);
        review.setHidden(0);
        when(reviewMapper.selectById(501L)).thenReturn(review);

        BizContentReport handled = reportService.handleReport(admin, 9001L, hideReq);
        assertThat(handled.getStatus()).isEqualTo("RESOLVED_HIDDEN");
        assertThat(handled.getHandlerUserId()).isEqualTo(1L);
        assertThat(handled.getHandledAt()).isNotNull();

        assertThat(review.getHidden()).isEqualTo(1);
        verify(reviewMapper).updateById(review);
        verify(reviewsCache).clear();
        verify(rankingsCache).clear();
        verify(detailCache).clear();
        verify(reviewInsightService).refreshAfterModeration(10L, 20L);

        // Verify @AuditLog on handleReport
        Method handleMethod = ContentModerationReportService.class.getMethod(
                "handleReport", SecurityUser.class, Long.class,
                ContentModerationReportService.HandleContentReportRequest.class);
        AuditLog audit = handleMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("MODERATION");
    }

    @Test
    void adminHideChatMessageRecallsClearsEssenceAndBroadcastsMsgRecalled() {
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        BizContentReport report = new BizContentReport();
        report.setId(9002L);
        report.setTargetType("CHAT_MESSAGE");
        report.setTargetId(701L);
        report.setTargetSchoolId(10L);
        report.setStatus("PENDING");
        when(reportMapper.selectById(9002L)).thenReturn(report);

        BizChatMessage msg = new BizChatMessage();
        msg.setId(701L);
        msg.setConversationId(88L);
        msg.setContent("违规引流消息");
        msg.setRecalled(0);
        msg.setIsPinnedEssence(1);
        when(chatMessageMapper.selectById(701L)).thenReturn(msg);

        BizChatConversation conv = new BizChatConversation();
        conv.setId(88L);
        conv.setLastMsgId(701L);
        when(chatConversationMapper.selectById(88L)).thenReturn(conv);

        ContentModerationReportService.HandleContentReportRequest hideReq =
                new ContentModerationReportService.HandleContentReportRequest();
        hideReq.setDecision("RESOLVED_HIDDEN");
        hideReq.setHandleRemark("违规撤回");

        reportService.handleReport(admin, 9002L, hideReq);

        assertThat(msg.getRecalled()).isEqualTo(1);
        assertThat(msg.getIsPinnedEssence()).isEqualTo(0);
        assertThat(msg.getRecalledAt()).isNotNull();
        verify(chatMessageMapper).updateById(msg);
        verify(chatConversationMapper).updateById(conv);

        ArgumentCaptor<ChatWsFrame> frameCaptor = ArgumentCaptor.forClass(ChatWsFrame.class);
        verify(broadcaster, times(2)).broadcastToActiveMembers(eq(88L), frameCaptor.capture(), isNull());
        assertThat(frameCaptor.getAllValues().get(0).type()).isEqualTo("MSG_RECALLED");
        assertThat(frameCaptor.getAllValues().get(1).type()).isEqualTo("CONV_UPDATED");
    }

    @Test
    void moderationControllerSupportsListAndHandleWithDecisionOrStatusAlias() throws Exception {
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));

        BizContentReport r = new BizContentReport();
        r.setId(9003L);
        r.setTargetType("REVIEW");
        r.setTargetId(501L);
        r.setStatus("PENDING");
        when(reportMapper.selectById(9003L)).thenReturn(r);
        when(reportMapper.selectPage(any(), any())).thenReturn(new Page<BizContentReport>(1, 10).setRecords(List.of(r)));

        ContentModerationController controller = new ContentModerationController(reportService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/moderation/reports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].id").value(9003));

        // Supports alias fields status + remark
        mvc.perform(put("/moderation/reports/9003/handle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"remark\":\"经核查无违规\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
    }

    @Test
    void allEightReviewQueryLocationsFilterHiddenZeroWhileCountByStudentDoesNotAndCoachMapperFiltersActiveUser() throws Exception {
        // 1. BizReviewMapper
        String countByStudentSql = selectSql(BizReviewMapper.class.getMethod("countByStudentUserId", Long.class));
        assertThat(countByStudentSql.toLowerCase()).doesNotContain("hidden");

        String avgSchoolSql = selectSql(BizReviewMapper.class.getMethod("avgSchoolStars", Long.class));
        assertThat(avgSchoolSql.toLowerCase()).contains("hidden = 0");

        String countSchoolSql = selectSql(BizReviewMapper.class.getMethod("countSchoolReviews", Long.class));
        assertThat(countSchoolSql.toLowerCase()).contains("hidden = 0");

        // 2. SysSchoolMapper.selectSchoolPublicRankings (2 subqueries)
        String schoolRankSql = selectSql(SysSchoolMapper.class.getMethod("selectSchoolPublicRankings")).toLowerCase();
        assertThat(countOccurrences(schoolRankSql, "r.hidden = 0")).isEqualTo(2);

        // 3. SysCoachMapper (4 subqueries + 2 active user checks u.status = 1)
        String coachRankSql = selectSql(SysCoachMapper.class.getMethod("selectCoachPublicRankings")).toLowerCase();
        assertThat(countOccurrences(coachRankSql, "r.hidden = 0")).isEqualTo(2);
        assertThat(coachRankSql).contains("u.status = 1");

        String coachBySchoolSql = selectSql(SysCoachMapper.class.getMethod("selectCoachesBySchool", Long.class)).toLowerCase();
        assertThat(countOccurrences(coachBySchoolSql, "r.hidden = 0")).isEqualTo(2);
        assertThat(coachBySchoolSql).contains("u.status = 1");

        // 4. RoleAgentFactMapper.selectSchoolCoachReviews (r.hidden = 0 inside LEFT JOIN ... ON before WHERE)
        String roleAgentSql = selectSql(RoleAgentFactMapper.class.getMethod(
                "selectSchoolCoachReviews", Long.class, LocalDateTime.class)).toLowerCase();
        int leftJoinIdx = roleAgentSql.indexOf("left join biz_review r on");
        int whereIdx = roleAgentSql.indexOf("where ");
        int hiddenIdx = roleAgentSql.indexOf("r.hidden = 0");
        assertThat(leftJoinIdx).isGreaterThanOrEqualTo(0);
        assertThat(hiddenIdx).isGreaterThan(leftJoinIdx).isLessThan(whereIdx);

        // 5. SchoolCoachQualityMapper.selectCoachReviews
        String coachQualitySql = selectSql(SchoolCoachQualityMapper.class.getMethod(
                "selectCoachReviews", Long.class, Long.class, LocalDateTime.class, LocalDateTime.class)).toLowerCase();
        assertThat(coachQualitySql).contains("r.hidden = 0");

        // 6. ReviewQueryService filters hidden=1 defensively and populates id
        BizReview visible = new BizReview();
        visible.setId(1L);
        visible.setSchoolId(10L);
        visible.setCoachId(20L);
        visible.setStudentUserId(100L);
        visible.setSchoolStars(5);
        visible.setCoachStars(5);
        visible.setContent("好驾校");
        visible.setHidden(0);
        visible.setCreateTime(LocalDateTime.now());

        BizReview hidden = new BizReview();
        hidden.setId(2L);
        hidden.setSchoolId(10L);
        hidden.setCoachId(20L);
        hidden.setStudentUserId(101L);
        hidden.setSchoolStars(1);
        hidden.setCoachStars(1);
        hidden.setContent("已屏蔽广告");
        hidden.setHidden(1);
        hidden.setCreateTime(LocalDateTime.now());

        BizReviewMapper mockReviewMapper = mock(BizReviewMapper.class);
        SysSchoolMapper mockSchoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper mockCoachMapper = mock(SysCoachMapper.class);
        SysUserMapper mockUserMapper = mock(SysUserMapper.class);
        when(mockReviewMapper.selectList(any())).thenReturn(List.of(visible, hidden));
        when(mockSchoolMapper.selectList(any())).thenReturn(List.of());
        when(mockCoachMapper.selectList(any())).thenReturn(List.of());
        when(mockUserMapper.selectList(any())).thenReturn(List.of());

        ReviewQueryService reviewQueryService = new ReviewQueryService(
                mockReviewMapper, mockSchoolMapper, mockCoachMapper, mockUserMapper);
        List<ReviewPublicVO> publicVos = reviewQueryService.recentPublic(10);
        assertThat(publicVos).hasSize(1);
        assertThat(publicVos.get(0).getId()).isEqualTo(1L);

        // 7. ReviewTrendService excludes hidden=1
        ReviewTrendService trendService = new ReviewTrendService(mockReviewMapper, null, null, null);
        AiReviewTrendVO trend = trendService.buildDashboardTrend(null, LocalDateTime.now());
        assertThat(trend.totalReviews()).isEqualTo(1L);

        // 8. ReviewLexiconAnalyzer excludes hidden=1
        ReviewLexiconAnalyzer analyzer = new ReviewLexiconAnalyzer();
        ReviewLexiconAnalyzer.AnalysisResult analyzed = analyzer.analyze("SCHOOL", 10L, List.of(visible, hidden));
        assertThat(analyzed.reviewCount()).isEqualTo(1);
    }

    @Test
    void chatMessageServiceAndPlatformFeedbackServiceInvokeContentModeration() {
        ContentModerationService moderation = new ContentModerationService(true, "");

        // ChatMessageService blocks fraud text
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        BizChatMessageReactionMapper reactMapper = mock(BizChatMessageReactionMapper.class);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatGuestSessionService guestService = mock(ChatGuestSessionService.class);
        ChatForwardPolicy forwardPolicy = mock(ChatForwardPolicy.class);
        ChatMessageService chatMsgService = new ChatMessageService(
                convMapper, partMapper, msgMapper, reactMapper, userMapper,
                convService, permService, guestService, forwardPolicy,
                broadcaster, new ObjectMapper(), null, null, moderation);

        BizChatConversation conv = new BizChatConversation();
        conv.setId(5L);
        conv.setConvType(ChatConstants.CONV_DIRECT);
        when(convMapper.selectById(5L)).thenReturn(conv);
        BizChatParticipant self = new BizChatParticipant();
        when(convService.requireParticipant(any(), eq(5L))).thenReturn(self);

        ChatIdentity actor = ChatIdentity.user(101L, Roles.STUDENT, 10L, "学员甲");
        SendMessageRequest badMsg = new SendMessageRequest(
                "c1", ChatConstants.MSG_TEXT, "包过费加微信私下转账", null, null, null, false);
        assertThatThrownBy(() -> chatMsgService.sendMessage(actor, 5L, badMsg, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("违规");
        verify(msgMapper, never()).insert(any());

        // PlatformFeedbackService blocks fraud text
        BizPlatformFeedbackMapper fbMapper = mock(BizPlatformFeedbackMapper.class);
        PlatformFeedbackService fbService = new PlatformFeedbackService(
                fbMapper, mock(BizPlatformFeedbackReplyMapper.class), userMapper,
                mock(SysStudentMapper.class), mock(SysCoachMapper.class), schoolMapper,
                null, broadcaster, new ObjectMapper());
        fbService.setContentModerationService(moderation);

        SecurityUser stu = new SecurityUser(101L, "stu1", "", Roles.STUDENT, 10L, true);
        FeedbackCreateRequest badFb = new FeedbackCreateRequest(
                "TEACHING_SERVICE", "NORMAL", "反馈", "哪里可以买驾照代考卖答案");
        assertThatThrownBy(() -> fbService.submit(stu, badFb))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("违规");
        verify(fbMapper, never()).insert(any());
    }

    private static String selectSql(Method method) {
        Select select = method.getAnnotation(Select.class);
        assertThat(select).isNotNull();
        return String.join(" ", select.value());
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
