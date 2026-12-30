package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.ReviewAppealCreateRequest;
import com.jiakao.ydt.dto.ReviewAppealHandleRequest;
import com.jiakao.ydt.dto.ReviewAppealVO;
import com.jiakao.ydt.dto.SchoolReviewReplyRequest;
import com.jiakao.ydt.dto.StageReviewCreateRequest;
import com.jiakao.ydt.dto.StageReviewVO;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.BizReviewAppeal;
import com.jiakao.ydt.entity.BizStageReview;
import com.jiakao.ydt.entity.SysCoach;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 分阶段评价、驾校单次合规回复与评价申诉管理员裁决服务（包 2 §6.2 / AC-S2-10 / AC-S2-11）。
 */
@Slf4j
@Service
public class ReviewOpsService {

    public static final String STAGE_SUBJECT2 = "SUBJECT2";
    public static final String STAGE_SUBJECT3 = "SUBJECT3";
    public static final String STAGE_GRADUATION = "GRADUATION";

    public static final String REVIEW_TYPE_FINAL = "FINAL_REVIEW";
    public static final String REVIEW_TYPE_STAGE = "STAGE_REVIEW";

    public static final String APPEAL_STATUS_PENDING = "PENDING";
    public static final String APPEAL_STATUS_UPHELD_HIDDEN = "UPHELD_HIDDEN";
    public static final String APPEAL_STATUS_REJECTED = "REJECTED";

    private static final String COACHES_PUBLIC_RANKINGS_CACHE = "coaches:public:rankings";
    private static final int MIN_REPLY_LEN = 2;
    private static final int MAX_REPLY_LEN = 500;
    private static final int MIN_APPEAL_REASON_LEN = 10;
    private static final int MAX_APPEAL_REASON_LEN = 512;
    private static final int MAX_REMARK_LEN = 255;

    private final BizStageReviewMapper stageReviewMapper;
    private final BizReviewMapper reviewMapper;
    private final BizReviewAppealMapper appealMapper;
    private final SysStudentMapper studentMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final ContentModerationService contentModerationService;
    private final MediaStorageService mediaStorageService;
    private final CacheManager cacheManager;
    private final ReviewInsightService reviewInsightService;
    private final AlertNotificationService alertNotificationService;

    @Autowired
    public ReviewOpsService(
            BizStageReviewMapper stageReviewMapper,
            BizReviewMapper reviewMapper,
            BizReviewAppealMapper appealMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ObjectProvider<ContentModerationService> moderationProvider,
            ObjectProvider<MediaStorageService> mediaStorageProvider,
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<ReviewInsightService> reviewInsightProvider,
            ObjectProvider<AlertNotificationService> alertProvider) {
        this(
                stageReviewMapper,
                reviewMapper,
                appealMapper,
                studentMapper,
                schoolMapper,
                coachMapper,
                userMapper,
                moderationProvider != null ? moderationProvider.getIfAvailable() : null,
                mediaStorageProvider != null ? mediaStorageProvider.getIfAvailable() : null,
                cacheManagerProvider != null ? cacheManagerProvider.getIfAvailable() : null,
                reviewInsightProvider != null ? reviewInsightProvider.getIfAvailable() : null,
                alertProvider != null ? alertProvider.getIfAvailable() : null);
    }

    public ReviewOpsService(
            BizStageReviewMapper stageReviewMapper,
            BizReviewMapper reviewMapper,
            BizReviewAppealMapper appealMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ContentModerationService contentModerationService,
            MediaStorageService mediaStorageService,
            CacheManager cacheManager,
            ReviewInsightService reviewInsightService,
            AlertNotificationService alertNotificationService) {
        this.stageReviewMapper = stageReviewMapper;
        this.reviewMapper = reviewMapper;
        this.appealMapper = appealMapper;
        this.studentMapper = studentMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.userMapper = userMapper;
        this.contentModerationService = contentModerationService;
        this.mediaStorageService = mediaStorageService;
        this.cacheManager = cacheManager;
        this.reviewInsightService = reviewInsightService;
        this.alertNotificationService = alertNotificationService;
    }

