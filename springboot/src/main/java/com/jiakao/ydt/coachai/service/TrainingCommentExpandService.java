package com.jiakao.ydt.coachai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.coachai.config.CoachCopilotProperties;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandRequest;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandVO;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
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

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 教练登记培训快捷标签一键扩写结构化评语服务（#7A）。
 *
 * <p>严格校验 {@code COACH}/{@code SCHOOL} 跨校与本人学员归属；逐条脱敏标签与备注；
 * 优先走 {@code AgentModelResolver(role) + AgentModelClientCache(<=8s)}，失败显式回落
 * {@code HomeChatModelResolver} 再回落确定性中文模板；{@code content} 严格 UTF-16 安全截断 {@code <= 480} 字符，
 * {@code imMessageDraft <= 400} code points。</p>
 */
@Service
public class TrainingCommentExpandService {

    private static final Logger log = LoggerFactory.getLogger(TrainingCommentExpandService.class);
    public static final int MAX_CONTENT_UTF16_LEN = 480;
    public static final int MAX_IM_DRAFT_CODE_POINTS = 400;
    public static final int MAX_TAGS = 8;
    public static final int MAX_TAG_LEN = 24;
    public static final int MAX_RAW_NOTES_LEN = 200;
    private static final BigDecimal MAX_DURATION_HOURS = new BigDecimal("12.0");
    private static final Set<String> ALLOWED_SUBJECTS = Set.of("SUBJECT2", "SUBJECT3");
    private static final Set<String> ALLOWED_TONES = Set.of("BALANCED", "ENCOURAGING", "STRICT");

    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final CoachCopilotProperties properties;
    private final ObjectMapper objectMapper;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public TrainingCommentExpandService(
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            CoachCopilotProperties properties,
            ObjectMapper objectMapper) {
        this(
                studentMapper,
                coachMapper,
                userMapper,
                agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable(),
                clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper);
    }

    public TrainingCommentExpandService(
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            CoachCopilotProperties properties,
            ObjectMapper objectMapper) {
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public TrainingCommentExpandVO expand(SecurityUser user, TrainingCommentExpandRequest request) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = user.getRoleCode() == null ? "" : user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        if (!Roles.COACH.equals(role) && !Roles.SCHOOL.equals(role) && !Roles.ADMIN.equals(role)) {
            throw new BusinessException(403, "当前角色无权使用培训评语 AI 扩写");
        }
        if (request == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }

        String subjectType = validateSubjectType(request.subjectType());
        Integer score = validateScore(request.score());
        BigDecimal durationHours = validateDurationHours(request.durationHours());
        String tone = validateTone(request.tone());
        List<String> sanitizedTags = sanitizeTags(request.tags());
        String sanitizedNotes = sanitizeRawNotes(request.rawNotes());

        String studentName = resolveAndAuthorizeStudentName(user, role, request.studentId());

        NormalizedInput input = new NormalizedInput(
                studentName,
                subjectType,
                score,
                durationHours,
                tone,
                sanitizedTags,
                sanitizedNotes);

        TrainingCommentExpandVO baseline = buildDeterministicResult(input);
        if (!properties.isEnabled() || !properties.isLlmEnabled()) {
            return baseline;
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.COACH_COPILOT,
                    role,
                    user.getId(),
                    user.getSchoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                return baseline;
            }
        }

        ResolvedClient client = resolveClient(role, Duration.ofMillis(properties.boundedLlmTimeoutMs()));
        if (client == null) {
            return baseline;
        }

