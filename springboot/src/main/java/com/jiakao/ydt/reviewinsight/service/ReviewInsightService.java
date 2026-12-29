package com.jiakao.ydt.reviewinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.event.CoachReviewSubmittedEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.config.ReviewInsightProperties;
import com.jiakao.ydt.reviewinsight.dto.CoachInsightBriefVO;
import com.jiakao.ydt.reviewinsight.dto.InsightDimensionVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.dto.WorkspaceReviewInsightVO;
import com.jiakao.ydt.reviewinsight.entity.BizAiReviewInsight;
import com.jiakao.ydt.reviewinsight.mapper.BizAiReviewInsightMapper;
import com.jiakao.ydt.security.SecurityUser;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * AI 口碑多维洞察缓存服务（#5）。
 *
 * <p>具备确定性词典秒返、SHA-256 增量指纹、单飞防击穿锁、有界守护池后台精炼、
 * 原子 {@code ON DUPLICATE KEY UPDATE} 写库、公开批量/驾校教练列表零批量 LLM，以及 30 秒手动刷新冷却。</p>
 */
@Service
public class ReviewInsightService {

    private static final Logger log = LoggerFactory.getLogger(ReviewInsightService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_BATCH_IDS = 20;
    private static final int MAX_COACH_LIST_SIZE = 5;
    private static final TypeReference<List<InsightDimensionVO>> DIMENSIONS_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<InsightTagVO>> TAGS_TYPE = new TypeReference<>() {};

    private final BizAiReviewInsightMapper insightMapper;
    private final BizReviewMapper reviewMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final ReviewLexiconAnalyzer lexiconAnalyzer;
    private final ReviewInsightLlmRefiner llmRefiner;
    private final ReviewInsightProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Executor asyncExecutor;
    private final ThreadPoolExecutor ownedPool;

    private final Set<String> inFlightTargets = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Instant> lastManualRefreshByKey = new ConcurrentHashMap<>();

    @Autowired
    public ReviewInsightService(
            BizAiReviewInsightMapper insightMapper,
            BizReviewMapper reviewMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ReviewLexiconAnalyzer lexiconAnalyzer,
            ReviewInsightLlmRefiner llmRefiner,
            ReviewInsightProperties properties,
            ObjectMapper objectMapper) {
        this.insightMapper = Objects.requireNonNull(insightMapper, "insightMapper");
        this.reviewMapper = Objects.requireNonNull(reviewMapper, "reviewMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.lexiconAnalyzer = Objects.requireNonNull(lexiconAnalyzer, "lexiconAnalyzer");
        this.llmRefiner = Objects.requireNonNull(llmRefiner, "llmRefiner");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Clock.system(SHANGHAI_ZONE);
        AtomicInteger seq = new AtomicInteger(1);
        this.ownedPool = new ThreadPoolExecutor(
                1, 2, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "review-insight-llm-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
        this.asyncExecutor = this.ownedPool;
    }

    /** 仅供单元测试注入可控时钟与执行器。 */
    public ReviewInsightService(
            BizAiReviewInsightMapper insightMapper,
            BizReviewMapper reviewMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            ReviewLexiconAnalyzer lexiconAnalyzer,
            ReviewInsightLlmRefiner llmRefiner,
            ReviewInsightProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            Executor asyncExecutor) {
        this.insightMapper = Objects.requireNonNull(insightMapper, "insightMapper");
        this.reviewMapper = Objects.requireNonNull(reviewMapper, "reviewMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.lexiconAnalyzer = Objects.requireNonNull(lexiconAnalyzer, "lexiconAnalyzer");
        this.llmRefiner = Objects.requireNonNull(llmRefiner, "llmRefiner");
        this.properties = Objects.requireNonNull(properties, "properties");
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

    public ReviewInsightVO getPublicInsight(String rawTargetType, Long targetId) {
        String targetType = requirePublicTargetType(rawTargetType);
        if (targetId == null || targetId <= 0) {
            throw new BusinessException(400, "targetId 必须为正整数");
        }
        if (!properties.isEnabled()) {
            return lexiconAnalyzer.emptyInsight(targetType, targetId, nowLocal());
        }
        verifyPublicTargetActive(targetType, targetId);
        List<BizReview> reviews = loadReviews(targetType, targetId);
        return resolveSingleTarget(targetType, targetId, reviews, false);
    }

    /**
     * 公开批量查询（最多 20 个 ID）：仅读缓存 + 确定性内存词典，严禁触发批量 LLM。
     */
    public Map<Long, ReviewInsightVO> getPublicBatch(String rawTargetType, List<Long> rawIds) {
        String targetType = requirePublicTargetType(rawTargetType);
        if (!properties.isEnabled() || rawIds == null || rawIds.isEmpty()) {
            return Map.of();
        }
        List<Long> candidateIds = rawIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .limit(MAX_BATCH_IDS)
                .toList();
        if (candidateIds.isEmpty()) {
            return Map.of();
        }

        List<Long> activeIds = filterActivePublicTargets(targetType, candidateIds);
        if (activeIds.isEmpty()) {
            return Map.of();
        }

        Map<Long, BizAiReviewInsight> cachedMap = loadCachedBatch(targetType, activeIds);
        Map<Long, List<BizReview>> reviewsByTarget = loadReviewsBatch(targetType, activeIds);

        LocalDateTime now = nowLocal();
        Map<Long, ReviewInsightVO> result = new LinkedHashMap<>();
        for (Long id : activeIds) {
            List<BizReview> reviews = reviewsByTarget.getOrDefault(id, List.of());
            ReviewLexiconAnalyzer.AnalysisResult baseline = lexiconAnalyzer.analyze(targetType, id, reviews);
            BizAiReviewInsight cached = cachedMap.get(id);
            if (cached != null && Objects.equals(cached.getSourceHash(), baseline.sourceHash())) {
                result.put(id, toVo(cached, baseline));
            } else {
                result.put(id, baseline.toDeterministicVo(now));
            }
        }
        return result;
    }

    /**
     * 纯只读查询全平台口碑洞察（0 写库、0 LLM），供管理员经营简报（#10B）安全复用。
     */
    public ReviewInsightVO getPlatformInsightReadOnly() {
        if (!properties.isEnabled()) {
            return lexiconAnalyzer.emptyInsight("PLATFORM", 0L, nowLocal());
        }
        List<BizReview> reviews = loadReviews("PLATFORM", 0L);
        return readCachedOrDeterministicOnly("PLATFORM", 0L, reviews);
    }

    public WorkspaceReviewInsightVO getWorkspaceInsight(SecurityUser user) {
        TargetScope scope = resolveWorkspaceScope(user);
        if (!properties.isEnabled()) {
            return new WorkspaceReviewInsightVO(
                    lexiconAnalyzer.emptyInsight(scope.targetType(), scope.targetId(), nowLocal()),
                    List.of(),
                    List.of(),
                    0);
        }
        List<BizReview> primaryReviews = loadReviews(scope.targetType(), scope.targetId());
        ReviewInsightVO primary = resolveSingleTarget(scope.targetType(), scope.targetId(), primaryReviews, false);
        CoachSublists sublists = "SCHOOL".equals(scope.targetType())
                ? buildSchoolCoachSublists(scope.targetId(), primaryReviews)
                : CoachSublists.EMPTY;
        int cooldown = remainingCooldownSeconds(targetKey(scope.targetType(), scope.targetId()));
        return new WorkspaceReviewInsightVO(primary, sublists.highlights(), sublists.attentions(), cooldown);
    }

    public WorkspaceReviewInsightVO refreshWorkspaceInsight(SecurityUser user) {
        TargetScope scope = resolveWorkspaceScope(user);
        if (!properties.isEnabled()) {
            return new WorkspaceReviewInsightVO(
                    lexiconAnalyzer.emptyInsight(scope.targetType(), scope.targetId(), nowLocal()),
                    List.of(),
                    List.of(),
                    0);
        }
        String key = targetKey(scope.targetType(), scope.targetId());
        int remaining = tryAcquireManualRefreshCooldown(key);
        List<BizReview> primaryReviews = loadReviews(scope.targetType(), scope.targetId());
        CoachSublists sublists = "SCHOOL".equals(scope.targetType())
                ? buildSchoolCoachSublists(scope.targetId(), primaryReviews)
                : CoachSublists.EMPTY;

        if (remaining > 0) {
            // Within 30s cooldown: return HTTP 200 with cached insight and 0 LLM calls.
            ReviewInsightVO current = readCachedOrDeterministicOnly(scope.targetType(), scope.targetId(), primaryReviews);
            return new WorkspaceReviewInsightVO(current, sublists.highlights(), sublists.attentions(), remaining);
        }

        ReviewInsightVO refreshed = resolveSingleTarget(scope.targetType(), scope.targetId(), primaryReviews, true);
        return new WorkspaceReviewInsightVO(refreshed, sublists.highlights(), sublists.attentions(), 0);
    }

    private int tryAcquireManualRefreshCooldown(String key) {
        int cooldown = properties.boundedRefreshCooldownSeconds();
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        AtomicInteger remainingOut = new AtomicInteger(0);
        lastManualRefreshByKey.compute(key, (k, existing) -> {
            if (existing != null) {
                long elapsed = Duration.between(existing, now).getSeconds();
                if (elapsed < cooldown) {
                    remainingOut.set((int) Math.max(1L, cooldown - elapsed));
                    return existing;
                }
            }
            return now;
        });
        return remainingOut.get();
    }

    public void handleReviewSubmitted(CoachReviewSubmittedEvent event) {
        if (event == null || !properties.isEnabled()) {
            return;
        }
        if (event.schoolId() != null && event.schoolId() > 0) {
            refreshTargetQuietly("SCHOOL", event.schoolId());
        }
        if (event.coachId() != null && event.coachId() > 0) {
            refreshTargetQuietly("COACH", event.coachId());
        }
        refreshTargetQuietly("PLATFORM", 0L);
    }

    /**
     * 管理员审核屏蔽违规评价后刷新对应驾校、教练与全平台口碑洞察（§5.3 / AC-S1-10）。
     */
    public void refreshAfterModeration(Long schoolId, Long coachId) {
        if (!properties.isEnabled()) {
            return;
        }
        if (schoolId != null && schoolId > 0) {
            refreshTargetQuietly("SCHOOL", schoolId);
        }
        if (coachId != null && coachId > 0) {
            refreshTargetQuietly("COACH", coachId);
        }
        refreshTargetQuietly("PLATFORM", 0L);
    }

    private void refreshTargetQuietly(String targetType, Long targetId) {
        try {
            List<BizReview> reviews = loadReviews(targetType, targetId);
            resolveSingleTarget(targetType, targetId, reviews, false);
        } catch (RuntimeException ex) {
            log.warn("review_insight_event_refresh_failed targetType={} targetId={} errorType={}",
                    targetType, targetId, ex.getClass().getSimpleName());
        }
    }

    private ReviewInsightVO readCachedOrDeterministicOnly(
            String targetType,
            Long targetId,
            List<BizReview> reviews) {
        ReviewLexiconAnalyzer.AnalysisResult baseline = lexiconAnalyzer.analyze(targetType, targetId, reviews);
        BizAiReviewInsight cached = findCached(targetType, targetId);
        if (cached != null && Objects.equals(cached.getSourceHash(), baseline.sourceHash())) {
            return toVo(cached, baseline);
        }
        return baseline.toDeterministicVo(nowLocal());
    }

    private ReviewInsightVO resolveSingleTarget(
            String targetType,
            Long targetId,
            List<BizReview> reviews,
            boolean forceSyncLlm) {
        ReviewLexiconAnalyzer.AnalysisResult baseline = lexiconAnalyzer.analyze(targetType, targetId, reviews);
        LocalDateTime now = nowLocal();

        if (ReviewInsightVO.STATUS_EMPTY.equals(baseline.status())) {
            BizAiReviewInsight emptyRow = buildEntity(baseline, baseline.summaryText(),
                    baseline.pros(), baseline.cons(), false, null, now);
            upsertSafe(emptyRow);
            return baseline.toDeterministicVo(now);
        }

        BizAiReviewInsight cached = findCached(targetType, targetId);
        boolean hashMatches = cached != null && Objects.equals(cached.getSourceHash(), baseline.sourceHash());
        boolean eligibleForLlm = properties.isLlmEnabled()
                && baseline.textReviewCount() >= properties.boundedMinTextReviewsForLlm();

        if (!forceSyncLlm) {
            if (hashMatches) {
                if (!Integer.valueOf(1).equals(cached.getAiGenerated()) && eligibleForLlm) {
                    scheduleAsyncRefinement(targetType, targetId, baseline, reviews);
                }
                return toVo(cached, baseline);
            }
            // Cache miss or stale hash: atomically upsert deterministic baseline and return immediately.
            BizAiReviewInsight baselineRow = buildEntity(baseline, baseline.summaryText(),
                    baseline.pros(), baseline.cons(), false, null, now);
            upsertSafe(baselineRow);
            if (eligibleForLlm) {
                scheduleAsyncRefinement(targetType, targetId, baseline, reviews);
            }
            return baseline.toDeterministicVo(now);
        }

        // Manual sync refresh: run LLM synchronously within <=8s timeout, fall back to cached/deterministic.
        if (eligibleForLlm) {
            Optional<ReviewInsightLlmRefiner.RefinedResult> refinedOpt = llmRefiner.refine(targetType, baseline, reviews);
            if (refinedOpt.isPresent()) {
                ReviewInsightLlmRefiner.RefinedResult refined = refinedOpt.get();
                BizAiReviewInsight refinedRow = buildEntity(baseline, refined.summaryText(),
                        refined.pros(), refined.cons(), true, refined.modelName(), now);
                upsertSafe(refinedRow);
                return toVo(refinedRow, baseline);
            }
            if (hashMatches && Integer.valueOf(1).equals(cached.getAiGenerated())) {
                return toVo(cached, baseline);
            }
        }
        BizAiReviewInsight baselineRow = buildEntity(baseline, baseline.summaryText(),
                baseline.pros(), baseline.cons(), false, null, now);
        upsertSafe(baselineRow);
        return baseline.toDeterministicVo(now);
    }

    private void scheduleAsyncRefinement(
            String targetType,
            Long targetId,
            ReviewLexiconAnalyzer.AnalysisResult baseline,
            List<BizReview> reviews) {
        String key = targetKey(targetType, targetId);
        if (!inFlightTargets.add(key)) {
            return;
        }
        try {
            asyncExecutor.execute(() -> {
                try {
                    Optional<ReviewInsightLlmRefiner.RefinedResult> refinedOpt =
                            llmRefiner.refine(targetType, baseline, reviews);
                    if (refinedOpt.isPresent()) {
                        ReviewInsightLlmRefiner.RefinedResult refined = refinedOpt.get();
                        BizAiReviewInsight row = buildEntity(
                                baseline,
                                refined.summaryText(),
                                refined.pros(),
                                refined.cons(),
                                true,
                                refined.modelName(),
                                nowLocal());
                        upsertSafe(row);
                    }
                } catch (Throwable ex) {
                    log.warn("review_insight_async_refine_failed target={} errorType={}",
                            key, ex.getClass().getSimpleName());
                } finally {
                    inFlightTargets.remove(key);
                }
            });
        } catch (Throwable ex) {
            inFlightTargets.remove(key);
            log.warn("review_insight_async_submit_rejected target={} errorType={}",
                    key, ex.getClass().getSimpleName());
        }
    }

    private CoachSublists buildSchoolCoachSublists(Long schoolId, List<BizReview> schoolReviews) {
        List<SysCoach> coaches = safeList(coachMapper.selectList(
                new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getSchoolId, schoolId)));
        if (coaches.isEmpty()) {
            return CoachSublists.EMPTY;
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getUserId() != null) {
                userIds.add(c.getUserId());
            }
        }
        Map<Long, SysUser> usersById = new HashMap<>();
        if (!userIds.isEmpty()) {
            for (SysUser u : safeList(userMapper.selectBatchIds(userIds))) {
                if (u != null && u.getId() != null) {
                    usersById.put(u.getId(), u);
                }
            }
        }

        Map<Long, String> enabledCoachNames = new LinkedHashMap<>();
        for (SysCoach c : coaches) {
            if (c == null || c.getId() == null) {
                continue;
            }
            SysUser u = usersById.get(c.getUserId());
            if (u == null || !Integer.valueOf(1).equals(u.getStatus())) {
                continue;
            }
            String display = (u.getNickname() != null && !u.getNickname().isBlank())
                    ? u.getNickname().trim()
                    : (u.getUsername() == null ? "教练#" + c.getId() : u.getUsername().trim());
            enabledCoachNames.put(c.getId(), display);
        }
        if (enabledCoachNames.isEmpty()) {
            return CoachSublists.EMPTY;
        }

        Map<Long, List<BizReview>> byCoach = new LinkedHashMap<>();
        for (BizReview r : safeList(schoolReviews)) {
            if (r == null || r.getCoachId() == null || !enabledCoachNames.containsKey(r.getCoachId())) {
                continue;
            }
            byCoach.computeIfAbsent(r.getCoachId(), ignored -> new ArrayList<>()).add(r);
        }
        if (byCoach.isEmpty()) {
            return CoachSublists.EMPTY;
        }

        Map<Long, BizAiReviewInsight> cachedMap = loadCachedBatch("COACH", new ArrayList<>(byCoach.keySet()));
        LocalDateTime now = nowLocal();

        List<CoachInsightBriefVO> highlights = new ArrayList<>();
        List<CoachInsightBriefVO> attentions = new ArrayList<>();

        for (Map.Entry<Long, List<BizReview>> entry : byCoach.entrySet()) {
            Long coachId = entry.getKey();
            List<BizReview> coachReviews = entry.getValue();
            if (coachReviews.isEmpty()) {
                continue;
            }
            ReviewLexiconAnalyzer.AnalysisResult baseline = lexiconAnalyzer.analyze("COACH", coachId, coachReviews);
            if (baseline.reviewCount() <= 0) {
                continue;
            }
            BizAiReviewInsight cached = cachedMap.get(coachId);
            ReviewInsightVO vo = (cached != null && Objects.equals(cached.getSourceHash(), baseline.sourceHash()))
                    ? toVo(cached, baseline)
                    : baseline.toDeterministicVo(now);

            String coachName = enabledCoachNames.get(coachId);
            if (vo.avgStars() >= 4.0 && vo.cons().isEmpty()) {
                List<String> tags = vo.pros().stream().map(InsightTagVO::label).limit(3).toList();
                highlights.add(new CoachInsightBriefVO(coachId, coachName, vo.reviewCount(), vo.avgStars(), tags));
            } else {
                List<String> tags = new ArrayList<>();
                vo.cons().stream().map(InsightTagVO::label).limit(3).forEach(tags::add);
                if (tags.isEmpty()) {
                    tags.add(vo.avgStars() < 3.5 ? "低星差评待回访" : "评分偏低待关注");
                }
                attentions.add(new CoachInsightBriefVO(coachId, coachName, vo.reviewCount(), vo.avgStars(), tags));
            }
        }

        highlights.sort(Comparator.comparingDouble(CoachInsightBriefVO::avgStars).reversed()
                .thenComparing(Comparator.comparingInt(CoachInsightBriefVO::reviewCount).reversed())
                .thenComparing(CoachInsightBriefVO::coachId));
        attentions.sort(Comparator.comparingDouble(CoachInsightBriefVO::avgStars)
                .thenComparing(Comparator.comparingInt(CoachInsightBriefVO::reviewCount).reversed())
                .thenComparing(CoachInsightBriefVO::coachId));

        return new CoachSublists(
                highlights.stream().limit(MAX_COACH_LIST_SIZE).toList(),
                attentions.stream().limit(MAX_COACH_LIST_SIZE).toList());
    }

    private TargetScope resolveWorkspaceScope(SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = user.getRoleCode() == null ? "" : user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        if (Roles.SCHOOL.equals(role)) {
            if (user.getSchoolId() == null || user.getSchoolId() <= 0) {
                throw new BusinessException(400, "当前驾校账号未绑定驾校");
            }
            return new TargetScope("SCHOOL", user.getSchoolId());
        }
        if (Roles.COACH.equals(role)) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, user.getId())
                    .last("LIMIT 1"));
            if (coach == null || coach.getId() == null) {
                throw new BusinessException(400, "未找到当前教练档案");
            }
            return new TargetScope("COACH", coach.getId());
        }
        if (Roles.ADMIN.equals(role)) {
            return new TargetScope("PLATFORM", 0L);
        }
        throw new BusinessException(403, "当前角色无权访问工作台口碑洞察");
    }

