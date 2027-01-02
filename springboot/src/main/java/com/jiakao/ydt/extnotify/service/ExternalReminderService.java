package com.jiakao.ydt.extnotify.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.extnotify.channel.DevLogExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.EmailExternalNotifyChannel;
import com.jiakao.ydt.extnotify.channel.WebhookExternalNotifyChannel;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefRequest;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderScanSummaryVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderTestResultVO;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderLog;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderPref;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderLogMapper;
import com.jiakao.ydt.extnotify.mapper.BizExternalReminderPrefMapper;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyChannel;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 站外邮件 / Webhook 日程提醒核心服务：订阅偏好治理、手动测试（含安全降级）与 24h 考前 / 2h 约前幂等扫描。
 */
@Slf4j
@Service
public class ExternalReminderService {

    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter APPT_DEDUP_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final DateTimeFormatter DISPLAY_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern CN_MOBILE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final int MAX_EMAIL_LENGTH = 128;
    private static final int MAX_SECRET_LENGTH = 256;

    private final BizExternalReminderPrefMapper prefMapper;
    private final BizExternalReminderLogMapper logMapper;
    private final BizExamRegistrationMapper registrationMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final EmailExternalNotifyChannel emailChannel;
    private final WebhookExternalNotifyChannel webhookChannel;
    private final DevLogExternalNotifyChannel devLogChannel;
    private final Map<String, ExternalNotifyChannel> channelRegistry;
    private final WebhookUrlValidator webhookUrlValidator;
    private final PiiCryptoService piiCryptoService;
    private final ExternalReminderProperties properties;
    private final PublicRateLimitGuard publicRateLimitGuard;
    private final Clock clock;

    @Autowired
    public ExternalReminderService(
            BizExternalReminderPrefMapper prefMapper,
            BizExternalReminderLogMapper logMapper,
            BizExamRegistrationMapper registrationMapper,
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            EmailExternalNotifyChannel emailChannel,
            WebhookExternalNotifyChannel webhookChannel,
            DevLogExternalNotifyChannel devLogChannel,
            ObjectProvider<List<ExternalNotifyChannel>> channelsProvider,
            WebhookUrlValidator webhookUrlValidator,
            PiiCryptoService piiCryptoService,
            ExternalReminderProperties properties,
            PublicRateLimitGuard publicRateLimitGuard) {
        this(
                prefMapper, logMapper, registrationMapper, appointmentMapper, studentMapper, userMapper,
                emailChannel, webhookChannel, devLogChannel,
                channelsProvider == null ? List.of() : channelsProvider.getIfAvailable(List::of),
                webhookUrlValidator, piiCryptoService,
                properties, publicRateLimitGuard, Clock.system(SHANGHAI_ZONE));
    }

    /** Backwards-compatible 14-arg constructor for existing unit tests. */
    public ExternalReminderService(
            BizExternalReminderPrefMapper prefMapper,
            BizExternalReminderLogMapper logMapper,
            BizExamRegistrationMapper registrationMapper,
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            EmailExternalNotifyChannel emailChannel,
            WebhookExternalNotifyChannel webhookChannel,
            DevLogExternalNotifyChannel devLogChannel,
            WebhookUrlValidator webhookUrlValidator,
            PiiCryptoService piiCryptoService,
            ExternalReminderProperties properties,
            PublicRateLimitGuard publicRateLimitGuard,
            @Nullable Clock clock) {
        this(
                prefMapper, logMapper, registrationMapper, appointmentMapper, studentMapper, userMapper,
                emailChannel, webhookChannel, devLogChannel, List.of(),
                webhookUrlValidator, piiCryptoService, properties, publicRateLimitGuard, clock);
    }

