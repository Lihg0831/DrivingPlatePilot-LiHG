package com.jiakao.ydt.ai.chatagent;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.AiRolePolicy;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.dto.AiSuggestionsResponse;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.SchoolQueryService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Cold-start profile-driven prompt recommendations (0 LLM) and bounded post-turn
 * dynamic follow-up prompt generation (3s hard timeout, 0 retries, deterministic rule fallback).
 */
@Service
public class HomeChatSuggestionService {

    private static final Logger log = LoggerFactory.getLogger(HomeChatSuggestionService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MIN_SUGGESTION_CHARS = 4;
    private static final int MAX_SUGGESTION_CHARS = 28;
    private static final int MIN_RETURN_COUNT = 3;
    private static final int MAX_RETURN_COUNT = 4;
    private static final double SUGGESTION_TEMPERATURE = 0.5;
    private static final Pattern LEADING_MARKER = Pattern.compile("^(?:\\d+[.、)）\\s]+|[-•*·\\s]+)");
    private static final Pattern GLOBAL_FORBIDDEN = Pattern.compile(
            "(?i)(?:\\b(?:my|postgre)?sql\\b|\\bselect\\s|\\bdrop\\s|\\binsert\\s|\\bupdate\\s|\\bdelete\\s|\\btable\\b"
                    + "|api[\\s_-]?key|\\bsk-[a-z0-9_-]*|(?:access_|refresh_)?token\\b|\\bjwt\\b|\\bsecret\\b|\\bbearer\\b"
                    + "|\\bpassword\\b|密码|密钥|手机号|电话号码|联系方式|身份证"
                    + "|\\bjdbc\\b|数据库表|(?:biz|sys)_[a-z0-9_]+"
                    + "|(?:search_driving|query_public|get_my|get_coach|get_school|get_admin)_[a-z0-9_]+)");

    private static final Pattern GUEST_FORBIDDEN = Pattern.compile(
            "(?:我的|我(?:最近|近期|目前|本人|收藏|标记|名下)?的?)"
                    + "(?:错题|成绩|模拟|预约|档案|进度|报考|考试|练车|学车|收藏|标记|教练|学员|培训)"
                    + "|错题本|模拟考成绩|个人档案|个人错题|个人进度|个人学习|名下学员|本校|本驾校|全平台|平台统计|平台指标|平台运营|其他学员");
    private static final Pattern STUDENT_FORBIDDEN = Pattern.compile(
            "其他学员|别的学员|所有学员|全体学员|同校学员|本校学员|名下学员|同学的成绩|别人的成绩"
                    + "|本校经营|本驾校|教练负荷|教练排班|全平台|平台统计|平台指标|平台运营|其他驾校内部");
    private static final Pattern COACH_FORBIDDEN = Pattern.compile(
            "其他教练|所有教练|全校学员|本校学员|本校经营|本驾校经营|其他驾校|全平台|平台统计|平台指标|平台运营");
    private static final Pattern SCHOOL_FORBIDDEN = Pattern.compile(
            "全平台|平台统计|平台指标|平台运营|其他驾校|同行驾校");

    private static final List<String> STATIC_GUEST_INITIAL = List.of(
            "平台哪家驾校评分最高、C1怎么收费？",
            "C1 和 C2 驾照的区别与学车流程是什么？",
            "科目一和科目四的高频易错交规有哪些？",
            "口碑最好的教练是谁？近期学员评价怎么样？");
    private static final List<String> STATIC_STUDENT_INITIAL = List.of(
            "帮我分析错题本里最常错的章节和高频错题",
            "我最近的模拟考成绩怎么样，能约正式考试吗？",
            "查一下我近期的练车预约和考试安排",
            "给我制定一份本周科目一/科目四高效刷题计划");
    private static final List<String> STATIC_COACH_INITIAL = List.of(
            "我名下有哪些风险预警学员需要优先跟进？",
            "查一下我未来两周的约车排班和学员名单",
            "哪些学员模考已达标、近期可以安排约考？",
            "我名下学员在科目一和科目四的薄弱章节有哪些？");
    private static final List<String> STATIC_SCHOOL_INITIAL = List.of(
            "查一下本校近期经营概况和各科目通过率",
            "本校哪位教练负荷过重或长期闲置需要调度？",
            "看看本校教练评价口碑和近期差评整改重点",
            "本校有哪些停滞时间较长的学员需要重点干预？");
    private static final List<String> STATIC_ADMIN_INITIAL = List.of(
            "查看平台当前注册学员、驾校和整体运行概况",
            "近30天全平台模拟考试和实考通过率怎么样？",
            "平台口碑评分最高和最低的驾校分别是哪些？",
            "汇总一下近期平台学员评价反馈的主要问题");

    private final HomeChatModelResolver modelResolver;
    private final HomeChatAgentProperties properties;
    private final ObjectMapper objectMapper;
    private final SchoolQueryService schoolQueryService;
    private final SysStudentMapper studentMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final BizMockExamMapper mockExamMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final ExecutorService suggestionExecutor;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    public HomeChatSuggestionService(
            HomeChatModelResolver modelResolver,
            HomeChatAgentProperties properties,
            ObjectMapper objectMapper,
            SchoolQueryService schoolQueryService,
            SysStudentMapper studentMapper,
            BizWrongBookMapper wrongBookMapper,
            BizMockExamMapper mockExamMapper,
            BizAppointmentMapper appointmentMapper,
            BizExamRegistrationMapper examRegistrationMapper) {
        this.modelResolver = Objects.requireNonNull(modelResolver, "modelResolver");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.schoolQueryService = schoolQueryService;
        this.studentMapper = studentMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.mockExamMapper = mockExamMapper;
        this.appointmentMapper = appointmentMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        AtomicInteger seq = new AtomicInteger(1);
        this.suggestionExecutor = new ThreadPoolExecutor(
                2,
                4,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "home-chat-suggestions-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        suggestionExecutor.shutdownNow();
    }

    /**
     * Static zero-DB fallback used when the suggestion service bean is absent in lightweight tests.
     */
    public static AiSuggestionsResponse staticInitialSuggestions(SecurityUser user) {
        String roleCode = HomeChatToolCatalog.resolveRoleCode(user);
        return switch (roleCode) {
            case HomeChatToolCatalog.ROLE_GUEST -> new AiSuggestionsResponse(roleCode, STATIC_GUEST_INITIAL);
            case Roles.STUDENT -> new AiSuggestionsResponse(roleCode, STATIC_STUDENT_INITIAL);
            case Roles.COACH -> new AiSuggestionsResponse(roleCode, STATIC_COACH_INITIAL);
            case Roles.SCHOOL -> new AiSuggestionsResponse(roleCode, STATIC_SCHOOL_INITIAL);
            case Roles.ADMIN -> new AiSuggestionsResponse(roleCode, STATIC_ADMIN_INITIAL);
            default -> new AiSuggestionsResponse(HomeChatToolCatalog.ROLE_UNKNOWN, List.of());
        };
    }

    /**
     * Cold-start role- and profile-aware prompt suggestions (0 LLM calls).
     */
    public AiSuggestionsResponse initialSuggestions(SecurityUser user) {
        String roleCode = HomeChatToolCatalog.resolveRoleCode(user);
        return switch (roleCode) {
            case HomeChatToolCatalog.ROLE_GUEST -> new AiSuggestionsResponse(roleCode, guestInitialSuggestions());
            case Roles.STUDENT -> new AiSuggestionsResponse(roleCode, studentInitialSuggestions(user));
            case Roles.COACH -> new AiSuggestionsResponse(roleCode, STATIC_COACH_INITIAL);
            case Roles.SCHOOL -> new AiSuggestionsResponse(roleCode, STATIC_SCHOOL_INITIAL);
            case Roles.ADMIN -> new AiSuggestionsResponse(roleCode, STATIC_ADMIN_INITIAL);
            default -> new AiSuggestionsResponse(HomeChatToolCatalog.ROLE_UNKNOWN, List.of());
        };
    }

    /**
     * Generates 3-4 concise, role-safe follow-up suggestions after a completed chat turn.
     * Enforces a hard timeout and always degrades cleanly to deterministic role rules.
     */
    public List<String> generateFollowUps(
            SecurityUser user,
            String userQuestion,
            String assistantReply,
            List<String> dataSources) {
        String roleCode = HomeChatToolCatalog.resolveRoleCode(user);
        if (HomeChatToolCatalog.ROLE_UNKNOWN.equals(roleCode)) {
            return List.of();
        }
        List<String> safeDataSources = dataSources == null ? List.of() : dataSources;
        List<String> fallback = ruleFallback(roleCode, userQuestion, assistantReply, safeDataSources);
        if (!properties.isSuggestionsEnabled()) {
            return fallback;
        }
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.HOME_SUGGESTION,
                    roleCode,
                    user == null ? null : user.getId(),
                    user == null ? null : user.getSchoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return fallback;
            }
        }

        long timeoutMs = properties.boundedSuggestionTimeoutMillis();
        Future<String> future;
        try {
            future = suggestionExecutor.submit(
                    () -> callSuggestionModel(user, roleCode, userQuestion, assistantReply, safeDataSources, timeoutMs));
        } catch (RuntimeException ex) {
            log.warn("home_chat_suggestions_rejected role={} errorType={}", roleCode, ex.getClass().getSimpleName());
            return fallback;
        }

        try {
            String raw = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return parseAndSanitizeSuggestions(raw, roleCode, userQuestion, fallback);
        } catch (TimeoutException ex) {
            future.cancel(true);
            log.warn("home_chat_suggestions_timeout role={} timeoutMs={}", roleCode, timeoutMs);
            return fallback;
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return fallback;
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            log.warn("home_chat_suggestions_failed role={} errorType={}", roleCode, cause.getClass().getSimpleName());
            return fallback;
        } catch (RuntimeException ex) {
            log.warn("home_chat_suggestions_failed role={} errorType={}", roleCode, ex.getClass().getSimpleName());
            return fallback;
        }
    }

