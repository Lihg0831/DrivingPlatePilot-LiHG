package com.jiakao.ydt.security.moderation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizContentReport;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizContentReportMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 内容举报提交、分角色查询与管理员违规处置服务（§5.3 / AC-S1-10）。
 */
@Slf4j
@Service
public class ContentModerationReportService {

    public static final String TARGET_REVIEW = "REVIEW";
    public static final String TARGET_CHAT_MESSAGE = "CHAT_MESSAGE";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RESOLVED_HIDDEN = "RESOLVED_HIDDEN";
    public static final String STATUS_REJECTED = "REJECTED";

    private static final String COACHES_PUBLIC_RANKINGS_CACHE = "coaches:public:rankings";
    private static final Set<String> VALID_REASON_CODES = Set.of(
            "FRAUD_SOLICITATION", "ABUSE", "SPAM", "FALSE_INFO", "OTHER");
    private static final int MAX_DETAIL_LEN = 512;
    private static final int MAX_REMARK_LEN = 255;

    private final BizContentReportMapper reportMapper;
    private final BizReviewMapper reviewMapper;
    private final BizChatMessageMapper chatMessageMapper;
    private final BizChatConversationMapper chatConversationMapper;
    private final BizChatParticipantMapper chatParticipantMapper;
    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final CacheManager cacheManager;
    private final ReviewInsightService reviewInsightService;
    private final ChatRealtimeBroadcaster broadcaster;

    @Autowired
    public ContentModerationReportService(
            BizContentReportMapper reportMapper,
            BizReviewMapper reviewMapper,
            BizChatMessageMapper chatMessageMapper,
            BizChatConversationMapper chatConversationMapper,
            ObjectProvider<BizChatParticipantMapper> chatParticipantMapperProvider,
            ObjectProvider<SysUserMapper> userMapperProvider,
            ObjectProvider<SysSchoolMapper> schoolMapperProvider,
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<ReviewInsightService> reviewInsightServiceProvider,
            ObjectProvider<ChatRealtimeBroadcaster> broadcasterProvider) {
        this(
                reportMapper,
                reviewMapper,
                chatMessageMapper,
                chatConversationMapper,
                chatParticipantMapperProvider != null ? chatParticipantMapperProvider.getIfAvailable() : null,
                userMapperProvider != null ? userMapperProvider.getIfAvailable() : null,
                schoolMapperProvider != null ? schoolMapperProvider.getIfAvailable() : null,
                cacheManagerProvider != null ? cacheManagerProvider.getIfAvailable() : null,
                reviewInsightServiceProvider != null ? reviewInsightServiceProvider.getIfAvailable() : null,
                broadcasterProvider != null ? broadcasterProvider.getIfAvailable() : null);
    }

