package com.jiakao.ydt.studyplus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.OfflinePackVO;
import com.jiakao.ydt.studyplus.dto.OfflineSyncRequest;
import com.jiakao.ydt.studyplus.dto.OfflineSyncVO;
import com.jiakao.ydt.studyplus.dto.PracticeProgressRequest;
import com.jiakao.ydt.studyplus.dto.PracticeProgressVO;
import com.jiakao.ydt.studyplus.dto.StudyCatalogVO;
import com.jiakao.ydt.studyplus.dto.StudyCheckinRequest;
import com.jiakao.ydt.studyplus.dto.StudyHeatmapVO;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicRequest;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionItemVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionPageVO;
import com.jiakao.ydt.studyplus.entity.BizPracticeProgress;
import com.jiakao.ydt.studyplus.entity.BizStudyCheckin;
import com.jiakao.ydt.studyplus.mapper.BizPracticeProgressMapper;
import com.jiakao.ydt.studyplus.mapper.BizStudyCheckinMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
import java.util.regex.Pattern;

@Service
public class StudyPlusService {

    private static final Logger log = LoggerFactory.getLogger(StudyPlusService.class);

    public static final ZoneId CHINA_ZONE = ZoneId.of("Asia/Shanghai");
    private static final String REDIS_MNEMONIC_PREFIX = "studyplus:mnemonic:v1:";
    private static final Duration MNEMONIC_CACHE_TTL = Duration.ofDays(7);
    private static final long MNEMONIC_LLM_TIMEOUT_MS = 2500L;
    private static final int MAX_MNEMONIC_CHARS = 36;
    private static final int MAX_MNEMONIC_CACHE_ENTRIES = 1000;
    private static final int MAX_OFFLINE_PACK_LIMIT = 500;
    private static final int MAX_OFFLINE_SYNC_ITEMS = 200;
    private static final Pattern THINK_BLOCK_PATTERN = Pattern.compile("(?is)<think>.*?</think>");