    private List<String> guestInitialSuggestions() {
        String topCity = null;
        if (schoolQueryService != null) {
            try {
                List<SchoolPublicCardVO> rankings = schoolQueryService.publicRankings();
                if (rankings != null) {
                    for (SchoolPublicCardVO card : rankings) {
                        if (card != null && card.getCity() != null && !card.getCity().isBlank()) {
                            String candidate = card.getCity().trim();
                            if (candidate.codePointCount(0, candidate.length()) <= 10
                                    && isSafeForRole(candidate, HomeChatToolCatalog.ROLE_GUEST)) {
                                topCity = candidate;
                                break;
                            }
                        }
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("home_chat_guest_initial_query_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        if (topCity == null) {
            return STATIC_GUEST_INITIAL;
        }
        String cityPrompt = topCity + "哪家驾校评分最高、C1怎么收费？";
        if (codePointLength(cityPrompt) > MAX_SUGGESTION_CHARS) {
            cityPrompt = topCity + "哪家驾校评分最高？";
        }
        return List.of(
                cityPrompt,
                STATIC_GUEST_INITIAL.get(1),
                STATIC_GUEST_INITIAL.get(2),
                STATIC_GUEST_INITIAL.get(3));
    }

    private List<String> studentInitialSuggestions(SecurityUser user) {
        if (user == null || user.getId() == null || studentMapper == null) {
            return STATIC_STUDENT_INITIAL;
        }
        try {
            Long userId = user.getId();
            SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, userId));
            if (student != null && !Objects.equals(student.getUserId(), userId)) {
                student = null;
            }
            boolean enrolled = student != null && student.getSchoolId() != null;
            long wrongCount = wrongBookMapper == null ? 0L : safeCount(() ->
                    wrongBookMapper.selectCount(new LambdaQueryWrapper<BizWrongBook>()
                            .eq(BizWrongBook::getUserId, userId)));
            long mockCount = mockExamMapper == null ? 0L : safeCount(() ->
                    mockExamMapper.selectCount(new LambdaQueryWrapper<BizMockExam>()
                            .eq(BizMockExam::getUserId, userId)));

            long upcomingApptCount = 0L;
            long upcomingExamCount = 0L;
            if (student != null && student.getId() != null) {
                Long studentId = student.getId();
                LocalDateTime now = LocalDateTime.now(SHANGHAI_ZONE);
                LocalDate today = now.toLocalDate();
                if (appointmentMapper != null) {
                    upcomingApptCount = safeCount(() -> appointmentMapper.selectCount(
                            new LambdaQueryWrapper<BizAppointment>()
                                    .eq(BizAppointment::getStudentId, studentId)
                                    .ne(BizAppointment::getStatus, "CANCELLED")
                                    .ge(BizAppointment::getAppointmentTime, now)));
                }
                if (examRegistrationMapper != null) {
                    upcomingExamCount = safeCount(() -> examRegistrationMapper.selectCount(
                            new LambdaQueryWrapper<BizExamRegistration>()
                                    .eq(BizExamRegistration::getStudentId, studentId)
                                    .in(BizExamRegistration::getStatus, List.of("SUBMITTED", "APPROVED"))
                                    .ge(BizExamRegistration::getExamDate, today)));
                }
            }

            LinkedHashSet<String> picks = new LinkedHashSet<>();
            if (!enrolled) {
                picks.add("帮我对比评分高、口碑好的驾校怎么选？");
            }
            if (wrongCount > 0) {
                String theoryLabel = student != null && Integer.valueOf(4).equals(student.getLearningStage())
                        ? "科目四" : "科目一";
                picks.add("帮我分析" + theoryLabel + "错题本里最常错的章节");
            }
            if (mockCount > 0) {
                picks.add("我最近的模拟考成绩怎么样，能约正式考试吗？");
            }
            if (upcomingApptCount > 0 || upcomingExamCount > 0) {
                picks.add("查一下我近期的练车预约和考试安排");
            } else if (enrolled) {
                picks.add("我目前的学车阶段和近期练车进度怎么样？");
            }

            List<String> backfill = List.of(
                    "给我制定一份本周科目一/科目四高效刷题计划",
                    "我收藏和标记的重点题目有哪些需要复习？",
                    "科目二和科目三考试有哪些常见扣分项？",
                    "帮我查一下我的个人学车档案和备考建议");
            for (String item : backfill) {
                if (picks.size() >= MAX_RETURN_COUNT) {
                    break;
                }
                picks.add(item);
            }
            return List.copyOf(picks).subList(0, Math.min(MAX_RETURN_COUNT, picks.size()));
        } catch (RuntimeException ex) {
            log.warn("home_chat_student_initial_query_failed errorType={}", ex.getClass().getSimpleName());
            return STATIC_STUDENT_INITIAL;
        }
    }

    private String callSuggestionModel(
            SecurityUser user,
            String roleCode,
            String userQuestion,
            String assistantReply,
            List<String> dataSources,
            long timeoutMs) {
        HomeChatModelResolver.ResolvedHomeChatClient client =
                modelResolver.resolveChatModel(Duration.ofMillis(timeoutMs));
        ResolvedAgentModelConfig baseConfig = client.config();
        ResolvedAgentModelConfig config = finopsModelTierRouter != null
                ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.HOME_SUGGESTION)
                : baseConfig;
        boolean routed = config != null && baseConfig != null
                && !Objects.equals(config.modelName(), baseConfig.modelName());
        ChatModel chatModel = (routed && finopsClientCache != null)
                ? finopsClientCache.getOrCreate(config, Duration.ofMillis(timeoutMs))
                : client.chatModel();
        AiRolePolicy.RoleProfile profile = AiRolePolicy.resolve(user);

        String systemPrompt = buildSuggestionSystemPrompt(profile, roleCode);
        String userPrompt = buildSuggestionUserPrompt(userQuestion, assistantReply, dataSources);
        ChatOptions options = buildSuggestionOptions(config);
        Prompt prompt = new Prompt(List.of(
                new SystemMessage(systemPrompt),
                new UserMessage(userPrompt)), options);
        long startedAt = System.nanoTime();
        ChatResponse response = chatModel.call(prompt);
        if (finopsUsageService != null) {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    roleCode,
                    user == null ? null : user.getId(),
                    user == null ? null : user.getSchoolId(),
                    FinopsFeatureCode.HOME_SUGGESTION,
                    null,
                    config,
                    baseConfig,
                    FinopsTierLevel.LIGHT.name(),
                    prompt,
                    response,
                    null,
                    durationMs);
        }
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private ChatOptions buildSuggestionOptions(ResolvedAgentModelConfig config) {
        int maxTokens = properties.boundedSuggestionMaxTokens();
        ToolCallingChatOptions options;
        if (config.provider() == AgentModelProvider.DASHSCOPE_NATIVE) {
            options = DashScopeChatOptions.builder()
                    .withModel(config.modelName())
                    .withMaxToken(maxTokens)
                    .withTemperature(SUGGESTION_TEMPERATURE)
                    .build();
        } else {
            options = OpenAiChatOptions.builder()
                    .model(config.modelName())
                    .maxTokens(maxTokens)
                    .temperature(SUGGESTION_TEMPERATURE)
                    .build();
        }
        options.setToolCallbacks(List.of());
        options.setInternalToolExecutionEnabled(Boolean.FALSE);
        return options;
    }

    private String buildSuggestionSystemPrompt(AiRolePolicy.RoleProfile profile, String roleCode) {
        return "你是「驾考直通车」首页智能助手的追问推荐生成器。\n"
                + "当前用户身份：" + profile.displayName() + "（" + roleCode + "）。\n"
                + "身份边界：" + profile.systemInstruction() + "\n"
                + "请结合刚才的问答，生成 3 到 4 条用户最可能紧接着点击追问的简短中文问题。\n"
                + "严格要求：\n"
                + "1. 只输出一个纯 JSON 字符串数组，例如 [\"问题一\",\"问题二\",\"问题三\"]，不要输出任何额外解释。\n"
                + "2. 每条问题长度严格控制在 6 到 24 个字之间，自然口语化，可直接发送。\n"
                + "3. 严格遵守当前身份的数据权限，绝不推荐越权查询；游客不得出现「我的错题/我的成绩/我的预约」，学员不得出现「其他学员/本校经营/全平台」。\n"
                + "4. 严禁出现 SQL、数据库表名、英文工具名、API Key、密码、Token、手机号或身份证号。";
    }

    private String buildSuggestionUserPrompt(String userQuestion, String assistantReply, List<String> dataSources) {
        String safeQuestion = RoleAgentSensitiveDataPolicy.redactModelText(userQuestion);
        String safeReply = RoleAgentSensitiveDataPolicy.redactModelText(assistantReply);
        StringBuilder sb = new StringBuilder();
        sb.append("用户刚才问：").append(clamp(safeQuestion, 240)).append("\n");
        if (dataSources != null && !dataSources.isEmpty()) {
            sb.append("本轮已查数据依据：").append(String.join("、", dataSources)).append("\n");
        }
        sb.append("助手回答摘要：").append(clamp(safeReply, 600)).append("\n");
        sb.append("请输出 JSON 数组格式的 3-4 条推荐追问：");
        return sb.toString();
    }

    List<String> parseAndSanitizeSuggestions(
            String raw,
            String roleCode,
            String userQuestion,
            List<String> fallback) {
        String normalizedQuestion = normalizeForDedup(userQuestion);
        List<String> accepted = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (String jsonSlice : extractBalancedJsonArrays(raw)) {
            try {
                JsonNode root = objectMapper.readTree(jsonSlice);
                if (root == null || !root.isArray()) {
                    continue;
                }
                boolean foundTextItem = false;
                for (JsonNode item : root) {
                    if (item == null || !item.isTextual()) {
                        continue;
                    }
                    foundTextItem = true;
                    String cleaned = cleanCandidate(item.asText());
                    if (!isValidCandidate(cleaned, roleCode, normalizedQuestion, seen)) {
                        continue;
                    }
                    accepted.add(cleaned);
                    seen.add(normalizeForDedup(cleaned));
                    if (accepted.size() >= MAX_RETURN_COUNT) {
                        break;
                    }
                }
                if (foundTextItem) {
                    break;
                }
            } catch (Exception ignored) {
                // Try the next balanced bracket slice, if any.
            }
        }

        if (accepted.size() < MIN_RETURN_COUNT) {
            for (String item : fallback) {
                String cleaned = cleanCandidate(item);
                if (!isValidCandidate(cleaned, roleCode, normalizedQuestion, seen)) {
                    continue;
                }
                accepted.add(cleaned);
                seen.add(normalizeForDedup(cleaned));
                if (accepted.size() >= MIN_RETURN_COUNT) {
                    break;
                }
            }
        }
        return List.copyOf(accepted);
    }

    private List<String> ruleFallback(
            String roleCode,
            String userQuestion,
            String assistantReply,
            List<String> dataSources) {
        List<String> candidates = new ArrayList<>();
        boolean hasSchoolOrCoach = containsAny(dataSources,
                HomeChatToolCatalog.LABEL_QUERY_PUBLIC_SCHOOLS,
                HomeChatToolCatalog.LABEL_QUERY_PUBLIC_COACHES_AND_REVIEWS);
        boolean hasWrongBook = containsAny(dataSources, HomeChatToolCatalog.LABEL_GET_MY_WRONG_BOOK);
        boolean hasMockStats = containsAny(dataSources, HomeChatToolCatalog.LABEL_GET_MY_MOCK_EXAM_STATS);
        boolean hasQuestionActions = containsAny(dataSources, HomeChatToolCatalog.LABEL_GET_MY_QUESTION_ACTIONS);
        boolean hasProgress = containsAny(dataSources,
                HomeChatToolCatalog.LABEL_GET_MY_LEARNING_PROGRESS,
                HomeChatToolCatalog.LABEL_GET_MY_STUDENT_PROFILE);
        boolean hasCoachData = containsAny(dataSources,
                HomeChatToolCatalog.LABEL_GET_COACH_TEACHING_OVERVIEW,
                HomeChatToolCatalog.LABEL_GET_COACH_SCHEDULE_AND_STUDENTS);
        boolean hasSchoolData = containsAny(dataSources,
                HomeChatToolCatalog.LABEL_GET_SCHOOL_OPERATIONS_OVERVIEW,
                HomeChatToolCatalog.LABEL_GET_SCHOOL_COACH_QUALITY);
        boolean hasAdminData = containsAny(dataSources, HomeChatToolCatalog.LABEL_GET_ADMIN_PLATFORM_METRICS);

        switch (roleCode) {
            case HomeChatToolCatalog.ROLE_GUEST -> {
                if (hasSchoolOrCoach) {
                    candidates.add("对比前几名驾校的 C1/C2 收费和口碑");
                    candidates.add("这几家驾校里哪位教练评价最好？");
                    candidates.add("报名学车需要准备哪些材料和体检？");
                    candidates.add("C1 手动挡和 C2 自动挡怎么选更合适？");
                } else {
                    candidates.add("科目一和科目四的高频易错交规有哪些？");
                    candidates.add("平台口碑最好的驾校和教练怎么对比？");
                    candidates.add("零基础报名拿证一般需要多长时间？");
                    candidates.add("科目二和科目三考试最容易扣分的是什么？");
                }
            }
            case Roles.STUDENT -> {
                if (hasWrongBook) {
                    candidates.add("挑出我错得最多的 3 道错题逐题解析");
                    candidates.add("给我制定一份 3 天错题清零复习计划");
                    candidates.add("我最近的模拟考成绩和错题关联大吗？");
                    candidates.add("查一下我收藏和标记的重点题目");
                } else if (hasMockStats) {
                    candidates.add("结合错题本看看我哪些章节最拖后腿");
                    candidates.add("距离 90 分稳定及格我还差哪几类题？");
                    candidates.add("查一下我近期的练车预约和考试安排");
                    candidates.add("帮我规划本周刷题和模拟考试节奏");
                } else if (hasQuestionActions) {
                    candidates.add("把收藏夹里易混淆的重点题归类讲一下");
                    candidates.add("对比我收藏的题和错题本重合度高吗？");
                    candidates.add("查一下我最近的模拟考成绩趋势");
                    candidates.add("给我制定一份考前冲刺刷题计划");
                } else if (hasProgress) {
                    candidates.add("我下一步该重点准备哪个科目？");
                    candidates.add("看看我的错题本和模拟考达标情况");
                    candidates.add("近期练车和约考前有哪些注意事项？");
                    candidates.add("总结一下科目二和科目三高频扣分项");
                } else if (hasSchoolOrCoach) {
                    candidates.add("对比前几名驾校的 C1/C2 收费和口碑");
                    candidates.add("看看我自己的个人学车档案和当前进度");
                    candidates.add("帮我分析错题本里最常错的章节");
                    candidates.add("查一下近期公开学员评价里口碑最好的教练");
                } else {
                    candidates.addAll(STATIC_STUDENT_INITIAL);
                }
            }
            case Roles.COACH -> {
                if (hasCoachData) {
                    candidates.add("列出最需要优先跟进的高风险学员清单");
                    candidates.add("查一下未来一周我的排班和练车安排");
                    candidates.add("哪些学员模考已达标可以推荐约考？");
                    candidates.add("名下学员的理论薄弱章节集中在哪些模块？");
                } else {
                    candidates.addAll(STATIC_COACH_INITIAL);
                }
            }
            case Roles.SCHOOL -> {
                if (hasSchoolData) {
                    candidates.add("哪些教练负荷偏高或出现差评需要沟通？");
                    candidates.add("查看本校各科目的通过率和停滞学员分布");
                    candidates.add("如何优化本校下周的教练排班与分配？");
                    candidates.add("汇总本校近期学员评价反映的主要问题");
                } else {
                    candidates.addAll(STATIC_SCHOOL_INITIAL);
                }
            }
            case Roles.ADMIN -> {
                if (hasAdminData) {
                    candidates.add("对比全平台驾校的口碑评分和收费区间");
                    candidates.add("近30天全平台各科目考试通过率趋势如何？");
                    candidates.add("汇总近期平台学员评价反馈的主要问题");
                    candidates.add("总结当前平台运营最值得关注的重点方向");
                } else {
                    candidates.addAll(STATIC_ADMIN_INITIAL);
                }
            }
            default -> {
                return List.of();
            }
        }

        // Pad with role defaults if dedup against current question leaves < 3
        candidates.addAll(staticInitialSuggestionsForRole(roleCode));

        String normalizedQuestion = normalizeForDedup(userQuestion);
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String candidate : candidates) {
            String cleaned = cleanCandidate(candidate);
            if (!isValidCandidate(cleaned, roleCode, normalizedQuestion, seen)) {
                continue;
            }
            out.add(cleaned);
            seen.add(normalizeForDedup(cleaned));
            if (out.size() >= MAX_RETURN_COUNT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private List<String> staticInitialSuggestionsForRole(String roleCode) {
        return switch (roleCode) {
            case HomeChatToolCatalog.ROLE_GUEST -> STATIC_GUEST_INITIAL;
            case Roles.STUDENT -> STATIC_STUDENT_INITIAL;
            case Roles.COACH -> STATIC_COACH_INITIAL;
            case Roles.SCHOOL -> STATIC_SCHOOL_INITIAL;
            case Roles.ADMIN -> STATIC_ADMIN_INITIAL;
            default -> List.of();
        };
    }

    private boolean isValidCandidate(String text, String roleCode, String normalizedQuestion, Set<String> seen) {
        if (text == null || text.isBlank()) {
            return false;
        }
        int len = codePointLength(text);
        if (len < MIN_SUGGESTION_CHARS || len > MAX_SUGGESTION_CHARS) {
            return false;
        }
        if (!isSafeForRole(text, roleCode)) {
            return false;
        }
        String norm = normalizeForDedup(text);
        if (norm.isEmpty() || norm.equals(normalizedQuestion) || seen.contains(norm)) {
            return false;
        }
        return true;
    }

    private boolean isSafeForRole(String text, String roleCode) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (GLOBAL_FORBIDDEN.matcher(text).find()) {
            return false;
        }
        if (!text.equals(RoleAgentSensitiveDataPolicy.redactModelText(text))) {
            return false;
        }
        Pattern rolePattern = switch (roleCode) {
            case HomeChatToolCatalog.ROLE_GUEST -> GUEST_FORBIDDEN;
            case Roles.STUDENT -> STUDENT_FORBIDDEN;
            case Roles.COACH -> COACH_FORBIDDEN;
            case Roles.SCHOOL -> SCHOOL_FORBIDDEN;
            default -> null;
        };
        return rolePattern == null || !rolePattern.matcher(text).find();
    }

    static List<String> extractBalancedJsonArrays(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> slices = new ArrayList<>();
        int start = -1;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (depth > 0 && inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (depth > 0 && c == '"') {
                inString = true;
                continue;
            }
            if (c == '[') {
                if (depth == 0) {
                    start = i;
                }
                depth++;
            } else if (c == ']' && depth > 0) {
                depth--;
                if (depth == 0 && start >= 0) {
                    slices.add(raw.substring(start, i + 1));
                    start = -1;
                }
            }
        }
        return slices;
    }

    private static String cleanCandidate(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace('\r', ' ').replace('\n', ' ').trim();
        s = LEADING_MARKER.matcher(s).replaceFirst("").trim();
        if (s.length() >= 2) {
            char first = s.charAt(0);
            char last = s.charAt(s.length() - 1);
            if ((first == '"' && last == '"')
                    || (first == '\'' && last == '\'')
                    || (first == '“' && last == '”')
                    || (first == '「' && last == '」')) {
                s = s.substring(1, s.length() - 1).trim();
            }
        }
        return s;
    }

    private static String normalizeForDedup(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s？?。！!，,、]+", "");
    }

    private static boolean containsAny(List<String> list, String... targets) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (String target : targets) {
            if (list.contains(target)) {
                return true;
            }
        }
        return false;
    }

    private static long safeCount(Supplier<Long> supplier) {
        try {
            Long value = supplier.get();
            return value == null ? 0L : value;
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    private static String clamp(String text, int maxCodePoints) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String trimmed = text.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= maxCodePoints) {
            return trimmed;
        }
        int endIndex = trimmed.offsetByCodePoints(0, maxCodePoints);
        return trimmed.substring(0, endIndex) + "…";
    }

    private static int codePointLength(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }
}
