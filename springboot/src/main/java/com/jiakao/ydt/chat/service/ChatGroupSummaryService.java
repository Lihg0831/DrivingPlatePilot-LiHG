package com.jiakao.ydt.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.RANGE_TIME_FMT;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.SHANGHAI_ZONE;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.callModelWithFallbackOptions;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanAndClamp;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanMultilineText;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanText;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.extractJsonObject;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.formatTimeRange;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.resolveHomeChatClient;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.roleCn;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.sha256Hex;

/**
 * #8B 固定业务群重点总结协作者服务：内容哈希 LRU 缓存、Single-Flight 并发合并、刷新冷却与群精华草稿生成。
 */
@Service
public class ChatGroupSummaryService {

    private static final Logger log = LoggerFactory.getLogger(ChatGroupSummaryService.class);
    private static final int MAX_ESSENCE_DRAFT_CODE_POINTS = 800;
    private static final int MIN_SUMMARY_MESSAGES = 3;
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;

    private final BizChatConversationMapper conversationMapper;
    private final ChatConversationService conversationService;
    private final ChatCopilotFactBuilder factBuilder;
    @Nullable private final HomeChatModelResolver homeChatModelResolver;
    private final ChatAiCopilotProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Map<String, CachedSummaryContent> summaryCache;
    private final ConcurrentHashMap<String, CompletableFuture<CachedSummaryContent>> summaryInFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> summaryRefreshCooldowns = new ConcurrentHashMap<>();