    private final QuestionQueryService questionQueryService;
    private final BizMockExamSessionMapper sessionMapper;
    private final BizPracticeProgressMapper progressMapper;
    private final BizStudyCheckinMapper checkinMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final ObjectMapper objectMapper;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    @Nullable
    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final ExecutorService mnemonicExecutor;
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    private final Map<Long, String> localMnemonicCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                    return size() > MAX_MNEMONIC_CACHE_ENTRIES;
                }
            });

    @Autowired
    public StudyPlusService(
            QuestionQueryService questionQueryService,
            BizMockExamSessionMapper sessionMapper,
            BizPracticeProgressMapper progressMapper,
            BizStudyCheckinMapper checkinMapper,
            BizWrongBookMapper wrongBookMapper,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this(
                questionQueryService,
                sessionMapper,
                progressMapper,
                checkinMapper,
                wrongBookMapper,
                objectMapperProvider == null || objectMapperProvider.getIfAvailable() == null
                        ? new ObjectMapper()
                        : objectMapperProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                Clock.systemDefaultZone());
    }

    public StudyPlusService(
            QuestionQueryService questionQueryService,
            BizMockExamSessionMapper sessionMapper,
            BizPracticeProgressMapper progressMapper,
            BizStudyCheckinMapper checkinMapper,
            BizWrongBookMapper wrongBookMapper,
            ObjectMapper objectMapper,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            @Nullable StringRedisTemplate redisTemplate,
            Clock clock) {
        this.questionQueryService = Objects.requireNonNull(questionQueryService, "questionQueryService");
        this.sessionMapper = Objects.requireNonNull(sessionMapper, "sessionMapper");
        this.progressMapper = Objects.requireNonNull(progressMapper, "progressMapper");
        this.checkinMapper = Objects.requireNonNull(checkinMapper, "checkinMapper");
        this.wrongBookMapper = Objects.requireNonNull(wrongBookMapper, "wrongBookMapper");
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.homeChatModelResolver = homeChatModelResolver;
        this.redisTemplate = redisTemplate;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.mnemonicExecutor = new ThreadPoolExecutor(
                1,
                4,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "study-plus-mnemonic");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        mnemonicExecutor.shutdownNow();
    }

    public StudyCatalogVO catalog() {
        List<BizQuestion> s1 = safeListBySubject(1);
        List<BizQuestion> s4 = safeListBySubject(4);

        List<StudyCatalogVO.LicenseOption> licenses = List.of(
                licenseOption("C1", "C1 小型汽车", "手动挡/自动挡小型客车（最常见）", s1, s4),
                licenseOption("C2", "C2 小型自动挡", "小型自动挡载客汽车", s1, s4),
                licenseOption("A", "A1/A2/A3 客车牵引", "大型客车、重型牵引挂车、城市公交", s1, s4),
                licenseOption("B", "B1/B2 中客大货", "中型客车、大型货车", s1, s4),
                licenseOption("D", "D 普通三轮摩托", "普通三轮摩托车及 E/F 准驾车型", s1, s4),
                licenseOption("E", "E 普通二轮摩托", "普通二轮摩托车及 F 准驾车型", s1, s4),
                licenseOption("F", "F 轻便摩托车", "排量 <=50ml 轻便摩托车", s1, s4)
        );

        List<StudyCatalogVO.SimpleOption> regions = List.of(
                new StudyCatalogVO.SimpleOption("ALL", "全国通用题库"),
                new StudyCatalogVO.SimpleOption("HB", "湖北地方题库"),
                new StudyCatalogVO.SimpleOption("BJ", "北京地方题库"),
                new StudyCatalogVO.SimpleOption("SH", "上海地方题库"),
                new StudyCatalogVO.SimpleOption("GD", "广东地方题库"),
                new StudyCatalogVO.SimpleOption("SC", "四川地方题库"),
                new StudyCatalogVO.SimpleOption("ZJ", "浙江地方题库"),
                new StudyCatalogVO.SimpleOption("JS", "江苏地方题库")
        );

        List<StudyCatalogVO.TopicOption> topics = List.of(
                topicOption("ALL", "全部专项", s1, s4),
                topicOption(QuestionQueryService.TOPIC_TRAFFIC_SIGN, "交通标志标线", s1, s4),
                topicOption(QuestionQueryService.TOPIC_POLICE_GESTURE, "交警手势信号", s1, s4)
        );

        return new StudyCatalogVO(s1.size(), s4.size(), licenses, regions, topics);
    }

    public StudyQuestionPageVO questions(
            @Nullable SecurityUser user,
            Integer subject,
            String licenseType,
            String regionCode,
            String specialTopic,
            String mode,
            int offset,
            int limit) {
        int subj = requireSubject(subject == null ? 1 : subject);
        normalizePracticeMode(mode);
        if (offset < 0) {
            throw new BusinessException(400, "offset 不能为负数");
        }
        if (limit < 1 || limit > 100) {
            throw new BusinessException(400, "limit 必须在 1 到 100 之间");
        }

        List<BizQuestion> filtered = QuestionQueryService.filterInMemory(
                safeListBySubject(subj), licenseType, regionCode, specialTopic);
        int total = filtered.size();
        if (offset >= total) {
            return new StudyQuestionPageVO(total, offset, List.of());
        }
        int end = Math.min(total, offset + limit);
        List<BizQuestion> page = filtered.subList(offset, end);

        LocalDateTime now = LocalDateTime.now(clock);
        Set<Long> redactedIds = (user != null && user.getId() != null)
                ? findActiveSimulationQuestionIds(user.getId(), now)
                : Set.of();

        List<StudyQuestionItemVO> items = new ArrayList<>(page.size());
        for (BizQuestion q : page) {
            boolean redacted = q.getId() != null && redactedIds.contains(q.getId());
            items.add(toQuestionItemVo(q, redacted));
        }
        return new StudyQuestionPageVO(total, offset, items);
    }

    public StudyMnemonicVO mnemonic(@Nullable SecurityUser user, StudyMnemonicRequest req) {
        if (req == null || req.getQuestionId() == null) {
            throw new BusinessException(400, "题目编号不能为空");
        }
        Long questionId = req.getQuestionId();
        LocalDateTime now = LocalDateTime.now(clock);
        if (user != null && user.getId() != null) {
            Set<Long> activeSimIds = findActiveSimulationQuestionIds(user.getId(), now);
            if (activeSimIds.contains(questionId)) {
                throw new BusinessException(400,
                        MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 速记口诀");
            }
        }

        Map<Long, BizQuestion> map = questionQueryService.mapByIds(List.of(questionId));
        BizQuestion question = QuestionQueryService.questionById(map, questionId);
        if (question == null) {
            throw new BusinessException(400, "EXAM_QUESTION_NOT_FOUND: 题目不存在");
        }

        if (!req.isRefresh()) {
            String cached = readMnemonicCache(questionId);
            if (cached != null) {
                return new StudyMnemonicVO(questionId, cached, "CACHE");
            }
        }

        String llmResult = tryGenerateMnemonicWithLlm(user, question);
        if (llmResult != null) {
            writeMnemonicCache(questionId, llmResult);
            return new StudyMnemonicVO(questionId, llmResult, "LLM");
        }

        String ruleMnemonic = buildDeterministicMnemonic(question);
        writeMnemonicCache(questionId, ruleMnemonic);
        return new StudyMnemonicVO(questionId, ruleMnemonic, "RULE");
    }

    public PracticeProgressVO getProgress(
            Long userId,
            Integer subject,
            String licenseType,
            String regionCode,
            String specialTopic,
            String practiceMode) {
        int subj = requireSubject(subject == null ? 1 : subject);
        String normLicense = normalizeProgressLicense(licenseType);
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(regionCode);
        String normTopic = QuestionQueryService.normalizeSpecialTopicFilter(specialTopic);
        String normMode = normalizePracticeMode(practiceMode);

        BizPracticeProgress row = progressMapper.selectOne(new LambdaQueryWrapper<BizPracticeProgress>()
                .eq(BizPracticeProgress::getUserId, userId)
                .eq(BizPracticeProgress::getSubject, subj)
                .eq(BizPracticeProgress::getLicenseType, normLicense)
                .eq(BizPracticeProgress::getRegionCode, normRegion)
                .eq(BizPracticeProgress::getSpecialTopic, normTopic)
                .eq(BizPracticeProgress::getPracticeMode, normMode));

        if (row == null) {
            return new PracticeProgressVO(subj, normLicense, normRegion, normTopic, normMode,
                    null, 0, 0, 0, 0, null);
        }
        return new PracticeProgressVO(
                row.getSubject(),
                row.getLicenseType(),
                row.getRegionCode(),
                row.getSpecialTopic(),
                row.getPracticeMode(),
                row.getLastQuestionId(),
                nonNegative(row.getLastIndex()),
                nonNegative(row.getTotalCount()),
                nonNegative(row.getAnsweredCount()),
                nonNegative(row.getCorrectCount()),
                row.getUpdateTime());
    }

    @Transactional(rollbackFor = Exception.class)
    public PracticeProgressVO saveProgress(Long userId, PracticeProgressRequest req) {
        if (req == null) {
            throw new BusinessException(400, "进度参数不能为空");
        }
        int subj = requireSubject(req.getSubject());
        String normLicense = normalizeProgressLicense(req.getLicenseType());
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(req.getRegionCode());
        String normTopic = QuestionQueryService.normalizeSpecialTopicFilter(req.getSpecialTopic());
        String normMode = normalizePracticeMode(req.getPracticeMode());

        int lastIndex = nonNegative(req.getLastIndex());
        int totalCount = nonNegative(req.getTotalCount());
        int answeredCount = nonNegative(req.getAnsweredCount());
        int correctCount = Math.min(answeredCount, nonNegative(req.getCorrectCount()));
        LocalDateTime now = LocalDateTime.now(clock);

        progressMapper.upsertProgress(
                userId,
                subj,
                normLicense,
                normRegion,
                normTopic,
                normMode,
                req.getLastQuestionId(),
                lastIndex,
                totalCount,
                answeredCount,
                correctCount,
                now);

        return new PracticeProgressVO(
                subj,
                normLicense,
                normRegion,
                normTopic,
                normMode,
                req.getLastQuestionId(),
                lastIndex,
                totalCount,
                answeredCount,
                correctCount,
                now);
    }

    @Transactional(rollbackFor = Exception.class)
    public StudyHeatmapVO checkin(Long userId, @Nullable StudyCheckinRequest req) {
        int qCount = req == null ? 0 : bounded(req.getQuestionsCount(), 1000);
        int cCount = req == null ? 0 : Math.min(qCount, bounded(req.getCorrectCount(), 1000));
        int studyMinutes = req == null ? 0 : bounded(req.getStudyMinutes(), 720);
        int audioMinutes = req == null ? 0 : bounded(req.getAudioMinutes(), 720);
        int simCount = req == null ? 0 : bounded(req.getSimCount(), 200);
        // Manual checkin click with zero metrics counts as 1 minute active checkin
        if (qCount == 0 && studyMinutes == 0 && audioMinutes == 0 && simCount == 0) {
            studyMinutes = 1;
        }
        LocalDate today = todayChinaDate();
        LocalDateTime now = LocalDateTime.now(clock);
        checkinMapper.upsertIncrement(userId, today, qCount, cCount, studyMinutes, audioMinutes, simCount, now);
        return heatmap(userId, 180);
    }

    public StudyHeatmapVO heatmap(Long userId, int days) {
        int boundedDays = days <= 0 ? 180 : Math.min(365, days);
        LocalDate today = todayChinaDate();
        LocalDate windowStart = today.minusDays(boundedDays - 1L);

        List<BizStudyCheckin> allRows = checkinMapper.selectList(new LambdaQueryWrapper<BizStudyCheckin>()
                .eq(BizStudyCheckin::getUserId, userId)
                .orderByAsc(BizStudyCheckin::getCheckinDate));
        if (allRows == null) {
            allRows = List.of();
        }

        Map<LocalDate, BizStudyCheckin> byDate = new HashMap<>();
        Set<LocalDate> activeDates = new HashSet<>();
        int totalQuestions = 0;
        int totalStudyMinutes = 0;
        int activeDays = 0;

        for (BizStudyCheckin row : allRows) {
            if (row == null || row.getCheckinDate() == null) {
                continue;
            }
            byDate.put(row.getCheckinDate(), row);
            if (isDayActive(row)) {
                activeDates.add(row.getCheckinDate());
            }
            if (!row.getCheckinDate().isBefore(windowStart) && !row.getCheckinDate().isAfter(today)) {
                totalQuestions += nonNegative(row.getQuestionsCount());
                totalStudyMinutes += nonNegative(row.getStudyMinutes()) + nonNegative(row.getAudioMinutes());
                if (isDayActive(row)) {
                    activeDays++;
                }
            }
        }

        boolean todayCheckedIn = activeDates.contains(today);
        int currentStreak = computeCurrentStreak(activeDates, today);
        int longestStreak = computeLongestStreak(activeDates);

        List<StudyHeatmapVO.HeatmapCellVO> cells = new ArrayList<>(boundedDays);
        for (int i = 0; i < boundedDays; i++) {
            LocalDate date = windowStart.plusDays(i);
            BizStudyCheckin row = byDate.get(date);
            int qCount = row == null ? 0 : nonNegative(row.getQuestionsCount());
            int cCount = row == null ? 0 : nonNegative(row.getCorrectCount());
            int mins = row == null ? 0 : nonNegative(row.getStudyMinutes()) + nonNegative(row.getAudioMinutes());
            int sims = row == null ? 0 : nonNegative(row.getSimCount());
            int level = computeHeatmapLevel(qCount, mins, sims);
            cells.add(new StudyHeatmapVO.HeatmapCellVO(date.toString(), qCount, cCount, mins, level));
        }

        return new StudyHeatmapVO(
                currentStreak,
                longestStreak,
                totalQuestions,
                totalStudyMinutes,
                activeDays,
                todayCheckedIn,
                cells);
    }

    public OfflinePackVO offlinePack(
            @Nullable SecurityUser user,
            Integer subject,
            String licenseType,
            String regionCode,
            int limit) {
        int subj = requireSubject(subject == null ? 1 : subject);
        String normLicense = (licenseType == null || licenseType.isBlank())
                ? "C1"
                : QuestionQueryService.normalizeLicenseTypeFilter(licenseType);
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(regionCode);
        int boundedLimit = Math.max(1, Math.min(MAX_OFFLINE_PACK_LIMIT, limit <= 0 ? 300 : limit));

        LocalDateTime now = LocalDateTime.now(clock);
        if (user != null && user.getId() != null && hasAnyActiveSimulation(user.getId(), now)) {
            throw new BusinessException(400,
                    MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟进行中暂不支持下载离线刷题包");
        }

        List<BizQuestion> filtered = QuestionQueryService.filterInMemory(
                safeListBySubject(subj), normLicense, normRegion, "ALL");
        List<StudyQuestionItemVO> items = filtered.stream()
                .limit(boundedLimit)
                .map(q -> toQuestionItemVo(q, false))
                .toList();

        String packKey = "S" + subj + ":" + normLicense + ":" + normRegion;
        return new OfflinePackVO(
                packKey,
                "pkg4-v1",
                now,
                subj,
                normLicense,
                normRegion,
                items.size(),
                items);
    }

    @Transactional(rollbackFor = Exception.class)
    public OfflineSyncVO offlineSync(Long userId, OfflineSyncRequest req) {
        if (req == null) {
            throw new BusinessException(400, "离线同步参数不能为空");
        }
        List<OfflineSyncRequest.WrongItem> wrongItems = req.getWrongItems() == null
                ? List.of()
                : req.getWrongItems();
        if (wrongItems.size() > MAX_OFFLINE_SYNC_ITEMS) {
            throw new BusinessException(400, "单次最多同步 " + MAX_OFFLINE_SYNC_ITEMS + " 道离线错题");
        }

        Set<Long> candidateIds = new LinkedHashSet<>();
        for (OfflineSyncRequest.WrongItem item : wrongItems) {
            if (item != null && item.getQuestionId() != null && item.getQuestionId() > 0) {
                candidateIds.add(item.getQuestionId());
            }
        }
        Map<Long, BizQuestion> questionMap = candidateIds.isEmpty()
                ? Map.of()
                : questionQueryService.mapByIds(candidateIds);

        LocalDateTime now = LocalDateTime.now(clock);
        int synced = 0;
        int ignored = 0;
        for (OfflineSyncRequest.WrongItem item : wrongItems) {
            if (item == null || item.getQuestionId() == null || item.getQuestionId() <= 0) {
                ignored++;
                continue;
            }
            BizQuestion q = QuestionQueryService.questionById(questionMap, item.getQuestionId());
            if (q == null || q.getAnswer() == null || q.getAnswer().isBlank()) {
                ignored++;
                continue;
            }
            wrongBookMapper.upsertWrongBook(
                    userId,
                    q.getId(),
                    safeWrongAnswer(item.getUserAnswer()),
                    q.getAnswer(),
                    now);
            synced++;
        }

        int attempted = bounded(req.getQuestionsAttempted(), 2000);
        int studyMinutes = bounded(req.getStudyMinutes(), 720);
        if (attempted > 0 || studyMinutes > 0 || synced > 0) {
            LocalDate today = todayChinaDate();
            LocalDate checkinDate = req.getCheckinDate() == null ? today : req.getCheckinDate();
            if (checkinDate.isAfter(today)) {
                checkinDate = today;
            }
            if (checkinDate.isBefore(today.minusDays(365))) {
                checkinDate = today;
            }
            int effectiveQuestions = Math.max(attempted, synced);
            int effectiveCorrect = Math.max(0, effectiveQuestions - synced);
            checkinMapper.upsertIncrement(
                    userId,
                    checkinDate,
                    effectiveQuestions,
                    effectiveCorrect,
                    Math.max(1, studyMinutes),
                    0,
                    0,
                    now);
        }

        int streak = heatmap(userId, 180).getCurrentStreak();
        return new OfflineSyncVO(synced, ignored, streak);
    }

    private boolean hasAnyActiveSimulation(Long userId, LocalDateTime now) {
        List<BizMockExamSession> active = sessionMapper.selectList(
                new LambdaQueryWrapper<BizMockExamSession>()
                        .eq(BizMockExamSession::getUserId, userId)
                        .eq(BizMockExamSession::getStatus, "ACTIVE")
                        .eq(BizMockExamSession::getMode, "SIMULATION")
                        .gt(BizMockExamSession::getExpiresAt, now));
        if (active == null || active.isEmpty()) {
            return false;
        }
        return active.stream().anyMatch(s -> s != null && s.getExpiresAt() != null && s.getExpiresAt().isAfter(now));
    }

    private Set<Long> findActiveSimulationQuestionIds(Long userId, LocalDateTime now) {
        List<BizMockExamSession> active = sessionMapper.selectList(
                new LambdaQueryWrapper<BizMockExamSession>()
                        .eq(BizMockExamSession::getUserId, userId)
                        .eq(BizMockExamSession::getStatus, "ACTIVE")
                        .eq(BizMockExamSession::getMode, "SIMULATION")
                        .gt(BizMockExamSession::getExpiresAt, now));
        if (active == null || active.isEmpty()) {
            return Set.of();
        }
        Set<Long> ids = new HashSet<>();
        for (BizMockExamSession session : active) {
            if (session == null || session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
                continue;
            }
            ids.addAll(parseQuestionIds(session.getQuestionIdsJson()));
        }
        return ids;
    }

    private Set<Long> parseQuestionIds(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isArray()) {
                return Set.of();
            }
            Set<Long> ids = new HashSet<>();
            for (JsonNode node : root) {
                if (node != null && node.isIntegralNumber() && node.longValue() > 0) {
                    ids.add(node.longValue());
                }
            }
            return ids;
        } catch (Exception e) {
            return Set.of();
        }
    }

    private String tryGenerateMnemonicWithLlm(@Nullable SecurityUser user, BizQuestion question) {
        if (homeChatModelResolver == null) {
            return null;
        }
        String roleCode = user == null || user.getRoleCode() == null || user.getRoleCode().isBlank()
                ? "GUEST" : user.getRoleCode();
        Long userId = user == null ? null : user.getId();
        Long schoolId = user == null ? null : user.getSchoolId();

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.MNEMONIC,
                    roleCode,
                    userId,
                    schoolId,
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return null;
            }
        }

        Future<String> future = null;
        try {
            future = mnemonicExecutor.submit(() -> {
                long startedAt = System.nanoTime();
                var client = homeChatModelResolver.resolveChatModel(Duration.ofMillis(MNEMONIC_LLM_TIMEOUT_MS));
                ResolvedAgentModelConfig baseConfig = client.config();
                ResolvedAgentModelConfig effectiveConfig = finopsModelTierRouter != null
                        ? finopsModelTierRouter.resolveForFeature(baseConfig, FinopsFeatureCode.MNEMONIC)
                        : baseConfig;
                boolean routed = effectiveConfig != null && baseConfig != null
                        && !Objects.equals(effectiveConfig.modelName(), baseConfig.modelName());
                ChatModel chatModel = (routed && finopsClientCache != null)
                        ? finopsClientCache.getOrCreate(effectiveConfig, Duration.ofMillis(MNEMONIC_LLM_TIMEOUT_MS))
                        : client.chatModel();

                String sys = "你是驾考记忆大师。请根据题目给出1句不超过30字的中文速记口诀，只输出口诀文本本身，不要任何解释、序号或标点前缀。";
                String usr = "题干：" + safeStr(question.getTitle())
                        + "\n正确答案：" + safeStr(question.getAnswer())
                        + "\n解析：" + safeStr(question.getAnalysis());
                ChatOptions opts = (effectiveConfig != null
                        && effectiveConfig.provider() == com.jiakao.ydt.agent.modelconfig.AgentModelProvider.OPENAI_COMPATIBLE
                        && effectiveConfig.modelName() != null)
                        ? OpenAiChatOptions.builder().model(effectiveConfig.modelName()).build()
                        : null;
                Prompt prompt = opts == null
                        ? new Prompt(List.of(new SystemMessage(sys), new UserMessage(usr)))
                        : new Prompt(List.of(new SystemMessage(sys), new UserMessage(usr)), opts);
                ChatResponse resp = chatModel.call(prompt);
                if (finopsUsageService != null) {
                    long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
                    finopsUsageService.recordChatCall(
                            roleCode,
                            userId,
                            schoolId,
                            FinopsFeatureCode.MNEMONIC,
                            null,
                            effectiveConfig,
                            baseConfig,
                            FinopsTierLevel.LIGHT.name(),
                            prompt,
                            resp,
                            null,
                            durationMs);
                }
                if (resp == null || resp.getResult() == null || resp.getResult().getOutput() == null) {
                    return null;
                }
                return cleanAndClampMnemonic(resp.getResult().getOutput().getText());
            });
            return future.get(MNEMONIC_LLM_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable ex) {
            if (future != null) {
                future.cancel(true);
            }
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.debug("study_plus_mnemonic_llm_fallback questionId={} err={}",
                    question.getId(), ex.getClass().getSimpleName());
            return null;
        }
    }

    public static String cleanAndClampMnemonic(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = THINK_BLOCK_PATTERN.matcher(raw).replaceAll("")
                .replaceAll("[\\r\\n]+", " ")
                .replaceAll("^[\"'“”《》【】•\\-\\d.、\\s]+", "")
                .trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return clampChars(cleaned, MAX_MNEMONIC_CHARS);
    }

    public static String buildDeterministicMnemonic(BizQuestion q) {
        if (q == null) {
            return "审清题干限定词，安全礼让选正解。";
        }
        String title = safeStr(q.getTitle());
        String chapter = safeStr(q.getChapter());
        String topic = safeStr(q.getSpecialTopic());

        if (QuestionQueryService.TOPIC_POLICE_GESTURE.equalsIgnoreCase(topic) || title.contains("交警")) {
            if (title.contains("停止")) return "高举左手掌心前，前方车辆全停下。";
            if (title.contains("直行")) return "双臂平伸成一字，左顾右盼放直行。";
            if (title.contains("待转")) return "左手斜下轻轻压，左转车辆待转等。";
            if (title.contains("左转")) return "高抬右手定边界，左手腰下划弧左转。";
            if (title.contains("右转")) return "左臂向前定方向，右手下方划弧右转。";
            if (title.contains("变道")) return "右臂前伸向左挥，提示车辆尽快变道。";
            if (title.contains("靠边")) return "左手喊停右手斜下指，示意靠边停车。";
            return "看清交警主力手臂指向，顺势判方向。";
        }
        if (QuestionQueryService.TOPIC_TRAFFIC_SIGN.equalsIgnoreCase(topic) || title.contains("标志")) {
            if (title.contains("限速")) return "红圈白底最高限速，蓝底最低黑白解除。";
            if (title.contains("停止") || title.contains("停")) return "红色八角写着停，必须刹停再观察。";
            if (title.contains("让")) return "倒立红三角写让，减速观察让主路。";
            if (title.contains("禁") || title.contains("横杠")) return "红圈一杠禁驶入，白圈红边禁通行。";
            if (title.contains("环岛")) return "蓝底三箭成环绕，进岛不打灯出打右。";
            return "黄警告、红禁令、蓝指示，看底色判标志。";
        }
        if (title.contains("高速") && title.contains("能见度")) {
            return "二六一、一四五、五二零，低能见度记车速。";
        }
        if (title.contains("酒") || title.contains("醉")) {
            return "饮酒暂扣六个月记12分，醉驾吊销追刑责。";
        }
        if (title.contains("记") && title.contains("分")) {
            return "扣分看性质：伪牌逃逸醉驾12分，遮牌9分。";
        }
        if (title.contains("摩托") || title.contains("头盔")) {
            return "骑乘摩托戴头盔，轻便F照禁载人。";
        }
        if (title.contains("货车") || title.contains("客车") || title.contains("牵引")) {
            return "大车靠右严控速，连续4小时必休20分。";
        }
        String ch = chapter.isEmpty() ? "交规核心" : clampChars(chapter, 8);
        return clampChars("「" + ch + "」守法礼让稳减速，牢记正解" + safeStr(q.getAnswer()) + "。", MAX_MNEMONIC_CHARS);
    }

    private StudyQuestionItemVO toQuestionItemVo(BizQuestion q, boolean redactedBySimulation) {
        StudyQuestionItemVO vo = new StudyQuestionItemVO();
        BeanUtils.copyProperties(q, vo);
        if (redactedBySimulation) {
            vo.setAnswer(null);
            vo.setAnalysis(null);
            vo.setMnemonicHint(null);
            vo.setRedactedBySimulation(true);
        } else {
            vo.setMnemonicHint(buildDeterministicMnemonic(q));
            vo.setRedactedBySimulation(null);
        }
        return vo;
    }

    private StudyCatalogVO.LicenseOption licenseOption(
            String code, String label, String desc, List<BizQuestion> s1, List<BizQuestion> s4) {
        int c1 = (int) s1.stream().filter(q -> QuestionQueryService.matchesLicenseType(q, code)).count();
        int c4 = (int) s4.stream().filter(q -> QuestionQueryService.matchesLicenseType(q, code)).count();
        return new StudyCatalogVO.LicenseOption(code, label, desc, c1, c4);
    }

    private StudyCatalogVO.TopicOption topicOption(
            String code, String label, List<BizQuestion> s1, List<BizQuestion> s4) {
        int c1 = (int) s1.stream().filter(q -> QuestionQueryService.matchesSpecialTopic(q, code)).count();
        int c4 = (int) s4.stream().filter(q -> QuestionQueryService.matchesSpecialTopic(q, code)).count();
        return new StudyCatalogVO.TopicOption(code, label, c1, c4);
    }

    private List<BizQuestion> safeListBySubject(Integer subject) {
        List<BizQuestion> list = questionQueryService.listBySubject(subject);
        return list == null ? List.of() : list;
    }

    private String readMnemonicCache(Long questionId) {
        String local = localMnemonicCache.get(questionId);
        if (local != null) {
            return local;
        }
        if (redisTemplate != null) {
            try {
                String val = redisTemplate.opsForValue().get(REDIS_MNEMONIC_PREFIX + questionId);
                if (val != null && !val.isBlank()) {
                    localMnemonicCache.put(questionId, val);
                    return val;
                }
            } catch (RuntimeException ex) {
                log.debug("study_plus_mnemonic_redis_get_ignored err={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private void writeMnemonicCache(Long questionId, String mnemonic) {
        if (questionId == null || mnemonic == null || mnemonic.isBlank()) {
            return;
        }
        localMnemonicCache.put(questionId, mnemonic);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(REDIS_MNEMONIC_PREFIX + questionId, mnemonic, MNEMONIC_CACHE_TTL);
            } catch (RuntimeException ex) {
                log.debug("study_plus_mnemonic_redis_put_ignored err={}", ex.getClass().getSimpleName());
            }
        }
    }

    public void evictMnemonicCache(Long questionId) {
        if (questionId == null) {
            return;
        }
        localMnemonicCache.remove(questionId);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(REDIS_MNEMONIC_PREFIX + questionId);
            } catch (RuntimeException ex) {
                log.debug("study_plus_mnemonic_redis_evict_ignored questionId={} err={}",
                        questionId, ex.getClass().getSimpleName());
            }
        }
    }

    private LocalDate todayChinaDate() {
        return LocalDate.now(clock.withZone(CHINA_ZONE));
    }

    private static int requireSubject(Integer subject) {
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException(400, "EXAM_SUBJECT_INVALID: 只支持科目一和科目四");
        }
        return subject;
    }

    private static String normalizeProgressLicense(String raw) {
        if (raw == null || raw.isBlank()) {
            return "C1";
        }
        return QuestionQueryService.normalizeLicenseTypeFilter(raw);
    }

    private static String normalizePracticeMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "SEQUENTIAL";
        }
        String mode = raw.trim().toUpperCase(Locale.ROOT);
        if ("SEQUENTIAL".equals(mode) || "RECITE".equals(mode) || "AUDIO".equals(mode)) {
            return mode;
        }
        throw new BusinessException(400, "不支持的练题模式: " + raw);
    }

    private static boolean isDayActive(BizStudyCheckin row) {
        return nonNegative(row.getQuestionsCount()) > 0
                || nonNegative(row.getStudyMinutes()) > 0
                || nonNegative(row.getAudioMinutes()) > 0
                || nonNegative(row.getSimCount()) > 0;
    }

    private static int computeCurrentStreak(Set<LocalDate> activeDates, LocalDate today) {
        LocalDate cursor = activeDates.contains(today)
                ? today
                : (activeDates.contains(today.minusDays(1)) ? today.minusDays(1) : null);
        if (cursor == null) {
            return 0;
        }
        int streak = 0;
        while (activeDates.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    private static int computeLongestStreak(Set<LocalDate> activeDates) {
        if (activeDates.isEmpty()) {
            return 0;
        }
        List<LocalDate> sorted = activeDates.stream().sorted(Comparator.naturalOrder()).toList();
        int best = 1;
        int run = 1;
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i - 1).plusDays(1).equals(sorted.get(i))) {
                run++;
                if (run > best) {
                    best = run;
                }
            } else {
                run = 1;
            }
        }
        return best;
    }

    private static int computeHeatmapLevel(int qCount, int minutes, int sims) {
        int score = qCount + minutes + sims * 5;
        if (score <= 0) return 0;
        if (score < 10) return 1;
        if (score < 30) return 2;
        if (score < 60) return 3;
        return 4;
    }

    private static int nonNegative(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    private static int bounded(Integer value, int max) {
        return value == null ? 0 : Math.max(0, Math.min(max, value));
    }

    private static String safeWrongAnswer(String raw) {
        if (raw == null || raw.isBlank()) {
            return "INVALID";
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        return trimmed.length() <= 32 ? trimmed : trimmed.substring(0, 32);
    }

    private static String safeStr(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String clampChars(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars);
    }
}
