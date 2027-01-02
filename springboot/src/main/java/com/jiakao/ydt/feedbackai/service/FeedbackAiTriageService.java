package com.jiakao.ydt.feedbackai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO.SimilarFeedbackBrief;
import com.jiakao.ydt.feedback.dto.FeedbackCategoryCatalog;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedbackReply;
import com.jiakao.ydt.feedback.event.PlatformFeedbackSubmittedEvent;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackReplyMapper;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.feedbackai.config.FeedbackCopilotProperties;
import com.jiakao.ydt.feedbackai.dto.FeedbackClusterVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftRequest;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackTriageRequest;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.security.SecurityUser;
import jakarta.annotation.PreDestroy;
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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 平台反馈智能分诊、闭集共性聚类与官方回复草稿核心服务（#9）。
 *
 * <p>写库严格使用 {@link LambdaUpdateWrapper} 仅更新 6 个 {@code ai_*} 列，
 * 配合实体 {@code FieldStrategy.NEVER} 彻底防双向覆写；异步精炼单飞锁在拒绝与 {@code finally} 双重释放，
 * 乐观条件写库保护管理员手动重分诊不被滞后异步回写覆盖。</p>
 */
@Service
public class FeedbackAiTriageService {

    private static final Logger log = LoggerFactory.getLogger(FeedbackAiTriageService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;
    private static final int MAX_SUMMARY_CHARS = 180;
    private static final int MAX_DRAFT_CODE_POINTS = 800;

    private static final Set<String> VALID_SENTIMENTS = Set.of(
            FeedbackAiTriageVO.SENTIMENT_POSITIVE,
            FeedbackAiTriageVO.SENTIMENT_NEUTRAL,
            FeedbackAiTriageVO.SENTIMENT_FRUSTRATED,
            FeedbackAiTriageVO.SENTIMENT_ANGRY);
    private static final Set<String> VALID_AI_URGENCIES = Set.of(
            FeedbackAiTriageVO.URGENCY_LOW,
            FeedbackAiTriageVO.URGENCY_MEDIUM,
            FeedbackAiTriageVO.URGENCY_HIGH,
            FeedbackAiTriageVO.URGENCY_CRITICAL);
    private static final Set<String> VALID_SUGGESTED_STATUSES = Set.of(
            PlatformFeedbackService.STATUS_IN_PROGRESS,
            PlatformFeedbackService.STATUS_REPLIED,
            PlatformFeedbackService.STATUS_RESOLVED);

    private static final List<String> ANGRY_KEYWORDS = List.of(
            "投诉", "举报", "骗子", "诈骗", "欺诈", "垃圾", "太差", "恶劣", "气死",
            "12315", "维权", "忍无可忍", "毫无作为", "乱收费", "吃拿卡要", "恶意");
    private static final List<String> FRUSTRATED_KEYWORDS = List.of(
            "一直", "总是", "无法", "失败", "报错", "卡死", "异常", "不对", "有误",
            "太慢", "找不到", "打不开", "崩溃", "闪退", "漏掉", "没反应", "焦急", "急需", "扣错", "冲突");
    private static final List<String> POSITIVE_KEYWORDS = List.of(
            "感谢", "表扬", "很好", "不错", "好用", "点赞", "满意", "辛苦了", "建议增加", "希望支持");
    private static final List<String> CRITICAL_KEYWORDS = List.of(
            "安全事故", "违规收费", "资金安全", "无法考试", "账号被盗", "隐私泄露",
            "数据丢失", "12315", "投诉举报", "明天考试", "今天考试", "考试前");
    private static final List<String> HIGH_KEYWORDS = List.of(
            "报错", "无法登录", "无法预约", "崩溃", "闪退", "扣费", "退款", "退费",
            "差评申诉", "答案有误", "答案错", "紧急", "急需", "失败", "卡死", "冲突", "恶意差评");

    private final BizPlatformFeedbackMapper feedbackMapper;
    private final BizPlatformFeedbackReplyMapper replyMapper;
    private final FeedbackCopilotProperties properties;
    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    @Nullable
    private final DocumentRagSnippetLookup ragSnippetLookup;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Executor asyncExecutor;
    @Nullable
    private final ThreadPoolExecutor ownedPool;

    private final Set<Long> inFlightFeedbackIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Instant> lastManualTriageAt = new ConcurrentHashMap<>();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public FeedbackAiTriageService(
            BizPlatformFeedbackMapper feedbackMapper,
            BizPlatformFeedbackReplyMapper replyMapper,
            FeedbackCopilotProperties properties,
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ObjectProvider<DocumentRagSnippetLookup> ragSnippetLookupProvider,
            ObjectMapper objectMapper) {
        this.feedbackMapper = Objects.requireNonNull(feedbackMapper, "feedbackMapper");
        this.replyMapper = Objects.requireNonNull(replyMapper, "replyMapper");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.agentModelResolver = agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable();
        this.clientCache = clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable();
        this.homeChatModelResolver = homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable();
        this.ragSnippetLookup = ragSnippetLookupProvider == null ? null : ragSnippetLookupProvider.getIfAvailable();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Clock.system(SHANGHAI_ZONE);
        AtomicInteger seq = new AtomicInteger(1);
        this.ownedPool = new ThreadPoolExecutor(
                1, 2, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "feedback-ai-triage-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
        this.asyncExecutor = this.ownedPool;
    }

    /** 仅供单元测试注入可控时钟与执行器。 */
    public FeedbackAiTriageService(
            BizPlatformFeedbackMapper feedbackMapper,
            BizPlatformFeedbackReplyMapper replyMapper,
            FeedbackCopilotProperties properties,
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            @Nullable DocumentRagSnippetLookup ragSnippetLookup,
            ObjectMapper objectMapper,
            @Nullable Clock clock,
            @Nullable Executor asyncExecutor) {
        this.feedbackMapper = Objects.requireNonNull(feedbackMapper, "feedbackMapper");
        this.replyMapper = Objects.requireNonNull(replyMapper, "replyMapper");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.ragSnippetLookup = ragSnippetLookup;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        this.asyncExecutor = asyncExecutor == null ? Runnable::run : asyncExecutor;
        this.ownedPool = null;
    }

    @PreDestroy
    public void destroy() {
        if (ownedPool != null) {
            ownedPool.shutdownNow();
        }
    }

    /**
     * 事务提交后监听消费入口：先同步条件写 0ms 规则分诊，再单飞异步 LLM 乐观精炼。
     */
    public void onFeedbackSubmitted(PlatformFeedbackSubmittedEvent event) {
        if (event == null || event.feedbackId() == null || !properties.isEnabled()) {
            return;
        }
        BizPlatformFeedback fb = feedbackMapper.selectById(event.feedbackId());
        if (fb == null) {
            return;
        }
        TriageResult rule = computeRuleTriage(fb);
        LocalDateTime ruleTs = nowLocal();
        persistInitialRuleIfUntriaged(fb.getId(), rule, ruleTs);

        if (!properties.isLlmEnabled()) {
            return;
        }
        Long feedbackId = fb.getId();
        if (!inFlightFeedbackIds.add(feedbackId)) {
            return;
        }
        try {
            asyncExecutor.execute(TraceMdcSupport.wrap(() -> {
                try {
                    Optional<TriageResult> refinedOpt = refineTriageWithLlm(fb, rule);
                    if (refinedOpt.isPresent()) {
                        persistOptimisticAsyncLlmTriage(feedbackId, refinedOpt.get(), ruleTs, nowLocal());
                    }
                } catch (Throwable ex) {
                    log.warn("feedback_ai_async_triage_failed feedbackId={} errorType={}",
                            feedbackId, ex.getClass().getSimpleName());
                } finally {
                    inFlightFeedbackIds.remove(feedbackId);
                }
            }));
        } catch (Throwable ex) {
            inFlightFeedbackIds.remove(feedbackId);
            log.warn("feedback_ai_async_triage_rejected feedbackId={} errorType={}",
                    feedbackId, ex.getClass().getSimpleName());
        }
    }

    /**
     * 查询近 N 天共性反馈聚类（遇历史未分诊单先懒补算持久化规则分诊，保证点击筛选 100% 命中）。
     */
    public List<FeedbackClusterVO> listClusters(int rawDays, int rawLimit) {
        int days = Math.max(1, Math.min(90, rawDays <= 0 ? 30 : rawDays));
        int limit = Math.max(1, Math.min(20, rawLimit <= 0 ? 6 : rawLimit));
        LocalDateTime since = nowLocal().minusDays(days);

        List<BizPlatformFeedback> rows = safeList(feedbackMapper.selectList(
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .ge(BizPlatformFeedback::getCreateTime, since)
                        .orderByDesc(BizPlatformFeedback::getCreateTime)
                        .orderByDesc(BizPlatformFeedback::getId)));
        if (rows.isEmpty()) {
            return List.of();
        }

        LocalDateTime backfillNow = nowLocal();
        Map<String, ClusterAcc> buckets = new LinkedHashMap<>();
        for (BizPlatformFeedback fb : rows) {
            if (fb == null || fb.getId() == null) {
                continue;
            }
            String clusterKey = fb.getAiClusterKey();
            String aiUrgency = fb.getAiUrgency();
            if (clusterKey == null || clusterKey.isBlank()) {
                TriageResult rule = computeRuleTriage(fb);
                persistLazyBackfillIfClusterNull(fb.getId(), rule, backfillNow);
                clusterKey = rule.clusterKey();
                aiUrgency = rule.aiUrgency();
                fb.setAiClusterKey(clusterKey);
                fb.setAiUrgency(aiUrgency);
                fb.setAiSentiment(rule.sentiment());
                fb.setAiSummary(rule.summary());
                fb.setAiTriageSource(FeedbackAiTriageVO.SOURCE_RULE);
                fb.setAiTriagedAt(backfillNow);
            }
            String normalizedKey = clusterKey.trim();
            ClusterAcc acc = buckets.computeIfAbsent(normalizedKey,
                    k -> new ClusterAcc(k, FeedbackClusterCatalog.clusterLabel(k, fb.getSubmitterRole())));
            acc.record(fb, aiUrgency);
        }

        return buckets.values().stream()
                .sorted(Comparator.comparingInt(ClusterAcc::openCount).reversed()
                        .thenComparing(Comparator.comparingInt(ClusterAcc::highUrgencyCount).reversed())
                        .thenComparing(Comparator.comparingInt(ClusterAcc::totalCount).reversed())
                        .thenComparing(ClusterAcc::latestAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(limit)
                .map(ClusterAcc::toVo)
                .toList();
    }

    /**
     * 手动/按需对单条反馈执行分诊（仅管理员，带 20s 原子冷却与单条精准列更新）。
     */
    public FeedbackAiTriageVO triageFeedback(
            SecurityUser admin,
            Long feedbackId,
            @Nullable FeedbackTriageRequest request) {
        requireAdmin(admin);
        if (feedbackId == null || feedbackId <= 0) {
            throw new BusinessException(400, "反馈 ID 无效");
        }
        BizPlatformFeedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) {
            throw new BusinessException(404, "反馈记录不存在");
        }

        boolean forceRefresh = request != null && request.isForceRefresh();
        if (!forceRefresh
                && FeedbackAiTriageVO.SOURCE_LLM.equalsIgnoreCase(fb.getAiTriageSource())
                && fb.getAiTriagedAt() != null) {
            return buildTriageVoWithSimilar(fb, 0);
        }

        int remaining = tryAcquireTriageCooldown(feedbackId);
        if (remaining > 0) {
            if (hasTriageMetadata(fb)) {
                return buildTriageVoWithSimilar(fb, remaining);
            }
            TriageResult rule = computeRuleTriage(fb);
            LocalDateTime now = nowLocal();
            persistInitialRuleIfUntriaged(feedbackId, rule, now);
            BizPlatformFeedback latest = feedbackMapper.selectById(feedbackId);
            if (latest != null && hasTriageMetadata(latest)) {
                return buildTriageVoWithSimilar(latest, remaining);
            }
            applyTriageToEntityInMemory(fb, rule, now);
            return buildTriageVoWithSimilar(fb, remaining);
        }

        TriageResult rule = computeRuleTriage(fb);
        TriageResult chosen = rule;
        if (properties.isEnabled() && properties.isLlmEnabled()) {
            chosen = refineTriageWithLlm(fb, rule).orElse(rule);
        }
        LocalDateTime now = nowLocal();
        persistTriageColumns(feedbackId, chosen, now);
        applyTriageToEntityInMemory(fb, chosen, now);
        return buildTriageVoWithSimilar(fb, 0);
    }

    /**
     * 结合脱敏工单上下文、近 4 条回复与可选文档知识库生成官方回复草稿（仅预填，不自动发）。
     */
    public FeedbackReplyDraftVO generateReplyDraft(
            SecurityUser admin,
            Long feedbackId,
            @Nullable FeedbackReplyDraftRequest request) {
        requireAdmin(admin);
        if (feedbackId == null || feedbackId <= 0) {
            throw new BusinessException(400, "反馈 ID 无效");
        }
        BizPlatformFeedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) {
            throw new BusinessException(404, "反馈记录不存在");
        }

        String tone = request == null ? FeedbackReplyDraftRequest.TONE_OFFICIAL : request.normalizedTone();
        List<BizPlatformFeedbackReply> recentReplies = loadRecentRepliesChronological(feedbackId, 4);
        String clusterKey = (fb.getAiClusterKey() != null && !fb.getAiClusterKey().isBlank())
                ? fb.getAiClusterKey().trim()
                : FeedbackClusterCatalog.matchRuleClusterKey(fb.getCategory(), fb.getTitle(), fb.getContent());
        int similarCount = querySimilarOpenFeedbacks(feedbackId, clusterKey).size();

        String safeTitle = sanitizeText(fb.getTitle(), 120);
        String safeContent = sanitizeText(fb.getContent(), 600);
        Map<String, String> safeContext = sanitizeContextSnapshot(fb.getContextSnapshotJson());
        List<DocumentSnippet> ragSnippets = fetchRagSnippets(safeTitle, safeContent);
        List<String> ragEvidence = ragSnippets.stream()
                .map(s -> "《" + s.title() + "》：" + ChatMessageService.truncateCodePoints(s.summary(), 90))
                .toList();

        LocalDateTime now = nowLocal();
        FeedbackReplyDraftVO baseline = buildDeterministicReplyDraft(
                fb, tone, clusterKey, similarCount, ragEvidence, now);

        if (!properties.isEnabled() || !properties.isLlmEnabled()) {
            return baseline;
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.FEEDBACK_AI,
                    Roles.ADMIN,
                    admin.getId(),
                    admin.getSchoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return baseline;
            }
        }

        ResolvedClient client = resolveModelClient();
        if (client == null) {
            return baseline;
        }

        try {
            List<Message> messages = buildReplyDraftMessages(
                    fb, tone, clusterKey, safeTitle, safeContent, safeContext, recentReplies, similarCount, ragSnippets);
            String raw = callModelWithFallbackOptions(admin.getId(), client, messages);
            return parseReplyDraftOutput(raw, baseline, ragEvidence, now).orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("feedback_ai_reply_draft_llm_failed feedbackId={} errorType={}",
                    feedbackId, ex.getClass().getSimpleName());
            return baseline;
        }
    }

    /** 确定性规则分诊（0ms、无外部网络、全链路 PII 脱敏）。 */
    public TriageResult computeRuleTriage(BizPlatformFeedback fb) {
        String title = fb.getTitle() == null ? "" : fb.getTitle();
        String content = fb.getContent() == null ? "" : fb.getContent();
        String combined = (title + " " + content).toLowerCase(Locale.ROOT);

        String sentiment = detectSentiment(combined);
        String aiUrgency = detectUrgency(combined, sentiment, fb.getCategory(), fb.getUrgency());
        String clusterKey = FeedbackClusterCatalog.matchRuleClusterKey(fb.getCategory(), title, content);
        String summary = buildRedactedRuleSummary(fb.getSubmitterRole(), fb.getCategory(), title, content);
        return new TriageResult(sentiment, aiUrgency, clusterKey, summary, FeedbackAiTriageVO.SOURCE_RULE);
    }

    private Optional<TriageResult> refineTriageWithLlm(BizPlatformFeedback fb, TriageResult baseline) {
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.FEEDBACK_AI,
                    Roles.ADMIN,
                    null,
                    null,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return Optional.empty();
            }
        }
        ResolvedClient client = resolveModelClient();
        if (client == null) {
            return Optional.empty();
        }
        String safeTitle = sanitizeText(fb.getTitle(), 120);
        String safeContent = sanitizeText(fb.getContent(), 600);
        Map<String, String> safeContext = sanitizeContextSnapshot(fb.getContextSnapshotJson());
        List<String> allowedClusters = FeedbackClusterCatalog.allowedKeysForCategory(fb.getCategory());

