package com.jiakao.ydt.questionai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.service.QuestionSimilarityService;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.questionai.config.QuestionCopilotProperties;
import com.jiakao.ydt.questionai.dto.BatchAnalysisDraftRequest;
import com.jiakao.ydt.questionai.dto.QuestionAnalysisDraftVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistRequest;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO.AnswerAuditVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO.DuplicateCandidateVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditRequest;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO.DirtyChapterItem;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO.DuplicatePairVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO.FormatAnomalyItem;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO.MissingAnalysisItem;
import com.jiakao.ydt.questionai.dto.QuestionSnapshotVO;
import com.jiakao.ydt.service.QuestionQueryService;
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
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
 * 题库 AI 编题质检助手、题库一键体检与缺失解析批量待审草稿服务（#10A）。
 *
 * <p>严格只读不落库：所有写操作均由管理员在前端确认后走既有 {@code PUT /api/questions/{id}}，
 * 联动缓存失效与 RAG 脏标记。批量草稿始终向 {@link AgentModelClientCache#getOrCreate}
 * 传固定 {@code batchItemTimeoutMs}（默认 6000ms），严禁传入动态剩余时间污染缓存。</p>
 */
@Service
public class QuestionAiService {

    private static final Logger log = LoggerFactory.getLogger(QuestionAiService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_ASSIST_TITLE_LENGTH = 2_000;
    private static final int MAX_CHAPTER_LENGTH = 64;
    private static final int MAX_ANALYSIS_CHARS = 400;
    private static final int MIN_VALID_ANALYSIS_LENGTH = 10;
    private static final int MAX_AUDIT_LIST_ITEMS = 100;
    private static final int MAX_AUDIT_DUPLICATE_PAIRS = 20;
    private static final double VECTOR_DUPLICATE_FLOOR = 0.80;
    private static final double TEXT_DUPLICATE_THRESHOLD = 0.60;
    private static final double AUDIT_BIGRAM_THRESHOLD = 0.72;

    private static final Map<String, List<String>> BUILTIN_CHAPTER_KEYWORDS = new LinkedHashMap<>();

    static {
        BUILTIN_CHAPTER_KEYWORDS.put("高速公路", List.of("高速", "应急车道", "加速车道", "减速车道", "能见度"));
        BUILTIN_CHAPTER_KEYWORDS.put("交通标志标线", List.of("标志", "标线", "实线", "虚线", "箭头", "禁令", "警告标志", "指示标志"));
        BUILTIN_CHAPTER_KEYWORDS.put("交通信号", List.of("信号灯", "红灯", "绿灯", "黄灯", "交警", "手势", "闪烁"));
        BUILTIN_CHAPTER_KEYWORDS.put("扣分与罚款", List.of("记分", "扣分", "12分", "9分", "6分", "3分", "1分", "罚款", "吊销", "暂扣", "拘留"));
        BUILTIN_CHAPTER_KEYWORDS.put("安全行车与文明驾驶", List.of("礼让", "行人", "斑马线", "学校", "公交", "盲区", "防滑", "涉水", "雨雾", "冰雪", "夜间", "灯光", "远光", "近光"));
        BUILTIN_CHAPTER_KEYWORDS.put("紧急避险与事故处理", List.of("爆胎", "制动失灵", "刹车失灵", "侧滑", "落水", "起火", "自燃", "抢救", "伤员", "止血", "三角警告牌", "事故"));
        BUILTIN_CHAPTER_KEYWORDS.put("道路交通安全法规", List.of("驾驶证", "实习期", "年检", "酒驾", "醉驾", "超速", "超员", "超载", "违法", "规定", "限速"));
    }

    private final BizQuestionMapper questionMapper;
    private final QuestionQueryService questionQueryService;
    private final QuestionTextDuplicateScorer duplicateScorer;
    private final QuestionCopilotProperties properties;
    private final RagProperties ragProperties;
    @Nullable
    private final QuestionSimilarityService questionSimilarityService;
    @Nullable
    private final DocumentRagSnippetLookup ragSnippetLookup;
    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public QuestionAiService(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionTextDuplicateScorer duplicateScorer,
            QuestionCopilotProperties properties,
            RagProperties ragProperties,
            ObjectProvider<QuestionSimilarityService> similarityServiceProvider,
            ObjectProvider<DocumentRagSnippetLookup> ragSnippetLookupProvider,
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ObjectMapper objectMapper) {
        this(
                questionMapper,
                questionQueryService,
                duplicateScorer,
                properties,
                ragProperties,
                similarityServiceProvider == null ? null : similarityServiceProvider.getIfAvailable(),
                ragSnippetLookupProvider == null ? null : ragSnippetLookupProvider.getIfAvailable(),
                agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable(),
                clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public QuestionAiService(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionTextDuplicateScorer duplicateScorer,
            QuestionCopilotProperties properties,
            RagProperties ragProperties,
            @Nullable QuestionSimilarityService questionSimilarityService,
            @Nullable DocumentRagSnippetLookup ragSnippetLookup,
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.questionQueryService = Objects.requireNonNull(questionQueryService, "questionQueryService");
        this.duplicateScorer = Objects.requireNonNull(duplicateScorer, "duplicateScorer");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.questionSimilarityService = questionSimilarityService;
        this.ragSnippetLookup = ragSnippetLookup;
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    /**
     * 只读查询单题完整权威快照，供体检抽屉跳编辑前拉取最新完整题面。
     */
    public QuestionSnapshotVO getQuestionSnapshot(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException(400, "题目 ID 无效");
        }
        BizQuestion q = questionMapper.selectById(id);
        if (q == null) {
            throw new BusinessException(404, "题目不存在");
        }
        return QuestionSnapshotVO.from(q, detectFormatAnomalyReason(q));
    }

    /**
     * 新增/编辑单题即时 AI 质检、章节推荐、解析草稿、答案反向核验与双引擎查重。
     */
    public QuestionAssistVO assist(QuestionAssistRequest req) {
        if (req == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        if (req.subject() == null || (req.subject() != 1 && req.subject() != 4)) {
            throw new BusinessException(400, "subject 只能是 1 或 4");
        }
        if (req.qType() == null || req.qType() < 1 || req.qType() > 3) {
            throw new BusinessException(400, "qType 只能是 1、2、3");
        }
        if (req.title() == null || req.title().isBlank()) {
            throw new BusinessException(400, "题干不能为空");
        }
        if (req.title().length() > MAX_ASSIST_TITLE_LENGTH) {
            throw new BusinessException(400, "题干长度不能超过 " + MAX_ASSIST_TITLE_LENGTH + " 个字符");
        }

        String normalizedAnswer = normalizeAnswer(req.answer());
        List<String> formatWarnings = collectFormatWarnings(req, normalizedAnswer);
        List<DuplicateCandidateVO> duplicates = findDualEngineDuplicates(req);
        List<String> standardChapters = loadNormalizedChapters(req.subject());
        String deterministicChapter = recommendDeterministicChapter(
                req.subject(), req.chapter(), req.title(), standardChapters);
        List<DocumentSnippet> ragSnippets = fetchRagSnippets(req.subject(), req.title());
        List<String> ragEvidence = ragSnippets.stream()
                .map(s -> "《" + s.title() + "》：" + ChatMessageService.truncateCodePoints(s.summary(), 90))
                .toList();

        LocalDateTime now = nowLocal();
        String deterministicAnalysis = buildDeterministicAnalysis(
                req.subject(), req.qType(), req.title(),
                req.optionA(), req.optionB(), req.optionC(), req.optionD(),
                normalizedAnswer, deterministicChapter);
        AnswerAuditVO deterministicAudit = buildDeterministicAnswerAudit(req.qType(), normalizedAnswer, formatWarnings);

        if (!properties.isEnabled() || !properties.isLlmEnabled()) {
            return new QuestionAssistVO(
                    deterministicAnalysis,
                    deterministicChapter,
                    deterministicAudit,
                    formatWarnings,
                    duplicates,
                    ragEvidence,
                    QuestionAssistVO.SOURCE_RULE,
                    now);
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.QUESTION_AI,
                    Roles.ADMIN,
                    null,
                    null,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                return new QuestionAssistVO(
                        deterministicAnalysis,
                        deterministicChapter,
                        deterministicAudit,
                        formatWarnings,
                        duplicates,
                        ragEvidence,
                        QuestionAssistVO.SOURCE_RULE,
                        now);
            }
        }

        ResolvedClient client = resolveModelClient(
                Duration.ofMillis(properties.boundedLlmTimeoutMs()), FinopsTierLevel.STANDARD);
        if (client == null) {
            return new QuestionAssistVO(
                    deterministicAnalysis,
                    deterministicChapter,
                    deterministicAudit,
                    formatWarnings,
                    duplicates,
                    ragEvidence,
                    QuestionAssistVO.SOURCE_RULE,
                    now);
        }

        try {
            List<Message> messages = buildAssistMessages(req, normalizedAnswer, standardChapters, ragSnippets);
            String raw = callModelWithFallbackOptions(client, FinopsTierLevel.STANDARD, messages);
            Optional<AssistLlmResult> parsed = parseAssistOutput(
                    raw, req.qType(), normalizedAnswer, deterministicChapter, deterministicAnalysis, deterministicAudit);
            if (parsed.isPresent()) {
                AssistLlmResult res = parsed.get();
                return new QuestionAssistVO(
                        res.suggestedAnalysis(),
                        res.suggestedChapter(),
                        res.answerAudit(),
                        formatWarnings,
                        duplicates,
                        ragEvidence,
                        QuestionAssistVO.SOURCE_LLM,
                        now);
            }
        } catch (RuntimeException ex) {
            log.warn("question_ai_assist_llm_failed questionId={} errorType={}",
                    req.questionId(), ex.getClass().getSimpleName());
        }

        return new QuestionAssistVO(
                deterministicAnalysis,
                deterministicChapter,
                deterministicAudit,
                formatWarnings,
                duplicates,
                ragEvidence,
                QuestionAssistVO.SOURCE_RULE,
                now);
    }

    /**
     * 题库一键体检（SQL 分页硬限 auditMaxScan，0 外部网络 I/O）。
     */
    public QuestionAuditVO audit(@Nullable QuestionAuditRequest req) {
        Integer subject = req == null ? null : req.subject();
        if (subject != null && subject != 1 && subject != 4) {
            throw new BusinessException(400, "subject 只能是 1、4 或留空");
        }

        int maxScan = properties.boundedAuditMaxScan();
        LambdaQueryWrapper<BizQuestion> countWrapper = new LambdaQueryWrapper<>();
        LambdaQueryWrapper<BizQuestion> pageWrapper = new LambdaQueryWrapper<>();
        if (subject != null) {
            countWrapper.eq(BizQuestion::getSubject, subject);
            pageWrapper.eq(BizQuestion::getSubject, subject);
        }
        pageWrapper.orderByAsc(BizQuestion::getId);

        Long totalRaw = questionMapper.selectCount(countWrapper);
        long totalCount = totalRaw == null ? 0L : totalRaw;
        Page<BizQuestion> page = questionMapper.selectPage(new Page<>(1L, maxScan, false), pageWrapper);
        List<BizQuestion> scanned = (page == null || page.getRecords() == null)
                ? List.of()
                : page.getRecords().stream().filter(Objects::nonNull).toList();
        int scannedCount = scanned.size();
        boolean truncated = totalCount > scannedCount;

        Map<Integer, List<String>> chaptersBySubject = new LinkedHashMap<>();
        chaptersBySubject.put(1, loadNormalizedChapters(1));
        chaptersBySubject.put(4, loadNormalizedChapters(4));

        int missingCount = 0;
        int dirtyChapterCount = 0;
        int formatAnomalyCount = 0;
        List<MissingAnalysisItem> missingItems = new ArrayList<>();
        List<DirtyChapterItem> dirtyChapterItems = new ArrayList<>();
        List<FormatAnomalyItem> formatAnomalyItems = new ArrayList<>();

        Map<Long, QuestionSnapshotVO> snapshotsById = new LinkedHashMap<>(scannedCount);
        for (BizQuestion q : scanned) {
            String anomalyReason = detectFormatAnomalyReason(q);
            QuestionSnapshotVO snap = QuestionSnapshotVO.from(q, anomalyReason);
            if (q.getId() != null) {
                snapshotsById.put(q.getId(), snap);
            }

            // 1) Missing or too-short analysis (< 10 chars)
            int analysisLen = q.getAnalysis() == null ? 0 : q.getAnalysis().trim().length();
            if (analysisLen < MIN_VALID_ANALYSIS_LENGTH) {
                missingCount++;
                if (missingItems.size() < MAX_AUDIT_LIST_ITEMS) {
                    missingItems.add(new MissingAnalysisItem(snap, analysisLen));
                }
            }

            // 2) Dirty or missing chapter
            DirtyChapterCheck dirtyCheck = inspectChapter(q, chaptersBySubject.getOrDefault(q.getSubject(), List.of()));
            if (dirtyCheck != null) {
                dirtyChapterCount++;
                if (dirtyChapterItems.size() < MAX_AUDIT_LIST_ITEMS) {
                    dirtyChapterItems.add(new DirtyChapterItem(
                            snap, q.getChapter(), dirtyCheck.suggestedChapter(), dirtyCheck.reason()));
                }
            }

            // 3) Format anomaly
            if (anomalyReason != null) {
                formatAnomalyCount++;
                if (formatAnomalyItems.size() < MAX_AUDIT_LIST_ITEMS) {
                    formatAnomalyItems.add(new FormatAnomalyItem(snap, anomalyReason));
                }
            }
        }

        // 4) Duplicate pairs via inverted index (0 network I/O)
        List<QuestionTextDuplicateScorer.AuditDuplicatePair> rawPairs = duplicateScorer.findDuplicatePairsForAudit(
                scanned,
                AUDIT_BIGRAM_THRESHOLD,
                MAX_AUDIT_DUPLICATE_PAIRS,
                QuestionTextDuplicateScorer.DEFAULT_MAX_EVALUATIONS,
                QuestionTextDuplicateScorer.DEFAULT_MAX_TIME_MS);
        List<DuplicatePairVO> duplicatePairs = new ArrayList<>(rawPairs.size());
        for (QuestionTextDuplicateScorer.AuditDuplicatePair pair : rawPairs) {
            QuestionSnapshotVO snapA = snapshotsById.computeIfAbsent(
                    pair.questionA().getId(),
                    k -> QuestionSnapshotVO.from(pair.questionA(), detectFormatAnomalyReason(pair.questionA())));
            QuestionSnapshotVO snapB = snapshotsById.computeIfAbsent(
                    pair.questionB().getId(),
                    k -> QuestionSnapshotVO.from(pair.questionB(), detectFormatAnomalyReason(pair.questionB())));
            duplicatePairs.add(new DuplicatePairVO(snapA, snapB, pair.similarity(), pair.matchType()));
        }

        int healthScore = computeHealthScore(
                scannedCount, missingCount, dirtyChapterCount, formatAnomalyCount, duplicatePairs.size());

        return new QuestionAuditVO(
                subject,
                scannedCount,
                Math.max(totalCount, scannedCount),
                truncated,
                healthScore,
                missingCount,
                dirtyChapterCount,
                formatAnomalyCount,
                duplicatePairs.size(),
                missingItems,
                dirtyChapterItems,
                formatAnomalyItems,
                duplicatePairs,
                nowLocal());
    }

    /**
     * 缺失解析批量生成待审草稿（强限 1..10 题，固定单题超时不污染模型缓存，纯读不写库）。
     */
    public List<QuestionAnalysisDraftVO> batchAnalysisDrafts(BatchAnalysisDraftRequest req) {
        if (req == null || req.questionIds() == null || req.questionIds().isEmpty()) {
            throw new BusinessException(400, "请选择至少 1 道题目生成解析草稿");
        }
        List<Long> ids = req.questionIds().stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        int maxBatch = properties.boundedBatchMaxSize();
        if (ids.isEmpty() || ids.size() > maxBatch) {
            throw new BusinessException(400, "单次批量生成解析仅支持 1 到 " + maxBatch + " 道题目");
        }

        List<BizQuestion> rows = questionMapper.selectBatchIds(ids);
        Map<Long, BizQuestion> byId = new LinkedHashMap<>();
        if (rows != null) {
            for (BizQuestion q : rows) {
                if (q != null && q.getId() != null) {
                    byId.put(q.getId(), q);
                }
            }
        }
        if (byId.isEmpty()) {
            throw new BusinessException(404, "未找到所选题目");
        }

        long fixedItemTimeoutMs = properties.boundedBatchItemTimeoutMs();
        long deadlineNanos = System.nanoTime() + properties.boundedBatchTotalBudgetMs() * 1_000_000L;

        // 严格只用固定 batchItemTimeoutMs 解析客户端，绝不传动态剩余时间污染 AgentModelClientCache
        boolean budgetBlocked = finopsBudgetGuard != null
                && finopsBudgetGuard.checkAndRecordBlocked(
                        FinopsFeatureCode.QUESTION_AI,
                        Roles.ADMIN,
                        null,
                        null,
                        null,
                        "OPENAI_COMPATIBLE",
                        "default",
                        FinopsTierLevel.LIGHT.name()).blocked();
        ResolvedClient fixedClient = (!budgetBlocked && properties.isEnabled() && properties.isLlmEnabled())
                ? resolveModelClient(Duration.ofMillis(fixedItemTimeoutMs), FinopsTierLevel.LIGHT)
                : null;

        Map<Integer, List<String>> chaptersBySubject = new LinkedHashMap<>();
        chaptersBySubject.put(1, loadNormalizedChapters(1));
        chaptersBySubject.put(4, loadNormalizedChapters(4));

        List<QuestionAnalysisDraftVO> drafts = new ArrayList<>(ids.size());
        for (Long id : ids) {
            BizQuestion q = byId.get(id);
            if (q == null) {
                continue;
            }
            String anomalyReason = detectFormatAnomalyReason(q);
            QuestionSnapshotVO snapshot = QuestionSnapshotVO.from(q, anomalyReason);
            List<String> stdChapters = chaptersBySubject.getOrDefault(q.getSubject(), List.of());
            String suggestedChapter = recommendDeterministicChapter(
                    q.getSubject(), q.getChapter(), q.getTitle(), stdChapters);
            String ruleAnalysis = buildDeterministicAnalysis(
                    q.getSubject(), q.getQType(), q.getTitle(),
                    q.getOptionA(), q.getOptionB(), q.getOptionC(), q.getOptionD(),
                    normalizeAnswer(q.getAnswer()), suggestedChapter);

            String chosenAnalysis = ruleAnalysis;
            String chosenChapter = suggestedChapter;
            String source = QuestionAnalysisDraftVO.SOURCE_RULE;

            long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
            if (fixedClient != null && remainingMs >= fixedItemTimeoutMs) {
                try {
                    Optional<BatchItemLlmResult> llmOpt = generateBatchItemWithLlm(fixedClient, q, stdChapters);
                    if (llmOpt.isPresent()) {
                        chosenAnalysis = llmOpt.get().suggestedAnalysis();
                        if (!llmOpt.get().suggestedChapter().isBlank()) {
                            chosenChapter = llmOpt.get().suggestedChapter();
                        }
                        source = QuestionAnalysisDraftVO.SOURCE_LLM;
                    }
                } catch (RuntimeException ex) {
                    log.warn("question_ai_batch_item_llm_failed questionId={} errorType={}",
                            q.getId(), ex.getClass().getSimpleName());
                }
            }

            drafts.add(new QuestionAnalysisDraftVO(
                    q.getId(),
                    snapshot,
                    snapshot.hasFormatAnomaly(),
                    snapshot.formatAnomalyReason(),
                    chosenAnalysis,
                    clampChapter(chosenChapter),
                    source));
        }
        return drafts;
    }

    private List<DuplicateCandidateVO> findDualEngineDuplicates(QuestionAssistRequest req) {
        List<BizQuestion> pool = questionQueryService.listBySubject(req.subject());
        if (pool == null || pool.isEmpty()) {
            return List.of();
        }
        Map<Long, DuplicateCandidateVO> merged = new LinkedHashMap<>();

        // Engine 1: Vector similarity via existing QuestionSimilarityService (sentinel ID for new questions)
        if (questionSimilarityService != null) {
            try {
                BizQuestion virtualSeed = new BizQuestion();
                virtualSeed.setId(req.questionId() != null ? req.questionId() : -1L);
                virtualSeed.setSubject(req.subject());
                virtualSeed.setQType(req.qType());
                virtualSeed.setTitle(ChatMessageService.truncateCodePoints(req.title().trim(), 500));
                virtualSeed.setOptionA(req.optionA());
                virtualSeed.setOptionB(req.optionB());
                virtualSeed.setOptionC(req.optionC());
                virtualSeed.setOptionD(req.optionD());
                virtualSeed.setChapter(req.chapter());

                Set<Long> exclude = req.questionId() != null ? Set.of(req.questionId()) : Set.of();
                List<QuestionSimilarityService.SimilarMatch> simMatches = questionSimilarityService.findSimilar(
                        req.subject(), List.of(virtualSeed), exclude, 5, true, properties.boundedRagTimeoutMs(), pool);
                double vectorMin = Math.max(VECTOR_DUPLICATE_FLOOR, ragProperties.getMinScore());
                if (simMatches != null) {
                    for (QuestionSimilarityService.SimilarMatch m : simMatches) {
                        if (m == null || m.question() == null || m.question().getId() == null) {
                            continue;
                        }
                        if (!QuestionSimilarityService.SOURCE_VECTOR.equals(m.matchSource())) {
                            continue;
                        }
                        if (m.score() < vectorMin) {
                            continue;
                        }
                        BizQuestion cand = m.question();
                        merged.put(cand.getId(), new DuplicateCandidateVO(
                                cand.getId(),
                                cand.getSubject(),
                                cand.getQType(),
                                ChatMessageService.truncateCodePoints(cand.getTitle(), 120),
                                cand.getChapter(),
                                round2(Math.min(1.0, m.score())),
                                DuplicateCandidateVO.MATCH_VECTOR));
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("question_ai_vector_duplicate_fallback errorType={}", ex.getClass().getSimpleName());
            }
        }

        // Engine 2: Pure text CJK/number Bigram Jaccard + exact normalized match
        List<QuestionTextDuplicateScorer.TextDuplicateHit> textHits = duplicateScorer.findTopDuplicates(
                req.subject(), req.title(), req.questionId(), pool, TEXT_DUPLICATE_THRESHOLD, 5);
        for (QuestionTextDuplicateScorer.TextDuplicateHit hit : textHits) {
            BizQuestion cand = hit.question();
            DuplicateCandidateVO existing = merged.get(cand.getId());
            if (existing == null || hit.similarity() > existing.similarity()) {
                merged.put(cand.getId(), new DuplicateCandidateVO(
                        cand.getId(),
                        cand.getSubject(),
                        cand.getQType(),
                        ChatMessageService.truncateCodePoints(cand.getTitle(), 120),
                        cand.getChapter(),
                        hit.similarity(),
                        existing != null ? existing.matchSource() : DuplicateCandidateVO.MATCH_TEXT));
            }
        }

        return merged.values().stream()
                .sorted(Comparator.comparingDouble(DuplicateCandidateVO::similarity).reversed()
                        .thenComparing(DuplicateCandidateVO::id))
                .limit(3)
                .toList();
    }

    private List<Message> buildAssistMessages(
            QuestionAssistRequest req,
            String normalizedAnswer,
            List<String> standardChapters,
            List<DocumentSnippet> ragSnippets) {
        String systemPrompt = """
                你是「驾考直通车」题库教研质检专家，精通公安部 162 号令科目一/科目四交规考点。
                请对管理员正在录入/编辑的考题进行标准章节归类、解析撰写与答案反向核验。
                严格要求：
                1. 仅输出单个 JSON 对象：
                   {
                     "suggestedAnalysis": "规范、易懂的中文考点解析（60-280字，指出依据的交通法规要点或判断逻辑）",
                     "suggestedChapter": "标准中文章节名（优先从候选标准章节选取，不超过 32 字）",
                     "answerAudit": {
                       "status": "MATCH|MISMATCH|NEED_REVIEW",
                       "suggestedAnswer": "按题型规范化的推荐答案（如 A / B / ABD；无法确定可留空）",
                       "reason": "核验结论简述（<=80字）"
                     }
                   }
                2. 题型规则：1=单选题（A/B/C/D 单个字母），2=判断题（A 表示正确，B 表示错误），3=多选题（2-4 个不重复 A-D 字母）。
                3. 若管理员未填答案，status 必须为 NEED_REVIEW；若当前答案与权威交规明显冲突，status 标为 MISMATCH 并给出 suggestedAnswer 与理由。
                4. 严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                5. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("科目：").append(req.subject() == 4 ? "科目四（安全文明驾驶常识）" : "科目一（道路交通安全法律、法规和相关知识）").append('\n');
        user.append("题型：").append(qTypeLabel(req.qType())).append('\n');
        user.append("题干：").append(sanitizeText(req.title(), 600)).append('\n');
        appendOptionIfPresent(user, "A", req.optionA());
        appendOptionIfPresent(user, "B", req.optionB());
        appendOptionIfPresent(user, "C", req.optionC());
        appendOptionIfPresent(user, "D", req.optionD());
        user.append("当前答案：").append(normalizedAnswer.isEmpty() ? "（未填写）" : normalizedAnswer).append('\n');
        if (req.chapter() != null && !req.chapter().isBlank()) {
            user.append("当前章节：").append(sanitizeText(req.chapter(), 64)).append('\n');
        }
        if (!standardChapters.isEmpty()) {
            user.append("现有标准章节参考：").append(standardChapters).append('\n');
        }
        if (!ragSnippets.isEmpty()) {
            user.append("知识库法规参考片段：\n");
            for (int i = 0; i < ragSnippets.size(); i++) {
                DocumentSnippet s = ragSnippets.get(i);
                user.append(i + 1).append(". [").append(s.title()).append("] ").append(s.summary()).append('\n');
            }
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<AssistLlmResult> parseAssistOutput(
            String raw,
            int qType,
            String currentAnswer,
            String baselineChapter,
            String baselineAnalysis,
            AnswerAuditVO baselineAudit) {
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
            String rawAnalysis = sanitizeText(root.path("suggestedAnalysis").asText(""), MAX_ANALYSIS_CHARS);
            boolean hasValidAnalysis = rawAnalysis.length() >= MIN_VALID_ANALYSIS_LENGTH;
            String analysis = hasValidAnalysis ? rawAnalysis : baselineAnalysis;

            String rawChapter = sanitizeText(root.path("suggestedChapter").asText(""), MAX_CHAPTER_LENGTH);
            String normChapter = ChapterNameNormalizer.normalize(rawChapter);
            boolean hasValidChapter = normChapter != null && !normChapter.isBlank();
            String chapter = clampChapter(hasValidChapter ? normChapter : baselineChapter);

            JsonNode auditNode = root.path("answerAudit");
            boolean hasAuditObject = auditNode != null && auditNode.isObject();
            if (!hasValidAnalysis && !hasValidChapter && !hasAuditObject) {
                return Optional.empty();
            }

            AnswerAuditVO audit = baselineAudit;
            if (hasAuditObject) {
                String rawStatus = auditNode.path("status").asText("").trim().toUpperCase(Locale.ROOT);
                String suggestedAns = normalizeAnswer(auditNode.path("suggestedAnswer").asText(""));
                if (!suggestedAns.isEmpty() && !validAnswer(qType, suggestedAns)) {
                    suggestedAns = "";
                }
                String reason = sanitizeText(auditNode.path("reason").asText(""), 120);
                String status;
                if (currentAnswer.isEmpty()) {
                    status = AnswerAuditVO.STATUS_NEED_REVIEW;
                } else if (!validAnswer(qType, currentAnswer)) {
                    // Current answer format is structurally invalid for qType: never downgrade baseline MISMATCH
                    status = AnswerAuditVO.STATUS_MISMATCH;
                } else if (AnswerAuditVO.STATUS_MISMATCH.equals(rawStatus)) {
                    if (!suggestedAns.isEmpty() && suggestedAns.equals(currentAnswer)) {
                        status = AnswerAuditVO.STATUS_MATCH;
                    } else {
                        status = AnswerAuditVO.STATUS_MISMATCH;
                    }
                } else if (AnswerAuditVO.STATUS_MATCH.equals(rawStatus)) {
                    if (!suggestedAns.isEmpty() && !suggestedAns.equals(currentAnswer)) {
                        // Contradictory LLM output: claims MATCH while suggesting a different answer
                        status = AnswerAuditVO.STATUS_NEED_REVIEW;
                    } else {
                        status = AnswerAuditVO.STATUS_MATCH;
                        if (suggestedAns.isEmpty()) {
                            suggestedAns = currentAnswer;
                        }
                    }
                } else {
                    status = AnswerAuditVO.STATUS_NEED_REVIEW;
                }
                if (reason.isEmpty()) {
                    reason = baselineAudit.reason();
                }
                audit = new AnswerAuditVO(status, currentAnswer, suggestedAns, reason);
            }
            return Optional.of(new AssistLlmResult(analysis, chapter, audit));
        } catch (Exception ex) {
            log.warn("question_ai_assist_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<BatchItemLlmResult> generateBatchItemWithLlm(
            ResolvedClient client,
            BizQuestion q,
            List<String> standardChapters) {
        String systemPrompt = """
                你是「驾考直通车」题库教研助手。请为以下缺失解析的驾考题撰写规范简明的中文考点解析，并校验标准章节。
                仅输出单个 JSON 对象：
                {"suggestedAnalysis":"60-220字清晰考点解析","suggestedChapter":"标准中文章节名（<=32字）"}
                禁止输出 <think> 思考过程或 JSON 以外的任何文字，严禁包含敏感信息或内部字段名。
                """;
        StringBuilder user = new StringBuilder();
        user.append("科目：").append(Objects.equals(q.getSubject(), 4) ? "科目四" : "科目一")
                .append("；题型：").append(qTypeLabel(q.getQType())).append('\n');
        user.append("题干：").append(sanitizeText(q.getTitle(), 500)).append('\n');
        appendOptionIfPresent(user, "A", q.getOptionA());
        appendOptionIfPresent(user, "B", q.getOptionB());
        appendOptionIfPresent(user, "C", q.getOptionC());
        appendOptionIfPresent(user, "D", q.getOptionD());
        user.append("标准答案：").append(normalizeAnswer(q.getAnswer())).append('\n');
        if (!standardChapters.isEmpty()) {
            user.append("可选标准章节：").append(standardChapters).append('\n');
        }

        String raw = callModelWithFallbackOptions(
                client, FinopsTierLevel.LIGHT, List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString())));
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
            String analysis = sanitizeText(root.path("suggestedAnalysis").asText(""), MAX_ANALYSIS_CHARS);
            if (analysis.length() < MIN_VALID_ANALYSIS_LENGTH) {
                return Optional.empty();
            }
            String rawCh = sanitizeText(root.path("suggestedChapter").asText(""), MAX_CHAPTER_LENGTH);
            String normCh = ChapterNameNormalizer.normalize(rawCh);
            return Optional.of(new BatchItemLlmResult(analysis, normCh == null ? "" : clampChapter(normCh)));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private List<String> collectFormatWarnings(QuestionAssistRequest req, String normalizedAnswer) {
        List<String> warnings = new ArrayList<>();
        int qType = req.qType();
        if (normalizedAnswer.isEmpty()) {
            warnings.add("尚未填写正确答案，保存前需补全答案");
        } else if (!validAnswer(qType, normalizedAnswer)) {
            warnings.add("当前答案「" + normalizedAnswer + "」与题型（" + qTypeLabel(qType) + "）不匹配");
        }
        if (qType == 1 || qType == 3) {
            int nonBlankOptions = countNonBlank(req.optionA(), req.optionB(), req.optionC(), req.optionD());
            if (nonBlankOptions < 2) {
                warnings.add("选择题有效选项不足 2 个，请补全选项内容");
            }
            for (int i = 0; i < normalizedAnswer.length(); i++) {
                char opt = normalizedAnswer.charAt(i);
                if (opt >= 'A' && opt <= 'D'
                        && isOptionBlank(opt, req.optionA(), req.optionB(), req.optionC(), req.optionD())) {
                    warnings.add("答案包含选项 " + opt + "，但该选项内容为空");
                }
            }
        }
        if (req.chapter() != null && !req.chapter().isBlank()) {
            if (req.chapter().length() > MAX_CHAPTER_LENGTH) {
                warnings.add("章节名超过 64 字符上限");
            } else if (ChapterNameNormalizer.normalize(req.chapter()) == null) {
                warnings.add("当前章节名「" + req.chapter() + "」为非规范值，建议采用标准中文章节");
            }
        }
        return warnings;
    }

    @Nullable
    public String detectFormatAnomalyReason(BizQuestion q) {
        if (q == null) {
            return "题目对象为空";
        }
        List<String> reasons = new ArrayList<>();
        if (q.getSubject() == null || (q.getSubject() != 1 && q.getSubject() != 4)) {
            reasons.add("科目只能为 1 或 4");
        }
        if (q.getQType() == null || q.getQType() < 1 || q.getQType() > 3) {
            reasons.add("题型只能为 1(单选)/2(判断)/3(多选)");
        }
        if (q.getTitle() == null || q.getTitle().isBlank()) {
            reasons.add("题干为空");
        }
        String ans = normalizeAnswer(q.getAnswer());
        if (ans.isEmpty()) {
            reasons.add("答案为空");
        } else if (q.getQType() != null && !validAnswer(q.getQType(), ans)) {
            reasons.add("答案「" + ans + "」与题型不匹配");
        }
        if (q.getQType() != null && (q.getQType() == 1 || q.getQType() == 3)) {
            if (countNonBlank(q.getOptionA(), q.getOptionB(), q.getOptionC(), q.getOptionD()) < 2) {
                reasons.add("选择题缺少有效选项（少于 2 个）");
            } else if (!ans.isEmpty()) {
                for (int i = 0; i < ans.length(); i++) {
                    char c = ans.charAt(i);
                    if (c >= 'A' && c <= 'D'
                            && isOptionBlank(c, q.getOptionA(), q.getOptionB(), q.getOptionC(), q.getOptionD())) {
                        reasons.add("答案指向空选项 " + c);
                        break;
                    }
                }
            }
        }
        if (q.getChapter() != null && q.getChapter().length() > MAX_CHAPTER_LENGTH) {
            reasons.add("章节名超过 64 字符");
        }
        return reasons.isEmpty() ? null : String.join("；", reasons);
    }

    @Nullable
    private DirtyChapterCheck inspectChapter(BizQuestion q, List<String> standardChapters) {
        String raw = q.getChapter();
        if (raw == null || raw.isBlank()) {
            return new DirtyChapterCheck(
                    recommendDeterministicChapter(q.getSubject(), null, q.getTitle(), standardChapters),
                    "章节为空");
        }
        if (raw.length() > MAX_CHAPTER_LENGTH) {
            return new DirtyChapterCheck(
                    recommendDeterministicChapter(q.getSubject(), null, q.getTitle(), standardChapters),
                    "章节名超过 64 字符限制");
        }
        String normalized = ChapterNameNormalizer.normalize(raw);
        if (normalized == null) {
            return new DirtyChapterCheck(
                    recommendDeterministicChapter(q.getSubject(), null, q.getTitle(), standardChapters),
                    "包含非中文或内部脏章节值");
        }
        if (!raw.trim().equals(normalized)) {
            return new DirtyChapterCheck(clampChapter(normalized), "章节别名不统一（建议归一化）");
        }
        return null;
    }

    private List<String> loadNormalizedChapters(Integer subject) {
        List<String> raw = questionQueryService.chapters(subject);
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> clean = new LinkedHashSet<>();
        for (String ch : raw) {
            String norm = ChapterNameNormalizer.normalize(ch);
            if (norm != null && !norm.isBlank()) {
                clean.add(clampChapter(norm));
            }
            if (clean.size() >= 20) {
                break;
            }
        }
        return List.copyOf(clean);
    }

    private String recommendDeterministicChapter(
            @Nullable Integer subject,
            @Nullable String currentChapter,
            @Nullable String title,
            List<String> standardChapters) {
        String normCurrent = ChapterNameNormalizer.normalize(currentChapter);
        if (normCurrent != null && !normCurrent.isBlank()) {
            return clampChapter(normCurrent);
        }
        String text = title == null ? "" : title.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<String>> entry : BUILTIN_CHAPTER_KEYWORDS.entrySet()) {
            for (String kw : entry.getValue()) {
                if (text.contains(kw.toLowerCase(Locale.ROOT))) {
                    // Prefer existing standard chapter in DB if semantically aligned
                    for (String std : standardChapters) {
                        if (std.contains(entry.getKey()) || entry.getKey().contains(std)) {
                            return clampChapter(std);
                        }
                    }
                    return clampChapter(entry.getKey());
                }
            }
        }
        if (!standardChapters.isEmpty()) {
            return clampChapter(standardChapters.get(0));
        }
        return Objects.equals(subject, 4) ? "安全文明驾驶常识" : "道路交通安全法规";
    }

    private String buildDeterministicAnalysis(
            @Nullable Integer subject,
            @Nullable Integer qType,
            @Nullable String title,
            @Nullable String optA,
            @Nullable String optB,
            @Nullable String optC,
            @Nullable String optD,
            String normalizedAnswer,
            String chapter) {
        String subjLabel = Objects.equals(subject, 4) ? "科目四" : "科目一";
        StringBuilder sb = new StringBuilder();
        sb.append("本题考查").append(subjLabel).append("「").append(chapter).append("」核心考点。");
        if (Objects.equals(qType, 2)) {
            String judge = "A".equals(normalizedAnswer) ? "正确（选 A）"
                    : ("B".equals(normalizedAnswer) ? "错误（选 B）" : "需结合交规条文核对对错");
            sb.append("依据公安部 162 号令及道路交通安全法规，该表述判断为").append(judge)
                    .append("，建议结合题干关键条件（限速、让行或标志标线含义）重点记忆。");
        } else if (!normalizedAnswer.isEmpty()) {
            List<String> matchedTexts = new ArrayList<>();
            for (int i = 0; i < normalizedAnswer.length(); i++) {
                String optText = optionValue(normalizedAnswer.charAt(i), optA, optB, optC, optD);
                if (optText != null && !optText.isBlank()) {
                    matchedTexts.add(normalizedAnswer.charAt(i) + "（" + ChatMessageService.truncateCodePoints(optText.trim(), 24) + "）");
                }
            }
            sb.append("正确答案为 ").append(normalizedAnswer);
            if (!matchedTexts.isEmpty()) {
                sb.append("：").append(String.join("、", matchedTexts));
            }
            sb.append("。解题时应紧扣题干场景与安全优先原则排除干扰项。");
        } else {
            sb.append("请依据公安部 162 号令对应条款核实标准答案后补充针对性记忆口诀。");
        }
        return ChatMessageService.truncateCodePoints(sb.toString(), MAX_ANALYSIS_CHARS);
    }

    private AnswerAuditVO buildDeterministicAnswerAudit(
            int qType,
            String normalizedAnswer,
            List<String> formatWarnings) {
        if (normalizedAnswer.isEmpty()) {
            return new AnswerAuditVO(
                    AnswerAuditVO.STATUS_NEED_REVIEW,
                    "",
                    "",
                    "尚未填写答案，请人工核对交规条文后补全");
        }
        if (!validAnswer(qType, normalizedAnswer)) {
            return new AnswerAuditVO(
                    AnswerAuditVO.STATUS_MISMATCH,
                    normalizedAnswer,
                    "",
                    "答案格式与题型（" + qTypeLabel(qType) + "）不符，请立即修正");
        }
        if (!formatWarnings.isEmpty()) {
            return new AnswerAuditVO(
                    AnswerAuditVO.STATUS_NEED_REVIEW,
                    normalizedAnswer,
                    normalizedAnswer,
                    "存在格式提醒，建议核对对应选项内容后再保存");
        }
        return new AnswerAuditVO(
                AnswerAuditVO.STATUS_MATCH,
                normalizedAnswer,
                normalizedAnswer,
                "答案格式与题型一致（规则基线校验通过，建议结合法条终审）");
    }

    private List<DocumentSnippet> fetchRagSnippets(Integer subject, String title) {
        if (ragSnippetLookup == null || title == null || title.isBlank()) {
            return List.of();
        }
        List<DocumentSnippet> snippets = ragSnippetLookup.lookup(title, subject, properties.boundedRagTimeoutMs());
        return snippets == null ? List.of() : snippets;
    }

    @Nullable
    private ResolvedClient resolveModelClient(Duration fixedTimeout, FinopsTierLevel tier) {
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseCfg = agentModelResolver.resolve(Roles.ADMIN);
                if (baseCfg != null) {
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForTier(baseCfg, tier)
                            : baseCfg;
                    ChatModel model = clientCache.getOrCreate(routed, fixedTimeout);
                    if (model != null) {
                        return new ResolvedClient(routed, baseCfg, model);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("question_ai_admin_model_resolve_failed errorType={}, falling back to HOME_CHAT",
                        ex.getClass().getSimpleName());
            }
        }
        if (homeChatModelResolver != null) {
            try {
                HomeChatModelResolver.ResolvedHomeChatClient fallback =
                        homeChatModelResolver.resolveChatModel(fixedTimeout);
                if (fallback != null && fallback.chatModel() != null && fallback.config() != null) {
                    ResolvedAgentModelConfig baseCfg = fallback.config();
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForTier(baseCfg, tier)
                            : baseCfg;
                    boolean changed = !Objects.equals(routed.modelName(), baseCfg.modelName());
                    ChatModel model = (changed && clientCache != null)
                            ? clientCache.getOrCreate(routed, fixedTimeout)
                            : fallback.chatModel();
                    return new ResolvedClient(routed, baseCfg, model);
                }
            } catch (RuntimeException ex) {
                log.warn("question_ai_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            ResolvedClient client,
            FinopsTierLevel tier,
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
                    Roles.ADMIN,
                    null,
                    null,
                    FinopsFeatureCode.QUESTION_AI,
                    null,
                    cfg,
                    client.baseConfig(),
                    tier.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private static int computeHealthScore(
            int scanned,
            int missing,
            int dirtyChapter,
            int formatAnomaly,
            int duplicatePairs) {
        if (scanned <= 0) {
            return 100;
        }
        double missingPenalty = Math.min(35.0, (missing * 100.0 / scanned) * 0.55);
        double dirtyPenalty = Math.min(20.0, (dirtyChapter * 100.0 / scanned) * 0.40);
        double formatPenalty = Math.min(30.0, (formatAnomaly * 100.0 / scanned) * 1.20);
        double dupPenalty = Math.min(15.0, (duplicatePairs * 2.0 * 100.0 / scanned) * 0.50);
        int score = (int) Math.round(100.0 - missingPenalty - dirtyPenalty - formatPenalty - dupPenalty);
        return Math.max(0, Math.min(100, score));
    }

    private static boolean validAnswer(int qType, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        if (qType == 1) {
            return answer.matches("[A-D]");
        }
        if (qType == 2) {
            return answer.matches("[AB]");
        }
        if (qType == 3) {
            return answer.matches("[A-D]{2,4}")
                    && answer.chars().distinct().count() == answer.length();
        }
        return false;
    }

    private static String normalizeAnswer(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static int countNonBlank(String... values) {
        int c = 0;
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                c++;
            }
        }
        return c;
    }

    private static boolean isOptionBlank(char opt, String a, String b, String c, String d) {
        String val = optionValue(opt, a, b, c, d);
        return val == null || val.isBlank();
    }

    @Nullable
    private static String optionValue(char opt, String a, String b, String c, String d) {
        return switch (opt) {
            case 'A' -> a;
            case 'B' -> b;
            case 'C' -> c;
            case 'D' -> d;
            default -> null;
        };
    }

    private static void appendOptionIfPresent(StringBuilder sb, String letter, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            sb.append("选项 ").append(letter).append("：").append(sanitizeText(value, 200)).append('\n');
        }
    }

    private static String qTypeLabel(@Nullable Integer qType) {
        if (qType == null) {
            return "未知题型";
        }
        return switch (qType) {
            case 1 -> "单选题";
            case 2 -> "判断题";
            case 3 -> "多选题";
            default -> "未知题型";
        };
    }

    private static String clampChapter(@Nullable String chapter) {
        if (chapter == null) {
            return "";
        }
        String trimmed = chapter.trim();
        return trimmed.length() <= MAX_CHAPTER_LENGTH ? trimmed : trimmed.substring(0, MAX_CHAPTER_LENGTH);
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

    private static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    private record DirtyChapterCheck(String suggestedChapter, String reason) {
    }

    private record AssistLlmResult(String suggestedAnalysis, String suggestedChapter, AnswerAuditVO answerAudit) {
    }

    private record BatchItemLlmResult(String suggestedAnalysis, String suggestedChapter) {
    }
}