    public ContentModerationReportService(
            BizContentReportMapper reportMapper,
            BizReviewMapper reviewMapper,
            BizChatMessageMapper chatMessageMapper,
            BizChatConversationMapper chatConversationMapper,
            BizChatParticipantMapper chatParticipantMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            CacheManager cacheManager,
            ReviewInsightService reviewInsightService,
            ChatRealtimeBroadcaster broadcaster) {
        this.reportMapper = reportMapper;
        this.reviewMapper = reviewMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.chatConversationMapper = chatConversationMapper;
        this.chatParticipantMapper = chatParticipantMapper;
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.cacheManager = cacheManager;
        this.reviewInsightService = reviewInsightService;
        this.broadcaster = broadcaster;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizContentReport submitReport(SecurityUser su, CreateContentReportRequest req) {
        if (su == null || su.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (req == null || req.getTargetType() == null || req.getTargetId() == null || req.getTargetId() <= 0) {
            throw new BusinessException(400, "举报目标类型与目标编号不能为空");
        }
        String targetType = req.getTargetType().trim().toUpperCase(Locale.ROOT);
        if (!TARGET_REVIEW.equals(targetType) && !TARGET_CHAT_MESSAGE.equals(targetType)) {
            throw new BusinessException(400, "不支持的举报目标类型：" + targetType);
        }
        String reasonCode = (req.getReasonCode() == null || req.getReasonCode().isBlank())
                ? "OTHER" : req.getReasonCode().trim().toUpperCase(Locale.ROOT);
        if (!VALID_REASON_CODES.contains(reasonCode)) {
            throw new BusinessException(400, "无效的举报原因分类：" + reasonCode);
        }
        String detail = sanitizeText(req.getDetail(), MAX_DETAIL_LEN);

        Long existingPending = reportMapper.selectCount(new LambdaQueryWrapper<BizContentReport>()
                .eq(BizContentReport::getReporterUserId, su.getId())
                .eq(BizContentReport::getTargetType, targetType)
                .eq(BizContentReport::getTargetId, req.getTargetId())
                .eq(BizContentReport::getStatus, STATUS_PENDING));
        if (existingPending != null && existingPending > 0) {
            throw new BusinessException(400, "您已举报过该内容，平台正在核查处理中");
        }

        Long targetSchoolId;
        String contentSnapshot;
        if (TARGET_REVIEW.equals(targetType)) {
            BizReview review = reviewMapper.selectById(req.getTargetId());
            if (review == null) {
                throw new BusinessException(404, "被举报评价不存在");
            }
            if (Integer.valueOf(1).equals(review.getHidden())) {
                throw new BusinessException(400, "该评价已被平台屏蔽处理");
            }
            targetSchoolId = review.getSchoolId();
            contentSnapshot = buildReviewSnapshot(review);
        } else {
            BizChatMessage msg = chatMessageMapper.selectById(req.getTargetId());
            if (msg == null) {
                throw new BusinessException(404, "被举报消息不存在");
            }
            if (Integer.valueOf(1).equals(msg.getRecalled())) {
                throw new BusinessException(400, "该消息已撤回或已被屏蔽");
            }
            if (!Roles.ADMIN.equals(su.getRoleCode()) && chatParticipantMapper != null) {
                Long memberCount = chatParticipantMapper.selectCount(new LambdaQueryWrapper<BizChatParticipant>()
                        .eq(BizChatParticipant::getConversationId, msg.getConversationId())
                        .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                        .eq(BizChatParticipant::getUserId, su.getId()));
                if (memberCount == null || memberCount <= 0) {
                    throw new BusinessException(403, "无权举报非本人所在会话的消息");
                }
            }
            BizChatConversation conv = chatConversationMapper != null && msg.getConversationId() != null
                    ? chatConversationMapper.selectById(msg.getConversationId())
                    : null;
            targetSchoolId = conv != null ? conv.getSchoolId() : null;
            contentSnapshot = (msg.getContent() != null && !msg.getContent().isBlank())
                    ? msg.getContent()
                    : "[" + (msg.getMsgType() == null ? "MESSAGE" : msg.getMsgType()) + "]";
        }

        BizContentReport report = new BizContentReport();
        report.setReporterUserId(su.getId());
        report.setTargetType(targetType);
        report.setTargetId(req.getTargetId());
        report.setTargetSchoolId(targetSchoolId);
        report.setReasonCode(reasonCode);
        report.setDetail(detail);
        report.setContentSnapshot(contentSnapshot);
        report.setStatus(STATUS_PENDING);
        report.setCreateTime(LocalDateTime.now());
        reportMapper.insert(report);
        return report;
    }

    public Page<ContentReportVO> listReports(
            SecurityUser su, String status, String targetType, long current, long size) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        boolean isSchool = Roles.SCHOOL.equals(su.getRoleCode());
        if (!isAdmin && !isSchool) {
            throw new BusinessException(403, "无权查看内容举报列表");
        }
        if (isSchool && su.getSchoolId() == null) {
            throw new BusinessException(403, "驾校身份未绑定组织范围");
        }
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizContentReport> q = new LambdaQueryWrapper<>();
        if (isSchool) {
            q.eq(BizContentReport::getTargetSchoolId, su.getSchoolId());
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizContentReport::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (targetType != null && !targetType.isBlank() && !"ALL".equalsIgnoreCase(targetType.trim())) {
            q.eq(BizContentReport::getTargetType, targetType.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizContentReport::getCreateTime).orderByDesc(BizContentReport::getId);

        Page<BizContentReport> rawPage = reportMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizContentReport> records = rawPage == null || rawPage.getRecords() == null
                ? List.of() : rawPage.getRecords();
        Map<Long, String> userNames = loadUserNames(records);
        Map<Long, String> schoolNames = loadSchoolNames(records);

        Page<ContentReportVO> out = new Page<>(
                rawPage == null ? safeCurrent : rawPage.getCurrent(),
                rawPage == null ? safeSize : rawPage.getSize(),
                rawPage == null ? 0L : rawPage.getTotal());
        out.setRecords(records.stream().map(r -> ContentReportVO.from(
                r,
                r.getReporterUserId() != null ? userNames.get(r.getReporterUserId()) : null,
                r.getHandlerUserId() != null ? userNames.get(r.getHandlerUserId()) : null,
                r.getTargetSchoolId() != null ? schoolNames.get(r.getTargetSchoolId()) : null
        )).toList());
        return out;
    }

    @AuditLog(
            module = "MODERATION",
            action = "CONTENT_REPORT_HANDLE",
            resourceType = "CONTENT_REPORT",
            resourceIdSpel = "#reportId",
            summarySpel = "'处置内容举报 #' + #reportId + ' decision=' + (#req != null ? #req.decision : '')")
    @Transactional(rollbackFor = Exception.class)
    public BizContentReport handleReport(SecurityUser su, Long reportId, HandleContentReportRequest req) {
        if (su == null || !Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可处置违规举报");
        }
        if (reportId == null || reportId <= 0 || req == null) {
            throw new BusinessException(400, "举报处置参数不完整");
        }
        String normalizedDecision = normalizeDecision(req.getDecision());
        BizContentReport report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new BusinessException(404, "举报记录不存在");
        }
        if (!STATUS_PENDING.equalsIgnoreCase(report.getStatus())) {
            throw new BusinessException(400, "该举报已处理，无需重复操作");
        }

        LocalDateTime now = LocalDateTime.now();
        report.setStatus(normalizedDecision);
        report.setHandlerUserId(su.getId());
        report.setHandleRemark(sanitizeText(req.getHandleRemark(), MAX_REMARK_LEN));
        report.setHandledAt(now);
        reportMapper.updateById(report);

        if (STATUS_RESOLVED_HIDDEN.equals(normalizedDecision)) {
            if (TARGET_REVIEW.equalsIgnoreCase(report.getTargetType())) {
                hideReviewAndRefresh(report.getTargetId());
            } else if (TARGET_CHAT_MESSAGE.equalsIgnoreCase(report.getTargetType())) {
                hideChatMessageAndBroadcast(report.getTargetId(), now);
            }
        }
        return report;
    }

    private void hideReviewAndRefresh(Long reviewId) {
        if (reviewId == null) {
            return;
        }
        BizReview review = reviewMapper.selectById(reviewId);
        if (review == null) {
            return;
        }
        if (!Integer.valueOf(1).equals(review.getHidden())) {
            review.setHidden(1);
            reviewMapper.updateById(review);
        }
        evictReviewCaches();
        if (reviewInsightService != null) {
            Long schoolId = review.getSchoolId();
            Long coachId = review.getCoachId();
            runAfterCommitOrNow(() -> {
                try {
                    reviewInsightService.refreshAfterModeration(schoolId, coachId);
                } catch (Throwable ex) {
                    log.warn("moderation_review_insight_refresh_failed schoolId={} coachId={} errorType={}",
                            schoolId, coachId, ex.getClass().getSimpleName());
                }
            });
        }
    }

    private void hideChatMessageAndBroadcast(Long msgId, LocalDateTime now) {
        if (msgId == null || chatMessageMapper == null) {
            return;
        }
        BizChatMessage msg = chatMessageMapper.selectById(msgId);
        if (msg == null) {
            return;
        }
        boolean wasEssence = Integer.valueOf(1).equals(msg.getIsPinnedEssence());
        msg.setRecalled(1);
        msg.setRecalledAt(now);
        msg.setIsPinnedEssence(0);
        msg.setPinnedEssenceAt(null);
        msg.setPinnedEssenceBy(null);
        chatMessageMapper.updateById(msg);

        String recalledPreview = "一条违规消息已被平台管理员屏蔽";
        boolean isLastMsg = false;
        if (chatConversationMapper != null && msg.getConversationId() != null) {
            BizChatConversation conv = chatConversationMapper.selectById(msg.getConversationId());
            if (conv != null && Objects.equals(conv.getLastMsgId(), msg.getId())) {
                isLastMsg = true;
                conv.setLastMsgPreview(recalledPreview);
                conv.setUpdateTime(now);
                chatConversationMapper.updateById(conv);
            }
        }

        if (broadcaster != null && msg.getConversationId() != null) {
            broadcaster.broadcastToActiveMembers(
                    msg.getConversationId(),
                    ChatWsFrame.of("MSG_RECALLED", msg.getConversationId(), Map.of(
                            "msgId", msg.getId(),
                            "recalledByName", "平台管理员",
                            "recalledAt", now.toString(),
                            "wasEssence", wasEssence,
                            "isLastMsg", isLastMsg,
                            "lastMsgPreview", isLastMsg ? recalledPreview : "",
                            "moderated", true
                    )),
                    null);
            if (wasEssence) {
                broadcaster.broadcastToActiveMembers(
                        msg.getConversationId(),
                        ChatWsFrame.of("CONV_UPDATED", msg.getConversationId(), Map.of("reason", "ESSENCE_CHANGED")),
                        null);
            }
        }
    }

    private void evictReviewCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : new String[]{
                RedisCacheConfig.REVIEWS_PUBLIC_RECENT,
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL,
                COACHES_PUBLIC_RANKINGS_CACHE
        }) {
            try {
                Cache cache = cacheManager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            } catch (RuntimeException ex) {
                log.warn("moderation_cache_evict_failed cache={} errorType={}", name, ex.getClass().getSimpleName());
            }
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

    private Map<Long, String> loadUserNames(List<BizContentReport> records) {
        if (userMapper == null || records.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (BizContentReport r : records) {
            if (r.getReporterUserId() != null) ids.add(r.getReporterUserId());
            if (r.getHandlerUserId() != null) ids.add(r.getHandlerUserId());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = userMapper.selectBatchIds(ids);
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

    private Map<Long, String> loadSchoolNames(List<BizContentReport> records) {
        if (schoolMapper == null || records.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (BizContentReport r : records) {
            if (r.getTargetSchoolId() != null) ids.add(r.getTargetSchoolId());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<SysSchool> schools = schoolMapper.selectBatchIds(ids);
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

    private static String buildReviewSnapshot(BizReview review) {
        if (review.getContent() != null && !review.getContent().isBlank()) {
            return review.getContent().trim();
        }
        return "（星级评价：驾校 " + review.getSchoolStars() + " 星 / 教练 " + review.getCoachStars() + " 星）";
    }

    private static String normalizeDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择处置结论（RESOLVED_HIDDEN 或 REJECTED）");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (STATUS_RESOLVED_HIDDEN.equals(upper) || "HIDE".equals(upper) || "APPROVE_HIDE".equals(upper)) {
            return STATUS_RESOLVED_HIDDEN;
        }
        if (STATUS_REJECTED.equals(upper) || "REJECT".equals(upper)) {
            return STATUS_REJECTED;
        }
        throw new BusinessException(400, "不支持的举报处置结论：" + raw);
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

    @Data
    public static class CreateContentReportRequest {
        @NotBlank(message = "举报目标类型不能为空")
        private String targetType;
        @NotNull(message = "举报目标 ID 不能为空")
        private Long targetId;
        private String reasonCode;
        private String detail;
    }

    @Data
    public static class HandleContentReportRequest {
        @JsonAlias({"status", "action"})
        private String decision;
        @JsonAlias({"remark"})
        private String handleRemark;
    }

    @Data
    public static class ContentReportVO {
        private Long id;
        private Long reporterUserId;
        private String reporterName;
        private String targetType;
        private Long targetId;
        private Long targetSchoolId;
        private String schoolName;
        private String reasonCode;
        private String detail;
        private String contentSnapshot;
        private String status;
        private Long handlerUserId;
        private String handlerName;
        private String handleRemark;
        private LocalDateTime handledAt;
        private LocalDateTime createTime;

        public static ContentReportVO from(
                BizContentReport r, String reporterName, String handlerName, String schoolName) {
            ContentReportVO vo = new ContentReportVO();
            vo.setId(r.getId());
            vo.setReporterUserId(r.getReporterUserId());
            vo.setReporterName(reporterName);
            vo.setTargetType(r.getTargetType());
            vo.setTargetId(r.getTargetId());
            vo.setTargetSchoolId(r.getTargetSchoolId());
            vo.setSchoolName(schoolName);
            vo.setReasonCode(r.getReasonCode());
            vo.setDetail(r.getDetail());
            vo.setContentSnapshot(r.getContentSnapshot());
            vo.setStatus(r.getStatus());
            vo.setHandlerUserId(r.getHandlerUserId());
            vo.setHandlerName(handlerName);
            vo.setHandleRemark(r.getHandleRemark());
            vo.setHandledAt(r.getHandledAt());
            vo.setCreateTime(r.getCreateTime());
            return vo;
        }
    }
}