        String systemPrompt = """
                你是「驾考直通车」平台客服工单分诊助手，服务于平台管理员。
                请根据脱敏后的工单信息输出客观的情绪、真实紧急度、闭集聚类键与一句话核心诉求摘要。
                严格要求：
                1. 仅输出单个 JSON 对象：
                   {
                     "sentiment": "POSITIVE|NEUTRAL|FRUSTRATED|ANGRY",
                     "aiUrgency": "LOW|MEDIUM|HIGH|CRITICAL",
                     "clusterKey": "必须严格从候选聚类键列表中原样选一个",
                     "summary": "脱敏一句话核心诉求摘要（<=120字）"
                   }
                2. clusterKey 必须严格取自给定的候选闭集列表，严禁自由造词。
                3. summary 严禁出现手机号、身份证号、邮箱、真实全名、数据库表名或英文内部字段名。
                4. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("提交人角色：").append(roleLabel(fb.getSubmitterRole())).append('\n');
        user.append("分类：").append(FeedbackCategoryCatalog.labelOf(fb.getSubmitterRole(), fb.getCategory()))
                .append("（").append(fb.getCategory()).append("）\n");
        user.append("用户自选紧急度：").append(fb.getUrgency()).append('\n');
        user.append("候选闭集 clusterKey 列表：").append(allowedClusters).append('\n');
        if (!safeContext.isEmpty()) {
            user.append("脱敏上下文：").append(safeContext).append('\n');
        }
        user.append("标题：").append(safeTitle).append('\n');
        user.append("正文：").append(safeContent).append('\n');

        try {
            String raw = callModelWithFallbackOptions(
                    null, client, List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString())));
            return parseTriageOutput(raw, fb, baseline);
        } catch (RuntimeException ex) {
            log.warn("feedback_ai_triage_llm_failed feedbackId={} errorType={}",
                    fb.getId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<TriageResult> parseTriageOutput(String raw, BizPlatformFeedback fb, TriageResult baseline) {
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
            String sentiment = normalizeEnum(root.path("sentiment").asText(""), VALID_SENTIMENTS, baseline.sentiment());
            String aiUrgency = normalizeEnum(root.path("aiUrgency").asText(""), VALID_AI_URGENCIES, baseline.aiUrgency());
            String clusterKey = FeedbackClusterCatalog.normalizeToClosedSet(
                    fb.getCategory(), root.path("clusterKey").asText(""), fb.getTitle(), fb.getContent());
            String summary = sanitizeText(root.path("summary").asText(""), MAX_SUMMARY_CHARS);
            if (summary.isEmpty()) {
                summary = baseline.summary();
            }
            return Optional.of(new TriageResult(
                    sentiment, aiUrgency, clusterKey, summary, FeedbackAiTriageVO.SOURCE_LLM));
        } catch (Exception ex) {
            log.warn("feedback_ai_triage_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private List<Message> buildReplyDraftMessages(
            BizPlatformFeedback fb,
            String tone,
            String clusterKey,
            String safeTitle,
            String safeContent,
            Map<String, String> safeContext,
            List<BizPlatformFeedbackReply> recentReplies,
            int similarCount,
            List<DocumentSnippet> ragSnippets) {
        String toneInstruction = switch (tone) {
            case FeedbackReplyDraftRequest.TONE_EMPATHETIC -> "温和安抚型：先共情致歉再明确核查与跟进步骤，语气诚恳暖心。";
            case FeedbackReplyDraftRequest.TONE_CONCISE -> "精炼高效型：直奔问题核心、处理结论与下一步安排，控制在 180 字以内。";
            default -> "官方规范型：客观专业、结构清晰，体现平台核查严谨度与明确响应时效。";
        };
        String systemPrompt = """
                你是「驾考直通车」平台官方客服运营助手，正在为管理员起草一条平台反馈的回复草稿（管理员审核修改后才会发送）。
                严格要求：
                1. 仅输出单个 JSON 对象：
                   {
                     "draftText": "面向提交人的官方回复草稿正文（中文，不超过 600 字）",
                     "suggestedStatus": "IN_PROGRESS|REPLIED|RESOLVED",
                     "checkPoints": ["管理员发送前需人工核实的检查项1", "检查项2"]
                   }
                2. 严禁编造具体版本号（如 V2.4.1）、未经证实的固定发布/处理时限（如“7个工作日内上线”“下周二修复”）、不存在的菜单路径（如“我的—帮助与反馈”）、具体退款金额、赔付承诺或“已自动修复”等声明；如需引导用户跟进进度，请统一指明前往工作台「消息中心 → 平台服务通知」查看或回复本工单。
                3. 严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                4. checkPoints 提供 2 到 4 条简洁核查要点。
                5. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("期望语气：").append(toneInstruction).append('\n');
        user.append("提交人角色：").append(roleLabel(fb.getSubmitterRole())).append('\n');
        user.append("反馈分类：").append(FeedbackCategoryCatalog.labelOf(fb.getSubmitterRole(), fb.getCategory())).append('\n');
        user.append("共性聚类：").append(FeedbackClusterCatalog.clusterLabel(clusterKey, fb.getSubmitterRole()))
                .append("（近 30 天同簇其他未解决工单 ").append(similarCount).append(" 条）\n");
        user.append("当前状态：").append(fb.getStatus()).append("；AI 评估紧急度：")
                .append(fb.getAiUrgency() == null ? "MEDIUM" : fb.getAiUrgency()).append('\n');
        if (!safeContext.isEmpty()) {
            user.append("脱敏上下文：").append(safeContext).append('\n');
        }
        user.append("工单标题：").append(safeTitle).append('\n');
        user.append("工单正文：").append(safeContent).append('\n');
        if (!recentReplies.isEmpty()) {
            user.append("近期沟通记录：\n");
            for (BizPlatformFeedbackReply r : recentReplies) {
                user.append("- [").append(roleLabel(r.getSenderRole())).append("] ")
                        .append(sanitizeText(r.getContent(), 200)).append('\n');
            }
        }
        if (!ragSnippets.isEmpty()) {
            user.append("驾考/平台知识库参考片段：\n");
            for (int i = 0; i < ragSnippets.size(); i++) {
                DocumentSnippet s = ragSnippets.get(i);
                user.append(i + 1).append(". [").append(s.title()).append("] ").append(s.summary()).append('\n');
            }
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<FeedbackReplyDraftVO> parseReplyDraftOutput(
            String raw,
            FeedbackReplyDraftVO baseline,
            List<String> ragEvidence,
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
            String draftText = sanitizeMultilineText(root.path("draftText").asText(""), MAX_DRAFT_CODE_POINTS);
            draftText = sanitizeReplyHallucinations(draftText);
            if (draftText.length() < 12) {
                return Optional.empty();
            }
            String suggestedStatus = normalizeEnum(
                    root.path("suggestedStatus").asText(""), VALID_SUGGESTED_STATUSES, baseline.suggestedStatus());

            List<String> checkPoints = new ArrayList<>();
            JsonNode cpNode = root.path("checkPoints");
            if (cpNode.isArray()) {
                Set<String> seen = new LinkedHashSet<>();
                for (JsonNode item : cpNode) {
                    String cp = sanitizeText(item.asText(""), 80);
                    if (!cp.isEmpty() && seen.add(cp)) {
                        checkPoints.add(cp);
                    }
                    if (checkPoints.size() >= 4) {
                        break;
                    }
                }
            }
            if (checkPoints.isEmpty()) {
                checkPoints = baseline.checkPoints();
            }

            return Optional.of(new FeedbackReplyDraftVO(
                    draftText,
                    suggestedStatus,
                    checkPoints,
                    ragEvidence,
                    FeedbackReplyDraftVO.SOURCE_LLM,
                    now));
        } catch (Exception ex) {
            log.warn("feedback_ai_reply_draft_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private FeedbackReplyDraftVO buildDeterministicReplyDraft(
            BizPlatformFeedback fb,
            String tone,
            String clusterKey,
            int similarCount,
            List<String> ragEvidence,
            LocalDateTime now) {
        String roleCn = roleLabel(fb.getSubmitterRole());
        String catLabel = FeedbackCategoryCatalog.labelOf(fb.getSubmitterRole(), fb.getCategory());
        String safeTitle = sanitizeText(fb.getTitle(), 60);
        String aiUrgency = fb.getAiUrgency() == null ? FeedbackAiTriageVO.URGENCY_MEDIUM : fb.getAiUrgency();
        boolean highPriority = FeedbackAiTriageVO.URGENCY_HIGH.equals(aiUrgency)
                || FeedbackAiTriageVO.URGENCY_CRITICAL.equals(aiUrgency);

        String opening = switch (tone) {
            case FeedbackReplyDraftRequest.TONE_EMPATHETIC ->
                    "您好，非常抱歉给您的使用带来了不便，也感谢您及时向平台反馈「" + safeTitle + "」。";
            case FeedbackReplyDraftRequest.TONE_CONCISE ->
                    "您好，您反馈的「" + safeTitle + "」（" + catLabel + "）平台已收到并登记核查。";
            default ->
                    "您好，感谢您向「驾考直通车」提交关于「" + safeTitle + "」的反馈（分类：" + catLabel + "）。";
        };

        String body;
        String suggestedStatus;
        if (highPriority) {
            body = "我们已将该问题标记为优先处理事项，正在结合您的" + roleCn + "账号记录进行人工核实"
                    + (similarCount > 0 ? "（同时已关联同类共性反馈一并排查）" : "")
                    + "。核实完成后将第一时间在本工单内向您同步明确处理方案，如有补充截图或时间点欢迎直接在此回复。";
            suggestedStatus = PlatformFeedbackService.STATUS_IN_PROGRESS;
        } else if ("PRODUCT_SUGGESTION".equalsIgnoreCase(fb.getCategory())) {
            body = "您的建议非常宝贵，我们已同步记录至产品优化需求池，后续迭代会结合多数用户反馈综合评估推进。如您还有其他体验建议，欢迎随时补充。";
            suggestedStatus = PlatformFeedbackService.STATUS_REPLIED;
        } else {
            body = "我们已收到您的具体诉求并转交对应专员核实"
                    + (similarCount > 0 ? "（已纳入近阶段同类问题统一跟进）" : "")
                    + "。请您关注本工单后续进展，若问题已解决也可点击确认结单；如需进一步协助，请直接补充说明。";
            suggestedStatus = PlatformFeedbackService.STATUS_REPLIED;
        }

        String draftText = ChatMessageService.truncateCodePoints(opening + "\n\n" + body, MAX_DRAFT_CODE_POINTS);

        List<String> checkPoints = new ArrayList<>();
        checkPoints.add("核对提交人角色（" + roleCn + "）与工单所述业务记录是否一致");
        if (similarCount > 0) {
            checkPoints.add("近 30 天同簇「" + FeedbackClusterCatalog.clusterLabel(clusterKey, fb.getSubmitterRole())
                    + "」另有 " + similarCount + " 条未解决工单，建议确认是否为共性问题");
        }
        if ("QUESTION_AI".equalsIgnoreCase(fb.getCategory())) {
            checkPoints.add("如涉及题库错题或解析误差，发送前请确认已在题库管理完成修订并同步知识库");
        } else if ("DATA_APPEAL".equalsIgnoreCase(fb.getCategory()) || "TEACHING_SERVICE".equalsIgnoreCase(fb.getCategory())) {
            checkPoints.add("严禁在核实前承诺退款金额或直接删评，需按平台申诉规范留存核查凭证");
        } else {
            checkPoints.add("确认预计跟进时效与流转状态（处理中/已回复/已解决）符合当前核查进度");
        }

        return new FeedbackReplyDraftVO(
                draftText,
                suggestedStatus,
                checkPoints,
                ragEvidence,
                FeedbackReplyDraftVO.SOURCE_RULE,
                now);
    }

    private void persistInitialRuleIfUntriaged(Long feedbackId, TriageResult result, LocalDateTime triagedAt) {
        feedbackMapper.update(null, new LambdaUpdateWrapper<BizPlatformFeedback>()
                .eq(BizPlatformFeedback::getId, feedbackId)
                .isNull(BizPlatformFeedback::getAiTriagedAt)
                .set(BizPlatformFeedback::getAiSentiment, result.sentiment())
                .set(BizPlatformFeedback::getAiUrgency, result.aiUrgency())
                .set(BizPlatformFeedback::getAiClusterKey, result.clusterKey())
                .set(BizPlatformFeedback::getAiSummary, result.summary())
                .set(BizPlatformFeedback::getAiTriageSource, result.source())
                .set(BizPlatformFeedback::getAiTriagedAt, triagedAt));
    }

    private void persistLazyBackfillIfClusterNull(Long feedbackId, TriageResult result, LocalDateTime triagedAt) {
        feedbackMapper.update(null, new LambdaUpdateWrapper<BizPlatformFeedback>()
                .eq(BizPlatformFeedback::getId, feedbackId)
                .isNull(BizPlatformFeedback::getAiClusterKey)
                .set(BizPlatformFeedback::getAiSentiment, result.sentiment())
                .set(BizPlatformFeedback::getAiUrgency, result.aiUrgency())
                .set(BizPlatformFeedback::getAiClusterKey, result.clusterKey())
                .set(BizPlatformFeedback::getAiSummary, result.summary())
                .set(BizPlatformFeedback::getAiTriageSource, result.source())
                .set(BizPlatformFeedback::getAiTriagedAt, triagedAt));
    }

    private void persistOptimisticAsyncLlmTriage(
            Long feedbackId,
            TriageResult result,
            LocalDateTime ruleTs,
            LocalDateTime now) {
        feedbackMapper.update(null, new LambdaUpdateWrapper<BizPlatformFeedback>()
                .eq(BizPlatformFeedback::getId, feedbackId)
                .and(w -> w.isNull(BizPlatformFeedback::getAiTriageSource)
                        .or().eq(BizPlatformFeedback::getAiTriageSource, FeedbackAiTriageVO.SOURCE_RULE))
                .and(w -> w.isNull(BizPlatformFeedback::getAiTriagedAt)
                        .or().le(BizPlatformFeedback::getAiTriagedAt, ruleTs))
                .set(BizPlatformFeedback::getAiSentiment, result.sentiment())
                .set(BizPlatformFeedback::getAiUrgency, result.aiUrgency())
                .set(BizPlatformFeedback::getAiClusterKey, result.clusterKey())
                .set(BizPlatformFeedback::getAiSummary, result.summary())
                .set(BizPlatformFeedback::getAiTriageSource, result.source())
                .set(BizPlatformFeedback::getAiTriagedAt, now));
    }

    private void persistTriageColumns(Long feedbackId, TriageResult result, LocalDateTime now) {
        feedbackMapper.update(null, new LambdaUpdateWrapper<BizPlatformFeedback>()
                .eq(BizPlatformFeedback::getId, feedbackId)
                .set(BizPlatformFeedback::getAiSentiment, result.sentiment())
                .set(BizPlatformFeedback::getAiUrgency, result.aiUrgency())
                .set(BizPlatformFeedback::getAiClusterKey, result.clusterKey())
                .set(BizPlatformFeedback::getAiSummary, result.summary())
                .set(BizPlatformFeedback::getAiTriageSource, result.source())
                .set(BizPlatformFeedback::getAiTriagedAt, now));
    }

    private void applyTriageToEntityInMemory(BizPlatformFeedback fb, TriageResult result, LocalDateTime now) {
        fb.setAiSentiment(result.sentiment());
        fb.setAiUrgency(result.aiUrgency());
        fb.setAiClusterKey(result.clusterKey());
        fb.setAiSummary(result.summary());
        fb.setAiTriageSource(result.source());
        fb.setAiTriagedAt(now);
    }

    private FeedbackAiTriageVO buildTriageVoWithSimilar(BizPlatformFeedback fb, int cooldownRemaining) {
        String clusterKey = fb.getAiClusterKey() == null ? "" : fb.getAiClusterKey().trim();
        List<BizPlatformFeedback> similar = clusterKey.isEmpty()
                ? List.of()
                : querySimilarOpenFeedbacks(fb.getId(), clusterKey);
        List<SimilarFeedbackBrief> briefs = similar.stream()
                .limit(5)
                .map(s -> new SimilarFeedbackBrief(
                        s.getId(), s.getTitle(), s.getStatus(), s.getUrgency(), s.getAiUrgency(), s.getCreateTime()))
                .toList();
        return new FeedbackAiTriageVO(
                fb.getAiSentiment(),
                fb.getAiUrgency(),
                FeedbackAiTriageVO.computeUrgencyMismatch(fb.getUrgency(), fb.getAiUrgency()),
                clusterKey,
                FeedbackClusterCatalog.clusterLabel(clusterKey, fb.getSubmitterRole()),
                fb.getAiSummary() == null ? "" : fb.getAiSummary(),
                fb.getAiTriageSource(),
                fb.getAiTriagedAt(),
                similar.size(),
                briefs,
                cooldownRemaining);
    }

    private List<BizPlatformFeedback> querySimilarOpenFeedbacks(Long selfId, String clusterKey) {
        if (clusterKey == null || clusterKey.isBlank()) {
            return List.of();
        }
        LocalDateTime since = nowLocal().minusDays(30);
        List<BizPlatformFeedback> list = safeList(feedbackMapper.selectList(
                new LambdaQueryWrapper<BizPlatformFeedback>()
                        .select(BizPlatformFeedback::getId,
                                BizPlatformFeedback::getTitle,
                                BizPlatformFeedback::getStatus,
                                BizPlatformFeedback::getUrgency,
                                BizPlatformFeedback::getAiUrgency,
                                BizPlatformFeedback::getCreateTime)
                        .eq(BizPlatformFeedback::getAiClusterKey, clusterKey.trim())
                        .ne(BizPlatformFeedback::getStatus, PlatformFeedbackService.STATUS_RESOLVED)
                        .ne(selfId != null, BizPlatformFeedback::getId, selfId)
                        .ge(BizPlatformFeedback::getCreateTime, since)
                        .orderByDesc(BizPlatformFeedback::getCreateTime)
                        .orderByDesc(BizPlatformFeedback::getId)));
        return list.stream()
                .filter(item -> item != null && !Objects.equals(item.getId(), selfId))
                .toList();
    }

    private List<BizPlatformFeedbackReply> loadRecentRepliesChronological(Long feedbackId, int limit) {
        List<BizPlatformFeedbackReply> desc = safeList(replyMapper.selectList(
                new LambdaQueryWrapper<BizPlatformFeedbackReply>()
                        .eq(BizPlatformFeedbackReply::getFeedbackId, feedbackId)
                        .orderByDesc(BizPlatformFeedbackReply::getId)
                        .last("LIMIT " + Math.max(1, limit))));
        if (desc.isEmpty()) {
            return List.of();
        }
        List<BizPlatformFeedbackReply> copy = new ArrayList<>(desc);
        Collections.reverse(copy);
        return copy;
    }

    private List<DocumentSnippet> fetchRagSnippets(String safeTitle, String safeContent) {
        if (ragSnippetLookup == null) {
            return List.of();
        }
        String query = (safeTitle + " " + safeContent).trim();
        if (query.isEmpty()) {
            return List.of();
        }
        return ragSnippetLookup.lookup(query, null, properties.boundedRagTimeoutMs());
    }

    private int tryAcquireTriageCooldown(Long feedbackId) {
        int cooldown = properties.boundedTriageCooldownSeconds();
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        AtomicInteger remainingOut = new AtomicInteger(0);
        lastManualTriageAt.compute(feedbackId, (k, existing) -> {
            if (existing != null) {
                long elapsed = Duration.between(existing, now).getSeconds();
                if (elapsed < cooldown) {
                    remainingOut.set((int) Math.max(1L, cooldown - elapsed));
                    return existing;
                }
            }
            return now;
        });
        if (lastManualTriageAt.size() > COOLDOWN_CLEANUP_THRESHOLD) {
            Instant cutoff = now.minusSeconds(cooldown);
            lastManualTriageAt.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
        }
        return remainingOut.get();
    }

    @Nullable
    private ResolvedClient resolveModelClient() {
        Duration timeout = Duration.ofMillis(properties.boundedLlmTimeoutMs());
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseCfg = agentModelResolver.resolve(Roles.ADMIN);
                if (baseCfg != null) {
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.FEEDBACK_AI)
                            : baseCfg;
                    ChatModel model = clientCache.getOrCreate(routed, timeout);
                    if (model != null) {
                        return new ResolvedClient(routed, baseCfg, model);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("feedback_ai_admin_model_resolve_failed errorType={}, falling back to HOME_CHAT",
                        ex.getClass().getSimpleName());
            }
        }
        if (homeChatModelResolver != null) {
            try {
                HomeChatModelResolver.ResolvedHomeChatClient fallback =
                        homeChatModelResolver.resolveChatModel(timeout);
                if (fallback != null && fallback.chatModel() != null && fallback.config() != null) {
                    ResolvedAgentModelConfig baseCfg = fallback.config();
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.FEEDBACK_AI)
                            : baseCfg;
                    boolean changed = !Objects.equals(routed.modelName(), baseCfg.modelName());
                    ChatModel model = (changed && clientCache != null)
                            ? clientCache.getOrCreate(routed, timeout)
                            : fallback.chatModel();
                    return new ResolvedClient(routed, baseCfg, model);
                }
            } catch (RuntimeException ex) {
                log.warn("feedback_ai_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            @Nullable Long adminUserId,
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
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    Roles.ADMIN,
                    adminUserId,
                    null,
                    FinopsFeatureCode.FEEDBACK_AI,
                    null,
                    cfg,
                    client.baseConfig(),
                    FinopsTierLevel.LIGHT.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private static final Map<String, String> SAFE_CONTEXT_LABELS = Map.of(
            "roleLabel", "提交人角色",
            "learningStage", "学车阶段",
            "hasCoach", "是否绑定教练",
            "schoolName", "所属驾校",
            "specialty", "带教专长",
            "activeStudentCount", "在训学员数",
            "city", "所在城市");

    private Map<String, String> sanitizeContextSnapshot(@Nullable String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(json, new TypeReference<>() {});
            if (raw == null || raw.isEmpty()) {
                return Map.of();
            }
            Map<String, String> safe = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : raw.entrySet()) {
                String k = entry.getKey();
                Object v = entry.getValue();
                if (k == null || v == null) {
                    continue;
                }
                // Whitelist only non-PII operational context keys and translate to Chinese labels
                // (drops displayName, schoolId, userId, phone, idCard, email and any unknown internal fields)
                String zhLabel = SAFE_CONTEXT_LABELS.get(k);
                if (zhLabel == null) {
                    continue;
                }
                String val = sanitizeText(String.valueOf(v), 80);
                if (!val.isEmpty()) {
                    safe.put(zhLabel, val);
                }
            }
            return safe;
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static String detectSentiment(String combined) {
        for (String kw : ANGRY_KEYWORDS) {
            if (combined.contains(kw)) {
                return FeedbackAiTriageVO.SENTIMENT_ANGRY;
            }
        }
        for (String kw : FRUSTRATED_KEYWORDS) {
            if (combined.contains(kw)) {
                return FeedbackAiTriageVO.SENTIMENT_FRUSTRATED;
            }
        }
        for (String kw : POSITIVE_KEYWORDS) {
            if (combined.contains(kw)) {
                return FeedbackAiTriageVO.SENTIMENT_POSITIVE;
            }
        }
        return FeedbackAiTriageVO.SENTIMENT_NEUTRAL;
    }

    private static String detectUrgency(
            String combined,
            String sentiment,
            @Nullable String category,
            @Nullable String submitterUrgency) {
        for (String kw : CRITICAL_KEYWORDS) {
            if (combined.contains(kw)) {
                return FeedbackAiTriageVO.URGENCY_CRITICAL;
            }
        }
        if (FeedbackAiTriageVO.SENTIMENT_ANGRY.equals(sentiment)) {
            return FeedbackAiTriageVO.URGENCY_HIGH;
        }
        for (String kw : HIGH_KEYWORDS) {
            if (combined.contains(kw)) {
                return FeedbackAiTriageVO.URGENCY_HIGH;
            }
        }
        if (FeedbackAiTriageVO.SENTIMENT_POSITIVE.equals(sentiment)) {
            return FeedbackAiTriageVO.URGENCY_LOW;
        }
        if ("PRODUCT_SUGGESTION".equalsIgnoreCase(category)
                && FeedbackAiTriageVO.SENTIMENT_NEUTRAL.equals(sentiment)) {
            return FeedbackAiTriageVO.URGENCY_LOW;
        }
        if ("INFO".equalsIgnoreCase(submitterUrgency)
                && FeedbackAiTriageVO.SENTIMENT_NEUTRAL.equals(sentiment)) {
            return FeedbackAiTriageVO.URGENCY_LOW;
        }
        return FeedbackAiTriageVO.URGENCY_MEDIUM;
    }

    private static String buildRedactedRuleSummary(
            String roleCode,
            String category,
            String title,
            String content) {
        String safeTitle = sanitizeText(title, 60);
        String safeContent = sanitizeText(content, 90);
        String prefix = roleLabel(roleCode) + "反馈" + FeedbackCategoryCatalog.labelOf(roleCode, category) + "：";
        String body = safeTitle.isEmpty() ? safeContent : safeTitle;
        if (!safeContent.isEmpty() && !safeContent.equals(safeTitle) && body.length() < 40) {
            body = body + "（" + ChatMessageService.truncateCodePoints(safeContent, 50) + "）";
        }
        return ChatMessageService.truncateCodePoints(prefix + body, MAX_SUMMARY_CHARS);
    }

    private static String sanitizeText(@Nullable String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw);
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(stripped));
        String compact = redacted.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        return ChatMessageService.truncateCodePoints(compact, maxCodePoints);
    }

    private static String sanitizeMultilineText(@Nullable String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw);
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(stripped));
        String normalized = redacted.replace("\r\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
        return ChatMessageService.truncateCodePoints(normalized, maxCodePoints);
    }

    private static String extractText(@Nullable ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String extractJsonObject(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return text.substring(start, end + 1);
    }

    private static String normalizeEnum(String candidate, Set<String> allowed, String fallback) {
        if (candidate != null && !candidate.isBlank()) {
            String upper = candidate.trim().toUpperCase(Locale.ROOT);
            if (allowed.contains(upper)) {
                return upper;
            }
        }
        return fallback;
    }

    private static boolean hasTriageMetadata(BizPlatformFeedback fb) {
        return fb != null
                && (fb.getAiTriagedAt() != null
                || (fb.getAiUrgency() != null && !fb.getAiUrgency().isBlank())
                || (fb.getAiClusterKey() != null && !fb.getAiClusterKey().isBlank()));
    }

    private static void requireAdmin(@Nullable SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.ADMIN.equals(user.getRoleCode())) {
            throw new BusinessException(403, "仅管理员可使用平台反馈 AI 分诊功能");
        }
    }

    private static String sanitizeReplyHallucinations(@Nullable String draftText) {
        if (draftText == null || draftText.isBlank()) {
            return "";
        }
        String cleaned = draftText
                .replace("驾考一点通", "驾考直通车")
                .replaceAll("【我的\\s*[—–\\->/]+\\s*帮助与反馈】", "工作台「消息中心 → 平台服务通知」")
                .replaceAll("「我的\\s*[—–\\->/]+\\s*帮助与反馈」", "工作台「消息中心 → 平台服务通知」")
                .replaceAll("(?i)(?:预计在|将在|拟于)?\\s*[vV]\\d+\\.\\d+(?:\\.\\d+)?\\s*版本(?:中|内)?", "后续版本迭代中")
                .replaceAll("(?i)\\b[vV]\\d+\\.\\d+(?:\\.\\d+)?\\b", "后续版本");
        return cleaned.trim();
    }

    private static String roleLabel(@Nullable String role) {
        if (role == null) {
            return "用户";
        }
        return switch (role) {
            case Roles.STUDENT -> "学员";
            case Roles.COACH -> "教练";
            case Roles.SCHOOL -> "驾校";
            case Roles.ADMIN -> "平台管理员";
            default -> role;
        };
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone()).truncatedTo(ChronoUnit.SECONDS);
    }

