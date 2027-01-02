package com.jiakao.ydt.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.dto.AlertPreferenceRequest;
import com.jiakao.ydt.alert.dto.AlertRemindRequest;
import com.jiakao.ydt.alert.dto.AlertUnreadCountVO;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.entity.SysAlertPreference;
import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.alert.mapper.SysAlertPreferenceMapper;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.realtime.RealtimeFanout;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;

/**
 * 站内实时预警与督促提醒核心服务（方案 A：混合双轨）。
 */
@Slf4j
@Service
public class AlertNotificationService {

    public static final String TYPE_MONITOR_ALERT = "MONITOR_ALERT";
    public static final String TYPE_ACTION_REMINDER = "ACTION_REMINDER";
    public static final String TYPE_PLATFORM_FEEDBACK = "PLATFORM_FEEDBACK";

    public static final String STATUS_UNREAD = "UNREAD";
    public static final String STATUS_READ = "READ";
    public static final String STATUS_HANDLED = "HANDLED";

    public static final String SEVERITY_HIGH = "HIGH";
    public static final String SEVERITY_MEDIUM = "MEDIUM";
    public static final String SEVERITY_INFO = "INFO";

    private final BizAlertNotificationMapper notificationMapper;
    private final SysAlertPreferenceMapper preferenceMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final AlertSseHub sseHub;
    private final AlertProperties alertProperties;
    private final RealtimeFanout realtimeFanout;

    @Autowired
    public AlertNotificationService(
            BizAlertNotificationMapper notificationMapper,
            SysAlertPreferenceMapper preferenceMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            AlertSseHub sseHub,
            AlertProperties alertProperties,
            ObjectProvider<RealtimeFanout> realtimeFanoutProvider) {
        this(
                notificationMapper,
                preferenceMapper,
                coachMapper,
                studentMapper,
                userMapper,
                sseHub,
                alertProperties,
                realtimeFanoutProvider == null ? null : realtimeFanoutProvider.getIfAvailable());
    }

    public AlertNotificationService(
            BizAlertNotificationMapper notificationMapper,
            SysAlertPreferenceMapper preferenceMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            AlertSseHub sseHub,
            AlertProperties alertProperties) {
        this(notificationMapper, preferenceMapper, coachMapper, studentMapper, userMapper,
                sseHub, alertProperties, (RealtimeFanout) null);
    }