    @Transactional(rollbackFor = Exception.class)
    public StageReviewVO submitStageReview(SecurityUser su, StageReviewCreateRequest req) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员可提交分阶段评价");
        }
        if (req == null) {
            throw new BusinessException(400, "评价参数不能为空");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId()));
        if (st == null || st.getSchoolId() == null || st.getCoachId() == null
                || StudentTransferService.WITHDRAW_STATUS_WITHDRAWN.equalsIgnoreCase(st.getWithdrawStatus())) {
            throw new BusinessException(400, "请先完成驾校报名后再提交阶段评价");
        }

        String stageCode = normalizeStageCode(req.getStageCode());
        int requiredStage = minLearningStageFor(stageCode);
        int currentStage = st.getLearningStage() == null ? 1 : st.getLearningStage();
        if (currentStage < requiredStage) {
            throw new BusinessException(400, "尚未达到该阶段的评价条件，请完成对应阶段学习后再评价");
        }

        validateStars(req.getSchoolStars(), "驾校评分");
        validateStars(req.getCoachStars(), "教练评分");
        String content = sanitizeText(req.getContent(), MAX_REPLY_LEN);
        if (content != null && contentModerationService != null) {
            contentModerationService.assertAllowed(ContentModerationService.ModerationScene.REVIEW, content);
        }

        Long existingCount = stageReviewMapper.selectCount(new LambdaQueryWrapper<BizStageReview>()
                .eq(BizStageReview::getStudentUserId, su.getId())
                .eq(BizStageReview::getStageCode, stageCode));
        if (existingCount != null && existingCount > 0) {
            throw new BusinessException(400, "您已提交过该阶段评价，每人每阶段限评一次");
        }

        BizStageReview entity = new BizStageReview();
        entity.setStudentUserId(su.getId());
        entity.setSchoolId(st.getSchoolId());
        entity.setCoachId(st.getCoachId());
        entity.setStageCode(stageCode);
        entity.setSchoolStars(req.getSchoolStars());
        entity.setCoachStars(req.getCoachStars());
        entity.setContent(content);
        entity.setHidden(0);
        entity.setCreateTime(LocalDateTime.now());
        try {
            stageReviewMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(400, "您已提交过该阶段评价，每人每阶段限评一次");
        }
        return enrichStageReviews(List.of(entity), false).get(0);
    }

    public Map<String, Object> myStageReviews(SecurityUser su) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员可查看本人阶段评价");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId()));
        boolean enrolled = st != null && st.getSchoolId() != null && st.getCoachId() != null
                && !StudentTransferService.WITHDRAW_STATUS_WITHDRAWN.equalsIgnoreCase(st.getWithdrawStatus());
        int currentStage = (st == null || st.getLearningStage() == null) ? 1 : st.getLearningStage();

        List<BizStageReview> rows = stageReviewMapper.selectList(new LambdaQueryWrapper<BizStageReview>()
                .eq(BizStageReview::getStudentUserId, su.getId())
                .orderByDesc(BizStageReview::getCreateTime)
                .orderByDesc(BizStageReview::getId));
        List<StageReviewVO> reviewVos = enrichStageReviews(rows == null ? List.of() : rows, false);
        Map<String, StageReviewVO> byStage = new HashMap<>();
        for (StageReviewVO vo : reviewVos) {
            if (vo.getStageCode() != null) {
                byStage.put(vo.getStageCode(), vo);
            }
        }

        List<Map<String, Object>> stages = new ArrayList<>();
        for (String code : List.of(STAGE_SUBJECT2, STAGE_SUBJECT3, STAGE_GRADUATION)) {
            int minStage = minLearningStageFor(code);
            StageReviewVO existing = byStage.get(code);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("stageCode", code);
            item.put("label", stageLabel(code));
            item.put("minStage", minStage);
            item.put("eligible", enrolled && currentStage >= minStage);
            item.put("submitted", existing != null);
            item.put("review", existing);
            stages.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enrolled", enrolled);
        out.put("currentStage", currentStage);
        out.put("stages", stages);
        out.put("reviews", reviewVos);
        return out;
    }

    public List<StageReviewVO> listPublicStageReviews(Long schoolId, Long coachId, String stageCode, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 50);
        LambdaQueryWrapper<BizStageReview> q = new LambdaQueryWrapper<BizStageReview>()
                .eq(BizStageReview::getHidden, 0);
        if (schoolId != null && schoolId > 0) {
            q.eq(BizStageReview::getSchoolId, schoolId);
        }
        if (coachId != null && coachId > 0) {
            q.eq(BizStageReview::getCoachId, coachId);
        }
        if (stageCode != null && !stageCode.isBlank() && !"ALL".equalsIgnoreCase(stageCode.trim())) {
            q.eq(BizStageReview::getStageCode, normalizeStageCode(stageCode));
        }
        q.orderByDesc(BizStageReview::getCreateTime).orderByDesc(BizStageReview::getId)
                .last("LIMIT " + safeLimit);
        List<BizStageReview> rows = stageReviewMapper.selectList(q);
        return enrichStageReviews(rows == null ? List.of() : rows, true);
    }

    public Page<StageReviewVO> listSchoolManageReviews(
            SecurityUser su, String reviewType, long current, long size) {
        if (su == null || (!Roles.SCHOOL.equals(su.getRoleCode()) && !Roles.ADMIN.equals(su.getRoleCode()))) {
            throw new BusinessException(403, "仅驾校或平台管理员可管理学员评价");
        }
        if (Roles.SCHOOL.equals(su.getRoleCode()) && su.getSchoolId() == null) {
            throw new BusinessException(403, "驾校账号未绑定组织范围");
        }
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));
        String normalizedType = (reviewType == null || reviewType.isBlank())
                ? REVIEW_TYPE_FINAL : normalizeReviewType(reviewType);

        if (REVIEW_TYPE_STAGE.equals(normalizedType)) {
            LambdaQueryWrapper<BizStageReview> q = new LambdaQueryWrapper<>();
            if (Roles.SCHOOL.equals(su.getRoleCode())) {
                q.eq(BizStageReview::getSchoolId, su.getSchoolId());
            }
            q.orderByDesc(BizStageReview::getCreateTime).orderByDesc(BizStageReview::getId);
            Page<BizStageReview> raw = stageReviewMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
            List<BizStageReview> rows = raw == null || raw.getRecords() == null ? List.of() : raw.getRecords();
            List<StageReviewVO> vos = enrichStageReviews(rows, true);
            attachAppealStatus(vos, REVIEW_TYPE_STAGE);
            Page<StageReviewVO> out = new Page<>(
                    raw == null ? safeCurrent : raw.getCurrent(),
                    raw == null ? safeSize : raw.getSize(),
                    raw == null ? 0L : raw.getTotal());
            out.setRecords(vos);
            return out;
        }

        LambdaQueryWrapper<BizReview> q = new LambdaQueryWrapper<>();
        if (Roles.SCHOOL.equals(su.getRoleCode())) {
            q.eq(BizReview::getSchoolId, su.getSchoolId());
        }
        q.orderByDesc(BizReview::getCreateTime).orderByDesc(BizReview::getId);
        Page<BizReview> raw = reviewMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizReview> rows = raw == null || raw.getRecords() == null ? List.of() : raw.getRecords();
        List<StageReviewVO> vos = enrichFinalReviews(rows);
        attachAppealStatus(vos, REVIEW_TYPE_FINAL);
        Page<StageReviewVO> out = new Page<>(
                raw == null ? safeCurrent : raw.getCurrent(),
                raw == null ? safeSize : raw.getSize(),
                raw == null ? 0L : raw.getTotal());
        out.setRecords(vos);
        return out;
    }

    @AuditLog(
            module = "REVIEW",
            action = "SCHOOL_REVIEW_REPLY",
            resourceType = "REVIEW",
            resourceIdSpel = "#reviewId",
            summarySpel = "'驾校官方回复结业总评 #' + #reviewId")
    @Transactional(rollbackFor = Exception.class)
    public void replyToFinalReview(SecurityUser su, Long reviewId, SchoolReviewReplyRequest req) {
        assertSchoolActor(su, "仅驾校账号可回复本校学员评价");
        if (reviewId == null || reviewId <= 0) {
            throw new BusinessException(400, "评价编号无效");
        }
        String reply = validateAndModerateReply(req);

        BizReview review = reviewMapper.selectById(reviewId);
        if (review == null) {
            throw new BusinessException(404, "目标评价不存在");
        }
        if (!Objects.equals(su.getSchoolId(), review.getSchoolId())) {
            throw new BusinessException(403, "无权回复其他驾校的学员评价");
        }
        if (Integer.valueOf(1).equals(review.getHidden())) {
            throw new BusinessException(400, "该评价已被平台屏蔽，无需回复");
        }
        if (review.getSchoolReply() != null && !review.getSchoolReply().isBlank()) {
            throw new BusinessException(400, "每条评价仅限官方回复一次，不可重复修改");
        }

        review.setSchoolReply(reply);
        review.setSchoolReplyBy(su.getId());
        review.setSchoolReplyAt(LocalDateTime.now());
        reviewMapper.updateById(review);

        evictCache(RedisCacheConfig.REVIEWS_PUBLIC_RECENT);
    }

    @AuditLog(
            module = "REVIEW",
            action = "SCHOOL_REVIEW_REPLY",
            resourceType = "STAGE_REVIEW",
            resourceIdSpel = "#stageReviewId",
            summarySpel = "'驾校官方回复阶段评价 #' + #stageReviewId")
    @Transactional(rollbackFor = Exception.class)
    public void replyToStageReview(SecurityUser su, Long stageReviewId, SchoolReviewReplyRequest req) {
        assertSchoolActor(su, "仅驾校账号可回复本校学员评价");
        if (stageReviewId == null || stageReviewId <= 0) {
            throw new BusinessException(400, "阶段评价编号无效");
        }
        String reply = validateAndModerateReply(req);

        BizStageReview review = stageReviewMapper.selectById(stageReviewId);
        if (review == null) {
            throw new BusinessException(404, "目标阶段评价不存在");
        }
        if (!Objects.equals(su.getSchoolId(), review.getSchoolId())) {
            throw new BusinessException(403, "无权回复其他驾校的学员评价");
        }
        if (Integer.valueOf(1).equals(review.getHidden())) {
            throw new BusinessException(400, "该评价已被平台屏蔽，无需回复");
        }
        if (review.getSchoolReply() != null && !review.getSchoolReply().isBlank()) {
            throw new BusinessException(400, "每条评价仅限官方回复一次，不可重复修改");
        }

        review.setSchoolReply(reply);
        review.setSchoolReplyBy(su.getId());
        review.setSchoolReplyAt(LocalDateTime.now());
        stageReviewMapper.updateById(review);
    }

    @AuditLog(
            module = "REVIEW",
            action = "REVIEW_APPEAL_CREATE",
            resourceType = "REVIEW_APPEAL",
            resourceIdSpel = "#result?.id",
            summarySpel = "'驾校提起评价申诉 type=' + (#req != null ? #req.reviewType : '') + ' reviewId=' + (#req != null ? #req.reviewId : '')")
    @Transactional(rollbackFor = Exception.class)
    public ReviewAppealVO createAppeal(SecurityUser su, ReviewAppealCreateRequest req) {
        assertSchoolActor(su, "仅驾校可发起评价申诉，严禁自行删除差评");
        if (req == null || req.getReviewId() == null || req.getReviewId() <= 0) {
            throw new BusinessException(400, "评价申诉参数不完整");
        }
        String reviewType = normalizeReviewType(req.getReviewType());
        String reason = sanitizeText(req.getReason(), MAX_APPEAL_REASON_LEN);
        if (reason == null || reason.length() < MIN_APPEAL_REASON_LEN) {
            throw new BusinessException(400, "请填写至少 10 字的申诉理由");
        }

        if (REVIEW_TYPE_FINAL.equals(reviewType)) {
            BizReview review = reviewMapper.selectById(req.getReviewId());
            if (review == null) {
                throw new BusinessException(404, "目标评价不存在");
            }
            if (!Objects.equals(su.getSchoolId(), review.getSchoolId())) {
                throw new BusinessException(403, "仅可对本校学员评价提起申诉");
            }
            if (Integer.valueOf(1).equals(review.getHidden())) {
                throw new BusinessException(400, "该评价已被平台屏蔽，无需重复申诉");
            }
        } else {
            BizStageReview review = stageReviewMapper.selectById(req.getReviewId());
            if (review == null) {
                throw new BusinessException(404, "目标阶段评价不存在");
            }
            if (!Objects.equals(su.getSchoolId(), review.getSchoolId())) {
                throw new BusinessException(403, "仅可对本校学员评价提起申诉");
            }
            if (Integer.valueOf(1).equals(review.getHidden())) {
                throw new BusinessException(400, "该评价已被平台屏蔽，无需重复申诉");
            }
        }

        Long pendingCount = appealMapper.selectCount(new LambdaQueryWrapper<BizReviewAppeal>()
                .eq(BizReviewAppeal::getReviewType, reviewType)
                .eq(BizReviewAppeal::getReviewId, req.getReviewId())
                .eq(BizReviewAppeal::getStatus, APPEAL_STATUS_PENDING));
        if (pendingCount != null && pendingCount > 0) {
            throw new BusinessException(400, "该评价已有待平台复核的申诉记录，请勿重复提交");
        }

        LocalDateTime now = LocalDateTime.now();
        BizReviewAppeal appeal = new BizReviewAppeal();
        appeal.setReviewType(reviewType);
        appeal.setReviewId(req.getReviewId());
        appeal.setSchoolId(su.getSchoolId());
        appeal.setAppellantUserId(su.getId());
        appeal.setReason(reason);
        appeal.setEvidenceFileId(req.getEvidenceFileId());
        appeal.setStatus(APPEAL_STATUS_PENDING);
        appeal.setCreateTime(now);
        appeal.setUpdateTime(now);
        appealMapper.insert(appeal);

        if (req.getEvidenceFileId() != null) {
            if (mediaStorageService == null) {
                throw new BusinessException(500, "媒体存储服务未就绪，无法绑定申诉佐证图");
            }
            mediaStorageService.bindAppealEvidence(req.getEvidenceFileId(), su.getSchoolId(), appeal.getId());
        }

        return enrichAppeals(List.of(appeal)).get(0);
    }

    public Page<ReviewAppealVO> listAppeals(SecurityUser su, String status, long current, long size) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        boolean isSchool = Roles.SCHOOL.equals(su.getRoleCode());
        if (!isAdmin && !isSchool) {
            throw new BusinessException(403, "无权查看评价申诉列表");
        }
        if (isSchool && su.getSchoolId() == null) {
            throw new BusinessException(403, "驾校账号未绑定组织范围");
        }
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizReviewAppeal> q = new LambdaQueryWrapper<>();
        if (isSchool) {
            q.eq(BizReviewAppeal::getSchoolId, su.getSchoolId());
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizReviewAppeal::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizReviewAppeal::getCreateTime).orderByDesc(BizReviewAppeal::getId);

        Page<BizReviewAppeal> raw = appealMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizReviewAppeal> rows = raw == null || raw.getRecords() == null ? List.of() : raw.getRecords();
        Page<ReviewAppealVO> out = new Page<>(
                raw == null ? safeCurrent : raw.getCurrent(),
                raw == null ? safeSize : raw.getSize(),
                raw == null ? 0L : raw.getTotal());
        out.setRecords(enrichAppeals(rows));
        return out;
    }

    @AuditLog(
            module = "MODERATION",
            action = "REVIEW_APPEAL_HANDLE",
            resourceType = "REVIEW_APPEAL",
            resourceIdSpel = "#appealId",
            summarySpel = "'管理员裁决评价申诉 #' + #appealId + ' decision=' + (#req != null ? #req.decision : '')")
    @Transactional(rollbackFor = Exception.class)
    public ReviewAppealVO handleAppeal(SecurityUser su, Long appealId, ReviewAppealHandleRequest req) {
        if (su == null || !Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可裁决评价申诉");
        }
        if (appealId == null || appealId <= 0 || req == null) {
            throw new BusinessException(400, "申诉裁决参数不完整");
        }
        String decision = normalizeAppealDecision(req.getDecision());
        BizReviewAppeal appeal = appealMapper.selectByIdForUpdate(appealId);
        if (appeal == null) {
            throw new BusinessException(404, "评价申诉记录不存在");
        }
        if (!APPEAL_STATUS_PENDING.equalsIgnoreCase(appeal.getStatus())) {
            throw new BusinessException(400, "该评价申诉已裁决，无需重复处理");
        }

        LocalDateTime now = LocalDateTime.now();
        String remark = sanitizeText(req.getHandleRemark(), MAX_REMARK_LEN);
        appeal.setStatus(decision);
        appeal.setHandlerUserId(su.getId());
        appeal.setHandleRemark(remark);
        appeal.setHandledAt(now);
        appeal.setUpdateTime(now);
        appealMapper.updateById(appeal);

        if (APPEAL_STATUS_UPHELD_HIDDEN.equals(decision)) {
            if (REVIEW_TYPE_FINAL.equalsIgnoreCase(appeal.getReviewType())) {
                BizReview review = reviewMapper.selectById(appeal.getReviewId());
                if (review != null) {
                    if (!Integer.valueOf(1).equals(review.getHidden())) {
                        review.setHidden(1);
                        reviewMapper.updateById(review);
                    }
                    evictAllPublicReviewCaches();
                    if (reviewInsightService != null) {
                        Long schoolId = review.getSchoolId();
                        Long coachId = review.getCoachId();
                        runAfterCommitOrNow(() -> {
                            try {
                                reviewInsightService.refreshAfterModeration(schoolId, coachId);
                            } catch (Throwable ex) {
                                log.warn("appeal_upheld_insight_refresh_failed schoolId={} coachId={} errorType={}",
                                        schoolId, coachId, ex.getClass().getSimpleName());
                            }
                        });
                    }
                }
            } else if (REVIEW_TYPE_STAGE.equalsIgnoreCase(appeal.getReviewType())) {
                BizStageReview sr = stageReviewMapper.selectById(appeal.getReviewId());
                if (sr != null && !Integer.valueOf(1).equals(sr.getHidden())) {
                    sr.setHidden(1);
                    stageReviewMapper.updateById(sr);
                }
                evictAllPublicReviewCaches();
            }
        }

        notifyAppealResult(appeal, decision, remark);
        return enrichAppeals(List.of(appeal)).get(0);
    }

    private void notifyAppealResult(BizReviewAppeal appeal, String decision, String remark) {
        if (alertNotificationService == null || appeal.getAppellantUserId() == null) {
            return;
        }
        boolean upheld = APPEAL_STATUS_UPHELD_HIDDEN.equals(decision);
        String title = upheld ? "评价申诉已裁决成立并屏蔽" : "评价申诉已被驳回";
        String content = upheld
                ? "平台已复核您的评价申诉并屏蔽目标评价，相关公开榜单与口碑洞察将同步更新。"
                : ("平台复核后维持原评价展示。" + (remark != null ? "裁决说明：" + remark : ""));
        try {
            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    appeal.getSchoolId(),
                    appeal.getAppellantUserId(),
                    Roles.SCHOOL,
                    upheld ? "REVIEW_APPEAL_UPHELD" : "REVIEW_APPEAL_REJECTED",
                    AlertNotificationService.SEVERITY_INFO,
                    "REVIEW_APPEAL",
                    appeal.getId(),
                    "评价申诉 #" + appeal.getId(),
                    title,
                    content,
                    "/app/audit-logs",
                    "REVIEW_APPEAL_RESULT:" + appeal.getId(),
                    null, null, null, null, null));
        } catch (Throwable ex) {
            log.warn("appeal_result_alert_failed appealId={} errorType={}",
                    appeal.getId(), ex.getClass().getSimpleName());
        }
    }

    private void evictAllPublicReviewCaches() {
        for (String name : new String[]{
                RedisCacheConfig.REVIEWS_PUBLIC_RECENT,
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL,
                COACHES_PUBLIC_RANKINGS_CACHE
        }) {
            evictCache(name);
        }
    }

    private void evictCache(String cacheName) {
        if (cacheManager == null) {
            return;
        }
        try {
            Cache cache = cacheManager.getCache(cacheName);
            if (cache != null) {
                cache.clear();
            }
        } catch (RuntimeException ex) {
            log.warn("review_ops_cache_evict_failed cache={} errorType={}", cacheName, ex.getClass().getSimpleName());
        }
    }

    private void runAfterCommitOrNow(Runnable task) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private List<StageReviewVO> enrichStageReviews(List<BizStageReview> rows, boolean maskStudentUserId) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> coachIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BizStageReview r : rows) {
            if (r.getSchoolId() != null) schoolIds.add(r.getSchoolId());
            if (r.getCoachId() != null) coachIds.add(r.getCoachId());
            if (r.getStudentUserId() != null) userIds.add(r.getStudentUserId());
        }
        Map<Long, String> schoolNames = loadSchoolNames(schoolIds);
        Map<Long, Long> coachUserMap = loadCoachUserIds(coachIds);
        userIds.addAll(coachUserMap.values());
        Map<Long, String> userNames = loadUserNames(userIds);

        List<StageReviewVO> out = new ArrayList<>(rows.size());
        for (BizStageReview r : rows) {
            StageReviewVO vo = new StageReviewVO();
            vo.setId(r.getId());
            vo.setReviewType(REVIEW_TYPE_STAGE);
            vo.setStudentUserId(maskStudentUserId ? null : r.getStudentUserId());
            vo.setReviewerLabel(maskName(userNames.getOrDefault(r.getStudentUserId(), "学员")));
            vo.setSchoolId(r.getSchoolId());
            vo.setSchoolName(schoolNames.getOrDefault(r.getSchoolId(), "驾校"));
            vo.setCoachId(r.getCoachId());
            Long coachUid = r.getCoachId() != null ? coachUserMap.get(r.getCoachId()) : null;
            vo.setCoachName(coachUid != null ? userNames.getOrDefault(coachUid, "教练") : "教练");
            vo.setStageCode(r.getStageCode());
            vo.setSchoolStars(r.getSchoolStars());
            vo.setCoachStars(r.getCoachStars());
            vo.setContent(r.getContent());
            vo.setHidden(r.getHidden());
            vo.setSchoolReply(r.getSchoolReply());
            vo.setSchoolReplyAt(r.getSchoolReplyAt());
            vo.setCreateTime(r.getCreateTime());
            out.add(vo);
        }
        return out;
    }

    private List<StageReviewVO> enrichFinalReviews(List<BizReview> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> coachIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BizReview r : rows) {
            if (r.getSchoolId() != null) schoolIds.add(r.getSchoolId());
            if (r.getCoachId() != null) coachIds.add(r.getCoachId());
            if (r.getStudentUserId() != null) userIds.add(r.getStudentUserId());
        }
        Map<Long, String> schoolNames = loadSchoolNames(schoolIds);
        Map<Long, Long> coachUserMap = loadCoachUserIds(coachIds);
        userIds.addAll(coachUserMap.values());
        Map<Long, String> userNames = loadUserNames(userIds);

        List<StageReviewVO> out = new ArrayList<>(rows.size());
        for (BizReview r : rows) {
            StageReviewVO vo = new StageReviewVO();
            vo.setId(r.getId());
            vo.setReviewType(REVIEW_TYPE_FINAL);
            vo.setStudentUserId(null);
            vo.setReviewerLabel(maskName(userNames.getOrDefault(r.getStudentUserId(), "学员")));
            vo.setSchoolId(r.getSchoolId());
            vo.setSchoolName(schoolNames.getOrDefault(r.getSchoolId(), "驾校"));
            vo.setCoachId(r.getCoachId());
            Long coachUid = r.getCoachId() != null ? coachUserMap.get(r.getCoachId()) : null;
            vo.setCoachName(coachUid != null ? userNames.getOrDefault(coachUid, "教练") : "教练");
            vo.setStageCode(null);
            vo.setSchoolStars(r.getSchoolStars());
            vo.setCoachStars(r.getCoachStars());
            vo.setContent(r.getContent());
            vo.setHidden(r.getHidden());
            vo.setSchoolReply(r.getSchoolReply());
            vo.setSchoolReplyAt(r.getSchoolReplyAt());
            vo.setCreateTime(r.getCreateTime());
            out.add(vo);
        }
        return out;
    }

    private void attachAppealStatus(List<StageReviewVO> vos, String reviewType) {
        if (vos == null || vos.isEmpty() || appealMapper == null) {
            return;
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (StageReviewVO vo : vos) {
            if (vo.getId() != null) ids.add(vo.getId());
        }
        if (ids.isEmpty()) {
            return;
        }
        List<BizReviewAppeal> appeals = appealMapper.selectList(new LambdaQueryWrapper<BizReviewAppeal>()
                .eq(BizReviewAppeal::getReviewType, reviewType)
                .in(BizReviewAppeal::getReviewId, ids)
                .orderByDesc(BizReviewAppeal::getCreateTime)
                .orderByDesc(BizReviewAppeal::getId));
        if (appeals == null || appeals.isEmpty()) {
            for (StageReviewVO vo : vos) {
                vo.setHasPendingAppeal(false);
            }
            return;
        }
        Map<Long, String> latestByReview = new HashMap<>();
        Set<Long> pendingReviewIds = new LinkedHashSet<>();
        for (BizReviewAppeal a : appeals) {
            latestByReview.putIfAbsent(a.getReviewId(), a.getStatus());
            if (APPEAL_STATUS_PENDING.equalsIgnoreCase(a.getStatus())) {
                pendingReviewIds.add(a.getReviewId());
            }
        }
        for (StageReviewVO vo : vos) {
            vo.setHasPendingAppeal(pendingReviewIds.contains(vo.getId()));
            vo.setLatestAppealStatus(latestByReview.get(vo.getId()));
        }
    }

    private List<ReviewAppealVO> enrichAppeals(List<BizReviewAppeal> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        Set<Long> finalReviewIds = new LinkedHashSet<>();
        Set<Long> stageReviewIds = new LinkedHashSet<>();
        for (BizReviewAppeal a : rows) {
            if (a.getSchoolId() != null) schoolIds.add(a.getSchoolId());
            if (a.getAppellantUserId() != null) userIds.add(a.getAppellantUserId());
            if (a.getHandlerUserId() != null) userIds.add(a.getHandlerUserId());
            if (REVIEW_TYPE_FINAL.equalsIgnoreCase(a.getReviewType()) && a.getReviewId() != null) {
                finalReviewIds.add(a.getReviewId());
            } else if (REVIEW_TYPE_STAGE.equalsIgnoreCase(a.getReviewType()) && a.getReviewId() != null) {
                stageReviewIds.add(a.getReviewId());
            }
        }
        Map<Long, String> schoolNames = loadSchoolNames(schoolIds);
        Map<Long, String> userNames = loadUserNames(userIds);
        Map<Long, BizReview> finalReviews = new HashMap<>();
        if (reviewMapper != null && !finalReviewIds.isEmpty()) {
            List<BizReview> list = reviewMapper.selectBatchIds(finalReviewIds);
            if (list != null) {
                for (BizReview r : list) {
                    if (r != null && r.getId() != null) finalReviews.put(r.getId(), r);
                }
            }
        }
        Map<Long, BizStageReview> stageReviews = new HashMap<>();
        if (stageReviewMapper != null && !stageReviewIds.isEmpty()) {
            List<BizStageReview> list = stageReviewMapper.selectBatchIds(stageReviewIds);
            if (list != null) {
                for (BizStageReview r : list) {
                    if (r != null && r.getId() != null) stageReviews.put(r.getId(), r);
                }
            }
        }

        List<ReviewAppealVO> out = new ArrayList<>(rows.size());
        for (BizReviewAppeal a : rows) {
            String snapshot = null;
            Integer schoolStars = null;
            Integer coachStars = null;
            if (REVIEW_TYPE_FINAL.equalsIgnoreCase(a.getReviewType())) {
                BizReview r = finalReviews.get(a.getReviewId());
                if (r != null) {
                    snapshot = r.getContent();
                    schoolStars = r.getSchoolStars();
                    coachStars = r.getCoachStars();
                }
            } else {
                BizStageReview sr = stageReviews.get(a.getReviewId());
                if (sr != null) {
                    snapshot = sr.getContent();
                    schoolStars = sr.getSchoolStars();
                    coachStars = sr.getCoachStars();
                }
            }
            String evidenceUrl = null;
            if (a.getEvidenceFileId() != null && mediaStorageService != null) {
                try {
                    evidenceUrl = mediaStorageService.buildSignedPrivateUrl(a.getEvidenceFileId());
                } catch (RuntimeException ex) {
                    log.warn("appeal_evidence_sign_failed fileId={} error={}", a.getEvidenceFileId(), ex.getMessage());
                }
            }
            out.add(ReviewAppealVO.from(
                    a,
                    a.getSchoolId() != null ? schoolNames.get(a.getSchoolId()) : null,
                    a.getAppellantUserId() != null ? userNames.get(a.getAppellantUserId()) : null,
                    a.getHandlerUserId() != null ? userNames.get(a.getHandlerUserId()) : null,
                    snapshot,
                    schoolStars,
                    coachStars,
                    evidenceUrl));
        }
        return out;
    }

    private Map<Long, String> loadSchoolNames(Set<Long> schoolIds) {
        if (schoolMapper == null || schoolIds.isEmpty()) {
            return Map.of();
        }
        List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
        if (schools == null || schools.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (SysSchool s : schools) {
            if (s != null && s.getId() != null) {
                String label = (s.getShortName() != null && !s.getShortName().isBlank())
                        ? s.getShortName().trim() : s.getName();
                map.put(s.getId(), label);
            }
        }
        return map;
    }

    private Map<Long, Long> loadCoachUserIds(Set<Long> coachIds) {
        if (coachMapper == null || coachIds.isEmpty()) {
            return Map.of();
        }
        List<SysCoach> coaches = coachMapper.selectBatchIds(coachIds);
        if (coaches == null || coaches.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> map = new HashMap<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getId() != null && c.getUserId() != null) {
                map.put(c.getId(), c.getUserId());
            }
        }
        return map;
    }

    private Map<Long, String> loadUserNames(Set<Long> userIds) {
        if (userMapper == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = userMapper.selectBatchIds(userIds);
        if (users == null || users.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (SysUser u : users) {
            if (u != null && u.getId() != null) {
                String label = (u.getNickname() != null && !u.getNickname().isBlank())
                        ? u.getNickname().trim() : u.getUsername();
                map.put(u.getId(), label);
            }
        }
        return map;
    }

    private void assertSchoolActor(SecurityUser su, String message) {
        if (su == null || !Roles.SCHOOL.equals(su.getRoleCode())) {
            throw new BusinessException(403, message);
        }
        if (su.getSchoolId() == null) {
            throw new BusinessException(403, "驾校账号未绑定组织范围");
        }
    }

    private String validateAndModerateReply(SchoolReviewReplyRequest req) {
        if (req == null) {
            throw new BusinessException(400, "回复内容不能为空");
        }
        String reply = sanitizeText(req.getReply(), MAX_REPLY_LEN);
        if (reply == null || reply.length() < MIN_REPLY_LEN) {
            throw new BusinessException(400, "回复内容长度须在 2 到 500 字之间");
        }
        if (contentModerationService != null) {
            contentModerationService.assertAllowed(ContentModerationService.ModerationScene.REVIEW, reply);
        }
        return reply;
    }

    private static void validateStars(Integer stars, String fieldLabel) {
        if (stars == null || stars < 1 || stars > 5) {
            throw new BusinessException(400, fieldLabel + "须在 1 到 5 星之间");
        }
    }

    private static String normalizeStageCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择评价阶段（SUBJECT2 / SUBJECT3 / GRADUATION）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (STAGE_SUBJECT2.equals(upper) || STAGE_SUBJECT3.equals(upper) || STAGE_GRADUATION.equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "不支持的评价阶段：" + raw);
    }

    private static int minLearningStageFor(String stageCode) {
        return switch (stageCode) {
            case STAGE_SUBJECT2 -> 2;
            case STAGE_SUBJECT3 -> 3;
            case STAGE_GRADUATION -> 5;
            default -> 99;
        };
    }

    private static String stageLabel(String stageCode) {
        return switch (stageCode) {
            case STAGE_SUBJECT2 -> "科目二阶段评价";
            case STAGE_SUBJECT3 -> "科目三阶段评价";
            case STAGE_GRADUATION -> "结业综合评价";
            default -> stageCode;
        };
    }

    private static String normalizeReviewType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请指定评价类型（FINAL_REVIEW 或 STAGE_REVIEW）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (REVIEW_TYPE_FINAL.equals(upper) || REVIEW_TYPE_STAGE.equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "不支持的评价类型：" + raw);
    }

    private static String normalizeAppealDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择裁决结论（UPHELD_HIDDEN 或 REJECTED）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (APPEAL_STATUS_UPHELD_HIDDEN.equals(upper) || "UPHOLD".equals(upper) || "APPROVE".equals(upper) || "HIDE".equals(upper)) {
            return APPEAL_STATUS_UPHELD_HIDDEN;
        }
        if (APPEAL_STATUS_REJECTED.equals(upper) || "REJECT".equals(upper)) {
            return APPEAL_STATUS_REJECTED;
        }
        throw new BusinessException(400, "不支持的申诉裁决结论：" + raw);
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String maskName(String name) {
        if (name == null || name.isBlank()) {
            return "学员";
        }
        if (name.length() == 1) {
            return name.charAt(0) + "*";
        }
        return name.charAt(0) + "**";
    }
}
