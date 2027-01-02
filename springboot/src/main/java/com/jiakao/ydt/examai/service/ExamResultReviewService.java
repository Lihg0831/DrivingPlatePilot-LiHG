package com.jiakao.ydt.examai.service;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockExamDetailVO;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.ExamReviewRequest;
import com.jiakao.ydt.examai.dto.ExamReviewSummaryVO;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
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
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Post-exam 10-second loss attribution and concise AI commentary service.
 *
 * <p>Both logged-in students (by {@code examId}) and guests (by {@code SUBMITTED} {@code sessionId})
 * share the exact same server-side question lookup and unforgeable breakdown calculation. Perfect
 * scores return immediately with 0 LLM calls; imperfect scores invoke {@code HOME_CHAT} under a
 * strict 6-second timeout with 0 retries and deterministic Chinese fallback.</p>
 */
@Service
public class ExamResultReviewService {

    private static final Logger log = LoggerFactory.getLogger(ExamResultReviewService.class);

    public static final Duration CANONICAL_REVIEW_TIMEOUT = Duration.ofSeconds(6);
    private static final int DEFAULT_CONSOLIDATION_COUNT = 10;
    private static final int REVIEW_MAX_TOKENS = 300;
    private static final double REVIEW_TEMPERATURE = 0.3d;

    private final MockExamService mockExamService;
    private final QuestionQueryService questionQueryService;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ExamAiProperties examAiProperties;
    private final ExecutorService reviewExecutor;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    @Autowired
    public ExamResultReviewService(
            MockExamService mockExamService,
            QuestionQueryService questionQueryService,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ExamAiProperties examAiProperties) {
        this(
                mockExamService,
                questionQueryService,
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                examAiProperties);
    }

    public ExamResultReviewService(
            MockExamService mockExamService,
            QuestionQueryService questionQueryService,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ExamAiProperties examAiProperties) {
        this.mockExamService = Objects.requireNonNull(mockExamService, "mockExamService");
        this.questionQueryService = Objects.requireNonNull(questionQueryService, "questionQueryService");
        this.homeChatModelResolver = homeChatModelResolver;
        this.examAiProperties = Objects.requireNonNull(examAiProperties, "examAiProperties");
        this.reviewExecutor = new ThreadPoolExecutor(
                2,
                8,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "exam-ai-review");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        reviewExecutor.shutdownNow();
    }

    public ExamReviewSummaryVO reviewForStudent(SecurityUser user, ExamReviewRequest req) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (req == null || req.getExamId() == null) {
            throw new BusinessException(400, "EXAM_ID_REQUIRED: 考试记录编号不能为空");
        }
        BizMockExam exam = mockExamService.loadOwnedExam(user.getId(), req.getExamId());
        List<MockExamDetailVO> details = mockExamService.parseExamDetails(exam.getDetailJson());

        List<Long> allQuestionIds = new ArrayList<>();
        Set<Long> seenAll = new LinkedHashSet<>();
        List<Long> wrongIds = new ArrayList<>();
        Set<Long> seenWrong = new LinkedHashSet<>();

        for (MockExamDetailVO detail : details) {
            if (detail == null || detail.getQuestionId() == null) {
                continue;
            }
            Long qId = detail.getQuestionId();
            if (seenAll.add(qId)) {
                allQuestionIds.add(qId);
            }
            if (!Boolean.TRUE.equals(detail.getCorrect()) && seenWrong.add(qId)) {
                wrongIds.add(qId);
            }
        }

        int totalCount = exam.getTotalCount() != null && exam.getTotalCount() > 0
                ? exam.getTotalCount()
                : allQuestionIds.size();
        int wrongCount = wrongIds.size();
        int correctCount = exam.getCorrectCount() != null
                ? exam.getCorrectCount()
                : Math.max(0, totalCount - wrongCount);
        int score = exam.getScore() != null
                ? exam.getScore()
                : (totalCount == 0 ? 0 : (int) Math.round(correctCount * 100.0 / totalCount));