    public AlertNotificationService(
            BizAlertNotificationMapper notificationMapper,
            SysAlertPreferenceMapper preferenceMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            AlertSseHub sseHub,
            AlertProperties alertProperties,
            RealtimeFanout realtimeFanout) {
        this.notificationMapper = Objects.requireNonNull(notificationMapper, "notificationMapper");
        this.preferenceMapper = Objects.requireNonNull(preferenceMapper, "preferenceMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.sseHub = Objects.requireNonNull(sseHub, "sseHub");
        this.alertProperties = Objects.requireNonNull(alertProperties, "alertProperties");
        this.realtimeFanout = realtimeFanout;
    }

    public record SystemAlertCommand(
            Long schoolId,
            Long recipientUserId,
            String recipientRole,
            String ruleCode,
            String severity,
            String targetType,
            Long targetId,
            String targetName,
            String title,
            String content,
            String actionPath,
            String dedupKey,
            Long autoForwardUserId,
            String autoForwardRole,
            String autoForwardTitle,
            String autoForwardContent,
            String autoForwardActionPath) {
    }

    public Page<BizAlertNotification> pageMyAlerts(
            SecurityUser su, String status, String alertType, long current, long size) {
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(50L, size));
        LambdaQueryWrapper<BizAlertNotification> q = new LambdaQueryWrapper<BizAlertNotification>()
                .eq(BizAlertNotification::getRecipientUserId, su.getId());
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizAlertNotification::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (alertType != null && !alertType.isBlank() && !"ALL".equalsIgnoreCase(alertType.trim())) {
            q.eq(BizAlertNotification::getAlertType, alertType.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizAlertNotification::getCreateTime).orderByDesc(BizAlertNotification::getId);
        return notificationMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
    }

    public AlertUnreadCountVO unreadCount(SecurityUser su) {
        long total = safeLong(notificationMapper.selectCount(new LambdaQueryWrapper<BizAlertNotification>()
                .eq(BizAlertNotification::getRecipientUserId, su.getId())
                .eq(BizAlertNotification::getStatus, STATUS_UNREAD)));
        long high = safeLong(notificationMapper.selectCount(new LambdaQueryWrapper<BizAlertNotification>()
                .eq(BizAlertNotification::getRecipientUserId, su.getId())
                .eq(BizAlertNotification::getStatus, STATUS_UNREAD)
                .eq(BizAlertNotification::getSeverity, SEVERITY_HIGH)));
        return new AlertUnreadCountVO(total, high);
    }

    @Transactional(rollbackFor = Exception.class)
    public void markRead(SecurityUser su, Long id) {
        if (id == null) {
            throw new BusinessException(400, "通知编号不能为空");
        }
        BizAlertNotification existing = notificationMapper.selectById(id);
        if (existing == null || !Objects.equals(existing.getRecipientUserId(), su.getId())) {
            throw new BusinessException(404, "通知不存在或无权操作");
        }
        if (STATUS_UNREAD.equals(existing.getStatus())) {
            existing.setStatus(STATUS_READ);
            existing.setReadTime(LocalDateTime.now());
            notificationMapper.updateById(existing);
            pushUnreadRefresh(su);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void markAllRead(SecurityUser su) {
        LocalDateTime now = LocalDateTime.now();
        notificationMapper.update(null, new LambdaUpdateWrapper<BizAlertNotification>()
                .eq(BizAlertNotification::getRecipientUserId, su.getId())
                .eq(BizAlertNotification::getStatus, STATUS_UNREAD)
                .set(BizAlertNotification::getStatus, STATUS_READ)
                .set(BizAlertNotification::getReadTime, now));
        publishUnread(su.getId(), 0L, 0L);
    }

    public SysAlertPreference getPreferences(SecurityUser su) {
        assertCanConfigureAlerts(su);
        SysAlertPreference pref = preferenceMapper.selectById(su.getId());
        if (pref != null) {
            return pref;
        }
        SysAlertPreference def = new SysAlertPreference();
        def.setUserId(su.getId());
        def.setRoleCode(su.getRoleCode());
        def.setAutoForwardEnabled(0);
        def.setCooldownHours(defaultCooldownHours());
        return def;
    }

    @Transactional(rollbackFor = Exception.class)
    public SysAlertPreference updatePreferences(SecurityUser su, AlertPreferenceRequest req) {
        assertCanConfigureAlerts(su);
        int cooldown = req.getCooldownHours() == null ? defaultCooldownHours() : req.getCooldownHours();
        if (cooldown < 1 || cooldown > 168) {
            throw new BusinessException(400, "冷却时长必须在 1 到 168 小时之间");
        }
        SysAlertPreference existing = preferenceMapper.selectById(su.getId());
        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            SysAlertPreference created = new SysAlertPreference();
            created.setUserId(su.getId());
            created.setRoleCode(su.getRoleCode());
            created.setAutoForwardEnabled(Boolean.TRUE.equals(req.getAutoForwardEnabled()) ? 1 : 0);
            created.setCooldownHours(cooldown);
            created.setUpdateTime(now);
            preferenceMapper.insert(created);
            return created;
        }
        existing.setRoleCode(su.getRoleCode());
        existing.setAutoForwardEnabled(Boolean.TRUE.equals(req.getAutoForwardEnabled()) ? 1 : 0);
        existing.setCooldownHours(cooldown);
        existing.setUpdateTime(now);
        preferenceMapper.updateById(existing);
        return existing;
    }

    /**
     * 方案 A 轨道 2（人工一键发送提醒）：严格校验组织/师徒归属 + 10 分钟防刷屏 + 内容脱敏 + 实时 SSE 推送。
     */
    @Transactional(rollbackFor = Exception.class)
    public BizAlertNotification sendManualReminder(SecurityUser su, AlertRemindRequest req) {
        if (su == null || su.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        String roleCode = su.getRoleCode() == null ? "" : su.getRoleCode().trim().toUpperCase(Locale.ROOT);
        String targetType = req.getTargetType() == null ? "" : req.getTargetType().trim().toUpperCase(Locale.ROOT);

        Long schoolId;
        Long recipientUserId;
        String recipientRole;
        String targetName;
        String actionPath;

        if (Roles.SCHOOL.equals(roleCode)) {
            if (!"COACH".equals(targetType)) {
                throw new BusinessException(403, "驾校端仅可向本校教练发送提醒");
            }
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "驾校账号未绑定组织范围");
            }
            SysCoach targetCoach = coachMapper.selectById(req.getTargetId());
            if (targetCoach == null || !Objects.equals(targetCoach.getSchoolId(), su.getSchoolId())) {
                throw new BusinessException(403, "仅可提醒本校在册教练");
            }
            if (targetCoach.getUserId() == null) {
                throw new BusinessException(400, "该教练未关联登录账号，无法发送站内提醒");
            }
            schoolId = su.getSchoolId();
            recipientUserId = targetCoach.getUserId();
            recipientRole = Roles.COACH;
            targetName = resolveDisplayName(targetCoach.getUserId(), "教练");
            actionPath = "/app/intelligent-assistant";
        } else if (Roles.COACH.equals(roleCode)) {
            if (!"STUDENT".equals(targetType)) {
                throw new BusinessException(403, "教练端仅可向名下学员发送提醒");
            }
            SysCoach myCoach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, su.getId()));
            if (myCoach == null || myCoach.getSchoolId() == null) {
                throw new BusinessException(403, "教练档案或归属驾校不可用");
            }
            SysStudent targetStudent = studentMapper.selectById(req.getTargetId());
            if (targetStudent == null
                    || !Objects.equals(targetStudent.getCoachId(), myCoach.getId())
                    || !Objects.equals(targetStudent.getSchoolId(), myCoach.getSchoolId())) {
                throw new BusinessException(403, "仅可提醒本人名下同校学员");
            }
            if (targetStudent.getUserId() == null) {
                throw new BusinessException(400, "该学员未关联登录账号，无法发送站内提醒");
            }
            schoolId = myCoach.getSchoolId();
            recipientUserId = targetStudent.getUserId();
            recipientRole = Roles.STUDENT;
            targetName = resolveDisplayName(targetStudent.getUserId(), "学员");
            actionPath = "/app/my-driving";
        } else {
            throw new BusinessException(403, "当前角色无权发送督促提醒");
        }