        try {
            String raw = callModelWithFallbackOptions(user, role, client, buildMessages(input));
            return parseLlmOutput(raw, baseline).orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("training_comment_expand_llm_failed role={} errorType={}",
                    role, ex.getClass().getSimpleName());
            return baseline;
        }
    }

    private String resolveAndAuthorizeStudentName(SecurityUser user, String role, @Nullable Long studentId) {
        if (studentId == null) {
            return "同学";
        }
        if (studentId <= 0) {
            throw new BusinessException(400, "studentId 必须为正整数");
        }
        SysStudent st = studentMapper.selectById(studentId);
        if (st == null) {
            throw new BusinessException(404, "学员不存在");
        }
        if (Roles.COACH.equals(role)) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, user.getId())
                    .last("LIMIT 1"));
            if (coach == null
                    || st.getSchoolId() == null
                    || !Objects.equals(st.getSchoolId(), coach.getSchoolId())
                    || !Objects.equals(st.getCoachId(), coach.getId())) {
                throw new BusinessException(403, "仅可为本人同校名下学员扩写培训评语");
            }
        } else if (Roles.SCHOOL.equals(role)) {
            if (user.getSchoolId() == null
                    || st.getSchoolId() == null
                    || !Objects.equals(st.getSchoolId(), user.getSchoolId())) {
                throw new BusinessException(403, "仅可为本校学员扩写培训评语");
            }
        }
        if (st.getUserId() != null) {
            SysUser studentUser = userMapper.selectById(st.getUserId());
            if (studentUser != null) {
                String rawName = (studentUser.getNickname() != null && !studentUser.getNickname().isBlank())
                        ? studentUser.getNickname()
                        : studentUser.getUsername();
                String safeName = cleanText(rawName);
                if (!safeName.isEmpty()) {
                    return DocumentRagSnippetLookup.safeUtf16Truncate(safeName, 24);
                }
            }
        }
        return "同学";
    }

    @Nullable
    private ResolvedClient resolveClient(String roleCode, Duration timeout) {
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseConfig = agentModelResolver.resolve(roleCode);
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
                log.warn("training_comment_role_model_resolve_failed role={} errorType={}, falling back to HOME_CHAT",
                        roleCode, ex.getClass().getSimpleName());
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
                log.warn("training_comment_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            SecurityUser user,
            String roleCode,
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
                    roleCode,
                    user == null ? null : user.getId(),
                    user == null ? null : user.getSchoolId(),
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

    private List<Message> buildMessages(NormalizedInput input) {
        String toneGuide = switch (input.tone()) {
            case "ENCOURAGING" -> "鼓励肯定为主，先表扬亮点再温和给出下一步提升建议";
            case "STRICT" -> "严谨高标准，直接点出实操扣分隐患并给出硬性纠偏要求";
            default -> "客观平衡，既肯定已掌握环节，也明确需要重点巩固的动作细节";
        };
        String systemPrompt = """
                你是「驾考直通车」实操带教评语助手，协助驾校教练把简短训练标签扩写成结构清晰、可直接入档的课堂评语与发给学员的跟进消息。
                严格要求：
                1. 仅输出单个 JSON 对象，格式如下：
                   {
                     "content": "存入培训记录的结构化评语（100-380字，不超过460字，分本次表现、问题复盘、下次重点）",
                     "nextFocus": ["下次练车重点1", "下次练车重点2"],
                     "imMessageDraft": "发给学员的亲切自然课后消息（不超过300字）"
                   }
                2. nextFocus 输出 2 到 3 条，每条简明可执行（<=40字）。
                3. 语气要求：%s。
                4. 严格遵循科目边界（科目二仅围绕场地五项，科目三仅围绕道路驾驶与灯光），语言简明通顺、无口误重复；严禁虚构未提供的扣分项目，严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                5. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """.formatted(toneGuide);

        StringBuilder user = new StringBuilder();
        user.append("学员称呼：").append(input.studentName()).append('\n');
        user.append("训练科目：").append(subjectCn(input.subjectType())).append('\n');
        if (input.durationHours() != null) {
            user.append("训练学时：").append(input.durationHours().stripTrailingZeros().toPlainString()).append(" 小时\n");
        }
        if (input.score() != null) {
            user.append("本次评分：").append(input.score()).append(" 分\n");
        }
        if (!input.tags().isEmpty()) {
            user.append("快捷标签：").append(String.join("、", input.tags())).append('\n');
        }
        if (!input.rawNotes().isEmpty()) {
            user.append("教练原始备注：").append(input.rawNotes()).append('\n');
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<TrainingCommentExpandVO> parseLlmOutput(String raw, TrainingCommentExpandVO baseline) {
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
            String content = cleanMultilineText(root.path("content").asText(""));
            if (content.isEmpty()) {
                return Optional.empty();
            }
            content = DocumentRagSnippetLookup.safeUtf16Truncate(content, MAX_CONTENT_UTF16_LEN);

            List<String> nextFocus = new ArrayList<>();
            JsonNode focusNode = root.path("nextFocus");
            if (focusNode.isArray()) {
                Set<String> seen = new LinkedHashSet<>();
                for (JsonNode item : focusNode) {
                    String line = cleanText(item.asText(""));
                    if (!line.isEmpty() && seen.add(line)) {
                        nextFocus.add(DocumentRagSnippetLookup.safeUtf16Truncate(line, 60));
                    }
                    if (nextFocus.size() >= 3) {
                        break;
                    }
                }
            }
            if (nextFocus.isEmpty()) {
                nextFocus = baseline.nextFocus();
            }

            String imDraft = cleanMultilineText(root.path("imMessageDraft").asText(""));
            if (imDraft.isEmpty()) {
                imDraft = baseline.imMessageDraft();
            }
            imDraft = clampCodePoints(imDraft, MAX_IM_DRAFT_CODE_POINTS);

            return Optional.of(new TrainingCommentExpandVO(
                    content,
                    nextFocus,
                    imDraft,
                    TrainingCommentExpandVO.SOURCE_LLM));
        } catch (Exception ex) {
            log.warn("training_comment_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    TrainingCommentExpandVO buildDeterministicResult(NormalizedInput input) {
        String subjectLabel = subjectCn(input.subjectType());
        String durationPart = input.durationHours() == null
                ? ""
                : "（" + input.durationHours().stripTrailingZeros().toPlainString() + "学时）";
        String scorePart = input.score() == null ? "" : "，综合表现评分 " + input.score() + " 分";

        String toneLead = switch (input.tone()) {
            case "ENCOURAGING" -> "本次" + subjectLabel + "实操训练" + durationPart + "整体进步明显" + scorePart + "，保持稳中求进的节奏。";
            case "STRICT" -> "本次" + subjectLabel + "实操训练" + durationPart + "已完成" + scorePart + "，以下关键扣分隐患须在下节课前彻底纠偏。";
            default -> "本次" + subjectLabel + "实操训练" + durationPart + "顺利完成" + scorePart + "，核心环节复盘如下。";
        };

        StringBuilder content = new StringBuilder();
        content.append(toneLead);
        if (!input.tags().isEmpty()) {
            content.append("\n【课堂要点】重点围绕「").append(String.join("、", input.tags())).append("」展开实操演练。");
        }
        if (!input.rawNotes().isEmpty()) {
            content.append("\n【教练补充】").append(input.rawNotes());
        }

        List<String> nextFocus = deriveNextFocus(input);
        content.append("\n【下次重点】").append(String.join("；", nextFocus)).append("。");

        String safeContent = DocumentRagSnippetLookup.safeUtf16Truncate(content.toString(), MAX_CONTENT_UTF16_LEN);

        String greeting = "同学".equals(input.studentName()) ? "同学你好" : input.studentName() + "你好";
        StringBuilder im = new StringBuilder();
        im.append(greeting).append("，今天").append(subjectLabel).append("练车辛苦啦！");
        if (input.score() != null) {
            im.append("本次训练参考评分 ").append(input.score()).append(" 分。");
        }
        if (!input.tags().isEmpty()) {
            im.append("今天重点练习了：").append(String.join("、", input.tags())).append("。");
        }
        im.append("下次上车咱们重点巩固：").append(String.join("、", nextFocus)).append("，提前把点位和步骤再回想一遍，继续加油！");

        String safeIm = clampCodePoints(im.toString(), MAX_IM_DRAFT_CODE_POINTS);

        return new TrainingCommentExpandVO(
                safeContent,
                nextFocus,
                safeIm,
                TrainingCommentExpandVO.SOURCE_FALLBACK);
    }

    private List<String> deriveNextFocus(NormalizedInput input) {
        List<String> focus = new ArrayList<>();
        for (String tag : input.tags()) {
            if (focus.size() >= 2) {
                break;
            }
            focus.add("针对「" + tag + "」放慢节奏专项巩固，做到动作定型");
        }
        if ("SUBJECT2".equals(input.subjectType())) {
            if (focus.size() < 2) {
                focus.add("强化离合半联动稳速控制，避免项目内中途停车或车速过快");
            }
            if (focus.size() < 3) {
                focus.add("完整串练场地五项并核对后视镜点位与转向灯使用");
            }
        } else {
            if (focus.size() < 2) {
                focus.add("严守起步/变道/靠边停车转向灯满 3 秒与左右观察习惯");
            }
            if (focus.size() < 3) {
                focus.add("加强学校/路口提前点刹减速与直线行驶远视微调训练");
            }
        }
        return focus.subList(0, Math.min(3, focus.size()));
    }

    private static String validateSubjectType(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "subjectType 不能为空，仅支持 SUBJECT2 或 SUBJECT3");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_SUBJECTS.contains(norm)) {
            throw new BusinessException(400, "subjectType 只能是 SUBJECT2 或 SUBJECT3");
        }
        return norm;
    }

    @Nullable
    private static Integer validateScore(@Nullable Integer score) {
        if (score != null && (score < 0 || score > 100)) {
            throw new BusinessException(400, "score 必须在 0 到 100 之间");
        }
        return score;
    }

    @Nullable
    private static BigDecimal validateDurationHours(@Nullable BigDecimal durationHours) {
        if (durationHours != null
                && (durationHours.compareTo(BigDecimal.ZERO) <= 0
                || durationHours.compareTo(MAX_DURATION_HOURS) > 0)) {
            throw new BusinessException(400, "durationHours 必须在 (0, 12.0] 之间");
        }
        return durationHours;
    }

    private static String validateTone(@Nullable String rawTone) {
        if (rawTone == null || rawTone.isBlank()) {
            return "BALANCED";
        }
        String norm = rawTone.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_TONES.contains(norm)) {
            throw new BusinessException(400, "tone 只能是 BALANCED、ENCOURAGING 或 STRICT");
        }
        return norm;
    }

    private static List<String> sanitizeTags(@Nullable List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : rawTags) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String clean = DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(raw), MAX_TAG_LEN);
            if (!clean.isEmpty() && seen.add(clean)) {
                result.add(clean);
            }
            if (result.size() >= MAX_TAGS) {
                break;
            }
        }
        return List.copyOf(result);
    }

    private static String sanitizeRawNotes(@Nullable String rawNotes) {
        if (rawNotes == null || rawNotes.isBlank()) {
            return "";
        }
        return DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(rawNotes), MAX_RAW_NOTES_LEN);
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

    private static String cleanMultilineText(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    public static String clampCodePoints(@Nullable String raw, int maxCodePoints) {
        if (raw == null || raw.isEmpty() || maxCodePoints <= 0) {
            return "";
        }
        int cpCount = raw.codePointCount(0, raw.length());
        if (cpCount <= maxCodePoints) {
            return raw;
        }
        int endIndex = raw.offsetByCodePoints(0, maxCodePoints);
        return raw.substring(0, endIndex);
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

    private static String subjectCn(String subjectType) {
        return "SUBJECT3".equals(subjectType) ? "科目三" : "科目二";
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    record NormalizedInput(
            String studentName,
            String subjectType,
            @Nullable Integer score,
            @Nullable BigDecimal durationHours,
            String tone,
            List<String> tags,
            String rawNotes) {
    }
}
