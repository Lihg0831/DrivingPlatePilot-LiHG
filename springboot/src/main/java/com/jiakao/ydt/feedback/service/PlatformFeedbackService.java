package com.jiakao.ydt.feedback.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.dto.FeedbackCategoryCatalog;
import com.jiakao.ydt.feedback.dto.FeedbackCreateRequest;
import com.jiakao.ydt.feedback.dto.FeedbackDetailVO;
import com.jiakao.ydt.feedback.dto.FeedbackReplyRequest;
import com.jiakao.ydt.feedback.dto.FeedbackReplyVO;
import com.jiakao.ydt.feedback.dto.FeedbackSummaryVO;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedbackReply;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackReplyMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformFeedbackService {

    public static final String STATUS_SUBMITTED = "SUBMITTED";
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_REPLIED = "REPLIED";
    public static final String STATUS_RESOLVED = "RESOLVED";

    private static final Set<String> VALID_URGENCIES = Set.of("INFO", "NORMAL", "URGENT");
    private static final Set<String> VALID_ADMIN_STATUSES = Set.of(STATUS_IN_PROGRESS, STATUS_REPLIED, STATUS_RESOLVED);

    private final BizPlatformFeedbackMapper feedbackMapper;
    private final BizPlatformFeedbackReplyMapper replyMapper;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final AlertNotificationService alertService;
    private final ChatRealtimeBroadcaster broadcaster;
    private final ObjectMapper objectMapper;

    @Transactional(rollbackFor = Exception.class)
    public FeedbackDetailVO submit(SecurityUser su, FeedbackCreateRequest req) {
        if (su == null || Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员、教练或驾校账号可提交平台个人化反馈");
        }
        if (req == null || req.title() == null || req.title().trim().isEmpty()
                || req.content() == null || req.content().trim().isEmpty()) {
            throw new BusinessException(400, "反馈标题与正文不能为空");
        }
        String role = su.getRoleCode();
        String category = req.category() == null ? "" : req.category().trim().toUpperCase(Locale.ROOT);
        if (!FeedbackCategoryCatalog.isValidForRole(role, category)) {
            throw new BusinessException(400, "不支持当前角色的反馈分类：" + category);
        }
        String urgency = req.urgency() == null || req.urgency().isBlank()
                ? "NORMAL" : req.urgency().trim().toUpperCase(Locale.ROOT);
        if (!VALID_URGENCIES.contains(urgency)) {
            throw new BusinessException(400, "无效的紧急程度");
        }
        String title = req.title().trim();
        String content = req.content().trim();
        if (title.codePointCount(0, title.length()) > 100) {
            throw new BusinessException(400, "反馈标题不能超过 100 字");
        }
        if (content.codePointCount(0, content.length()) > 1000) {
            throw new BusinessException(400, "反馈正文不能超过 1000 字");
        }

        SysUser submitter = userMapper.selectById(su.getId());
        String submitterName = ChatPermissionService.resolveDisplayName(submitter);
        Map<String, Object> snapshot = buildRedactedContextSnapshot(su, submitterName);
        Long schoolId = snapshot.get("schoolId") instanceof Number n ? n.longValue() : su.getSchoolId();

        LocalDateTime now = LocalDateTime.now();
        BizPlatformFeedback entity = new BizPlatformFeedback();
        entity.setSubmitterUserId(su.getId());
        entity.setSubmitterRole(role);
        entity.setSchoolId(schoolId);
        entity.setCategory(category);
        entity.setUrgency(urgency);
        entity.setTitle(title);
        entity.setContent(content);
        entity.setContextSnapshotJson(toJson(snapshot));
        entity.setStatus(STATUS_SUBMITTED);
        entity.setUnreadByAdmin(1);
        entity.setUnreadBySubmitter(0);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        feedbackMapper.insert(entity);

        notifyAdminsNewOrUpdated(entity, submitterName, false);
        return toDetailVO(entity, submitterName, List.of());
    }

    public Page<FeedbackSummaryVO> listMyFeedbacks(SecurityUser su, long current, long size) {
        if (su == null || Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "请使用管理员反馈收件箱接口");
        }
        Page<BizPlatformFeedback> page = feedbackMapper.selectPage(
                new Page<>(Math.max(1L, current), Math.max(1L, Math.min(50L, size))),
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .eq(BizPlatformFeedback::getSubmitterUserId, su.getId())
                        .orderByDesc(BizPlatformFeedback::getUpdateTime)
                        .orderByDesc(BizPlatformFeedback::getId));
        return mapSummaryPage(page, false);
    }

    public Page<FeedbackSummaryVO> listAdminInbox(
            SecurityUser su, String roleFilter, String category, String urgency, String status, long current, long size) {
        if (su == null || !Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅管理员可查看平台反馈收件箱");
        }
        LambdaQueryWrapper<BizPlatformFeedback> q = new LambdaQueryWrapper<>();
        if (roleFilter != null && !roleFilter.isBlank() && !"ALL".equalsIgnoreCase(roleFilter)) {
            q.eq(BizPlatformFeedback::getSubmitterRole, roleFilter.trim().toUpperCase(Locale.ROOT));
        }
        if (category != null && !category.isBlank() && !"ALL".equalsIgnoreCase(category)) {
            q.eq(BizPlatformFeedback::getCategory, category.trim().toUpperCase(Locale.ROOT));
        }
        if (urgency != null && !urgency.isBlank() && !"ALL".equalsIgnoreCase(urgency)) {
            q.eq(BizPlatformFeedback::getUrgency, urgency.trim().toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            q.eq(BizPlatformFeedback::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizPlatformFeedback::getUnreadByAdmin)
                .orderByDesc(BizPlatformFeedback::getUpdateTime)
                .orderByDesc(BizPlatformFeedback::getId);
        Page<BizPlatformFeedback> page = feedbackMapper.selectPage(
                new Page<>(Math.max(1L, current), Math.max(1L, Math.min(50L, size))), q);
        return mapSummaryPage(page, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public FeedbackDetailVO getDetail(SecurityUser su, Long feedbackId) {
        BizPlatformFeedback fb = requireAuthorizedFeedback(su, feedbackId);
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        boolean dirty = false;
        if (isAdmin && fb.getUnreadByAdmin() != null && fb.getUnreadByAdmin() == 1) {
            fb.setUnreadByAdmin(0);
            dirty = true;
        } else if (!isAdmin && fb.getUnreadBySubmitter() != null && fb.getUnreadBySubmitter() == 1) {
            fb.setUnreadBySubmitter(0);
            dirty = true;
        }
        if (dirty) {
            feedbackMapper.updateById(fb);
        }
        List<BizPlatformFeedbackReply> replies = replyMapper.selectList(new LambdaQueryWrapper<BizPlatformFeedbackReply>()
                .eq(BizPlatformFeedbackReply::getFeedbackId, feedbackId)
                .orderByAsc(BizPlatformFeedbackReply::getId));
        SysUser submitter = userMapper.selectById(fb.getSubmitterUserId());
        return toDetailVO(fb, ChatPermissionService.resolveDisplayName(submitter), replies);
    }

    @Transactional(rollbackFor = Exception.class)
    public FeedbackDetailVO addReply(SecurityUser su, Long feedbackId, FeedbackReplyRequest req) {
        if (req == null || req.content() == null || req.content().trim().isEmpty()) {
            throw new BusinessException(400, "回复内容不能为空");
        }
        String content = req.content().trim();
        if (content.codePointCount(0, content.length()) > 1000) {
            throw new BusinessException(400, "回复内容不能超过 1000 字");
        }
        BizPlatformFeedback fb = requireAuthorizedFeedback(su, feedbackId);
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        LocalDateTime now = LocalDateTime.now();

        String nextStatus;
        if (isAdmin) {
            String desired = req.targetStatus() == null || req.targetStatus().isBlank()
                    ? STATUS_REPLIED : req.targetStatus().trim().toUpperCase(Locale.ROOT);
            if (!VALID_ADMIN_STATUSES.contains(desired)) {
                throw new BusinessException(400, "无效的目标状态：" + desired);
            }
            nextStatus = desired;
            fb.setUnreadByAdmin(0);
            fb.setUnreadBySubmitter(1);
            if (STATUS_RESOLVED.equals(nextStatus)) {
                fb.setResolvedAt(now);
            }
        } else {
            // Submitter follow-up reopens to IN_PROGRESS
            nextStatus = STATUS_IN_PROGRESS;
            fb.setUnreadBySubmitter(0);
            fb.setUnreadByAdmin(1);
            fb.setResolvedAt(null);
        }

        SysUser sender = userMapper.selectById(su.getId());
        String senderName = isAdmin ? "平台管理员" : ChatPermissionService.resolveDisplayName(sender);

        BizPlatformFeedbackReply reply = new BizPlatformFeedbackReply();
        reply.setFeedbackId(feedbackId);
        reply.setSenderUserId(su.getId());
        reply.setSenderRole(su.getRoleCode());
        reply.setSenderNameSnapshot(senderName);
        reply.setContent(content);
        reply.setStatusAfter(nextStatus);
        reply.setCreateTime(now);
        replyMapper.insert(reply);

        String preview = ChatMessageService.truncateCodePoints(content.replaceAll("\\s+", " "), 80);
        fb.setStatus(nextStatus);
        fb.setLatestReplyPreview(preview);
        fb.setLatestReplyAt(now);
        fb.setUpdateTime(now);
        feedbackMapper.updateById(fb);

        if (isAdmin) {
            notifySubmitterOfficialReply(fb, su.getId(), preview);
        } else {
            notifyAdminsNewOrUpdated(fb, senderName, true);
        }

        List<BizPlatformFeedbackReply> allReplies = replyMapper.selectList(new LambdaQueryWrapper<BizPlatformFeedbackReply>()
                .eq(BizPlatformFeedbackReply::getFeedbackId, feedbackId)
                .orderByAsc(BizPlatformFeedbackReply::getId));
        SysUser submitter = userMapper.selectById(fb.getSubmitterUserId());
        return toDetailVO(fb, ChatPermissionService.resolveDisplayName(submitter), allReplies);
    }

    @Transactional(rollbackFor = Exception.class)
    public FeedbackDetailVO resolve(SecurityUser su, Long feedbackId) {
        BizPlatformFeedback fb = requireAuthorizedFeedback(su, feedbackId);
        LocalDateTime now = LocalDateTime.now();
        fb.setStatus(STATUS_RESOLVED);
        fb.setResolvedAt(now);
        fb.setUpdateTime(now);
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        if (isAdmin) {
            fb.setUnreadByAdmin(0);
            fb.setUnreadBySubmitter(1);
        } else {
            fb.setUnreadBySubmitter(0);
        }
        feedbackMapper.updateById(fb);
        if (isAdmin) {
            notifySubmitterOfficialReply(fb, su.getId(), "平台已将您的反馈标记为「已解决」");
        }
        List<BizPlatformFeedbackReply> replies = replyMapper.selectList(new LambdaQueryWrapper<BizPlatformFeedbackReply>()
                .eq(BizPlatformFeedbackReply::getFeedbackId, feedbackId)
                .orderByAsc(BizPlatformFeedbackReply::getId));
        SysUser submitter = userMapper.selectById(fb.getSubmitterUserId());
        return toDetailVO(fb, ChatPermissionService.resolveDisplayName(submitter), replies);
    }

    public long unreadCount(SecurityUser su) {
        if (su == null) return 0L;
        if (Roles.ADMIN.equals(su.getRoleCode())) {
            Long cnt = feedbackMapper.selectCount(new LambdaQueryWrapper<BizPlatformFeedback>()
                    .eq(BizPlatformFeedback::getUnreadByAdmin, 1));
            return cnt == null ? 0L : cnt;
        }
        Long cnt = feedbackMapper.selectCount(new LambdaQueryWrapper<BizPlatformFeedback>()
                .eq(BizPlatformFeedback::getSubmitterUserId, su.getId())
                .eq(BizPlatformFeedback::getUnreadBySubmitter, 1));
        return cnt == null ? 0L : cnt;
    }

    private void notifyAdminsNewOrUpdated(BizPlatformFeedback fb, String submitterName, boolean followUp) {
        List<SysUser> admins = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getRoleCode, Roles.ADMIN)
                .eq(SysUser::getStatus, 1));
        String severity = "URGENT".equals(fb.getUrgency()) ? AlertNotificationService.SEVERITY_HIGH : AlertNotificationService.SEVERITY_INFO;
        String actionPath = "/app/messages?tab=feedback&feedbackId=" + fb.getId();
        String alertTitle = (followUp ? "[反馈补充] " : "[平台反馈] ") + fb.getTitle();
        String alertBody = submitterName + "（" + roleLabel(fb.getSubmitterRole()) + "）："
                + ChatMessageService.truncateCodePoints(followUp && fb.getLatestReplyPreview() != null
                ? fb.getLatestReplyPreview() : fb.getContent(), 100);
        for (SysUser admin : admins) {
            try {
                alertService.publishPlatformFeedbackAlert(
                        admin.getId(), Roles.ADMIN, fb.getSubmitterUserId(), fb.getSubmitterRole(),
                        fb.getSchoolId(), alertTitle, alertBody, actionPath, severity);
            } catch (RuntimeException ex) {
                log.warn("feedback_alert_admin_failed adminId={} err={}", admin.getId(), ex.getMessage());
            }
            broadcaster.sendToIdentity("USER:" + admin.getId(), ChatWsFrame.of("FEEDBACK_NOTIFY", null, Map.of(
                    "feedbackId", fb.getId(),
                    "title", fb.getTitle(),
                    "status", fb.getStatus(),
                    "urgency", fb.getUrgency(),
                    "preview", alertBody
            )));
        }
    }

    private void notifySubmitterOfficialReply(BizPlatformFeedback fb, Long adminUserId, String preview) {
        String actionPath = "/app/messages?tab=feedback&feedbackId=" + fb.getId();
        String title = "[平台官方回复] " + fb.getTitle();
        try {
            alertService.publishPlatformFeedbackAlert(
                    fb.getSubmitterUserId(), fb.getSubmitterRole(), adminUserId, Roles.ADMIN,
                    fb.getSchoolId(), title, preview, actionPath, AlertNotificationService.SEVERITY_INFO);
        } catch (RuntimeException ex) {
            log.warn("feedback_alert_submitter_failed userId={} err={}", fb.getSubmitterUserId(), ex.getMessage());
        }
        broadcaster.sendToIdentity("USER:" + fb.getSubmitterUserId(), ChatWsFrame.of("FEEDBACK_NOTIFY", null, Map.of(
                "feedbackId", fb.getId(),
                "title", fb.getTitle(),
                "status", fb.getStatus(),
                "preview", preview
        )));
    }

    private BizPlatformFeedback requireAuthorizedFeedback(SecurityUser su, Long feedbackId) {
        if (su == null || feedbackId == null) {
            throw new BusinessException(401, "请先登录");
        }
        BizPlatformFeedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) {
            throw new BusinessException(404, "反馈记录不存在");
        }
        if (!Roles.ADMIN.equals(su.getRoleCode()) && !Objects.equals(fb.getSubmitterUserId(), su.getId())) {
            throw new BusinessException(403, "无权查看或操作他人的反馈记录");
        }
        return fb;
    }

    private Map<String, Object> buildRedactedContextSnapshot(SecurityUser su, String submitterName) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("roleLabel", roleLabel(su.getRoleCode()));
        snap.put("displayName", submitterName);
        if (Roles.STUDENT.equals(su.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, su.getId()));
            if (st != null) {
                snap.put("learningStage", st.getLearningStage());
                snap.put("hasCoach", st.getCoachId() != null);
                if (st.getSchoolId() != null) {
                    snap.put("schoolId", st.getSchoolId());
                    SysSchool s = schoolMapper.selectById(st.getSchoolId());
                    snap.put("schoolName", ChatPermissionService.schoolShortName(s));
                }
            }
        } else if (Roles.COACH.equals(su.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, su.getId()));
            if (c != null) {
                snap.put("specialty", c.getSpecialty() == null ? "" : c.getSpecialty());
                if (c.getSchoolId() != null) {
                    snap.put("schoolId", c.getSchoolId());
                    SysSchool s = schoolMapper.selectById(c.getSchoolId());
                    snap.put("schoolName", ChatPermissionService.schoolShortName(s));
                }
                Long activeStudents = studentMapper.selectCount(new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getCoachId, c.getId())
                        .lt(SysStudent::getLearningStage, 5));
                snap.put("activeStudentCount", activeStudents == null ? 0 : activeStudents);
            }
        } else if (Roles.SCHOOL.equals(su.getRoleCode())) {
            SysSchool s = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getUserId, su.getId()));
            if (s != null) {
                snap.put("schoolId", s.getId());
                snap.put("schoolName", ChatPermissionService.schoolShortName(s));
                snap.put("city", s.getCity() == null ? "" : s.getCity());
            }
        }
        return snap;
    }

    private Page<FeedbackSummaryVO> mapSummaryPage(Page<BizPlatformFeedback> src, boolean adminView) {
        Page<FeedbackSummaryVO> out = new Page<>(src.getCurrent(), src.getSize(), src.getTotal());
        List<FeedbackSummaryVO> records = src.getRecords().stream().map(fb -> {
            SysUser u = userMapper.selectById(fb.getSubmitterUserId());
            boolean unread = adminView
                    ? (fb.getUnreadByAdmin() != null && fb.getUnreadByAdmin() == 1)
                    : (fb.getUnreadBySubmitter() != null && fb.getUnreadBySubmitter() == 1);
            return new FeedbackSummaryVO(
                    fb.getId(), fb.getSubmitterUserId(), ChatPermissionService.resolveDisplayName(u),
                    fb.getSubmitterRole(), fb.getSchoolId(), fb.getCategory(),
                    FeedbackCategoryCatalog.labelOf(fb.getSubmitterRole(), fb.getCategory()),
                    fb.getUrgency(), fb.getTitle(),
                    ChatMessageService.truncateCodePoints(fb.getContent(), 90),
                    parseJsonMap(fb.getContextSnapshotJson()),
                    fb.getStatus(), unread, fb.getLatestReplyPreview(), fb.getLatestReplyAt(),
                    fb.getResolvedAt(), fb.getCreateTime(), fb.getUpdateTime()
            );
        }).toList();
        out.setRecords(records);
        return out;
    }

    private FeedbackDetailVO toDetailVO(BizPlatformFeedback fb, String submitterName, List<BizPlatformFeedbackReply> replies) {
        List<FeedbackReplyVO> replyVOs = replies.stream().map(r -> new FeedbackReplyVO(
                r.getId(), r.getFeedbackId(), r.getSenderUserId(), r.getSenderRole(),
                r.getSenderNameSnapshot(), r.getContent(), r.getStatusAfter(), r.getCreateTime()
        )).toList();
        return new FeedbackDetailVO(
                fb.getId(), fb.getSubmitterUserId(), submitterName, fb.getSubmitterRole(),
                fb.getSchoolId(), fb.getCategory(),
                FeedbackCategoryCatalog.labelOf(fb.getSubmitterRole(), fb.getCategory()),
                fb.getUrgency(), fb.getTitle(), fb.getContent(),
                parseJsonMap(fb.getContextSnapshotJson()),
                fb.getStatus(), fb.getLatestReplyPreview(), fb.getLatestReplyAt(),
                fb.getResolvedAt(), fb.getCreateTime(), fb.getUpdateTime(), replyVOs
        );
    }

    private static String roleLabel(String role) {
        if (role == null) return "用户";
        return switch (role) {
            case Roles.STUDENT -> "学员";
            case Roles.COACH -> "教练";
            case Roles.SCHOOL -> "驾校";
            case Roles.ADMIN -> "管理员";
            default -> role;
        };
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