        int throttleMinutes = Math.max(1, alertProperties.getManualRemindThrottleMinutes());
        LocalDateTime now = LocalDateTime.now();
        long recent = notificationMapper.countRecentManualReminders(
                su.getId(), recipientUserId, now.minusMinutes(throttleMinutes));
        if (recent > 0) {
            throw new BusinessException(429, throttleMinutes + " 分钟内已向该对象发送过提醒，请稍后再试");
        }

        String safeTitle = sanitize(req.getTitle(), 128);
        String safeContent = sanitize(req.getContent(), 512);
        if (safeTitle.isEmpty() || safeContent.isEmpty()) {
            throw new BusinessException(400, "提醒标题和内容不能为空");
        }

        BizAlertNotification reminder = new BizAlertNotification();
        reminder.setSchoolId(schoolId);
        reminder.setRecipientUserId(recipientUserId);
        reminder.setRecipientRole(recipientRole);
        reminder.setSenderUserId(su.getId());
        reminder.setSenderRole(roleCode);
        reminder.setAlertType(TYPE_ACTION_REMINDER);
        reminder.setRuleCode(req.getRuleCode() == null || req.getRuleCode().isBlank()
                ? "MANUAL_REMINDER" : sanitize(req.getRuleCode(), 64));
        reminder.setSeverity(SEVERITY_INFO);
        reminder.setTargetType(targetType);
        reminder.setTargetId(req.getTargetId());
        reminder.setTargetName(sanitize(targetName, 64));
        reminder.setTitle(safeTitle);
        reminder.setContent(safeContent);
        reminder.setActionPath(actionPath);
        reminder.setStatus(STATUS_UNREAD);
        reminder.setCreateTime(now);
        notificationMapper.insert(reminder);