    private static <T> List<T> safeList(@Nullable List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    public record TriageResult(
            String sentiment,
            String aiUrgency,
            String clusterKey,
            String summary,
            String source) {
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    private static final class ClusterAcc {
        private final String clusterKey;
        private final String clusterLabel;
        private int openCount;
        private int totalCount;
        private int highUrgencyCount;
        private LocalDateTime latestAt;
        private final List<Long> sampleIds = new ArrayList<>();

        private ClusterAcc(String clusterKey, String clusterLabel) {
            this.clusterKey = clusterKey;
            this.clusterLabel = clusterLabel;
        }

        private void record(BizPlatformFeedback fb, @Nullable String aiUrgency) {
            totalCount++;
            if (!PlatformFeedbackService.STATUS_RESOLVED.equals(fb.getStatus())) {
                openCount++;
            }
            if (FeedbackAiTriageVO.URGENCY_HIGH.equalsIgnoreCase(aiUrgency)
                    || FeedbackAiTriageVO.URGENCY_CRITICAL.equalsIgnoreCase(aiUrgency)) {
                highUrgencyCount++;
            }
            LocalDateTime ts = fb.getCreateTime();
            if (ts != null && (latestAt == null || ts.isAfter(latestAt))) {
                latestAt = ts;
            }
            if (sampleIds.size() < 5 && fb.getId() != null) {
                sampleIds.add(fb.getId());
            }
        }

        private int openCount() {
            return openCount;
        }

        private int totalCount() {
            return totalCount;
        }

        private int highUrgencyCount() {
            return highUrgencyCount;
        }

        private LocalDateTime latestAt() {
            return latestAt;
        }

        private FeedbackClusterVO toVo() {
            return new FeedbackClusterVO(
                    clusterKey, clusterLabel, openCount, totalCount, highUrgencyCount, latestAt, sampleIds);
        }
    }
}