    private void verifyPublicTargetActive(String targetType, Long targetId) {
        if ("SCHOOL".equals(targetType)) {
            SysSchool school = schoolMapper.selectById(targetId);
            if (school == null || !Integer.valueOf(1).equals(school.getStatus())) {
                throw new BusinessException(404, "驾校不存在或已停用");
            }
            return;
        }
        SysCoach coach = coachMapper.selectById(targetId);
        if (coach == null || coach.getUserId() == null || coach.getSchoolId() == null) {
            throw new BusinessException(404, "教练不存在或已停用");
        }
        SysUser user = userMapper.selectById(coach.getUserId());
        SysSchool school = schoolMapper.selectById(coach.getSchoolId());
        if (user == null || !Integer.valueOf(1).equals(user.getStatus())
                || school == null || !Integer.valueOf(1).equals(school.getStatus())) {
            throw new BusinessException(404, "教练不存在或已停用");
        }
    }

    private List<Long> filterActivePublicTargets(String targetType, List<Long> candidateIds) {
        if ("SCHOOL".equals(targetType)) {
            Set<Long> active = new LinkedHashSet<>();
            for (SysSchool s : safeList(schoolMapper.selectBatchIds(candidateIds))) {
                if (s != null && s.getId() != null && Integer.valueOf(1).equals(s.getStatus())) {
                    active.add(s.getId());
                }
            }
            return candidateIds.stream().filter(active::contains).toList();
        }
        List<SysCoach> coaches = safeList(coachMapper.selectBatchIds(candidateIds));
        if (coaches.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = new LinkedHashSet<>();
        Set<Long> schoolIds = new LinkedHashSet<>();
        for (SysCoach c : coaches) {
            if (c != null) {
                if (c.getUserId() != null) userIds.add(c.getUserId());
                if (c.getSchoolId() != null) schoolIds.add(c.getSchoolId());
            }
        }
        Set<Long> activeUsers = new LinkedHashSet<>();
        if (!userIds.isEmpty()) {
            for (SysUser u : safeList(userMapper.selectBatchIds(userIds))) {
                if (u != null && u.getId() != null && Integer.valueOf(1).equals(u.getStatus())) {
                    activeUsers.add(u.getId());
                }
            }
        }
        Set<Long> activeSchools = new LinkedHashSet<>();
        if (!schoolIds.isEmpty()) {
            for (SysSchool s : safeList(schoolMapper.selectBatchIds(schoolIds))) {
                if (s != null && s.getId() != null && Integer.valueOf(1).equals(s.getStatus())) {
                    activeSchools.add(s.getId());
                }
            }
        }
        Set<Long> activeCoaches = new LinkedHashSet<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getId() != null
                    && activeUsers.contains(c.getUserId())
                    && activeSchools.contains(c.getSchoolId())) {
                activeCoaches.add(c.getId());
            }
        }
        return candidateIds.stream().filter(activeCoaches::contains).toList();
    }

    private List<BizReview> loadReviews(String targetType, Long targetId) {
        LambdaQueryWrapper<BizReview> q = new LambdaQueryWrapper<>();
        q.eq(BizReview::getHidden, 0);
        if ("SCHOOL".equals(targetType)) {
            q.eq(BizReview::getSchoolId, targetId);
        } else if ("COACH".equals(targetType)) {
            q.eq(BizReview::getCoachId, targetId);
        }
        q.orderByAsc(BizReview::getId);
        List<BizReview> rows = safeList(reviewMapper.selectList(q));
        if ("SCHOOL".equals(targetType)) {
            return rows.stream()
                    .filter(r -> r != null && !Integer.valueOf(1).equals(r.getHidden())
                            && Objects.equals(targetId, r.getSchoolId()))
                    .toList();
        }
        if ("COACH".equals(targetType)) {
            return rows.stream()
                    .filter(r -> r != null && !Integer.valueOf(1).equals(r.getHidden())
                            && Objects.equals(targetId, r.getCoachId()))
                    .toList();
        }
        return rows.stream().filter(r -> r != null && !Integer.valueOf(1).equals(r.getHidden())).toList();
    }

    private Map<Long, List<BizReview>> loadReviewsBatch(String targetType, List<Long> activeIds) {
        LambdaQueryWrapper<BizReview> q = new LambdaQueryWrapper<>();
        q.eq(BizReview::getHidden, 0);
        if ("SCHOOL".equals(targetType)) {
            q.in(BizReview::getSchoolId, activeIds);
        } else {
            q.in(BizReview::getCoachId, activeIds);
        }
        q.orderByAsc(BizReview::getId);
        Set<Long> idSet = new LinkedHashSet<>(activeIds);
        Map<Long, List<BizReview>> grouped = new LinkedHashMap<>();
        for (BizReview r : safeList(reviewMapper.selectList(q))) {
            if (r == null || Integer.valueOf(1).equals(r.getHidden())) {
                continue;
            }
            Long key = "SCHOOL".equals(targetType) ? r.getSchoolId() : r.getCoachId();
            if (key != null && idSet.contains(key)) {
                grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(r);
            }
        }
        return grouped;
    }

    private BizAiReviewInsight findCached(String targetType, Long targetId) {
        return insightMapper.selectOne(new LambdaQueryWrapper<BizAiReviewInsight>()
                .eq(BizAiReviewInsight::getTargetType, targetType)
                .eq(BizAiReviewInsight::getTargetId, targetId)
                .last("LIMIT 1"));
    }

    private Map<Long, BizAiReviewInsight> loadCachedBatch(String targetType, List<Long> targetIds) {
        if (targetIds == null || targetIds.isEmpty()) {
            return Map.of();
        }
        List<BizAiReviewInsight> rows = safeList(insightMapper.selectList(
                new LambdaQueryWrapper<BizAiReviewInsight>()
                        .eq(BizAiReviewInsight::getTargetType, targetType)
                        .in(BizAiReviewInsight::getTargetId, targetIds)));
        Map<Long, BizAiReviewInsight> map = new HashMap<>();
        for (BizAiReviewInsight row : rows) {
            if (row != null && row.getTargetId() != null && Objects.equals(targetType, row.getTargetType())) {
                map.put(row.getTargetId(), row);
            }
        }
        return map;
    }

    private BizAiReviewInsight buildEntity(
            ReviewLexiconAnalyzer.AnalysisResult baseline,
            String summaryText,
            List<InsightTagVO> pros,
            List<InsightTagVO> cons,
            boolean aiGenerated,
            String modelName,
            LocalDateTime generatedAt) {
        BizAiReviewInsight entity = new BizAiReviewInsight();
        entity.setTargetType(baseline.targetType());
        entity.setTargetId(baseline.targetId());
        entity.setReviewCount(baseline.reviewCount());
        entity.setTextReviewCount(baseline.textReviewCount());
        entity.setAvgStars(BigDecimal.valueOf(baseline.avgStars()).setScale(2, RoundingMode.HALF_UP));
        entity.setLastReviewId(baseline.lastReviewId());
        entity.setSourceHash(baseline.sourceHash());
        entity.setSummaryText(clampString(summaryText, 300));
        entity.setDimensionsJson(writeJson(baseline.dimensions()));
        entity.setProsJson(writeJson(pros));
        entity.setConsJson(writeJson(cons));
        entity.setAiGenerated(aiGenerated ? 1 : 0);
        entity.setModelName(clampString(modelName, 64));
        entity.setGeneratedAt(generatedAt);
        return entity;
    }

    private void upsertSafe(BizAiReviewInsight row) {
        try {
            insightMapper.upsertInsight(row);
        } catch (RuntimeException ex) {
            log.warn("review_insight_upsert_failed targetType={} targetId={} errorType={}",
                    row.getTargetType(), row.getTargetId(), ex.getClass().getSimpleName());
        }
    }

    private ReviewInsightVO toVo(BizAiReviewInsight row, ReviewLexiconAnalyzer.AnalysisResult baseline) {
        int reviewCount = row.getReviewCount() != null ? row.getReviewCount() : baseline.reviewCount();
        int textCount = row.getTextReviewCount() != null ? row.getTextReviewCount() : baseline.textReviewCount();
        double avgStars = row.getAvgStars() != null ? row.getAvgStars().doubleValue() : baseline.avgStars();
        List<InsightDimensionVO> dims = readJson(row.getDimensionsJson(), DIMENSIONS_TYPE, baseline.dimensions());
        List<InsightTagVO> pros = readJson(row.getProsJson(), TAGS_TYPE, baseline.pros());
        List<InsightTagVO> cons = readJson(row.getConsJson(), TAGS_TYPE, baseline.cons());
        String status = reviewCount > 0 ? ReviewInsightVO.STATUS_READY : ReviewInsightVO.STATUS_EMPTY;
        return new ReviewInsightVO(
                row.getTargetType(),
                row.getTargetId(),
                status,
                reviewCount,
                textCount,
                avgStars,
                row.getSummaryText() == null ? baseline.summaryText() : row.getSummaryText(),
                dims,
                pros,
                cons,
                Integer.valueOf(1).equals(row.getAiGenerated()),
                row.getGeneratedAt());
    }

    private int remainingCooldownSeconds(String key) {
        int cooldownSeconds = properties.boundedRefreshCooldownSeconds();
        if (cooldownSeconds <= 0) {
            return 0;
        }
        Instant last = lastManualRefreshByKey.get(key);
        if (last == null) {
            return 0;
        }
        long elapsedMs = Duration.between(last, clock.instant()).toMillis();
        long remainingMs = cooldownSeconds * 1000L - elapsedMs;
        if (remainingMs <= 0L) {
            return 0;
        }
        return (int) Math.ceil(remainingMs / 1000.0);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private <T> T readJson(String json, TypeReference<T> typeRef, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            T parsed = objectMapper.readValue(json, typeRef);
            return parsed == null ? fallback : parsed;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    private static String requirePublicTargetType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "targetType 只能为 SCHOOL 或 COACH");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!"SCHOOL".equals(norm) && !"COACH".equals(norm)) {
            throw new BusinessException(400, "targetType 只能为 SCHOOL 或 COACH");
        }
        return norm;
    }

    private static String targetKey(String targetType, Long targetId) {
        return targetType + ":" + targetId;
    }

    private static String clampString(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private record TargetScope(String targetType, Long targetId) {
    }

    private record CoachSublists(
            List<CoachInsightBriefVO> highlights,
            List<CoachInsightBriefVO> attentions) {
        private static final CoachSublists EMPTY = new CoachSublists(List.of(), List.of());
    }
}