        if (req.getSourceAlertId() != null) {
            BizAlertNotification source = notificationMapper.selectById(req.getSourceAlertId());
            if (source != null && Objects.equals(source.getRecipientUserId(), su.getId())) {
                source.setStatus(STATUS_HANDLED);
                if (source.getReadTime() == null) {
                    source.setReadTime(now);
                }
                notificationMapper.updateById(source);
                pushUnreadRefresh(su);
            }
        }

        publishAlert(recipientUserId, reminder);
        return reminder;
    }

    /**
     * 方案 A 轨道 1（系统实时预警）+ 可选轨道 2（高危自动直发）。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean emitSystemAlert(SystemAlertCommand cmd) {
        if (cmd == null || cmd.recipientUserId() == null || !alertProperties.isEnabled()) {
            return false;
        }
        SysAlertPreference pref = preferenceMapper.selectById(cmd.recipientUserId());
        int cooldownHours = (pref != null && pref.getCooldownHours() != null && pref.getCooldownHours() >= 1)
                ? pref.getCooldownHours()
                : defaultCooldownHours();
        boolean autoForward = pref != null && Integer.valueOf(1).equals(pref.getAutoForwardEnabled());

        LocalDateTime now = LocalDateTime.now();
        String dedupKey = sanitize(cmd.dedupKey(), 128);
        if (!dedupKey.isEmpty()
                && (notificationMapper.countUnreadByDedupKey(dedupKey) > 0
                || notificationMapper.countRecentByDedupKey(dedupKey, now.minusHours(cooldownHours)) > 0)) {
            return false;
        }

        BizAlertNotification alert = new BizAlertNotification();
        alert.setSchoolId(cmd.schoolId());
        alert.setRecipientUserId(cmd.recipientUserId());
        alert.setRecipientRole(cmd.recipientRole());
        alert.setSenderUserId(null);
        alert.setSenderRole("SYSTEM");
        alert.setAlertType(TYPE_MONITOR_ALERT);
        alert.setRuleCode(sanitize(cmd.ruleCode(), 64));
        alert.setSeverity(normalizeSeverity(cmd.severity()));
        alert.setTargetType(cmd.targetType());
        alert.setTargetId(cmd.targetId());
        alert.setTargetName(sanitize(cmd.targetName(), 64));
        alert.setTitle(sanitize(cmd.title(), 128));
        alert.setContent(sanitize(cmd.content(), 512));
        alert.setActionPath(cmd.actionPath());
        alert.setDedupKey(dedupKey.isEmpty() ? null : dedupKey);
        alert.setStatus(STATUS_UNREAD);
        alert.setCreateTime(now);
        notificationMapper.insert(alert);
        publishAlert(cmd.recipientUserId(), alert);

        if (autoForward
                && SEVERITY_HIGH.equals(alert.getSeverity())
                && cmd.autoForwardUserId() != null
                && cmd.autoForwardTitle() != null && !cmd.autoForwardTitle().isBlank()
                && cmd.autoForwardContent() != null && !cmd.autoForwardContent().isBlank()) {
            String fwdDedup = sanitize("AUTO_FWD:" + dedupKey, 128);
            if (fwdDedup.isEmpty()
                    || (notificationMapper.countUnreadByDedupKey(fwdDedup) == 0
                    && notificationMapper.countRecentByDedupKey(fwdDedup, now.minusHours(cooldownHours)) == 0)) {
                BizAlertNotification fwd = new BizAlertNotification();
                fwd.setSchoolId(cmd.schoolId());
                fwd.setRecipientUserId(cmd.autoForwardUserId());
                fwd.setRecipientRole(cmd.autoForwardRole());
                fwd.setSenderUserId(null);
                fwd.setSenderRole("SYSTEM");
                fwd.setAlertType(TYPE_ACTION_REMINDER);
                fwd.setRuleCode(sanitize(cmd.ruleCode(), 64));
                fwd.setSeverity(SEVERITY_HIGH);
                fwd.setTargetType(cmd.targetType());
                fwd.setTargetId(cmd.targetId());
                fwd.setTargetName(sanitize(cmd.targetName(), 64));
                fwd.setTitle(sanitize(cmd.autoForwardTitle(), 128));
                fwd.setContent(sanitize(cmd.autoForwardContent(), 512));
                fwd.setActionPath(cmd.autoForwardActionPath());
                fwd.setDedupKey(fwdDedup.isEmpty() ? null : fwdDedup);
                fwd.setStatus(STATUS_UNREAD);
                fwd.setCreateTime(now);
                notificationMapper.insert(fwd);
                publishAlert(cmd.autoForwardUserId(), fwd);
            }
        }
        return true;
    }

    /**
     * 平台个人化反馈双向通知入库与 SSE 实时推送（支持 ADMIN 与三类提交角色）。
     */
    @Transactional(rollbackFor = Exception.class)
    public BizAlertNotification publishPlatformFeedbackAlert(
            Long recipientUserId,
            String recipientRole,
            Long senderUserId,
            String senderRole,
            Long schoolId,
            String title,
            String content,
            String actionPath,
            String severity) {
        if (recipientUserId == null || recipientUserId <= 0) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        BizAlertNotification n = new BizAlertNotification();
        n.setSchoolId(schoolId);
        n.setRecipientUserId(recipientUserId);
        n.setRecipientRole(recipientRole == null ? Roles.ADMIN : recipientRole);
        n.setSenderUserId(senderUserId);
        n.setSenderRole(senderRole == null ? "SYSTEM" : senderRole);
        n.setAlertType(TYPE_PLATFORM_FEEDBACK);
        n.setRuleCode("PLATFORM_FEEDBACK");
        n.setSeverity(normalizeSeverity(severity));
        n.setTitle(sanitize(title, 128));
        n.setContent(sanitize(content, 512));
        n.setActionPath(actionPath);
        n.setStatus(STATUS_UNREAD);
        n.setCreateTime(now);
        notificationMapper.insert(n);
        publishAlert(recipientUserId, n);
        return n;
    }

    private void pushUnreadRefresh(SecurityUser su) {
        AlertUnreadCountVO vo = unreadCount(su);
        publishUnread(su.getId(), vo.unreadCount(), vo.highUnreadCount());
    }

    private void publishAlert(Long recipientUserId, BizAlertNotification notification) {
        if (realtimeFanout != null) {
            realtimeFanout.publishAlertNew(recipientUserId, notification);
        } else {
            sseHub.publishAlert(recipientUserId, notification);
        }
    }

    private void publishUnread(Long recipientUserId, long unreadCount, long highUnreadCount) {
        if (realtimeFanout != null) {
            realtimeFanout.publishAlertUnread(recipientUserId, unreadCount, highUnreadCount);
        } else {
            sseHub.publishUnreadCount(recipientUserId, unreadCount, highUnreadCount);
        }
    }

    private String resolveDisplayName(Long userId, String fallback) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            return fallback;
        }
        if (user.getNickname() != null && !user.getNickname().isBlank()) {
            return user.getNickname().trim();
        }
        return user.getUsername() != null && !user.getUsername().isBlank() ? user.getUsername().trim() : fallback;
    }

    private void assertCanConfigureAlerts(SecurityUser su) {
        if (su == null || su.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (!Roles.SCHOOL.equals(su.getRoleCode()) && !Roles.COACH.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅驾校与教练账号可配置实时提醒偏好");
        }
    }

    private int defaultCooldownHours() {
        return Math.max(1, Math.min(168, alertProperties.getDefaultCooldownHours()));
    }

    private static String normalizeSeverity(String raw) {
        if (raw == null) {
            return SEVERITY_MEDIUM;
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if (SEVERITY_HIGH.equals(u) || SEVERITY_MEDIUM.equals(u) || SEVERITY_INFO.equals(u)) {
            return u;
        }
        return SEVERITY_MEDIUM;
    }

    private static long safeLong(Long v) {
        return v == null ? 0L : v;
    }

    public static String sanitize(String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        if (redacted.codePointCount(0, redacted.length()) <= maxCodePoints) {
            return redacted;
        }
        return redacted.substring(0, redacted.offsetByCodePoints(0, maxCodePoints));
    }
}