        return buildReviewSummary(
                exam.getSubject(),
                score,
                totalCount,
                correctCount,
                wrongCount,
                exam.getDurationSec(),
                allQuestionIds,
                wrongIds,
                user.getId(),
                user.getRoleCode(),
                user.getSchoolId());
    }

    public ExamReviewSummaryVO reviewForGuest(ExamReviewRequest req) {
        if (req == null || req.getSessionId() == null || req.getSessionId().isBlank()) {
            throw new BusinessException(400, "EXAM_SESSION_NOT_FOUND: 缺少有效的交卷会话编号");
        }
        MockExamService.SubmittedGuestSession submitted =
                mockExamService.loadSubmittedGuestSession(req.getSessionId());
        List<Long> allQuestionIds = submitted.questionIds();
        Set<Long> sessionSet = new LinkedHashSet<>(allQuestionIds);

        List<Long> wrongIds = new ArrayList<>();
        Set<Long> seenWrong = new LinkedHashSet<>();
        if (req.getWrongQuestionIds() != null) {
            for (Long id : req.getWrongQuestionIds()) {
                if (id == null) {
                    continue;
                }
                if (!sessionSet.contains(id)) {
                    throw new BusinessException(400, "EXAM_QUESTION_NOT_IN_SESSION: 错题编号不属于本次考试");
                }
                if (seenWrong.add(id)) {
                    wrongIds.add(id);
                }
            }
        }

        int totalCount = allQuestionIds.size();
        int wrongCount = wrongIds.size();
        int correctCount = Math.max(0, totalCount - wrongCount);
        int score = totalCount == 0 ? 0 : (int) Math.round(correctCount * 100.0 / totalCount);
        Integer durationSec = req.getDurationSec() != null && req.getDurationSec() >= 0
                ? req.getDurationSec()
                : null;

        return buildReviewSummary(
                submitted.subject(),
                score,
                totalCount,
                correctCount,
                wrongCount,
                durationSec,
                allQuestionIds,
                wrongIds,
                null,
                "GUEST",
                null);
    }

    private ExamReviewSummaryVO buildReviewSummary(
            Integer subject,
            int score,
            int totalCount,
            int correctCount,
            int wrongCount,
            Integer durationSec,
            List<Long> allQuestionIds,
            List<Long> wrongIds,
            @Nullable Long userId,
            @Nullable String roleCode,
            @Nullable Long schoolId) {
        Map<Long, BizQuestion> questionMap = allQuestionIds.isEmpty()
                ? Map.of()
                : questionQueryService.mapByIds(allQuestionIds);
        Set<Long> wrongSet = new LinkedHashSet<>(wrongIds);

        Map<String, int[]> chapterCounts = new LinkedHashMap<>();
        Map<Integer, int[]> qTypeCounts = new LinkedHashMap<>();

        for (Long qId : allQuestionIds) {
            BizQuestion q = QuestionQueryService.questionById(questionMap, qId);
            String chapter = q == null ? "其他考点" : displayChapter(q.getChapter());
            int[] cStat = chapterCounts.computeIfAbsent(chapter, ignored -> new int[2]);
            cStat[0]++;
            if (wrongSet.contains(qId)) {
                cStat[1]++;
            }

            Integer qType = q != null && q.getQType() != null ? q.getQType() : 1;
            int[] tStat = qTypeCounts.computeIfAbsent(qType, ignored -> new int[2]);
            tStat[0]++;
            if (wrongSet.contains(qId)) {
                tStat[1]++;
            }
        }

        List<ExamReviewSummaryVO.ChapterStat> chapterBreakdown = chapterCounts.entrySet().stream()
                .map(e -> new ExamReviewSummaryVO.ChapterStat(
                        e.getKey(),
                        e.getValue()[0],
                        e.getValue()[1],
                        wrongRatePct(e.getValue()[1], e.getValue()[0])))
                .sorted(Comparator
                        .comparingInt(ExamReviewSummaryVO.ChapterStat::wrongCount).reversed()
                        .thenComparing(Comparator.comparingDouble(ExamReviewSummaryVO.ChapterStat::wrongRate).reversed())
                        .thenComparing(ExamReviewSummaryVO.ChapterStat::chapter))
                .toList();

        List<ExamReviewSummaryVO.QTypeStat> qTypeBreakdown = qTypeCounts.entrySet().stream()
                .map(e -> new ExamReviewSummaryVO.QTypeStat(
                        e.getKey(),
                        qTypeLabel(e.getKey()),
                        e.getValue()[0],
                        e.getValue()[1],
                        wrongRatePct(e.getValue()[1], e.getValue()[0])))
                .sorted(Comparator
                        .comparingInt(ExamReviewSummaryVO.QTypeStat::wrongCount).reversed()
                        .thenComparing(stat -> stat.qType() == null ? 99 : stat.qType()))
                .toList();

        Integer avgSeconds = (durationSec != null && durationSec > 0 && totalCount > 0)
                ? Math.max(1, (int) Math.round((double) durationSec / totalCount))
                : null;
        String paceLabel = resolvePaceLabel(avgSeconds);

        // 0-LLM fast path for perfect score
        if (wrongCount == 0) {
            String subjectName = Integer.valueOf(4).equals(subject) ? "科目四" : "科目一";
            String perfectSummary = "本次" + subjectName + "全部答对（" + score
                    + " 分），" + paceLabel + "！知识点掌握非常扎实，建议保持日常模拟手感。";
            return new ExamReviewSummaryVO(
                    subject, score, totalCount, correctCount, 0,
                    durationSec, avgSeconds, paceLabel,
                    chapterBreakdown, qTypeBreakdown,
                    perfectSummary, false, null);
        }

        List<String> focusChapters = chapterBreakdown.stream()
                .filter(c -> c.wrongCount() > 0)
                .map(ExamReviewSummaryVO.ChapterStat::chapter)
                .limit(3)
                .toList();

        ExamReviewSummaryVO.RecommendedDrill recommendedDrill = new ExamReviewSummaryVO.RecommendedDrill(
                subject,
                "SMART_DRILL",
                DEFAULT_CONSOLIDATION_COUNT,
                wrongIds.stream().limit(SmartDrillAssembler.MAX_SEED_QUESTIONS).toList(),
                focusChapters);

        AiSummaryOutcome summaryOutcome = generateAiSummaryWithFallback(
                subject, score, totalCount, wrongCount, avgSeconds, paceLabel,
                chapterBreakdown, qTypeBreakdown, userId, roleCode, schoolId);

        return new ExamReviewSummaryVO(
                subject, score, totalCount, correctCount, wrongCount,
                durationSec, avgSeconds, paceLabel,
                chapterBreakdown, qTypeBreakdown,
                summaryOutcome.summary(), summaryOutcome.degraded(), recommendedDrill);
    }

    private AiSummaryOutcome generateAiSummaryWithFallback(
            Integer subject,
            int score,
            int totalCount,
            int wrongCount,
            Integer avgSeconds,
            String paceLabel,
            List<ExamReviewSummaryVO.ChapterStat> chapterBreakdown,
            List<ExamReviewSummaryVO.QTypeStat> qTypeBreakdown,
            @Nullable Long userId,
            @Nullable String roleCode,
            @Nullable Long schoolId) {
        String fallback = buildDeterministicSummary(
                subject, score, wrongCount, avgSeconds, paceLabel, chapterBreakdown, qTypeBreakdown);

        if (!examAiProperties.isEnabled() || homeChatModelResolver == null) {
            return new AiSummaryOutcome(fallback, true);
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.EXAM_REVIEW,
                    roleCode == null ? "STUDENT" : roleCode,
                    userId,
                    schoolId,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.STANDARD.name());
            if (budget.blocked()) {
                return new AiSummaryOutcome(fallback, true);
            }
        }

        HomeChatModelResolver.ResolvedHomeChatClient client;
        try {
            client = homeChatModelResolver.resolveChatModel(CANONICAL_REVIEW_TIMEOUT);
        } catch (RuntimeException ex) {
            log.warn("exam_review_model_resolve_failed errorType={}", ex.getClass().getSimpleName());
            return new AiSummaryOutcome(fallback, true);
        }

        ResolvedAgentModelConfig baseConfig = client.config();
        ResolvedAgentModelConfig effectiveConfig = finopsModelTierRouter != null
                ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.EXAM_REVIEW)
                : baseConfig;
        boolean routed = effectiveConfig != null && baseConfig != null
                && !Objects.equals(effectiveConfig.modelName(), baseConfig.modelName());
        ChatModel chatModel = (routed && finopsClientCache != null)
                ? finopsClientCache.getOrCreate(effectiveConfig, CANONICAL_REVIEW_TIMEOUT)
                : client.chatModel();

        Prompt prompt = new Prompt(
                buildReviewMessages(subject, score, totalCount, wrongCount, avgSeconds, paceLabel,
                        chapterBreakdown, qTypeBreakdown),
                buildReviewOptions(effectiveConfig));

        long timeoutMs = examAiProperties.boundedReviewTimeoutMs();
        long startedAt = System.nanoTime();
        Future<ChatResponse> future = null;
        try {
            future = reviewExecutor.submit(TraceMdcSupport.wrapCallable(() -> chatModel.call(prompt)));
            ChatResponse resp = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            if (finopsUsageService != null) {
                finopsUsageService.recordChatCall(
                        roleCode == null ? "STUDENT" : roleCode,
                        userId,
                        schoolId,
                        FinopsFeatureCode.EXAM_REVIEW,
                        null,
                        effectiveConfig,
                        baseConfig,
                        FinopsTierLevel.STANDARD.name(),
                        prompt,
                        resp,
                        null,
                        durationMs);
            }
            String raw = (resp == null || resp.getResult() == null || resp.getResult().getOutput() == null)
                    ? "" : resp.getResult().getOutput().getText();
            String stripped = StreamingThinkTagFilter.stripAll(raw);
            String clean = RoleAgentSensitiveDataPolicy.readableTableNames(
                    RoleAgentSensitiveDataPolicy.redactModelText(stripped))
                    .replaceAll("\\s+", " ")
                    .trim();
            if (clean.isEmpty()) {
                return new AiSummaryOutcome(fallback, true);
            }
            return new AiSummaryOutcome(clean, false);
        } catch (Throwable ex) {
            if (future != null) {
                future.cancel(true);
            }
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("exam_review_ai_fallback errorType={}", ex.getClass().getSimpleName());
            return new AiSummaryOutcome(fallback, true);
        }
    }

    private ChatOptions buildReviewOptions(ResolvedAgentModelConfig config) {
        AgentModelProvider provider = config.provider() == null
                ? AgentModelProvider.DASHSCOPE_NATIVE
                : config.provider();
        String modelName = config.modelName() == null ? "" : config.modelName().trim();
        boolean reasoning = FactGroundedAuthorOptions.isReasoningModel(modelName);
        boolean dashScopeCompatible = provider == AgentModelProvider.OPENAI_COMPATIBLE
                && config.baseUrl() != null
                && config.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");

        if (provider == AgentModelProvider.DASHSCOPE_NATIVE) {
            DashScopeChatOptions options = new DashScopeChatOptions();
            if (!modelName.isEmpty()) {
                options.setModel(modelName);
            }
            if (reasoning) {
                options.setMaxTokens(FactGroundedAuthorOptions.REASONING_MAX_TOKENS);
            } else {
                options.setEnableThinking(Boolean.FALSE);
                options.setTemperature(REVIEW_TEMPERATURE);
                options.setMaxTokens(REVIEW_MAX_TOKENS);
            }
            return options;
        }

        OpenAiChatOptions options = new OpenAiChatOptions();
        if (!modelName.isEmpty()) {
            options.setModel(modelName);
        }
        if (reasoning) {
            options.setMaxTokens(FactGroundedAuthorOptions.REASONING_MAX_TOKENS);
        } else {
            options.setTemperature(REVIEW_TEMPERATURE);
            options.setMaxTokens(REVIEW_MAX_TOKENS);
            if (dashScopeCompatible) {
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("enable_thinking", false);
                options.setExtraBody(extra);
            }
        }
        return options;
    }

    private List<Message> buildReviewMessages(
            Integer subject,
            int score,
            int totalCount,
            int wrongCount,
            Integer avgSeconds,
            String paceLabel,
            List<ExamReviewSummaryVO.ChapterStat> chapterBreakdown,
            List<ExamReviewSummaryVO.QTypeStat> qTypeBreakdown) {
        String systemPrompt = "你是「驾考直通车」AI 考后复盘教练。请用 2 到 3 句通俗、鼓励、直接可执行的中文大白话点评本次交卷失分原因，"
                + "总字数不超过 140 字；禁止使用 Markdown 标题、禁止编造未给出的数字、禁止输出 <think> 思考内容。";

        StringBuilder user = new StringBuilder();
        user.append("科目：").append(Integer.valueOf(4).equals(subject) ? "科目四" : "科目一")
                .append("，得分：").append(score).append("分")
                .append("（共 ").append(totalCount).append(" 题，错 ").append(wrongCount).append(" 题）。\n");
        if (avgSeconds != null) {
            user.append("答题节奏：平均每题 ").append(avgSeconds).append(" 秒（").append(paceLabel).append("）。\n");
        }
        user.append("主要失分章节：");
        chapterBreakdown.stream()
                .filter(c -> c.wrongCount() > 0)
                .limit(3)
                .forEach(c -> user.append(c.chapter()).append("（错")
                        .append(c.wrongCount()).append("/").append(c.totalInExam()).append("题，失分率")
                        .append(c.wrongRate()).append("%）；"));
        user.append("\n题型失分：");
        qTypeBreakdown.stream()
                .filter(t -> t.wrongCount() > 0)
                .forEach(t -> user.append(t.label()).append("错")
                        .append(t.wrongCount()).append("/").append(t.totalInExam()).append("题；"));

        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private String buildDeterministicSummary(
            Integer subject,
            int score,
            int wrongCount,
            Integer avgSeconds,
            String paceLabel,
            List<ExamReviewSummaryVO.ChapterStat> chapterBreakdown,
            List<ExamReviewSummaryVO.QTypeStat> qTypeBreakdown) {
        String subjectName = Integer.valueOf(4).equals(subject) ? "科目四" : "科目一";
        StringBuilder sb = new StringBuilder();
        sb.append("本次").append(subjectName).append("得分 ").append(score)
                .append(" 分，共失分 ").append(wrongCount).append(" 题。");

        List<ExamReviewSummaryVO.ChapterStat> topWrongChapters = chapterBreakdown.stream()
                .filter(c -> c.wrongCount() > 0)
                .limit(2)
                .toList();
        if (!topWrongChapters.isEmpty()) {
            ExamReviewSummaryVO.ChapterStat top = topWrongChapters.get(0);
            sb.append("主要失分集中在「").append(top.chapter()).append("」（错 ")
                    .append(top.wrongCount()).append("/").append(top.totalInExam()).append(" 题）");
            if (topWrongChapters.size() > 1) {
                sb.append("与「").append(topWrongChapters.get(1).chapter()).append("」");
            }
            sb.append("。");
        }

        qTypeBreakdown.stream()
                .filter(t -> t.wrongCount() > 0)
                .findFirst()
                .ifPresent(topType -> sb.append(topType.label())
                        .append("失分相对偏多（错 ").append(topType.wrongCount()).append(" 题），"));

        if (avgSeconds != null) {
            sb.append("平均每题用时 ").append(avgSeconds).append(" 秒（").append(paceLabel).append("），");
        }
        sb.append("建议立即点击下方按钮针对本场失分考点再来 10 题变体巩固。");
        return sb.toString();
    }

    private static double wrongRatePct(int wrong, int total) {
        if (total <= 0 || wrong <= 0) {
            return 0.0;
        }
        return BigDecimal.valueOf(wrong * 100.0 / total)
                .setScale(1, RoundingMode.HALF_UP)
                .doubleValue();
    }

    private static String resolvePaceLabel(Integer avgSeconds) {
        if (avgSeconds == null) {
            return "暂无用时记录";
        }
        if (avgSeconds < 8) {
            return "作答偏快，注意审清细节";
        }
        if (avgSeconds <= 25) {
            return "答题节奏稳健";
        }
        return "审题偏慢，可强化高频题熟练度";
    }

    private static String displayChapter(String raw) {
        String normalized = ChapterNameNormalizer.normalize(raw);
        if (normalized != null) {
            return normalized;
        }
        return raw == null || raw.isBlank() ? "其他考点" : raw.trim();
    }

    private static String qTypeLabel(Integer qType) {
        if (Integer.valueOf(1).equals(qType)) {
            return "单选题";
        }
        if (Integer.valueOf(2).equals(qType)) {
            return "判断题";
        }
        if (Integer.valueOf(3).equals(qType)) {
            return "多选题";
        }
        return "理论题";
    }

    private record AiSummaryOutcome(String summary, boolean degraded) {
    }
}