    @Autowired(required = false) private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false) private FinopsUsageService finopsUsageService;
    @Autowired(required = false) private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false) private AgentModelClientCache finopsClientCache;

    @Autowired
    public ChatGroupSummaryService(
            BizChatConversationMapper conversationMapper, ChatConversationService conversationService,
            ChatCopilotFactBuilder factBuilder, ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ChatAiCopilotProperties properties, ObjectMapper objectMapper) {
        this(conversationMapper, conversationService, factBuilder,
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties, objectMapper, Clock.system(SHANGHAI_ZONE));
    }

    public ChatGroupSummaryService(
            BizChatConversationMapper conversationMapper, ChatConversationService conversationService,
            ChatCopilotFactBuilder factBuilder, @Nullable HomeChatModelResolver homeChatModelResolver,
            ChatAiCopilotProperties properties, ObjectMapper objectMapper, @Nullable Clock clock) {
        this.conversationMapper = Objects.requireNonNull(conversationMapper, "conversationMapper");
        this.conversationService = Objects.requireNonNull(conversationService, "conversationService");
        this.factBuilder = Objects.requireNonNull(factBuilder, "factBuilder");
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        this.summaryCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedSummaryContent> eldest) {
                return size() > ChatGroupSummaryService.this.properties.boundedMaxSummaryCacheEntries();
            }
        };
    }

    public ChatGroupSummaryVO summarizeGroup(ChatIdentity actor, Long convId, @Nullable ChatGroupSummaryRequest request) {
        if (actor == null || !actor.isUser()) throw new BusinessException(401, "请先登录");
        if (convId == null || convId <= 0) throw new BusinessException(400, "会话 ID 无效");

        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) throw new BusinessException(404, "会话不存在");
        if (!ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(400, "仅固定业务群支持 AI 提炼群重点");
        }

        boolean isLeft = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus());
        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        Long maxVisibleInclusive = isLeft
                ? (self.getLeftAtMsgId() == null ? Long.valueOf(0L) : self.getLeftAtMsgId())
                : self.getLeftAtMsgId();

        boolean canPinEssence = ChatConstants.MEMBER_ROLE_OWNER.equals(self.getMemberRole())
                && ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())
                && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus());
        int currentPinnedCount = factBuilder.countVisiblePinnedEssences(convId, isLeft, maxVisibleInclusive);
        int maxPinnedCount = ChatGroupGovernanceService.MAX_PINNED_ESSENCES_PER_GROUP;

        int maxAllowedLimit = properties.boundedMaxSummaryMessages();
        int requestedLimit = (request == null || request.limit() == null) ? maxAllowedLimit : request.limit();
        int safeLimit = Math.max(10, Math.min(maxAllowedLimit, requestedLimit));
        List<BizChatMessage> visibleAsc = factBuilder.loadVisibleGroupMessages(
                convId, minExclusive, maxVisibleInclusive, safeLimit);

        LocalDateTime now = nowLocal();
        if (visibleAsc.size() < MIN_SUMMARY_MESSAGES) {
            return new ChatGroupSummaryVO(
                    convId, ChatGroupSummaryVO.STATUS_INSUFFICIENT_MESSAGES,
                    "当前可见有效消息不足 3 条，暂无法提炼群重点",
                    List.of(), List.of(), List.of(), "", visibleAsc.size(),
                    formatTimeRange(visibleAsc), ChatGroupSummaryVO.SOURCE_NONE,
                    canPinEssence, currentPinnedCount, maxPinnedCount, false, 0, now);
        }

        String cacheKey = buildSummaryCacheKey(convId, visibleAsc);
        if (!properties.isEnabled()) {
            CachedSummaryContent det = buildDeterministicGroupSummary(conv, visibleAsc, now);
            return toSummaryVo(convId, det, canPinEssence, currentPinnedCount, maxPinnedCount, false, 0);
        }

        boolean forceRefresh = request != null && request.isForceRefresh();
        Optional<CachedSummaryContent> cachedOpt = getCachedSummary(cacheKey);
        if (!forceRefresh && cachedOpt.isPresent()) {
            return toSummaryVo(convId, cachedOpt.get(), canPinEssence, currentPinnedCount, maxPinnedCount, true, 0);
        }
        if (forceRefresh) {
            int remaining = tryAcquireSummaryCooldown(actor.userId(), convId);
            if (remaining > 0) {
                if (cachedOpt.isPresent()) {
                    return toSummaryVo(convId, cachedOpt.get(), canPinEssence, currentPinnedCount, maxPinnedCount, true, remaining);
                }
                CachedSummaryContent det = buildDeterministicGroupSummary(conv, visibleAsc, now);
                return toSummaryVo(convId, det, canPinEssence, currentPinnedCount, maxPinnedCount, false, remaining);
            }
        }

        CachedSummaryContent content = computeGroupSummarySingleFlight(actor, cacheKey, conv, visibleAsc);
        return toSummaryVo(convId, content, canPinEssence, currentPinnedCount, maxPinnedCount, false, 0);
    }

    private CachedSummaryContent computeGroupSummarySingleFlight(
            ChatIdentity actor, String cacheKey, BizChatConversation conv, List<BizChatMessage> visibleAsc) {
        CompletableFuture<CachedSummaryContent> created = new CompletableFuture<>();
        CompletableFuture<CachedSummaryContent> existing = summaryInFlight.putIfAbsent(cacheKey, created);
        if (existing != null) {
            long waitMs = properties.boundedGroupSummaryTimeoutMs() + 1_000L;
            try {
                CachedSummaryContent shared = existing.get(waitMs, TimeUnit.MILLISECONDS);
                if (shared != null) return shared;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                log.debug("chat_group_summary_singleflight_wait_fallback convId={} errorType={}",
                        conv.getId(), ex.getClass().getSimpleName());
            }
            return buildDeterministicGroupSummary(conv, visibleAsc, nowLocal());
        }
        CachedSummaryContent result = null;
        try {
            result = generateFreshGroupSummary(actor, conv, visibleAsc);
            putCachedSummary(cacheKey, result);
            created.complete(result);
            return result;
        } catch (Throwable ex) {
            log.warn("chat_group_summary_unexpected_error convId={} errorType={}",
                    conv.getId(), ex.getClass().getSimpleName());
            CachedSummaryContent fallback = buildDeterministicGroupSummary(conv, visibleAsc, nowLocal());
            created.complete(fallback);
            return fallback;
        } finally {
            if (!created.isDone()) {
                created.complete(result != null ? result : buildDeterministicGroupSummary(conv, visibleAsc, nowLocal()));
            }
            summaryInFlight.remove(cacheKey, created);
        }
    }

    private CachedSummaryContent generateFreshGroupSummary(
            ChatIdentity actor, BizChatConversation conv, List<BizChatMessage> visibleAsc) {
        LocalDateTime now = nowLocal();
        CachedSummaryContent baseline = buildDeterministicGroupSummary(conv, visibleAsc, now);
        if (!properties.isLlmEnabled() || homeChatModelResolver == null) return baseline;
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.CHAT_COPILOT, actor == null ? "SYSTEM" : actor.roleCode(),
                    actor == null ? null : actor.userId(), actor == null ? null : actor.schoolId(),
                    null, "OPENAI_COMPATIBLE", "default", FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) return baseline;
        }
        HomeChatModelResolver.ResolvedHomeChatClient client =
                resolveHomeChatClient(homeChatModelResolver, properties.boundedGroupSummaryTimeoutMs());
        if (client == null) return baseline;
        try {
            List<Message> messages = buildGroupSummaryMessages(conv, visibleAsc);
            String raw = callModelWithFallbackOptions(
                    actor == null ? "SYSTEM" : actor.roleCode(),
                    actor == null ? null : actor.userId(),
                    actor == null ? null : actor.schoolId(),
                    properties.boundedGroupSummaryTimeoutMs(), client, messages,
                    finopsModelTierRouter, finopsClientCache, finopsUsageService);
            return parseGroupSummaryOutput(raw, baseline, now).orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("chat_group_summary_llm_failed convId={} errorType={}", conv.getId(), ex.getClass().getSimpleName());
            return baseline;
        }
    }

    private List<Message> buildGroupSummaryMessages(BizChatConversation conv, List<BizChatMessage> visibleAsc) {
        String groupTypeCn = ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())
                ? "驾校-教练内部协同群" : "教练-学员练车群";
        String systemPrompt = """
                你是「驾考直通车」业务群聊纪要助手。请严格依据给定的脱敏群聊记录，提炼清晰、结构化的群重点摘要与适合置顶为群精华的正文草稿。
                严格要求：
                1. 仅输出单个 JSON 对象，格式如下：
                   {"headline":"一句话总结近期群聊核心主题（20-60字）","keyPoints":["关键共识或通知要点1","关键共识或通知要点2"],"actionItems":["待办事项或时间节点1"],"unresolvedQuestions":["尚未闭环的疑问1"],"essenceDraft":"排版清晰、可直接发群并置顶精华的群纪要（不超过650字）"}
                2. keyPoints 输出 2-5 条，actionItems 输出 0-4 条，unresolvedQuestions 输出 0-3 条（无则输出空数组 []，绝不编造）；请忽略表情包、纯卡片占位文本以及单纯的“收到/好的/明白/已核对”等礼貌确认，不要将纯回复寒暄列为待办或核心要点。
                3. 严禁出现手机号、身份证号、邮箱、微信号、数据库表名或英文内部字段名；严禁凭空捏造群里未出现的时间或价格。
                4. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("群类型：").append(groupTypeCn);
        if (conv.getTitle() != null && !conv.getTitle().isBlank()) {
            user.append("，群名称：").append(cleanAndClamp(conv.getTitle(), 40));
        }
        user.append("，本次分析可见消息共 ").append(visibleAsc.size()).append(" 条。\n\n脱敏消息记录：\n");
        for (BizChatMessage m : visibleAsc) {
            String content = cleanAndClamp(m.getContent(), 160);
            if (content.isEmpty()) continue;
            String sender = cleanText(m.getSenderNameSnapshot());
            if (sender.isEmpty()) sender = roleCn(m.getSenderRole());
            String ts = m.getCreateTime() == null ? "" : RANGE_TIME_FMT.format(m.getCreateTime()) + " ";
            user.append("- [").append(ts).append(roleCn(m.getSenderRole())).append('·').append(sender)
                    .append("] ").append(content).append('\n');
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<CachedSummaryContent> parseGroupSummaryOutput(
            String raw, CachedSummaryContent baseline, LocalDateTime now) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String jsonText = extractJsonObject(StreamingThinkTagFilter.stripAll(raw).trim());
        if (jsonText.isEmpty()) return Optional.empty();
        try {
            JsonNode root = objectMapper.readTree(jsonText);
            if (root == null || !root.isObject()) return Optional.empty();
            String headline = cleanAndClamp(root.path("headline").asText(""), 100);
            if (headline.isEmpty()) headline = baseline.headline();
            List<String> keyPoints = parseStringList(root.path("keyPoints"), 5, 100);
            if (keyPoints.isEmpty()) keyPoints = baseline.keyPoints();
            List<String> actionItems = parseStringList(root.path("actionItems"), 4, 100);
            List<String> unresolvedQuestions = parseStringList(root.path("unresolvedQuestions"), 3, 100);
            String essenceDraft = cleanMultilineText(root.path("essenceDraft").asText(""));
            if (essenceDraft.isEmpty()) essenceDraft = formatEssenceDraft(headline, keyPoints, actionItems, unresolvedQuestions);
            essenceDraft = TrainingCommentExpandService.clampCodePoints(essenceDraft, MAX_ESSENCE_DRAFT_CODE_POINTS);
            Instant expiresAt = clock.instant().plusSeconds(properties.boundedGroupSummaryCacheTtlSeconds());
            return Optional.of(new CachedSummaryContent(
                    headline, keyPoints, actionItems, unresolvedQuestions, essenceDraft,
                    baseline.analyzedCount(), baseline.timeRange(), ChatGroupSummaryVO.SOURCE_LLM, now, expiresAt));
        } catch (Exception ex) {
            log.warn("chat_group_summary_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private CachedSummaryContent buildDeterministicGroupSummary(
            BizChatConversation conv, List<BizChatMessage> visibleAsc, LocalDateTime now) {
        List<String> keyPoints = new ArrayList<>(), actionItems = new ArrayList<>(), unresolved = new ArrayList<>();
        for (int i = visibleAsc.size() - 1; i >= 0; i--) {
            BizChatMessage m = visibleAsc.get(i);
            if (isLowSignalGroupMessage(m)) continue;
            String content = cleanAndClamp(m.getContent(), 90);
            if (content.isEmpty() || isPureAcknowledgement(content)) continue;
            String sender = cleanText(m.getSenderNameSnapshot());
            String prefix = sender.isEmpty() ? "" : sender + "：";
            if ((content.contains("?") || content.contains("？") || content.contains("请问") || content.contains("怎么"))
                    && unresolved.size() < 2) {
                unresolved.add(prefix + content);
            } else if ((content.contains("请") || content.contains("明天") || content.contains("周")
                    || content.contains("预约") || content.contains("提交") || content.contains("通知")
                    || content.contains("排班") || content.contains("记得")) && actionItems.size() < 3) {
                actionItems.add(prefix + content);
            } else if (keyPoints.size() < 4) {
                keyPoints.add(prefix + content);
            }
            if (keyPoints.size() >= 4 && actionItems.size() >= 3 && unresolved.size() >= 2) break;
        }
        if (keyPoints.isEmpty()) {
            for (int i = Math.max(0, visibleAsc.size() - 3); i < visibleAsc.size(); i++) {
                BizChatMessage m = visibleAsc.get(i);
                if (isLowSignalGroupMessage(m)) continue;
                String content = cleanAndClamp(m.getContent(), 90);
                if (!content.isEmpty() && !isPureAcknowledgement(content)) keyPoints.add(content);
            }
        }
        if (keyPoints.isEmpty()) {
            for (int i = Math.max(0, visibleAsc.size() - 3); i < visibleAsc.size(); i++) {
                String content = cleanAndClamp(visibleAsc.get(i).getContent(), 90);
                if (!content.isEmpty()) keyPoints.add(content);
            }
        }
        String groupLabel = ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())
                ? "校内排班与带教协同" : "练车安排与备考答疑";
        String headline = "近 " + visibleAsc.size() + " 条群消息主要围绕「" + groupLabel + "」展开，已整理关键要点如下。";
        String essenceDraft = TrainingCommentExpandService.clampCodePoints(
                formatEssenceDraft(headline, keyPoints, actionItems, unresolved), MAX_ESSENCE_DRAFT_CODE_POINTS);
        Instant expiresAt = clock.instant().plusSeconds(properties.boundedGroupSummaryCacheTtlSeconds());
        return new CachedSummaryContent(
                headline, keyPoints, actionItems, unresolved, essenceDraft, visibleAsc.size(),
                formatTimeRange(visibleAsc), ChatGroupSummaryVO.SOURCE_FALLBACK, now, expiresAt);
    }

    private static String formatEssenceDraft(
            String headline, List<String> keyPoints, List<String> actionItems, List<String> unresolved) {
        StringBuilder sb = new StringBuilder();
        sb.append("【群聊重点纪要】\n").append(headline);
        if (!keyPoints.isEmpty()) {
            sb.append("\n\n核心要点：");
            for (int i = 0; i < keyPoints.size(); i++) sb.append('\n').append(i + 1).append(". ").append(keyPoints.get(i));
        }
        if (!actionItems.isEmpty()) {
            sb.append("\n\n待办提醒：");
            for (String item : actionItems) sb.append("\n- ").append(item);
        }
        if (!unresolved.isEmpty()) {
            sb.append("\n\n待跟进问题：");
            for (String q : unresolved) sb.append("\n- ").append(q);
        }
        return sb.toString();
    }

    private ChatGroupSummaryVO toSummaryVo(
            Long convId, CachedSummaryContent content, boolean canPinEssence,
            int currentPinnedCount, int maxPinnedCount, boolean cached, int cooldownRemainingSeconds) {
        return new ChatGroupSummaryVO(
                convId, ChatGroupSummaryVO.STATUS_READY, content.headline(), content.keyPoints(),
                content.actionItems(), content.unresolvedQuestions(), content.essenceDraft(),
                content.analyzedCount(), content.timeRange(), content.source(),
                canPinEssence, currentPinnedCount, maxPinnedCount, cached, Math.max(0, cooldownRemainingSeconds),
                content.generatedAt());
    }

    private Optional<CachedSummaryContent> getCachedSummary(String cacheKey) {
        Instant now = clock.instant();
        synchronized (summaryCache) {
            CachedSummaryContent entry = summaryCache.get(cacheKey);
            if (entry == null) return Optional.empty();
            if (!entry.expiresAt().isAfter(now)) {
                summaryCache.remove(cacheKey);
                return Optional.empty();
            }
            return Optional.of(entry);
        }
    }

    private void putCachedSummary(String cacheKey, CachedSummaryContent content) {
        synchronized (summaryCache) {
            summaryCache.put(cacheKey, content);
        }
    }

    private int tryAcquireSummaryCooldown(Long userId, Long convId) {
        int cooldown = properties.boundedSummaryRefreshCooldownSeconds();
        if (cooldown <= 0) return 0;
        Instant now = clock.instant();
        String key = userId + ":" + convId;
        AtomicInteger remainingOut = new AtomicInteger(0);
        summaryRefreshCooldowns.compute(key, (k, existing) -> {
            if (existing != null) {
                long remainingMs = cooldown * 1000L - Duration.between(existing, now).toMillis();
                if (remainingMs > 0L) {
                    remainingOut.set((int) Math.ceil(remainingMs / 1000.0));
                    return existing;
                }
            }
            return now;
        });
        if (summaryRefreshCooldowns.size() > COOLDOWN_CLEANUP_THRESHOLD) {
            Instant cutoff = now.minusSeconds(cooldown);
            summaryRefreshCooldowns.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
        }
        return remainingOut.get();
    }

    private static boolean isLowSignalGroupMessage(@Nullable BizChatMessage m) {
        if (m == null) return true;
        String type = m.getMsgType();
        return ChatConstants.MSG_STICKER.equals(type) || (type != null && ChatConstants.CARD_MSG_TYPES.contains(type));
    }

    private static boolean isPureAcknowledgement(String text) {
        if (text == null || text.isBlank()) return true;
        return text.trim().matches("^(?:收到|好的|好滴|明白|了解|辛苦了|谢谢|感谢|已核对|已收到|收到通知|ok|OK|好的呢)[!！。.,，~～\\s]*$");
    }

    private static String buildSummaryCacheKey(Long convId, List<BizChatMessage> orderedAsc) {
        StringBuilder ids = new StringBuilder();
        for (BizChatMessage m : orderedAsc) {
            if (!ids.isEmpty()) ids.append(',');
            ids.append(m.getId());
        }
        return convId + ":" + sha256Hex(ids.toString());
    }

    private static List<String> parseStringList(JsonNode arrayNode, int maxItems, int maxChars) {
        if (arrayNode == null || !arrayNode.isArray()) return List.of();
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : arrayNode) {
            String clean = cleanAndClamp(item.asText(""), maxChars);
            if (!clean.isEmpty() && seen.add(clean)) out.add(clean);
            if (out.size() >= maxItems) break;
        }
        return List.copyOf(out);
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    private record CachedSummaryContent(
            String headline, List<String> keyPoints, List<String> actionItems,
            List<String> unresolvedQuestions, String essenceDraft, int analyzedCount,
            String timeRange, String source, LocalDateTime generatedAt, Instant expiresAt) {
    }
}
