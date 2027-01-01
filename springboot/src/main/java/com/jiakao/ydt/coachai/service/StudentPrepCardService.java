package com.jiakao.ydt.coachai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.StudentPortrait;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectMockStats;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.coachai.config.CoachCopilotProperties;
import com.jiakao.ydt.coachai.dto.StudentPrepCardRequest;
import com.jiakao.ydt.coachai.dto.StudentPrepCardVO;
import com.jiakao.ydt.coachai.dto.StudentPrepCardVO.PrepMetrics;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 教练学员抽屉 AI 带教备课卡服务（#7B）。
 *
 * <p>严格校验 {@code COACH} 同校+本人学员归属；复用 {@code CoachStudentDetailCollector.collectSingleStudent}
 * 并追加带 {@code school_id} 过滤的近 5 条培训与近 3 条待练预约；
 * 使用 {@code coachId:studentId} 键 + {@code factFingerprint} 校验的有界进程内 LRU（默认 5 分钟、300 条）
 * 与 30 秒原子强制刷新冷却。</p>
 */
@Service
public class StudentPrepCardService {

    private static final Logger log = LoggerFactory.getLogger(StudentPrepCardService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter APPT_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final List<String> UPCOMING_APPT_STATUSES = List.of("BOOKED", "CHECKED_IN");
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;

    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final CoachStudentDetailCollector detailCollector;
    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final CoachCopilotProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Map<String, PrepCacheEntry> prepCache;
    private final ConcurrentHashMap<String, Instant> refreshCooldowns = new ConcurrentHashMap<>();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public StudentPrepCardService(
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizTrainingMapper trainingMapper,
            BizAppointmentMapper appointmentMapper,
            CoachStudentDetailCollector detailCollector,
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            CoachCopilotProperties properties,
            ObjectMapper objectMapper) {
        this(
                coachMapper,
                studentMapper,
                userMapper,
                trainingMapper,
                appointmentMapper,
                detailCollector,
                agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable(),
                clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public StudentPrepCardService(
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizTrainingMapper trainingMapper,
            BizAppointmentMapper appointmentMapper,
            CoachStudentDetailCollector detailCollector,
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            CoachCopilotProperties properties,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.trainingMapper = Objects.requireNonNull(trainingMapper, "trainingMapper");
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.detailCollector = Objects.requireNonNull(detailCollector, "detailCollector");
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        this.prepCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, PrepCacheEntry> eldest) {
                return size() > StudentPrepCardService.this.properties.boundedMaxPrepCacheEntries();
            }
        };
    }

    public StudentPrepCardVO getPrepCard(
            SecurityUser user,
            Long studentId,
            @Nullable StudentPrepCardRequest request) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.COACH.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(403, "仅教练可查看学员带教备课卡");
        }
        if (studentId == null || studentId <= 0) {
            throw new BusinessException(400, "学员 ID 无效");
        }

        SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getUserId, user.getId())
                .last("LIMIT 1"));
        if (coach == null || coach.getId() == null || coach.getSchoolId() == null) {
            throw new BusinessException(403, "未找到当前教练档案");
        }

        SysStudent student = studentMapper.selectById(studentId);
        if (student == null) {
            throw new BusinessException(404, "学员不存在");
        }
        if (student.getSchoolId() == null
                || !Objects.equals(student.getSchoolId(), coach.getSchoolId())
                || !Objects.equals(student.getCoachId(), coach.getId())) {
            throw new BusinessException(403, "仅可查看本人同校名下学员的带教备课卡");
        }

        LocalDateTime now = nowLocal();
        StudentPortrait portrait = loadPortrait(coach, user.getId(), student, now);
        List<BizTraining> recentTrainings = safeList(trainingMapper.selectList(
                new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getSchoolId, coach.getSchoolId())
                        .eq(BizTraining::getStudentId, studentId)
                        .orderByDesc(BizTraining::getTrainingDate)
                        .orderByDesc(BizTraining::getId)
                        .last("LIMIT 5")));
        List<BizAppointment> upcomingAppointments = safeList(appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getSchoolId, coach.getSchoolId())
                        .eq(BizAppointment::getStudentId, studentId)
                        .in(BizAppointment::getStatus, UPCOMING_APPT_STATUSES)
                        .ge(BizAppointment::getAppointmentTime, now)
                        .orderByAsc(BizAppointment::getAppointmentTime)
                        .last("LIMIT 3")));

        PrepMetrics metrics = buildMetrics(portrait, recentTrainings, upcomingAppointments);
        String fingerprint = computeFactFingerprint(portrait, metrics, recentTrainings, upcomingAppointments);
        String cacheKey = coach.getId() + ":" + studentId;

        if (!properties.isEnabled()) {
            return buildDeterministicCard(portrait, metrics, recentTrainings, upcomingAppointments, now);
        }

        boolean forceRefresh = request != null && request.isForceRefresh();
        Optional<StudentPrepCardVO> cached = getCached(cacheKey, fingerprint);
        if (!forceRefresh && cached.isPresent()) {
            return cached.get().withCacheMetadata(true, 0);
        }
        if (forceRefresh) {
            int remaining = tryAcquireRefreshCooldown(cacheKey);
            if (remaining > 0) {
                if (cached.isPresent()) {
                    return cached.get().withCacheMetadata(true, remaining);
                }
                return buildDeterministicCard(portrait, metrics, recentTrainings, upcomingAppointments, now)
                        .withCacheMetadata(false, remaining);
            }
        }

        StudentPrepCardVO baseline = buildDeterministicCard(portrait, metrics, recentTrainings, upcomingAppointments, now);
        StudentPrepCardVO effective = refineWithLlmIfEnabled(
                user, coach.getSchoolId(), portrait, metrics, recentTrainings, upcomingAppointments, baseline, now);
        putCached(cacheKey, fingerprint, effective);
        return effective;
    }

    private StudentPortrait loadPortrait(SysCoach coach, Long coachUserId, SysStudent student, LocalDateTime now) {
        CoachStudentDetailFacts.Snapshot snapshot = detailCollector.collectSingleStudent(
                coach.getSchoolId(), coach.getId(), coachUserId, student.getId(), 90, now);
        if (snapshot != null && !snapshot.students().isEmpty()) {
            return snapshot.students().get(0);
        }
        String fallbackName = "学员";
        if (student.getUserId() != null) {
            SysUser u = userMapper.selectById(student.getUserId());
            if (u != null) {
                fallbackName = (u.getNickname() != null && !u.getNickname().isBlank()) ? u.getNickname() : u.getUsername();
            }
        }
        int stage = student.getLearningStage() == null ? 1 : student.getLearningStage();
        return new StudentPortrait(
                student.getId(),
                student.getUserId(),
                fallbackName,
                stage,
                student.getEnrollDate(),
                SubjectMockStats.empty(1),
                SubjectMockStats.empty(4),
                List.of(),
                null, 0, 0,
                null, null, null, null,
                null, null,
                0, 0.0, 0, 0,
                0, 0.0, null,
                null, 0, null, null);
    }

    private PrepMetrics buildMetrics(
            StudentPortrait portrait,
            List<BizTraining> recentTrainings,
            List<BizAppointment> upcomingAppointments) {
        BizTraining latest = recentTrainings.isEmpty() ? null : recentTrainings.get(0);
        Integer latestScore = latest != null ? latest.getScore() : null;
        LocalDate latestDate = latest != null && latest.getTrainingDate() != null
                ? latest.getTrainingDate()
                : portrait.lastTrainingDate();
        String latestDateStr = latestDate == null ? null : DATE_FMT.format(latestDate);
        int upcomingCount = Math.max(portrait.upcomingAppointmentCount(), upcomingAppointments.size());
        String recentHoursStr = String.format(Locale.ROOT, "%.1f", portrait.recent14dTrainingHours());

        return new PrepMetrics(
                portrait.subject1Mock().averageScore(),
                portrait.subject1Mock().wrongQuestionCount(),
                portrait.subject4Mock().averageScore(),
                portrait.subject4Mock().wrongQuestionCount(),
                portrait.recent14dTrainingCount(),
                recentHoursStr,
                latestScore,
                latestDateStr,
                upcomingCount,
                portrait.daysSinceLastActivity(),
                portrait.worstRepeatSubject(),
                portrait.worstRepeatFails());
    }

    private StudentPrepCardVO buildDeterministicCard(
            StudentPortrait portrait,
            PrepMetrics metrics,
            List<BizTraining> recentTrainings,
            List<BizAppointment> upcomingAppointments,
            LocalDateTime now) {
        ReadinessAssessment readiness = assessReadiness(portrait, metrics, now.toLocalDate());
        String recSubject = recommendSubject(portrait, upcomingAppointments);
        int recMinutes = recommendMinutes(recSubject, readiness.level(), metrics);

        List<String> todayFocus = new ArrayList<>();
        List<String> cautionPoints = new ArrayList<>();
        List<String> drillSequence = new ArrayList<>();

        if ("SUBJECT2".equals(recSubject)) {
            todayFocus.add("离合半联动稳速控制与后视镜点位精准校准");
            todayFocus.add("倒车入库与侧方停车连续修正（不压角、不漏转向灯）");
            if (metrics.worstRepeatFails() > 0 && "SUBJECT2".equalsIgnoreCase(metrics.worstRepeatSubject())) {
                todayFocus.add("针对既往科目二挂科高频点做专项闭环复训");
            }
            drillSequence.add("10分钟：离合半联动慢车速与直线回正热身");
            drillSequence.add("35分钟：左右倒库与侧方停车连贯点位练习");
            drillSequence.add("25分钟：坡道定点起步、直角转弯与曲线行驶强化");
            drillSequence.add("20分钟：按考场标准完成 2 轮无提示全流程模拟");
        } else if ("SUBJECT3".equals(recSubject)) {
            todayFocus.add("起步前模拟夜间灯光与全路段转向灯满 3 秒观察习惯");
            todayFocus.add("学校区域/人行横道提前点刹减速与直线行驶远视微调");
            todayFocus.add("靠边停车 30cm 边距校准及规范停车熄火流程");
            drillSequence.add("10分钟：绕车检查与模拟夜间灯光 5 题盲测热身");
            drillSequence.add("30分钟：变更车道、超车与加减挡平顺衔接练习");
            drillSequence.add("30分钟：路口礼让、学校区域点刹与直线行驶专项");
            drillSequence.add("20分钟：完整路考模拟线串联与靠边停车复盘");
        } else if ("SUBJECT1".equals(recSubject)) {
            todayFocus.add("集中清零科目一错题本高频错题（重点交规扣分与标志题）");
            todayFocus.add("连续完成 2 次全真模拟考力争稳定 92 分以上");
            drillSequence.add("15分钟：复盘高频错题并归纳易混交通标志");
            drillSequence.add("30分钟：限时完成 1 套科目一全真模拟测试");
            drillSequence.add("15分钟：错因拆解并制定本周正式约考时间节点");
        } else {
            todayFocus.add("强化科目四文明驾驶、应急处置与多选题审题技巧");
            todayFocus.add("结合错题本做 2 轮考前模拟稳住 92 分以上再约考");
            drillSequence.add("15分钟：高频多选题与恶劣天气处置规则梳理");
            drillSequence.add("30分钟：限时完成 1 套科目四模拟并复盘错题");
            drillSequence.add("15分钟：核对正式考场与准考准备事项");
        }

        boolean isFirstPracticalSession = isFirstPracticalSession(portrait, metrics, recentTrainings);
        if (isFirstPracticalSession) {
            cautionPoints.add("该学员刚进入" + CoachStudentDetailFacts.subjectChineseLabel(recSubject)
                    + "首次实操阶段，开场先讲解座椅/后视镜调姿与基础车感建立，循序渐进");
        } else if (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 10) {
            cautionPoints.add("已 " + metrics.daysSinceLastActivity() + " 天未活跃练车，先安排 10 分钟基础脚感热身再进入高压项目");
        }
        if (metrics.latestTrainingScore() != null && metrics.latestTrainingScore() < 80) {
            cautionPoints.add("上次实操评分仅 " + metrics.latestTrainingScore() + " 分，先拆解单一短板动作，避免盲目连练产生挫败感");
        }
        if (metrics.worstRepeatFails() > 0 && metrics.worstRepeatSubject() != null) {
            cautionPoints.add(CoachStudentDetailFacts.subjectChineseLabel(metrics.worstRepeatSubject())
                    + "已有 " + metrics.worstRepeatFails() + " 次未通过记录，需着重缓解考场紧张情绪并复现考场流程");
        }
        if (!recentTrainings.isEmpty()) {
            String latestNote = cleanText(recentTrainings.get(0).getContent());
            if (!latestNote.isEmpty()) {
                cautionPoints.add("衔接上次课评语：" + DocumentRagSnippetLookup.safeUtf16Truncate(latestNote, 64));
            }
        }
        if (cautionPoints.isEmpty()) {
            cautionPoints.add("训练前 5 分钟先确认学员精神状态与座椅/后视镜调姿习惯，保持稳定节奏");
        }

        String headline = buildDeterministicHeadline(portrait, metrics, readiness, recSubject, isFirstPracticalSession);
        String coachScript = buildDeterministicCoachScript(portrait, metrics, recSubject, upcomingAppointments, isFirstPracticalSession);

        return new StudentPrepCardVO(
                portrait.studentId(),
                safeDisplayName(portrait.displayName()),
                portrait.learningStage(),
                portrait.stageLabel(),
                readiness.level(),
                readiness.label(),
                headline,
                metrics,
                recSubject,
                recMinutes,
                todayFocus.subList(0, Math.min(3, todayFocus.size())),
                cautionPoints.subList(0, Math.min(3, cautionPoints.size())),
                drillSequence.subList(0, Math.min(4, drillSequence.size())),
                coachScript,
                StudentPrepCardVO.SOURCE_FALLBACK,
                false,
                0,
                now);
    }

    private StudentPrepCardVO refineWithLlmIfEnabled(
            SecurityUser user,
            Long schoolId,
            StudentPortrait portrait,
            PrepMetrics metrics,
            List<BizTraining> recentTrainings,
            List<BizAppointment> upcomingAppointments,
            StudentPrepCardVO baseline,
            LocalDateTime now) {
        if (!properties.isLlmEnabled()) {
            return baseline;
        }
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.COACH_COPILOT,
                    Roles.COACH,
                    user == null ? null : user.getId(),
                    schoolId,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                return baseline;
            }
        }
        ResolvedClient client = resolveClient(Duration.ofMillis(properties.boundedLlmTimeoutMs()));
        if (client == null) {
            return baseline;
        }
        try {
            List<Message> messages = buildMessages(portrait, metrics, recentTrainings, upcomingAppointments, baseline);
            String raw = callModelWithFallbackOptions(user, schoolId, client, messages);
            return parseLlmOutput(raw, baseline, now).orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("student_prep_card_llm_failed studentId={} errorType={}",
                    portrait.studentId(), ex.getClass().getSimpleName());
            return baseline;
        }
    }

    @Nullable
    private ResolvedClient resolveClient(Duration timeout) {
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseConfig = agentModelResolver.resolve(Roles.COACH);
                if (baseConfig != null) {
                    ResolvedAgentModelConfig routedConfig = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.COACH_COPILOT)
                            : baseConfig;
                    ChatModel chatModel = clientCache.getOrCreate(routedConfig, timeout);
                    if (chatModel != null) {
                        return new ResolvedClient(routedConfig, baseConfig, chatModel);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("student_prep_card_role_model_failed errorType={}, falling back to HOME_CHAT",
                        ex.getClass().getSimpleName());
            }
        }
        if (homeChatModelResolver != null) {
            try {
                HomeChatModelResolver.ResolvedHomeChatClient fallback =
                        homeChatModelResolver.resolveChatModel(timeout);
                if (fallback != null && fallback.chatModel() != null && fallback.config() != null) {
                    ResolvedAgentModelConfig baseConfig = fallback.config();
                    ResolvedAgentModelConfig routedConfig = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.COACH_COPILOT)
                            : baseConfig;
                    boolean routed = !Objects.equals(routedConfig.modelName(), baseConfig.modelName());
                    ChatModel chatModel = (routed && clientCache != null)
                            ? clientCache.getOrCreate(routedConfig, timeout)
                            : fallback.chatModel();
                    return new ResolvedClient(routedConfig, baseConfig, chatModel);
                }
            } catch (RuntimeException ex) {
                log.warn("student_prep_card_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            SecurityUser user,
            Long schoolId,
            ResolvedClient client,
            List<Message> messages) {
        ResolvedAgentModelConfig cfg = client.config();
        boolean dashScopeCompat = cfg.provider() == AgentModelProvider.OPENAI_COMPATIBLE
                && cfg.baseUrl() != null
                && cfg.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");
        ChatOptions structuredOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                cfg.provider(), cfg.modelName(), dashScopeCompat);
        Prompt activePrompt = new Prompt(messages, structuredOpts);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = client.chatModel().call(activePrompt);
        } catch (RuntimeException ex) {
            if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)) {
                ChatOptions plainOpts = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                        cfg.provider(), cfg.modelName());
                activePrompt = new Prompt(messages, plainOpts);
                response = client.chatModel().call(activePrompt);
            } else {
                throw ex;
            }
        }
        if (finopsUsageService != null) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    Roles.COACH,
                    user == null ? null : user.getId(),
                    schoolId,
                    FinopsFeatureCode.COACH_COPILOT,
                    null,
                    cfg,
                    client.baseConfig(),
                    FinopsTierLevel.STANDARD.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private List<Message> buildMessages(
            StudentPortrait portrait,
            PrepMetrics metrics,
            List<BizTraining> recentTrainings,
            List<BizAppointment> upcomingAppointments,
            StudentPrepCardVO baseline) {
        String systemPrompt = """
                你是「驾考直通车」教练带教备课助手。请严格依据给定的脱敏学员学情事实，为教练生成开课前 30 秒速览备课卡。
                严格要求：
                1. 仅输出单个 JSON 对象，格式如下：
                   {
                     "headline": "一句话本节带教定调（30-80字）",
                     "todayFocus": ["本节核心目标1", "本节核心目标2"],
                     "cautionPoints": ["需特别提醒/规避点1", "需特别提醒/规避点2"],
                     "drillSequence": ["10分钟：...", "30分钟：...", "30分钟：...", "20分钟：..."],
                     "coachScript": "教练开场与学员沟通的自然暖场话术（40-120字）"
                   }
                2. todayFocus 输出 2-3 条，cautionPoints 输出 1-3 条，drillSequence 输出 3-4 条。
                3. 所有数字与状态必须严格忠实于给定事实，绝不编造分数或记录；若学员历史实操培训为 0 次，须按「首次上车/初学入门」暖场，切勿称其「久未摸车」或「恢复训练」；严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                4. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("学员称呼：").append(safeDisplayName(portrait.displayName()))
                .append("，当前阶段：").append(portrait.stageLabel())
                .append("，推荐带教科目：").append(CoachStudentDetailFacts.subjectChineseLabel(baseline.recommendedSubject()))
                .append("（建议 ").append(baseline.recommendedMinutes()).append(" 分钟）")
                .append("，备考就绪度：").append(baseline.readinessLabel()).append('\n');
        user.append("理论模拟：科一均分=").append(metrics.subject1AvgScore() == null ? "暂无" : metrics.subject1AvgScore())
                .append("（错题 ").append(metrics.subject1WrongCount()).append(" 道），科四均分=")
                .append(metrics.subject4AvgScore() == null ? "暂无" : metrics.subject4AvgScore())
                .append("（错题 ").append(metrics.subject4WrongCount()).append(" 道）\n");
        boolean firstPractical = isFirstPracticalSession(portrait, metrics, recentTrainings);
        user.append("近期训练：近14天 ").append(metrics.recent14dTrainingCount()).append(" 次共 ")
                .append(metrics.recent14dTrainingHours()).append(" 小时；最近一次评分=")
                .append(metrics.latestTrainingScore() == null ? "暂无" : metrics.latestTrainingScore())
                .append("（日期=").append(metrics.latestTrainingDate() == null ? "暂无" : metrics.latestTrainingDate()).append("）")
                .append(firstPractical ? "；状态说明=历史实操培训 0 次，本次为首次实操上车入门" : "").append('\n');
        user.append("活跃情况：距上次活跃 ").append(metrics.daysSinceLastActivity() == null ? "未知" : metrics.daysSinceLastActivity() + " 天")
                .append("，待练预约 ").append(metrics.upcomingAppointmentCount()).append(" 次");
        if (metrics.worstRepeatFails() > 0) {
            user.append("，挂科记录=").append(CoachStudentDetailFacts.subjectChineseLabel(metrics.worstRepeatSubject()))
                    .append(" 未通过 ").append(metrics.worstRepeatFails()).append(" 次");
        }
        user.append('\n');

        if (!recentTrainings.isEmpty()) {
            user.append("\n最近培训记录（已脱敏）：\n");
            for (BizTraining t : recentTrainings) {
                String note = cleanText(t.getContent());
                user.append("- ").append(t.getTrainingDate()).append(' ')
                        .append(CoachStudentDetailFacts.subjectChineseLabel(t.getSubjectType()))
                        .append(t.getScore() == null ? "" : " " + t.getScore() + "分")
                        .append(note.isEmpty() ? "" : "：" + DocumentRagSnippetLookup.safeUtf16Truncate(note, 100))
                        .append('\n');
            }
        }
        if (!upcomingAppointments.isEmpty()) {
            user.append("\n近期已预约待练时段：\n");
            for (BizAppointment a : upcomingAppointments) {
                user.append("- ")
                        .append(a.getAppointmentTime() == null ? "" : APPT_TIME_FMT.format(a.getAppointmentTime()))
                        .append(' ').append(CoachStudentDetailFacts.subjectChineseLabel(a.getSubjectType()))
                        .append("（").append(a.getStatus()).append("）\n");
            }
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<StudentPrepCardVO> parseLlmOutput(
            String raw,
            StudentPrepCardVO baseline,
            LocalDateTime now) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw).trim();
        String jsonText = extractJsonObject(stripped);
        if (jsonText.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(jsonText);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            String headline = DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(root.path("headline").asText("")), 120);
            if (headline.isEmpty()) {
                headline = baseline.headline();
            }
            List<String> todayFocus = parseStringList(root.path("todayFocus"), 3, 80);
            if (todayFocus.isEmpty()) {
                todayFocus = baseline.todayFocus();
            }
            List<String> cautionPoints = parseStringList(root.path("cautionPoints"), 3, 90);
            if (cautionPoints.isEmpty()) {
                cautionPoints = baseline.cautionPoints();
            }
            List<String> drillSequence = parseStringList(root.path("drillSequence"), 4, 80);
            if (drillSequence.isEmpty()) {
                drillSequence = baseline.drillSequence();
            }
            String coachScript = DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(root.path("coachScript").asText("")), 180);
            if (coachScript.isEmpty()) {
                coachScript = baseline.coachScript();
            }

            return Optional.of(new StudentPrepCardVO(
                    baseline.studentId(),
                    baseline.studentName(),
                    baseline.learningStage(),
                    baseline.learningStageLabel(),
                    baseline.readinessLevel(),
                    baseline.readinessLabel(),
                    headline,
                    baseline.metrics(),
                    baseline.recommendedSubject(),
                    baseline.recommendedMinutes(),
                    todayFocus,
                    cautionPoints,
                    drillSequence,
                    coachScript,
                    StudentPrepCardVO.SOURCE_LLM,
                    false,
                    0,
                    now));
        } catch (Exception ex) {
            log.warn("student_prep_card_json_parse_failed studentId={} errorType={}",
                    baseline.studentId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private ReadinessAssessment assessReadiness(StudentPortrait portrait, PrepMetrics metrics, LocalDate today) {
        boolean upcomingExamSoon = portrait.hasUpcomingExamWithinDays(today, 7);
        boolean theoryWeakBeforeExam = upcomingExamSoon
                && ((portrait.learningStage() == 1 && (metrics.subject1AvgScore() == null || metrics.subject1AvgScore() < 88.0))
                || (portrait.learningStage() == 4 && (metrics.subject4AvgScore() == null || metrics.subject4AvgScore() < 88.0)));

        if (metrics.worstRepeatFails() >= 2
                || (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 21)
                || (metrics.latestTrainingScore() != null && metrics.latestTrainingScore() < 70)
                || theoryWeakBeforeExam) {
            return new ReadinessAssessment(StudentPrepCardVO.READINESS_HIGH_RISK, "高风险跟进");
        }
        if (metrics.worstRepeatFails() >= 1
                || (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 10)
                || (metrics.latestTrainingScore() != null && metrics.latestTrainingScore() < 85)
                || portrait.totalWrongQuestions() >= 15
                || (metrics.recent14dTrainingCount() == 0
                && (portrait.learningStage() == 2 || portrait.learningStage() == 3))) {
            return new ReadinessAssessment(StudentPrepCardVO.READINESS_ATTENTION, "需重点纠偏");
        }
        return new ReadinessAssessment(StudentPrepCardVO.READINESS_READY, "状态良好");
    }

    private static String recommendSubject(StudentPortrait portrait, List<BizAppointment> upcomingAppointments) {
        if (!upcomingAppointments.isEmpty()) {
            String nextSubj = upcomingAppointments.get(0).getSubjectType();
            if ("SUBJECT2".equalsIgnoreCase(nextSubj) || "SUBJECT3".equalsIgnoreCase(nextSubj)) {
                return nextSubj.trim().toUpperCase(Locale.ROOT);
            }
        }
        return switch (portrait.learningStage()) {
            case 1 -> "SUBJECT1";
            case 2 -> "SUBJECT2";
            case 3 -> "SUBJECT3";
            case 4 -> "SUBJECT4";
            default -> "SUBJECT3";
        };
    }

    private static int recommendMinutes(String recSubject, String readinessLevel, PrepMetrics metrics) {
        if ("SUBJECT1".equals(recSubject) || "SUBJECT4".equals(recSubject)) {
            return 60;
        }
        if (StudentPrepCardVO.READINESS_HIGH_RISK.equals(readinessLevel)
                || (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 14)) {
            return 90;
        }
        return 90;
    }

    private static boolean isFirstPracticalSession(
            StudentPortrait portrait,
            PrepMetrics metrics,
            List<BizTraining> recentTrainings) {
        return (recentTrainings == null || recentTrainings.isEmpty())
                && metrics.latestTrainingDate() == null
                && (portrait.learningStage() == 2 || portrait.learningStage() == 3);
    }

    private static String buildDeterministicHeadline(
            StudentPortrait portrait,
            PrepMetrics metrics,
            ReadinessAssessment readiness,
            String recSubject,
            boolean isFirstPracticalSession) {
        String subjCn = CoachStudentDetailFacts.subjectChineseLabel(recSubject);
        if (isFirstPracticalSession) {
            return safeDisplayName(portrait.displayName()) + "刚进入" + subjCn + "首次实操阶段，本节重点建立离合车感与基础点位规范。";
        }
        if (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 14) {
            return "已 " + metrics.daysSinceLastActivity() + " 天未活跃训练，本节优先用热身找回手感并聚焦" + subjCn + "核心扣分项。";
        }
        if (metrics.latestTrainingScore() != null && metrics.latestTrainingScore() < 80) {
            return "上次实操评分 " + metrics.latestTrainingScore() + " 分，本节重点针对" + subjCn + "薄弱环节做拆解纠偏。";
        }
        if (metrics.worstRepeatFails() > 0) {
            return "存在挂科复训记录，本节围绕" + subjCn + "考试全流程做稳态巩固与心理减压。";
        }
        if (StudentPrepCardVO.READINESS_READY.equals(readiness.level())) {
            return safeDisplayName(portrait.displayName()) + "近期节奏稳定，本节按" + subjCn + "考试标准强化连贯表现即可冲刺约考。";
        }
        return "结合近期学情，本节聚焦" + subjCn + "关键实操动作与节奏稳定性提升。";
    }

    private static String buildDeterministicCoachScript(
            StudentPortrait portrait,
            PrepMetrics metrics,
            String recSubject,
            List<BizAppointment> upcomingAppointments,
            boolean isFirstPracticalSession) {
        String subjCn = CoachStudentDetailFacts.subjectChineseLabel(recSubject);
        String name = safeDisplayName(portrait.displayName());
        if (isFirstPracticalSession) {
            return name + "欢迎正式进入" + subjCn + "实操训练！第一次上车别紧张，咱们先从调座椅后视镜和找离合半联动开始，一步步打牢基础。";
        }
        if (metrics.daysSinceLastActivity() != null && metrics.daysSinceLastActivity() >= 14) {
            return name + "好久没摸车了，今天别紧张，咱们先花 10 分钟找回脚感，再稳稳把" + subjCn + "重点项目拿下来。";
        }
        if (metrics.latestTrainingScore() != null && metrics.latestTrainingScore() < 80) {
            return name + "，上次咱们练完复盘的问题今天先逐个打通，把速度压稳、点位看清，这节课一定会有明显提升。";
        }
        if (!upcomingAppointments.isEmpty() && upcomingAppointments.get(0).getAppointmentTime() != null) {
            return name + "，待会 " + APPT_TIME_FMT.format(upcomingAppointments.get(0).getAppointmentTime())
                    + " 的" + subjCn + "练车咱们按节奏推进，先热身再做两轮全流程模拟，稳住细节就能过！";
        }
        return name + "近期状态不错，今天咱们把" + subjCn + "细节再打磨扎实，照着考试标准顺两遍，离拿证又近一步。";
    }

    private String computeFactFingerprint(
            StudentPortrait portrait,
            PrepMetrics metrics,
            List<BizTraining> recentTrainings,
            List<BizAppointment> upcomingAppointments) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(portrait.studentId()).append('|')
                .append(portrait.learningStage()).append('|')
                .append(metrics.subject1AvgScore()).append('|')
                .append(metrics.subject1WrongCount()).append('|')
                .append(metrics.subject4AvgScore()).append('|')
                .append(metrics.subject4WrongCount()).append('|')
                .append(metrics.recent14dTrainingCount()).append('|')
                .append(metrics.recent14dTrainingHours()).append('|')
                .append(metrics.upcomingAppointmentCount()).append('|')
                .append(metrics.daysSinceLastActivity()).append('|')
                .append(metrics.worstRepeatSubject()).append('|')
                .append(metrics.worstRepeatFails()).append('|')
                .append(portrait.upcomingExamSubject()).append('|')
                .append(portrait.upcomingExamDate()).append("#T:");
        for (BizTraining t : recentTrainings) {
            sb.append(t.getId()).append(':')
                    .append(t.getTrainingDate()).append(':')
                    .append(t.getScore()).append(':')
                    .append(sha256Hex(t.getContent() == null ? "" : t.getContent())).append(';');
        }
        sb.append("#A:");
        for (BizAppointment a : upcomingAppointments) {
            sb.append(a.getId()).append(':')
                    .append(a.getSubjectType()).append(':')
                    .append(a.getAppointmentTime()).append(':')
                    .append(a.getStatus()).append(';');
        }
        return sha256Hex(sb.toString());
    }

    private Optional<StudentPrepCardVO> getCached(String cacheKey, String expectedFingerprint) {
        Instant now = clock.instant();
        synchronized (prepCache) {
            PrepCacheEntry entry = prepCache.get(cacheKey);
            if (entry == null) {
                return Optional.empty();
            }
            if (!entry.expiresAt().isAfter(now)) {
                prepCache.remove(cacheKey);
                return Optional.empty();
            }
            if (!Objects.equals(expectedFingerprint, entry.factFingerprint())) {
                return Optional.empty();
            }
            return Optional.of(entry.payload());
        }
    }

    private void putCached(String cacheKey, String fingerprint, StudentPrepCardVO payload) {
        Instant expiresAt = clock.instant().plusSeconds(properties.boundedPrepCacheTtlSeconds());
        synchronized (prepCache) {
            prepCache.put(cacheKey, new PrepCacheEntry(fingerprint, expiresAt, payload));
        }
    }

    private int tryAcquireRefreshCooldown(String cacheKey) {
        int cooldown = properties.boundedRefreshCooldownSeconds();
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        AtomicInteger remainingOut = new AtomicInteger(0);
        refreshCooldowns.compute(cacheKey, (k, existing) -> {
            if (existing != null) {
                long elapsedMs = Duration.between(existing, now).toMillis();
                long remainingMs = cooldown * 1000L - elapsedMs;
                if (remainingMs > 0L) {
                    remainingOut.set((int) Math.ceil(remainingMs / 1000.0));
                    return existing;
                }
            }
            return now;
        });
        if (refreshCooldowns.size() > COOLDOWN_CLEANUP_THRESHOLD) {
            Instant cutoff = now.minusSeconds(cooldown);
            refreshCooldowns.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
        }
        return remainingOut.get();
    }

    private static List<String> parseStringList(JsonNode arrayNode, int maxItems, int maxChars) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : arrayNode) {
            String clean = DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(item.asText("")), maxChars);
            if (!clean.isEmpty() && seen.add(clean)) {
                out.add(clean);
            }
            if (out.size() >= maxItems) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String extractJsonObject(String text) {
        String s = text;
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            if (firstNewline > 0) {
                s = s.substring(firstNewline + 1);
            }
            int fenceEnd = s.lastIndexOf("```");
            if (fenceEnd >= 0) {
                s = s.substring(0, fenceEnd);
            }
            s = s.trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return s.substring(start, end + 1);
    }

    private static String safeDisplayName(@Nullable String raw) {
        String cleaned = cleanText(raw);
        return cleaned.isEmpty() ? "同学" : cleaned;
    }

    private static String cleanText(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll(" {2,}", " ")
                .trim();
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    private static <T> List<T> safeList(@Nullable List<T> list) {
        return list == null ? List.of() : list;
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    private record ReadinessAssessment(String level, String label) {
    }

    private record PrepCacheEntry(
            String factFingerprint,
            Instant expiresAt,
            StudentPrepCardVO payload) {
    }
}
