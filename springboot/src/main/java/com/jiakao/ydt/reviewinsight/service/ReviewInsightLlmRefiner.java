package com.jiakao.ydt.reviewinsight.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.reviewinsight.config.ReviewInsightProperties;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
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
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 轻量 AI 口碑语义精炼器（#5）。
 *
 * <p>优先经 {@link AgentModelResolver}（{@code SCHOOL}/{@code ADMIN}）+ {@link AgentModelClientCache}
 * （超时上限钳制 {@code <= 10s} 自动 0 重试）解析模型，解析失败显式回落 {@link HomeChatModelResolver}；
 * 复用 {@link FactGroundedAuthorOptions}、{@link StreamingThinkTagFilter#stripAll} 与
 * {@link RoleAgentSensitiveDataPolicy#redactModelText}，任一步骤异常静默返回 {@link Optional#empty()}
 * 保留确定性词典底座。</p>
 */
@Component
public class ReviewInsightLlmRefiner {

    private static final Logger log = LoggerFactory.getLogger(ReviewInsightLlmRefiner.class);
    private static final int MAX_SUMMARY_CHARS = 200;
    private static final int MAX_TAG_CHARS = 16;
    private static final int MAX_TAGS = 5;
    private static final int MAX_SAMPLE_TEXT_CHARS = 160;

    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ReviewInsightProperties properties;
    private final ObjectMapper objectMapper;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public ReviewInsightLlmRefiner(
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ReviewInsightProperties properties,
            ObjectMapper objectMapper) {
        this(
                agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable(),
                clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper);
    }

    public ReviewInsightLlmRefiner(
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ReviewInsightProperties properties,
            ObjectMapper objectMapper) {
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public Optional<RefinedResult> refine(
            String targetType,
            ReviewLexiconAnalyzer.AnalysisResult baseline,
            List<BizReview> reviews) {
        if (!properties.isEnabled() || !properties.isLlmEnabled() || baseline == null) {
            return Optional.empty();
        }
        if (baseline.textReviewCount() < properties.boundedMinTextReviewsForLlm()) {
            return Optional.empty();
        }

        List<String> snippets = buildRedactedSnippets(targetType, reviews);
        if (snippets.size() < properties.boundedMinTextReviewsForLlm()) {
            return Optional.empty();
        }

        String roleCode = "PLATFORM".equalsIgnoreCase(targetType) ? "ADMIN" : "SCHOOL";
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.REVIEW_INSIGHT,
                    roleCode,
                    null,
                    null,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                return Optional.empty();
            }
        }

        Duration timeout = Duration.ofMillis(properties.boundedLlmTimeoutMs());
        ResolvedClient client = resolveClient(targetType, timeout);
        if (client == null) {
            return Optional.empty();
        }

        List<Message> messages = buildMessages(targetType, baseline, snippets);
        try {
            String raw = callModelWithFallbackOptions(roleCode, client, messages);
            return parseRefinedOutput(raw, baseline, client.config().modelName());
        } catch (RuntimeException ex) {
            log.warn("review_insight_llm_refine_failed targetType={} errorType={}",
                    targetType, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private ResolvedClient resolveClient(String targetType, Duration timeout) {
        String roleCode = "PLATFORM".equalsIgnoreCase(targetType) ? "ADMIN" : "SCHOOL";
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseConfig = agentModelResolver.resolve(roleCode);
                if (baseConfig != null) {
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.REVIEW_INSIGHT)
                            : baseConfig;
                    ChatModel chatModel = clientCache.getOrCreate(routed, timeout);
                    if (chatModel != null) {
                        return new ResolvedClient(routed, baseConfig, chatModel);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("review_insight_role_model_resolve_failed role={} errorType={}, falling back to HOME_CHAT",
                        roleCode, ex.getClass().getSimpleName());
            }
        }
        if (homeChatModelResolver != null) {
            try {
                HomeChatModelResolver.ResolvedHomeChatClient fallback =
                        homeChatModelResolver.resolveChatModel(timeout);
                if (fallback != null && fallback.chatModel() != null && fallback.config() != null) {
                    ResolvedAgentModelConfig baseConfig = fallback.config();
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.REVIEW_INSIGHT)
                            : baseConfig;
                    boolean changed = !Objects.equals(routed.modelName(), baseConfig.modelName());
                    ChatModel chatModel = (changed && clientCache != null)
                            ? clientCache.getOrCreate(routed, timeout)
                            : fallback.chatModel();
                    return new ResolvedClient(routed, baseConfig, chatModel);
                }
            } catch (RuntimeException ex) {
                log.warn("review_insight_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(String roleCode, ResolvedClient client, List<Message> messages) {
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
                    null,
                    null,
                    FinopsFeatureCode.REVIEW_INSIGHT,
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

    private String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private List<String> buildRedactedSnippets(String targetType, List<BizReview> reviews) {
        if (reviews == null || reviews.isEmpty()) {
            return List.of();
        }
        int maxSamples = properties.boundedMaxSampleReviews();
        List<BizReview> sorted = reviews.stream()
                .filter(Objects::nonNull)
                .filter(r -> r.getContent() != null && !r.getContent().isBlank())
                .sorted(Comparator.comparing(BizReview::getCreateTime, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(BizReview::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(maxSamples)
                .toList();

        List<String> snippets = new ArrayList<>(sorted.size());
        for (BizReview r : sorted) {
            String clean = RoleAgentSensitiveDataPolicy.readableTableNames(
                    RoleAgentSensitiveDataPolicy.redactModelText(r.getContent()))
                    .replaceAll("[\\r\\n\\t]+", " ")
                    .trim();
            if (clean.isEmpty()) {
                continue;
            }
            if (clean.length() > MAX_SAMPLE_TEXT_CHARS) {
                clean = clean.substring(0, MAX_SAMPLE_TEXT_CHARS);
            }
            Integer star = "COACH".equalsIgnoreCase(targetType)
                    ? (r.getCoachStars() != null ? r.getCoachStars() : r.getSchoolStars())
                    : (r.getSchoolStars() != null ? r.getSchoolStars() : r.getCoachStars());
            snippets.add("[" + (star == null ? "-" : star) + "星] " + clean);
        }
        return snippets;
    }

    private List<Message> buildMessages(
            String targetType,
            ReviewLexiconAnalyzer.AnalysisResult baseline,
            List<String> snippets) {
        String systemPrompt = """
                你是「驾考直通车」口碑语义提炼助手。请严格依据提供的脱敏学员评价样本，提炼客观、克制的一句话口碑总结与高频优缺点短标签。
                要求：
                1. 严格输出单个 JSON 对象，格式为：
                   {"summaryText":"一句话客观总结（不超过120字）","pros":["正向短标签1","正向短标签2"],"cons":["待改善短标签1"]}
                2. pros 最多 4 个、cons 最多 4 个，每个标签 2 到 8 个中文字；若样本中没有明显槽点，cons 返回空数组 []，绝不强行编造。
                3. 严禁出现真实人名、手机号、身份证号、邮箱、英文内部字段或数据库表名，严禁编造样本中未提及的事实或分数。
                4. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        String scopeDesc = switch (targetType == null ? "" : targetType.toUpperCase(Locale.ROOT)) {
            case "COACH" -> "教练口碑";
            case "PLATFORM" -> "全平台口碑";
            default -> "驾校口碑";
        };
        StringBuilder user = new StringBuilder();
        user.append("分析对象：").append(scopeDesc)
                .append("（有效评价 ").append(baseline.reviewCount())
                .append(" 条，均分 ").append(baseline.avgStars()).append(" 分）。\n");
        if (!baseline.pros().isEmpty()) {
            user.append("词典初筛正向参考：");
            user.append(baseline.pros().stream().map(InsightTagVO::label).toList()).append('\n');
        }
        if (!baseline.cons().isEmpty()) {
            user.append("词典初筛待改善参考：");
            user.append(baseline.cons().stream().map(InsightTagVO::label).toList()).append('\n');
        }
        user.append("脱敏评价样本：\n");
        for (int i = 0; i < snippets.size(); i++) {
            user.append(i + 1).append(". ").append(snippets.get(i)).append('\n');
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<RefinedResult> parseRefinedOutput(
            String raw,
            ReviewLexiconAnalyzer.AnalysisResult baseline,
            String modelName) {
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
            String summary = cleanText(root.path("summaryText").asText(""));
            if (summary.length() > MAX_SUMMARY_CHARS) {
                summary = summary.substring(0, MAX_SUMMARY_CHARS);
            }
            if (summary.isEmpty()) {
                summary = baseline.summaryText();
            }

            Map<String, Integer> baselineProMap = toCountMap(baseline.pros());
            Map<String, Integer> baselineConMap = toCountMap(baseline.cons());

            List<InsightTagVO> pros = parseTags(root.path("pros"), baselineProMap);
            List<InsightTagVO> cons = parseTags(root.path("cons"), baselineConMap);

            if (pros.isEmpty() && !baseline.pros().isEmpty()) {
                pros = baseline.pros();
            }
            if (cons.isEmpty() && !baseline.cons().isEmpty() && !root.has("cons")) {
                cons = baseline.cons();
            }

            return Optional.of(new RefinedResult(summary, pros, cons, modelName));
        } catch (Exception ex) {
            log.warn("review_insight_llm_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private List<InsightTagVO> parseTags(JsonNode arrayNode, Map<String, Integer> baselineCounts) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<InsightTagVO> out = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            String rawLabel = item.isObject() ? item.path("label").asText("") : item.asText("");
            String label = cleanText(rawLabel);
            if (label.isEmpty() || label.length() > MAX_TAG_CHARS || !seen.add(label)) {
                continue;
            }
            Integer matchedCount = matchLexiconCount(label, baselineCounts);
            out.add(new InsightTagVO(label, matchedCount));
            if (out.size() >= MAX_TAGS) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private Integer matchLexiconCount(String label, Map<String, Integer> baselineCounts) {
        if (baselineCounts.containsKey(label)) {
            return baselineCounts.get(label);
        }
        for (Map.Entry<String, Integer> entry : baselineCounts.entrySet()) {
            String base = entry.getKey();
            if (label.contains(base) || base.contains(label)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static Map<String, Integer> toCountMap(List<InsightTagVO> tags) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (tags != null) {
            for (InsightTagVO tag : tags) {
                if (tag != null && tag.label() != null && tag.count() != null) {
                    map.put(tag.label(), tag.count());
                }
            }
        }
        return map;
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

    private static String cleanText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    public record RefinedResult(
            String summaryText,
            List<InsightTagVO> pros,
            List<InsightTagVO> cons,
            String modelName) {
        public RefinedResult {
            pros = List.copyOf(pros == null ? List.of() : pros);
            cons = List.copyOf(cons == null ? List.of() : cons);
        }
    }
}
