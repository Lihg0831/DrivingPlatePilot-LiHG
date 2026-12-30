package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.ReviewAppealCreateRequest;
import com.jiakao.ydt.dto.ReviewAppealHandleRequest;
import com.jiakao.ydt.dto.ReviewAppealVO;
import com.jiakao.ydt.dto.ReviewPublicVO;
import com.jiakao.ydt.dto.SchoolReviewReplyRequest;
import com.jiakao.ydt.dto.StageReviewCreateRequest;
import com.jiakao.ydt.dto.StageReviewVO;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.BizReviewAppeal;
import com.jiakao.ydt.entity.BizStageReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewAppealMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizStageReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.moderation.ContentModerationService;
import com.jiakao.ydt.storage.MediaStorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 包 2 Task 9（AC-S2-10 / AC-S2-11）：分阶段评价、驾校单次合规回复、佐证图同校绑定与管理员评价申诉裁决测试。
 */
class StageReviewReplyAndAppealTest {

    private BizStageReviewMapper stageReviewMapper;
    private BizReviewMapper reviewMapper;
    private BizReviewAppealMapper appealMapper;
    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private ContentModerationService moderationService;
    private MediaStorageService mediaStorageService;
    private CacheManager cacheManager;
    private ReviewInsightService reviewInsightService;
    private AlertNotificationService alertNotificationService;
    private ReviewOpsService reviewOpsService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, BizStageReview.class);
        TableInfoHelper.initTableInfo(assistant, BizReview.class);
        TableInfoHelper.initTableInfo(assistant, BizReviewAppeal.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @BeforeEach
    void setUp() {
        stageReviewMapper = mock(BizStageReviewMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        appealMapper = mock(BizReviewAppealMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        moderationService = new ContentModerationService(true, "");
        mediaStorageService = mock(MediaStorageService.class);
        cacheManager = mock(CacheManager.class);
        reviewInsightService = mock(ReviewInsightService.class);
        alertNotificationService = mock(AlertNotificationService.class);

        reviewOpsService = new ReviewOpsService(
                stageReviewMapper, reviewMapper, appealMapper, studentMapper,
                schoolMapper, coachMapper, userMapper, moderationService,
                mediaStorageService, cacheManager, reviewInsightService, alertNotificationService);
    }

    @Test
    void stageReviewEnforcesLearningStageDuplicateGuardAndContentModeration() {
        SecurityUser stuUser = new SecurityUser(101L, "stu1", "pwd", Roles.STUDENT, 10L, true);
        SysStudent stage2Student = new SysStudent();
        stage2Student.setId(1001L);
        stage2Student.setUserId(101L);
        stage2Student.setSchoolId(10L);
        stage2Student.setCoachId(201L);
        stage2Student.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(stage2Student);
        when(stageReviewMapper.selectCount(any())).thenReturn(0L);

        // Stage 3 blocked for stage 2 student
        StageReviewCreateRequest s3Req = new StageReviewCreateRequest();
        s3Req.setStageCode("SUBJECT3");
        s3Req.setSchoolStars(5);
        s3Req.setCoachStars(5);
        s3Req.setContent("科三还没开始");
        assertThatThrownBy(() -> reviewOpsService.submitStageReview(stuUser, s3Req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("阶段");

        // Moderation blocks phone / fraud
        StageReviewCreateRequest fraudReq = new StageReviewCreateRequest();
        fraudReq.setStageCode("SUBJECT2");
        fraudReq.setSchoolStars(5);
        fraudReq.setCoachStars(5);
        fraudReq.setContent("教练很好，报名加微信私下转账包过 13800138000");
        assertThatThrownBy(() -> reviewOpsService.submitStageReview(stuUser, fraudReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("违规");
        verify(stageReviewMapper, never()).insert(any());

        // Valid SUBJECT2 stage review succeeds
        when(stageReviewMapper.insert(any(BizStageReview.class))).thenAnswer(inv -> {
            BizStageReview sr = inv.getArgument(0);
            sr.setId(3001L);
            return 1;
        });
        StageReviewCreateRequest okReq = new StageReviewCreateRequest();
        okReq.setStageCode("SUBJECT2");
        okReq.setSchoolStars(5);
        okReq.setCoachStars(4);
        okReq.setContent("倒车入库点位讲解很清晰，练车不骂人");

        StageReviewVO vo = reviewOpsService.submitStageReview(stuUser, okReq);
        assertThat(vo.getId()).isEqualTo(3001L);
        assertThat(vo.getStageCode()).isEqualTo("SUBJECT2");
        assertThat(vo.getSchoolStars()).isEqualTo(5);
        assertThat(vo.getCoachStars()).isEqualTo(4);

        // Duplicate (student, SUBJECT2) rejected
        when(stageReviewMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> reviewOpsService.submitStageReview(stuUser, okReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已提交");
    }

    @Test
    void schoolSingleReplyEnforcesOwnershipModerationOnceLimitAndEvictsPublicCache() {
        SecurityUser school10 = new SecurityUser(400L, "school10", "pwd", Roles.SCHOOL, 10L, true);
        SecurityUser school99 = new SecurityUser(499L, "school99", "pwd", Roles.SCHOOL, 99L, true);

        BizReview review = new BizReview();
        review.setId(801L);
        review.setSchoolId(10L);
        review.setCoachId(201L);
        review.setStudentUserId(101L);
        review.setSchoolStars(5);
        review.setCoachStars(5);
        review.setContent("教练非常耐心");
        review.setHidden(0);
        when(reviewMapper.selectById(801L)).thenReturn(review);

        Cache recentCache = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.REVIEWS_PUBLIC_RECENT)).thenReturn(recentCache);

        // Cross-school rejected 403
        SchoolReviewReplyRequest req = new SchoolReviewReplyRequest();
        req.setReply("感谢同学认可，欢迎推荐朋友来校试学！");
        assertThatThrownBy(() -> reviewOpsService.replyToFinalReview(school99, 801L, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Moderation blocks phone leak in reply
        SchoolReviewReplyRequest badReply = new SchoolReviewReplyRequest();
        badReply.setReply("感谢评价，下次优惠请直接联系 13912345678");
        assertThatThrownBy(() -> reviewOpsService.replyToFinalReview(school10, 801L, badReply))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("联系方式");

        // Valid single reply succeeds and clears public cache
        reviewOpsService.replyToFinalReview(school10, 801L, req);
        assertThat(review.getSchoolReply()).isEqualTo("感谢同学认可，欢迎推荐朋友来校试学！");
        assertThat(review.getSchoolReplyBy()).isEqualTo(400L);
        assertThat(review.getSchoolReplyAt()).isNotNull();
        verify(reviewMapper).updateById(review);
        verify(recentCache).clear();

        // Second reply rejected 400
        assertThatThrownBy(() -> reviewOpsService.replyToFinalReview(school10, 801L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("一次");

        // ReviewQueryService maps schoolReply & schoolReplyAt onto ReviewPublicVO
        ReviewQueryService queryService = new ReviewQueryService(reviewMapper, schoolMapper, coachMapper, userMapper);
        when(reviewMapper.selectList(any())).thenReturn(List.of(review));
        SysSchool sc = new SysSchool();
        sc.setId(10L);
        sc.setName("南湖驾校");
        when(schoolMapper.selectList(any())).thenReturn(List.of(sc));
        SysCoach coach = new SysCoach();
        coach.setId(201L);
        coach.setUserId(301L);
        when(coachMapper.selectList(any())).thenReturn(List.of(coach));
        SysUser stu = new SysUser();
        stu.setId(101L);
        stu.setNickname("林同学");
        SysUser cu = new SysUser();
        cu.setId(301L);
        cu.setNickname("张教练");
        when(userMapper.selectList(any())).thenReturn(List.of(stu), List.of(cu));

        List<ReviewPublicVO> publicVos = queryService.recentPublic(10);
        assertThat(publicVos).hasSize(1);
        assertThat(publicVos.get(0).getSchoolReply()).isEqualTo("感谢同学认可，欢迎推荐朋友来校试学！");
        assertThat(publicVos.get(0).getSchoolReplyAt()).isEqualTo(review.getSchoolReplyAt());
    }

    @Test
    void createAppealBindsEvidenceWithSchoolOwnershipAndRejectsDuplicateOrCrossSchool() {
        SecurityUser school10 = new SecurityUser(400L, "school10", "pwd", Roles.SCHOOL, 10L, true);
        SecurityUser school99 = new SecurityUser(499L, "school99", "pwd", Roles.SCHOOL, 99L, true);

        BizReview review = new BizReview();
        review.setId(802L);
        review.setSchoolId(10L);
        review.setCoachId(201L);
        review.setContent("同行恶意差评内容");
        review.setHidden(0);
        when(reviewMapper.selectById(802L)).thenReturn(review);
        when(appealMapper.selectCount(any())).thenReturn(0L);
        when(appealMapper.insert(any(BizReviewAppeal.class))).thenAnswer(inv -> {
            BizReviewAppeal a = inv.getArgument(0);
            a.setId(9001L);
            return 1;
        });

        ReviewAppealCreateRequest req = new ReviewAppealCreateRequest();
        req.setReviewType("FINAL_REVIEW");
        req.setReviewId(802L);
        req.setReason("该评价与实际学车记录严重不符，附本校考勤与沟通记录截图佐证");
        req.setEvidenceFileId(777L);

        // Cross-school school admin rejected 403
        assertThatThrownBy(() -> reviewOpsService.createAppeal(school99, req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Same-school succeeds and binds APPEAL_EVIDENCE via MediaStorageService.bindAppealEvidence
        when(mediaStorageService.bindAppealEvidence(777L, 10L, 9001L)).thenReturn(new SysMediaFile());
        when(mediaStorageService.buildSignedPrivateUrl(777L)).thenReturn("/api/files/private/777?exp=999&sig=ok");

        ReviewAppealVO vo = reviewOpsService.createAppeal(school10, req);
        assertThat(vo.getId()).isEqualTo(9001L);
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getEvidenceFileId()).isEqualTo(777L);
        assertThat(vo.getEvidenceUrl()).isEqualTo("/api/files/private/777?exp=999&sig=ok");
        verify(mediaStorageService).bindAppealEvidence(777L, 10L, 9001L);

        // Cross-school evidence IDOR rejection bubbles up cleanly
        ReviewAppealCreateRequest idorReq = new ReviewAppealCreateRequest();
        idorReq.setReviewType("FINAL_REVIEW");
        idorReq.setReviewId(802L);
        idorReq.setReason("尝试引用其他驾校上传的佐证图片触发越权拦截");
        idorReq.setEvidenceFileId(888L);
        when(mediaStorageService.bindAppealEvidence(888L, 10L, 9001L))
                .thenThrow(new BusinessException(403, "无权引用其他驾校的申诉佐证附件"));
        assertThatThrownBy(() -> reviewOpsService.createAppeal(school10, idorReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Duplicate PENDING rejected
        when(appealMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> reviewOpsService.createAppeal(school10, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待平台复核");
    }

    @Test
    void adminOnlyAdjudicationUpheldHidesReviewEvictsFourCachesAndRefreshesInsightAfterCommit() {
        SecurityUser admin = new SecurityUser(1L, "admin", "pwd", Roles.ADMIN, null, true);
        SecurityUser school10 = new SecurityUser(400L, "school10", "pwd", Roles.SCHOOL, 10L, true);

        BizReviewAppeal appeal = new BizReviewAppeal();
        appeal.setId(9002L);
        appeal.setReviewType("FINAL_REVIEW");
        appeal.setReviewId(802L);
        appeal.setSchoolId(10L);
        appeal.setAppellantUserId(400L);
        appeal.setReason("恶意造谣评价，附佐证截图说明");
        appeal.setStatus("PENDING");
        when(appealMapper.selectByIdForUpdate(9002L)).thenReturn(appeal);

        BizReview review = new BizReview();
        review.setId(802L);
        review.setSchoolId(10L);
        review.setCoachId(201L);
        review.setHidden(0);
        when(reviewMapper.selectById(802L)).thenReturn(review);

        Cache c1 = mock(Cache.class);
        Cache c2 = mock(Cache.class);
        Cache c3 = mock(Cache.class);
        Cache c4 = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.REVIEWS_PUBLIC_RECENT)).thenReturn(c1);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS)).thenReturn(c2);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL)).thenReturn(c3);
        when(cacheManager.getCache("coaches:public:rankings")).thenReturn(c4);

        ReviewAppealHandleRequest upholdReq = new ReviewAppealHandleRequest();
        upholdReq.setDecision("UPHELD_HIDDEN");
        upholdReq.setHandleRemark("佐证充分，确认恶意不实评价并屏蔽");

        // SCHOOL cannot adjudicate -> 403
        assertThatThrownBy(() -> reviewOpsService.handleAppeal(school10, 9002L, upholdReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // ADMIN adjudicates UPHELD_HIDDEN with active transaction synchronization
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            ReviewAppealVO vo = reviewOpsService.handleAppeal(admin, 9002L, upholdReq);
            assertThat(vo.getStatus()).isEqualTo("UPHELD_HIDDEN");
            assertThat(review.getHidden()).isEqualTo(1);
            verify(reviewMapper).updateById(review);
            verify(c1).clear();
            verify(c2).clear();
            verify(c3).clear();
            verify(c4).clear();

            // Must defer insight refresh until afterCommit
            verify(reviewInsightService, never()).refreshAfterModeration(any(), any());
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(reviewInsightService).refreshAfterModeration(10L, 201L);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void adminRejectedAppealKeepsReviewVisibleAndAllWriteOpsDeclareAuditLog() throws Exception {
        SecurityUser admin = new SecurityUser(1L, "admin", "pwd", Roles.ADMIN, null, true);
        BizReviewAppeal appeal = new BizReviewAppeal();
        appeal.setId(9003L);
        appeal.setReviewType("FINAL_REVIEW");
        appeal.setReviewId(803L);
        appeal.setSchoolId(10L);
        appeal.setAppellantUserId(400L);
        appeal.setStatus("PENDING");
        when(appealMapper.selectByIdForUpdate(9003L)).thenReturn(appeal);

        ReviewAppealHandleRequest rejectReq = new ReviewAppealHandleRequest();
        rejectReq.setDecision("REJECTED");
        rejectReq.setHandleRemark("评价属真实客观体验，维持展示");

        ReviewAppealVO vo = reviewOpsService.handleAppeal(admin, 9003L, rejectReq);
        assertThat(vo.getStatus()).isEqualTo("REJECTED");
        verify(reviewMapper, never()).updateById(any());
        verify(reviewInsightService, never()).refreshAfterModeration(any(), any());

        // Verify @AuditLog annotations on reply, appeal create, and appeal handle
        Method replyFinal = ReviewOpsService.class.getDeclaredMethod(
                "replyToFinalReview", SecurityUser.class, Long.class, SchoolReviewReplyRequest.class);
        Method replyStage = ReviewOpsService.class.getDeclaredMethod(
                "replyToStageReview", SecurityUser.class, Long.class, SchoolReviewReplyRequest.class);
        Method createAppeal = ReviewOpsService.class.getDeclaredMethod(
                "createAppeal", SecurityUser.class, ReviewAppealCreateRequest.class);
        Method handleAppeal = ReviewOpsService.class.getDeclaredMethod(
                "handleAppeal", SecurityUser.class, Long.class, ReviewAppealHandleRequest.class);

        assertThat(replyFinal.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(replyFinal.getAnnotation(AuditLog.class).action()).isEqualTo("SCHOOL_REVIEW_REPLY");
        assertThat(replyStage.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(createAppeal.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(createAppeal.getAnnotation(AuditLog.class).action()).isEqualTo("REVIEW_APPEAL_CREATE");
        assertThat(handleAppeal.getAnnotation(AuditLog.class)).isNotNull();
        assertThat(handleAppeal.getAnnotation(AuditLog.class).action()).isEqualTo("REVIEW_APPEAL_HANDLE");
    }
}