    public ExternalReminderService(
            BizExternalReminderPrefMapper prefMapper,
            BizExternalReminderLogMapper logMapper,
            BizExamRegistrationMapper registrationMapper,
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            EmailExternalNotifyChannel emailChannel,
            WebhookExternalNotifyChannel webhookChannel,
            DevLogExternalNotifyChannel devLogChannel,
            @Nullable List<ExternalNotifyChannel> extraChannels,
            WebhookUrlValidator webhookUrlValidator,
            PiiCryptoService piiCryptoService,
            ExternalReminderProperties properties,
            PublicRateLimitGuard publicRateLimitGuard,
            @Nullable Clock clock) {
        this.prefMapper = Objects.requireNonNull(prefMapper, "prefMapper");
        this.logMapper = Objects.requireNonNull(logMapper, "logMapper");
        this.registrationMapper = Objects.requireNonNull(registrationMapper, "registrationMapper");
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.emailChannel = Objects.requireNonNull(emailChannel, "emailChannel");
        this.webhookChannel = Objects.requireNonNull(webhookChannel, "webhookChannel");
        this.devLogChannel = Objects.requireNonNull(devLogChannel, "devLogChannel");
        Map<String, ExternalNotifyChannel> registry = new LinkedHashMap<>();
        registry.put(EmailExternalNotifyChannel.CHANNEL_TYPE, emailChannel);
        registry.put(WebhookExternalNotifyChannel.CHANNEL_TYPE, webhookChannel);
        registry.put(DevLogExternalNotifyChannel.CHANNEL_TYPE, devLogChannel);
        if (extraChannels != null) {
            for (ExternalNotifyChannel ch : extraChannels) {
                if (ch != null && ch.channelType() != null) {
                    registry.putIfAbsent(ch.channelType().trim().toUpperCase(Locale.ROOT), ch);
                }
            }
        }
        this.channelRegistry = Map.copyOf(registry);
        this.webhookUrlValidator = Objects.requireNonNull(webhookUrlValidator, "webhookUrlValidator");
        this.piiCryptoService = Objects.requireNonNull(piiCryptoService, "piiCryptoService");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.publicRateLimitGuard = Objects.requireNonNull(publicRateLimitGuard, "publicRateLimitGuard");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    public ExternalReminderPrefVO getPreferences(SecurityUser user) {
        BizExternalReminderPref pref = prefMapper.selectOne(
                new LambdaQueryWrapper<BizExternalReminderPref>()
                        .eq(BizExternalReminderPref::getUserId, user.getId()));
        return toPrefVO(pref);
    }

    @Transactional(rollbackFor = Exception.class)
    public ExternalReminderPrefVO updatePreferences(SecurityUser user, ExternalReminderPrefRequest req) {
        if (req == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        BizExternalReminderPref existing = prefMapper.selectOne(
                new LambdaQueryWrapper<BizExternalReminderPref>()
                        .eq(BizExternalReminderPref::getUserId, user.getId()));
        boolean isNew = existing == null;
        BizExternalReminderPref entity = isNew ? new BizExternalReminderPref() : existing;
        if (isNew) {
            entity.setUserId(user.getId());
            entity.setEmailEnabled(1);
            entity.setWebhookEnabled(0);
            entity.setSmsEnabled(0);
            entity.setRemindExam24h(1);
            entity.setRemindAppt2h(1);
        }

        if (req.getEmailEnabled() != null) {
            entity.setEmailEnabled(Boolean.TRUE.equals(req.getEmailEnabled()) ? 1 : 0);
        }
        if (req.getSmsEnabled() != null) {
            entity.setSmsEnabled(Boolean.TRUE.equals(req.getSmsEnabled()) ? 1 : 0);
        }
        if (req.getRemindExam24h() != null) {
            entity.setRemindExam24h(Boolean.TRUE.equals(req.getRemindExam24h()) ? 1 : 0);
        }
        if (req.getRemindAppt2h() != null) {
            entity.setRemindAppt2h(Boolean.TRUE.equals(req.getRemindAppt2h()) ? 1 : 0);
        }
        if (req.getEmailAddress() != null) {
            String trimmedEmail = req.getEmailAddress().trim();
            if (trimmedEmail.isEmpty()) {
                entity.setEmailAddress(null);
            } else {
                if (trimmedEmail.length() > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matcher(trimmedEmail).matches()) {
                    throw new BusinessException(400, "接收邮箱格式不正确");
                }
                entity.setEmailAddress(trimmedEmail);
            }
        }
        if (req.getWebhookUrl() != null) {
            String trimmedUrl = req.getWebhookUrl().trim();
            if (trimmedUrl.isEmpty()) {
                entity.setWebhookUrl(null);
            } else {
                entity.setWebhookUrl(webhookUrlValidator.validateAndNormalize(trimmedUrl));
            }
        }
        if (req.getWebhookEnabled() != null) {
            entity.setWebhookEnabled(Boolean.TRUE.equals(req.getWebhookEnabled()) ? 1 : 0);
        }
        if (Integer.valueOf(1).equals(entity.getWebhookEnabled()) && !hasText(entity.getWebhookUrl())) {
            throw new BusinessException(400, "启用 Webhook 提醒前请先配置合法的 HTTPS Webhook 地址");
        }

        if (Boolean.TRUE.equals(req.getClearWebhookSecret())) {
            entity.setWebhookSecretCipher(null);
        } else if (req.getWebhookSecret() != null && !req.getWebhookSecret().isBlank()) {
            String rawSecret = req.getWebhookSecret().trim();
            if (rawSecret.length() > MAX_SECRET_LENGTH) {
                throw new BusinessException(400, "Webhook 签名密钥长度不能超过 256 个字符");
            }
            String cipher = piiCryptoService.encryptSecret(rawSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);
            entity.setWebhookSecretCipher(cipher);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        entity.setUpdateTime(now);
        if (isNew) {
            entity.setCreateTime(now);
            prefMapper.insert(entity);
        } else {
            prefMapper.updateById(entity);
        }
        return toPrefVO(entity);
    }

    public Page<BizExternalReminderLog> listLogs(SecurityUser user, long current, long size) {
        if (current < 1 || size < 1 || size > 100) {
            throw new BusinessException(400, "分页参数必须满足 current>=1 且 size 在 1 到 100 之间");
        }
        LambdaQueryWrapper<BizExternalReminderLog> query = new LambdaQueryWrapper<>();
        if (!Roles.ADMIN.equals(user.getRoleCode())) {
            query.eq(BizExternalReminderLog::getUserId, user.getId());
        }
        query.orderByDesc(BizExternalReminderLog::getSentAt)
                .orderByDesc(BizExternalReminderLog::getId);
        return logMapper.selectPage(new Page<>(current, size), query);
    }

    public ExternalReminderTestResultVO sendTestReminder(SecurityUser user) {
        publicRateLimitGuard.checkExternalReminderTest(user.getId());
        BizExternalReminderPref pref = prefMapper.selectOne(
                new LambdaQueryWrapper<BizExternalReminderPref>()
                        .eq(BizExternalReminderPref::getUserId, user.getId()));
        SysUser sysUser = userMapper.selectById(user.getId());

        boolean emailEnabled = isTrue(pref == null ? null : pref.getEmailEnabled(), true);
        boolean webhookEnabled = isTrue(pref == null ? null : pref.getWebhookEnabled(), false);
        boolean smsEnabled = isTrue(pref == null ? null : pref.getSmsEnabled(), false);
        String effectiveEmail = resolveEffectiveEmail(pref, sysUser);
        String effectivePhone = resolveEffectivePhone(sysUser);
        String webhookUrl = pref != null ? blankToNull(pref.getWebhookUrl()) : null;
        String webhookSecretCipher = pref != null ? blankToNull(pref.getWebhookSecretCipher()) : null;
        ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");

        LocalDateTime now = LocalDateTime.now(clock);
        String title = "站外日程提醒连通性测试";
        String content = "这是一条来自「驾考直通车」的测试提醒，用于验证考前 24h 与约车前 2h 站外通道配置是否正常。";

        List<ExternalNotifyResult> results = new ArrayList<>();
        boolean attemptedReal = false;

        if (emailEnabled && effectiveEmail != null && emailChannel.isReady()) {
            attemptedReal = true;
            ExternalNotifyResult res = emailChannel.send(new ExternalNotifyMessage(
                    user.getId(), "TEST", 0L, effectiveEmail, null, title, content, now, "/app/exam-reg"));
            recordLog(user.getId(), "TEST", 0L, buildTestDedupKey(user.getId(), "EMAIL"), res, now);
            results.add(res);
        }

        if (webhookEnabled && webhookUrl != null) {
            attemptedReal = true;
            ExternalNotifyResult res = webhookChannel.send(new ExternalNotifyMessage(
                    user.getId(), "TEST", 0L, webhookUrl, webhookSecretCipher, title, content, now, "/app/exam-reg"));
            recordLog(user.getId(), "TEST", 0L, buildTestDedupKey(user.getId(), "WEBHOOK"), res, now);
            results.add(res);
        }

        if (smsEnabled && effectivePhone != null && smsChannel != null
                && (smsChannel.isReady() || properties.isAllowDevFallback())) {
            attemptedReal = true;
            ExternalNotifyResult res = smsChannel.send(new ExternalNotifyMessage(
                    user.getId(), "TEST", 0L, effectivePhone, null, title, content, now, "/app/exam-reg"));
            recordLog(user.getId(), "TEST", 0L, buildTestDedupKey(user.getId(), "SMS"), res, now);
            results.add(res);
        }

        if (!attemptedReal) {
            if (devLogChannel.isReady()) {
                String fallbackTarget = effectiveEmail != null ? effectiveEmail : (webhookUrl != null ? webhookUrl : "dev-console");
                ExternalNotifyResult res = devLogChannel.send(new ExternalNotifyMessage(
                        user.getId(), "TEST", 0L, fallbackTarget, null, title, content, now, "/app/exam-reg"));
                recordLog(user.getId(), "TEST", 0L, buildTestDedupKey(user.getId(), "DEV_LOG"), res, now);
                results.add(res);
                return new ExternalReminderTestResultVO(
                        ExternalNotifyStatus.DEGRADED_DEV_LOG.name(),
                        "当前未配置真实 SMTP 发信账号或已启用的 Webhook，已自动走开发日志降级模拟投递（零报错）",
                        toDeliveryItems(results));
            }
            throw new BusinessException(400, "当前未配置可用的站外通知通道，请先配置邮箱 SMTP 或启用 Webhook");
        }

        long sentCount = results.stream().filter(r -> r.status() == ExternalNotifyStatus.SENT).count();
        long degradedCount = results.stream().filter(r -> r.status() == ExternalNotifyStatus.DEGRADED_DEV_LOG).count();
        long failedCount = results.stream().filter(r -> r.status() == ExternalNotifyStatus.FAILED).count();
        String overallStatus;
        String overallMessage;
        if (sentCount > 0 && failedCount == 0) {
            overallStatus = ExternalNotifyStatus.SENT.name();
            overallMessage = "站外测试提醒投递成功";
        } else if (sentCount > 0) {
            overallStatus = ExternalNotifyStatus.SENT.name();
            overallMessage = "部分站外提醒通道投递成功，部分通道失败，请查看明细";
        } else if (degradedCount > 0 && failedCount == 0) {
            overallStatus = ExternalNotifyStatus.DEGRADED_DEV_LOG.name();
            overallMessage = "当前未配置真实短信/邮件密钥，已自动走开发日志降级模拟投递（零报错）";
        } else {
            overallStatus = ExternalNotifyStatus.FAILED.name();
            String firstErr = results.stream()
                    .map(ExternalNotifyResult::message)
                    .filter(ExternalReminderService::hasText)
                    .findFirst()
                    .orElse("投递失败");
            overallMessage = "站外测试提醒投递失败：" + firstErr;
        }
        return new ExternalReminderTestResultVO(overallStatus, overallMessage, toDeliveryItems(results));
    }

    /**
     * 扫描未来 24h 内已过审考试与未来 2h 内待练约车，按通道和业务时间键幂等防重发送（单条失败隔离）。
     */
    public ExternalReminderScanSummaryVO scanAndDispatch(boolean manual) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        LocalDate tomorrow = today.plusDays(1);
        LocalDateTime examWindowEnd = now.plusHours(24);
        LocalDateTime apptWindowEnd = now.plusHours(2);

        int examCandidates = 0;
        int examSent = 0;
        int apptCandidates = 0;
        int apptSent = 0;
        int skipped = 0;
        int failed = 0;

        // 1. 扫描 24h 考前窗口（考试日当天 09:00-10:30 Asia/Shanghai）
        List<BizExamRegistration> exams = registrationMapper.selectList(
                new LambdaQueryWrapper<BizExamRegistration>()
                        .eq(BizExamRegistration::getStatus, "APPROVED")
                        .ge(BizExamRegistration::getExamDate, today)
                        .le(BizExamRegistration::getExamDate, tomorrow));
        if (exams != null) {
            for (BizExamRegistration reg : exams) {
                try {
                    if (reg == null || reg.getId() == null || reg.getStudentId() == null || reg.getExamDate() == null) {
                        continue;
                    }
                    LocalDateTime examStart = reg.getExamDate().atTime(9, 0);
                    if (!examStart.isAfter(now) || examStart.isAfter(examWindowEnd)) {
                        continue;
                    }
                    examCandidates++;

                    SysStudent student = studentMapper.selectById(reg.getStudentId());
                    if (isInactiveStudent(student)) {
                        skipped++;
                        continue;
                    }
                    SysUser user = userMapper.selectById(student.getUserId());
                    if (isDisabledUser(user)) {
                        skipped++;
                        continue;
                    }
                    BizExternalReminderPref pref = loadUserPref(user.getId());
                    if (!isTrue(pref == null ? null : pref.getRemindExam24h(), true)) {
                        skipped++;
                        continue;
                    }

                    DispatchTargets targets = resolveActiveDispatchTargets(pref, user);
                    if (targets.isEmpty()) {
                        skipped++;
                        continue;
                    }

                    String subjectLabel = resolveExamSubjectLabel(reg.getExamSubject());
                    String title = subjectLabel + "开考前 24 小时提醒";
                    String content = "您的" + subjectLabel + "将于 " + examStart.format(DISPLAY_TIME_FMT)
                            + " 开始，请携带身份证件提前到场候考。";

                    if (targets.email() != null) {
                        String dedupKey = "EXAM_24H:" + reg.getId() + ":" + reg.getExamDate() + ":" + EmailExternalNotifyChannel.CHANNEL_TYPE;
                        if (dedupExists(dedupKey)) {
                            skipped++;
                        } else {
                            ExternalNotifyResult res = emailChannel.send(new ExternalNotifyMessage(
                                    user.getId(), "EXAM_24H", reg.getId(), targets.email(), null,
                                    title, content, examStart, "/app/exam-reg"));
                            recordLog(user.getId(), "EXAM_24H", reg.getId(), dedupKey, res, now);
                            if (res.status() == ExternalNotifyStatus.SENT) {
                                examSent++;
                            } else {
                                failed++;
                            }
                        }
                    }

                    if (targets.webhookUrl() != null) {
                        String dedupKey = "EXAM_24H:" + reg.getId() + ":" + reg.getExamDate() + ":" + WebhookExternalNotifyChannel.CHANNEL_TYPE;
                        if (dedupExists(dedupKey)) {
                            skipped++;
                        } else {
                            ExternalNotifyResult res = webhookChannel.send(new ExternalNotifyMessage(
                                    user.getId(), "EXAM_24H", reg.getId(), targets.webhookUrl(), targets.webhookSecretCipher(),
                                    title, content, examStart, "/app/exam-reg"));
                            recordLog(user.getId(), "EXAM_24H", reg.getId(), dedupKey, res, now);
                            if (res.status() == ExternalNotifyStatus.SENT) {
                                examSent++;
                            } else {
                                failed++;
                            }
                        }
                    }

                    if (targets.phone() != null) {
                        ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");
                        if (smsChannel != null) {
                            String dedupKey = "EXAM_24H:" + reg.getId() + ":" + reg.getExamDate() + ":SMS";
                            if (dedupExists(dedupKey)) {
                                skipped++;
                            } else {
                                ExternalNotifyResult res = smsChannel.send(new ExternalNotifyMessage(
                                        user.getId(), "EXAM_24H", reg.getId(), targets.phone(), null,
                                        title, content, examStart, "/app/exam-reg"));
                                recordLog(user.getId(), "EXAM_24H", reg.getId(), dedupKey, res, now);
                                if (res.status() == ExternalNotifyStatus.SENT || res.status() == ExternalNotifyStatus.DEGRADED_DEV_LOG) {
                                    examSent++;
                                } else {
                                    failed++;
                                }
                            }
                        }
                    }
                } catch (Throwable ex) {
                    failed++;
                    log.warn("external_reminder_exam_item_failed regId={} manual={} errorType={}",
                            reg != null ? reg.getId() : null, manual, ex.getClass().getSimpleName());
                }
            }
        }

        // 2. 扫描 2h 约车前窗口
        List<BizAppointment> appts = appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getStatus, "BOOKED")
                        .gt(BizAppointment::getAppointmentTime, now)
                        .le(BizAppointment::getAppointmentTime, apptWindowEnd));
        if (appts != null) {
            for (BizAppointment appt : appts) {
                try {
                    if (appt == null || appt.getId() == null || appt.getStudentId() == null || appt.getAppointmentTime() == null) {
                        continue;
                    }
                    LocalDateTime apptTime = appt.getAppointmentTime();
                    if (!apptTime.isAfter(now) || apptTime.isAfter(apptWindowEnd)) {
                        continue;
                    }
                    apptCandidates++;

                    SysStudent student = studentMapper.selectById(appt.getStudentId());
                    if (isInactiveStudent(student)) {
                        skipped++;
                        continue;
                    }
                    SysUser user = userMapper.selectById(student.getUserId());
                    if (isDisabledUser(user)) {
                        skipped++;
                        continue;
                    }
                    BizExternalReminderPref pref = loadUserPref(user.getId());
                    if (!isTrue(pref == null ? null : pref.getRemindAppt2h(), true)) {
                        skipped++;
                        continue;
                    }

                    DispatchTargets targets = resolveActiveDispatchTargets(pref, user);
                    if (targets.isEmpty()) {
                        skipped++;
                        continue;
                    }

                    String apptTimeKey = apptTime.atZone(SHANGHAI_ZONE).format(APPT_DEDUP_FMT);
                    String subjectLabel = resolveAppointmentSubjectLabel(appt.getSubjectType());
                    String title = subjectLabel + "开始前 2 小时提醒";
                    String content = "您预约的" + subjectLabel + "将于 " + apptTime.format(DISPLAY_TIME_FMT)
                            + " 开始，请提前安排出行。";

                    if (targets.email() != null) {
                        String dedupKey = "APPT_2H:" + appt.getId() + ":" + apptTimeKey + ":" + EmailExternalNotifyChannel.CHANNEL_TYPE;
                        if (dedupExists(dedupKey)) {
                            skipped++;
                        } else {
                            ExternalNotifyResult res = emailChannel.send(new ExternalNotifyMessage(
                                    user.getId(), "APPT_2H", appt.getId(), targets.email(), null,
                                    title, content, apptTime, "/app/appointments"));
                            recordLog(user.getId(), "APPT_2H", appt.getId(), dedupKey, res, now);
                            if (res.status() == ExternalNotifyStatus.SENT) {
                                apptSent++;
                            } else {
                                failed++;
                            }
                        }
                    }

                    if (targets.webhookUrl() != null) {
                        String dedupKey = "APPT_2H:" + appt.getId() + ":" + apptTimeKey + ":" + WebhookExternalNotifyChannel.CHANNEL_TYPE;
                        if (dedupExists(dedupKey)) {
                            skipped++;
                        } else {
                            ExternalNotifyResult res = webhookChannel.send(new ExternalNotifyMessage(
                                    user.getId(), "APPT_2H", appt.getId(), targets.webhookUrl(), targets.webhookSecretCipher(),
                                    title, content, apptTime, "/app/appointments"));
                            recordLog(user.getId(), "APPT_2H", appt.getId(), dedupKey, res, now);
                            if (res.status() == ExternalNotifyStatus.SENT) {
                                apptSent++;
                            } else {
                                failed++;
                            }
                        }
                    }

                    if (targets.phone() != null) {
                        ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");
                        if (smsChannel != null) {
                            String dedupKey = "APPT_2H:" + appt.getId() + ":" + apptTimeKey + ":SMS";
                            if (dedupExists(dedupKey)) {
                                skipped++;
                            } else {
                                ExternalNotifyResult res = smsChannel.send(new ExternalNotifyMessage(
                                        user.getId(), "APPT_2H", appt.getId(), targets.phone(), null,
                                        title, content, apptTime, "/app/appointments"));
                                recordLog(user.getId(), "APPT_2H", appt.getId(), dedupKey, res, now);
                                if (res.status() == ExternalNotifyStatus.SENT || res.status() == ExternalNotifyStatus.DEGRADED_DEV_LOG) {
                                    apptSent++;
                                } else {
                                    failed++;
                                }
                            }
                        }
                    }
                } catch (Throwable ex) {
                    failed++;
                    log.warn("external_reminder_appt_item_failed apptId={} manual={} errorType={}",
                            appt != null ? appt.getId() : null, manual, ex.getClass().getSimpleName());
                }
            }
        }

        return new ExternalReminderScanSummaryVO(
                examCandidates, examSent, apptCandidates, apptSent, skipped, failed, now);
    }

    /**
     * 事件驱动实时站外通知（报名成功 / 预约确认等），按用户偏好与幂等键安全分发且失败不抛出异常。
     */
    public void dispatchEventNotification(
            Long userId,
            String reminderType,
            Long targetId,
            String dedupSuffix,
            String title,
            String content,
            @Nullable LocalDateTime targetTime,
            String actionPath) {
        if (userId == null) {
            return;
        }
        SysUser user = userMapper.selectById(userId);
        if (isDisabledUser(user)) {
            return;
        }
        BizExternalReminderPref pref = loadUserPref(userId);
        DispatchTargets targets = resolveActiveDispatchTargets(pref, user);
        if (targets.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        long safeTargetId = targetId == null ? 0L : targetId;
        String suffix = hasText(dedupSuffix) ? dedupSuffix.trim() : "1";

        if (targets.phone() != null) {
            ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");
            if (smsChannel != null) {
                String dedupKey = reminderType + ":" + safeTargetId + ":" + suffix + ":SMS";
                if (!dedupExists(dedupKey)) {
                    ExternalNotifyResult res = smsChannel.send(new ExternalNotifyMessage(
                            userId, reminderType, safeTargetId, targets.phone(), null,
                            title, content, targetTime != null ? targetTime : now, actionPath));
                    recordLog(userId, reminderType, safeTargetId, dedupKey, res, now);
                }
            }
        }
        if (targets.email() != null) {
            String dedupKey = reminderType + ":" + safeTargetId + ":" + suffix + ":" + EmailExternalNotifyChannel.CHANNEL_TYPE;
            if (!dedupExists(dedupKey)) {
                ExternalNotifyResult res = emailChannel.send(new ExternalNotifyMessage(
                        userId, reminderType, safeTargetId, targets.email(), null,
                        title, content, targetTime != null ? targetTime : now, actionPath));
                recordLog(userId, reminderType, safeTargetId, dedupKey, res, now);
            }
        }
        if (targets.webhookUrl() != null) {
            String dedupKey = reminderType + ":" + safeTargetId + ":" + suffix + ":" + WebhookExternalNotifyChannel.CHANNEL_TYPE;
            if (!dedupExists(dedupKey)) {
                ExternalNotifyResult res = webhookChannel.send(new ExternalNotifyMessage(
                        userId, reminderType, safeTargetId, targets.webhookUrl(), targets.webhookSecretCipher(),
                        title, content, targetTime != null ? targetTime : now, actionPath));
                recordLog(userId, reminderType, safeTargetId, dedupKey, res, now);
            }
        }
    }

    private DispatchTargets resolveActiveDispatchTargets(@Nullable BizExternalReminderPref pref, SysUser user) {
        boolean emailEnabled = isTrue(pref == null ? null : pref.getEmailEnabled(), true);
        boolean webhookEnabled = isTrue(pref == null ? null : pref.getWebhookEnabled(), false);
        boolean smsEnabled = isTrue(pref == null ? null : pref.getSmsEnabled(), false);

        String effectiveEmail = null;
        if (emailEnabled && emailChannel.isReady()) {
            effectiveEmail = resolveEffectiveEmail(pref, user);
        }

        String webhookUrl = null;
        String secretCipher = null;
        if (webhookEnabled && pref != null && hasText(pref.getWebhookUrl())) {
            webhookUrl = pref.getWebhookUrl().trim();
            secretCipher = blankToNull(pref.getWebhookSecretCipher());
        }

        String phone = null;
        ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");
        if (smsEnabled && smsChannel != null && (smsChannel.isReady() || properties.isAllowDevFallback())) {
            phone = resolveEffectivePhone(user);
        }
        return new DispatchTargets(effectiveEmail, webhookUrl, secretCipher, phone);
    }

    @Nullable
    private BizExternalReminderPref loadUserPref(Long userId) {
        return prefMapper.selectOne(new LambdaQueryWrapper<BizExternalReminderPref>()
                .eq(BizExternalReminderPref::getUserId, userId));
    }

    private boolean dedupExists(String dedupKey) {
        Long count = logMapper.selectCount(new LambdaQueryWrapper<BizExternalReminderLog>()
                .eq(BizExternalReminderLog::getDedupKey, dedupKey));
        return count != null && count > 0;
    }

    private void recordLog(
            Long userId,
            String reminderType,
            Long targetId,
            String dedupKey,
            ExternalNotifyResult result,
            LocalDateTime sentAt) {
        BizExternalReminderLog entry = new BizExternalReminderLog();
        entry.setUserId(userId);
        entry.setReminderType(reminderType);
        entry.setTargetId(targetId);
        entry.setChannelType(result.channelType());
        entry.setTargetMasked(truncate(result.targetMasked(), 255));
        entry.setDedupKey(truncate(dedupKey, 128));
        entry.setStatus(result.status().name());
        entry.setErrorMessage(result.status() == ExternalNotifyStatus.FAILED
                ? truncate(result.message(), 255)
                : null);
        entry.setSentAt(sentAt);
        try {
            logMapper.insert(entry);
        } catch (DuplicateKeyException ex) {
            log.debug("external_reminder_dedup_conflict dedupKey={}", dedupKey);
        }
    }

    private ExternalReminderPrefVO toPrefVO(@Nullable BizExternalReminderPref pref) {
        ExternalReminderPrefVO vo = new ExternalReminderPrefVO();
        vo.setEmailEnabled(isTrue(pref == null ? null : pref.getEmailEnabled(), true));
        vo.setEmailAddress(pref != null ? blankToNull(pref.getEmailAddress()) : null);
        vo.setWebhookEnabled(isTrue(pref == null ? null : pref.getWebhookEnabled(), false));
        String rawWebhookUrl = pref != null ? blankToNull(pref.getWebhookUrl()) : null;
        vo.setHasWebhookUrl(rawWebhookUrl != null);
        vo.setWebhookUrl(rawWebhookUrl == null ? null : WebhookUrlValidator.maskUrl(rawWebhookUrl));
        vo.setHasWebhookSecret(pref != null && hasText(pref.getWebhookSecretCipher()));
        vo.setSmsEnabled(isTrue(pref == null ? null : pref.getSmsEnabled(), false));
        ExternalNotifyChannel smsChannel = channelRegistry.get("SMS");
        vo.setSmsReady(smsChannel != null && smsChannel.isReady());
        vo.setRemindExam24h(isTrue(pref == null ? null : pref.getRemindExam24h(), true));
        vo.setRemindAppt2h(isTrue(pref == null ? null : pref.getRemindAppt2h(), true));
        vo.setSmtpReady(emailChannel.isReady());
        vo.setAllowDevFallback(properties.isAllowDevFallback());
        vo.setUpdateTime(pref != null ? pref.getUpdateTime() : null);
        return vo;
    }

    private static List<ExternalReminderTestResultVO.ChannelDeliveryItem> toDeliveryItems(
            List<ExternalNotifyResult> results) {
        return results.stream()
                .map(r -> new ExternalReminderTestResultVO.ChannelDeliveryItem(
                        r.channelType(), r.targetMasked(), r.status().name(), r.message()))
                .toList();
    }

    private static String buildTestDedupKey(Long userId, String channelType) {
        return "TEST:" + userId + ":" + System.nanoTime() + ":"
                + UUID.randomUUID().toString().substring(0, 8) + ":" + channelType;
    }

    @Nullable
    private static String resolveEffectiveEmail(@Nullable BizExternalReminderPref pref, @Nullable SysUser user) {
        if (pref != null && isValidEmail(pref.getEmailAddress())) {
            return pref.getEmailAddress().trim();
        }
        if (user != null && isValidEmail(user.getEmail())) {
            return user.getEmail().trim();
        }
        return null;
    }

    private static boolean isValidEmail(@Nullable String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        String trimmed = email.trim();
        return trimmed.length() <= MAX_EMAIL_LENGTH && EMAIL_PATTERN.matcher(trimmed).matches();
    }

    private static boolean isInactiveStudent(@Nullable SysStudent student) {
        return student == null
                || student.getUserId() == null
                || (student.getWithdrawStatus() != null && !student.getWithdrawStatus().isBlank());
    }

    private static boolean isDisabledUser(@Nullable SysUser user) {
        return user == null || !Integer.valueOf(1).equals(user.getStatus());
    }

    private static boolean isTrue(@Nullable Integer flag, boolean defaultVal) {
        return flag == null ? defaultVal : flag == 1;
    }

    private static boolean hasText(@Nullable String s) {
        return s != null && !s.isBlank();
    }

    @Nullable
    private static String blankToNull(@Nullable String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    @Nullable
    private static String truncate(@Nullable String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private static String resolveExamSubjectLabel(@Nullable String examSubject) {
        if (examSubject == null) {
            return "驾考考试";
        }
        return switch (examSubject.trim().toUpperCase(Locale.ROOT)) {
            case "SUBJECT1" -> "科目一";
            case "SUBJECT2" -> "科目二";
            case "SUBJECT3" -> "科目三";
            case "SUBJECT4" -> "科目四";
            default -> "驾考考试";
        };
    }

    private static String resolveAppointmentSubjectLabel(@Nullable String subjectType) {
        if (subjectType == null) {
            return "练车预约";
        }
        return switch (subjectType.trim().toUpperCase(Locale.ROOT)) {
            case "SUBJECT2" -> "科目二练车预约";
            case "SUBJECT3" -> "科目三练车预约";
            default -> "练车预约";
        };
    }

    @Nullable
    private static String resolveEffectivePhone(@Nullable SysUser user) {
        if (user == null || user.getPhone() == null || user.getPhone().isBlank()) {
            return null;
        }
        String cleaned = user.getPhone().trim().replaceAll("[\\s-]+", "");
        if (cleaned.startsWith("+86")) {
            cleaned = cleaned.substring(3);
        } else if (cleaned.startsWith("86") && cleaned.length() == 13) {
            cleaned = cleaned.substring(2);
        }
        return CN_MOBILE_PATTERN.matcher(cleaned).matches() ? cleaned : null;
    }

    private record DispatchTargets(
            @Nullable String email,
            @Nullable String webhookUrl,
            @Nullable String webhookSecretCipher,
            @Nullable String phone) {
        boolean isEmpty() {
            return email == null && webhookUrl == null && phone == null;
        }
    }
}
