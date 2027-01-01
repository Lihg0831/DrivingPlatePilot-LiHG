package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * IM 智能副驾驶服务（#8A 专业答复草稿 / #8B 固定业务群重点总结）。
 *
 * <p>零改动既有 Chat Service/Controller 构造器；单向可选依赖 {@code ObjectProvider<ReviewInsightService>}；
 * 严格隔离校内协同与对外咨询上下文，严格对齐退群水位线与内容/权限解耦缓存。</p>
 */
@Service
public class ChatAiCopilotService {

    private static final Logger log = LoggerFactory.getLogger(ChatAiCopilotService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter RANGE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final int MAX_DRAFT_CODE_POINTS = 500;
    private static final int MAX_ESSENCE_DRAFT_CODE_POINTS = 800;
    private static final int MAX_HINT_CHARS = 120;
    private static final int MIN_SUMMARY_MESSAGES = 3;
    private static final int MAX_RECENT_REPLY_MESSAGES = 10;
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;
    private static final List<String> ACTIVE_APPT_STATUSES = List.of("BOOKED", "CHECKED_IN");

    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final ChatConversationService conversationService;
    private final ChatMessageService messageService;
    @Nullable
    private final ReviewInsightService reviewInsightService;
    @Nullable
    private final DocumentRagSnippetLookup ragSnippetLookup;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ChatAiCopilotProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Map<String, CachedSummaryContent> summaryCache;
    private final ConcurrentHashMap<String, CompletableFuture<CachedSummaryContent>> summaryInFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> summaryRefreshCooldowns = new ConcurrentHashMap<>();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    @Autowired
    public ChatAiCopilotService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizAppointmentMapper appointmentMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            ObjectProvider<ReviewInsightService> reviewInsightServiceProvider,
            ObjectProvider<DocumentRagSnippetLookup> ragSnippetLookupProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ChatAiCopilotProperties properties,
            ObjectMapper objectMapper) {
        this(
                conversationMapper,
                participantMapper,
                messageMapper,
                schoolMapper,
                coachMapper,
                studentMapper,
                appointmentMapper,
                conversationService,
                messageService,
                reviewInsightServiceProvider == null ? null : reviewInsightServiceProvider.getIfAvailable(),
                ragSnippetLookupProvider == null ? null : ragSnippetLookupProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public ChatAiCopilotService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizAppointmentMapper appointmentMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            @Nullable ReviewInsightService reviewInsightService,
            @Nullable DocumentRagSnippetLookup ragSnippetLookup,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ChatAiCopilotProperties properties,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.conversationMapper = Objects.requireNonNull(conversationMapper, "conversationMapper");
        this.participantMapper = Objects.requireNonNull(participantMapper, "participantMapper");
        this.messageMapper = Objects.requireNonNull(messageMapper, "messageMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.conversationService = Objects.requireNonNull(conversationService, "conversationService");
        this.messageService = Objects.requireNonNull(messageService, "messageService");
        this.reviewInsightService = reviewInsightService;
        this.ragSnippetLookup = ragSnippetLookup;
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        this.summaryCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedSummaryContent> eldest) {
                return size() > ChatAiCopilotService.this.properties.boundedMaxSummaryCacheEntries();
            }
        };
    }

    // ========================== #8A 专业答复草稿 ==========================

    public ChatReplyDraftVO draftReply(
            ChatIdentity actor,
            Long convId,
            @Nullable ChatReplyDraftRequest request) {
        if (actor == null || !actor.isUser()) {
            throw new BusinessException(403, "仅登录驾校或教练账号可使用 AI 拟答复");
        }
        if (!Roles.SCHOOL.equals(actor.roleCode()) && !Roles.COACH.equals(actor.roleCode())) {
            throw new BusinessException(403, "仅驾校或教练账号可使用 AI 拟答复");
        }
        if (convId == null || convId <= 0) {
            throw new BusinessException(400, "会话 ID 无效");
        }

        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())
                || !ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())) {
            throw new BusinessException(403, "当前会话处于只读或已归档状态，不可生成答复草稿");
        }

        String tone = normalizeDraftTone(request == null ? null : request.tone());
        String safeHint = cleanAndClamp(request == null ? null : request.hint(), MAX_HINT_CHARS);

        BizChatMessage quoted = resolveAndValidateQuotedMessage(convId, self, request == null ? null : request.replyToMsgId());

        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        Long maxInclusive = self.getLeftAtMsgId();
        LambdaQueryWrapper<BizChatMessage> recentQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getRecalled, 0)
                .ne(BizChatMessage::getMsgType, ChatConstants.MSG_SYSTEM_TIP)
                .gt(BizChatMessage::getId, minExclusive);
        if (maxInclusive != null) {
            recentQ.le(BizChatMessage::getId, maxInclusive);
        }
        List<BizChatMessage> rawRecentDesc = safeList(messageMapper.selectList(recentQ
                .orderByDesc(BizChatMessage::getId)
                .last("LIMIT " + MAX_RECENT_REPLY_MESSAGES)));
        List<BizChatMessage> recentAsc = new ArrayList<>();
        for (BizChatMessage m : rawRecentDesc) {
            if (isValidVisibleContentMessage(m, minExclusive, maxInclusive)) {
                recentAsc.add(m);
            }
        }
        Collections.reverse(recentAsc);

        BizChatParticipant peer = findDirectPeer(conv, actor);
        String contextMode = resolveReplyContextMode(actor, conv, peer);
        LocalDateTime now = nowLocal();

        ReplyContextBundle contextBundle = assembleReplyContext(actor, conv, peer, contextMode, recentAsc, quoted, now);
        String fallbackDraft = buildDeterministicReplyDraft(actor, contextMode, tone, recentAsc, quoted, contextBundle);

        if (!properties.isEnabled() || !properties.isLlmEnabled() || homeChatModelResolver == null) {
            return new ChatReplyDraftVO(
                    convId,
                    fallbackDraft,
                    tone,
                    contextMode,
                    contextBundle.referencedFacts(),
                    contextBundle.ragEvidence(),
                    ChatReplyDraftVO.SOURCE_FALLBACK,
                    now);
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.CHAT_COPILOT,
                    actor.roleCode(),
                    actor.userId(),
                    actor.schoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return new ChatReplyDraftVO(
                        convId,
                        fallbackDraft,
                        tone,
                        contextMode,
                        contextBundle.referencedFacts(),
                        contextBundle.ragEvidence(),
                        ChatReplyDraftVO.SOURCE_FALLBACK,
                        now);
            }
        }

        HomeChatModelResolver.ResolvedHomeChatClient client = resolveHomeChatClient(properties.boundedReplyDraftTimeoutMs());
        if (client == null) {
            return new ChatReplyDraftVO(
                    convId,
                    fallbackDraft,
                    tone,
                    contextMode,
                    contextBundle.referencedFacts(),
                    contextBundle.ragEvidence(),
                    ChatReplyDraftVO.SOURCE_FALLBACK,
                    now);
        }

        try {
            List<Message> messages = buildReplyDraftMessages(actor, conv, contextMode, tone, safeHint, recentAsc, quoted, contextBundle);
            String raw = callModelWithFallbackOptions(
                    actor.roleCode(), actor.userId(), actor.schoolId(),
                    properties.boundedReplyDraftTimeoutMs(), client, messages);
            Optional<String> parsed = parseReplyDraftText(raw, actor, contextMode);
            if (parsed.isPresent()) {
                return new ChatReplyDraftVO(
                        convId,
                        parsed.get(),
                        tone,
                        contextMode,
                        contextBundle.referencedFacts(),
                        contextBundle.ragEvidence(),
                        ChatReplyDraftVO.SOURCE_LLM,
                        now);
            }
        } catch (RuntimeException ex) {
            log.warn("chat_reply_draft_llm_failed convId={} errorType={}",
                    convId, ex.getClass().getSimpleName());
        }

        return new ChatReplyDraftVO(
                convId,
                fallbackDraft,
                tone,
                contextMode,
                contextBundle.referencedFacts(),
                contextBundle.ragEvidence(),
                ChatReplyDraftVO.SOURCE_FALLBACK,
                now);
    }

    @Nullable
    private BizChatMessage resolveAndValidateQuotedMessage(
            Long convId,
            BizChatParticipant self,
            @Nullable Long replyToMsgId) {
        if (replyToMsgId == null) {
            return null;
        }
        BizChatMessage candidate = messageMapper.selectById(replyToMsgId);
        if (candidate == null
                || !Objects.equals(candidate.getConversationId(), convId)
                || !messageService.isMessageVisibleToParticipant(candidate, self)) {
            throw new BusinessException(403, "无权引用其他会话或不可见的历史消息");
        }
        // 并发场景原消息刚刚撤回：容错忽略引用，不影响答复生成
        if (candidate.getRecalled() != null && candidate.getRecalled() == 1) {
            return null;
        }
        return candidate;
    }

    @Nullable
    private BizChatParticipant findDirectPeer(BizChatConversation conv, ChatIdentity actor) {
        if (ChatConstants.isGroupType(conv.getConvType())) {
            return null;
        }
        List<BizChatParticipant> allParts = safeList(participantMapper.selectList(
                new LambdaQueryWrapper<BizChatParticipant>()
                        .eq(BizChatParticipant::getConversationId, conv.getId())));
        BizChatParticipant fallbackPeer = null;
        for (BizChatParticipant p : allParts) {
            if (p == null) {
                continue;
            }
            boolean isSelf = actor.type().name().equals(p.getIdentityType())
                    && Objects.equals(actor.participantUserId(), p.getUserId())
                    && Objects.equals(actor.participantGuestSessionId(), p.getGuestSessionId());
            if (!isSelf) {
                if (ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) {
                    return p;
                }
                if (fallbackPeer == null) {
                    fallbackPeer = p;
                }
            }
        }
        return fallbackPeer;
    }

    private String resolveReplyContextMode(
            ChatIdentity actor,
            BizChatConversation conv,
            @Nullable BizChatParticipant peer) {
        if (ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())) {
            return ChatReplyDraftVO.MODE_INTERNAL_COLLAB;
        }
        if (ChatConstants.CONV_DIRECT.equals(conv.getConvType()) && peer != null) {
            String peerRole = peer.getRoleCode();
            if (Roles.SCHOOL.equals(peerRole) || Roles.COACH.equals(peerRole)) {
                return ChatReplyDraftVO.MODE_INTERNAL_COLLAB;
            }
        }
        if (Roles.SCHOOL.equals(actor.roleCode())) {
            return ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL;
        }
        return ChatReplyDraftVO.MODE_COACH_STUDENT;
    }

    private ReplyContextBundle assembleReplyContext(
            ChatIdentity actor,
            BizChatConversation conv,
            @Nullable BizChatParticipant peer,
            String contextMode,
            List<BizChatMessage> recentAsc,
            @Nullable BizChatMessage quoted,
            LocalDateTime now) {
        List<String> facts = new ArrayList<>();
        List<String> promptFacts = new ArrayList<>();
        List<DocumentSnippet> ragSnippets = List.of();

        if (ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL.equals(contextMode)) {
            Long schoolId = actor.schoolId();
            SysSchool school = null;
            if (schoolId != null && schoolId > 0) {
                school = schoolMapper.selectById(schoolId);
            } else if (actor.userId() != null) {
                school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                        .eq(SysSchool::getUserId, actor.userId())
                        .last("LIMIT 1"));
                if (school != null) {
                    schoolId = school.getId();
                }
            }
            if (school != null) {
                // 严禁读取 contactPhone / contactEmail / licenseNo / contactName
                String displaySchool = firstNonBlank(cleanText(school.getShortName()), cleanText(school.getName()));
                if (!displaySchool.isEmpty()) {
                    promptFacts.add("本校名称：" + displaySchool);
                }
                if (school.getCity() != null && !school.getCity().isBlank()) {
                    promptFacts.add("所在城市：" + cleanText(school.getCity()));
                }
                if (school.getAddress() != null && !school.getAddress().isBlank()) {
                    String addr = cleanAndClamp(school.getAddress(), 60);
                    promptFacts.add("驾校地址：" + addr);
                    facts.add("地址：" + addr);
                }
                if (school.getWorkHours() != null && !school.getWorkHours().isBlank()) {
                    String wh = cleanAndClamp(school.getWorkHours(), 40);
                    promptFacts.add("营业时间：" + wh);
                    facts.add("营业时间：" + wh);
                }
                if (school.getPriceC1() != null) {
                    String p1 = "C1参考价 " + school.getPriceC1().stripTrailingZeros().toPlainString() + " 元";
                    promptFacts.add(p1);
                    facts.add(p1);
                }
                if (school.getPriceC2() != null) {
                    String p2 = "C2参考价 " + school.getPriceC2().stripTrailingZeros().toPlainString() + " 元";
                    promptFacts.add(p2);
                    facts.add(p2);
                }
            }

            // 单向纯读包 2 公开口碑缓存（0 写库、0 LLM）
            if (schoolId != null && schoolId > 0 && reviewInsightService != null) {
                try {
                    Map<Long, ReviewInsightVO> batch = reviewInsightService.getPublicBatch("SCHOOL", List.of(schoolId));
                    ReviewInsightVO insight = batch == null ? null : batch.get(schoolId);
                    if (insight != null && insight.pros() != null && !insight.pros().isEmpty()) {
                        List<String> topPros = insight.pros().stream()
                                .filter(Objects::nonNull)
                                .map(InsightTagVO::label)
                                .filter(l -> l != null && !l.isBlank())
                                .map(ChatAiCopilotService::cleanText)
                                .filter(l -> !l.isEmpty())
                                .limit(2)
                                .toList();
                        if (!topPros.isEmpty()) {
                            String proText = "口碑亮点：" + String.join("、", topPros);
                            promptFacts.add(proText);
                            facts.add(proText);
                        }
                    }
                } catch (RuntimeException ex) {
                    log.debug("chat_reply_draft_review_insight_skipped schoolId={} errorType={}",
                            schoolId, ex.getClass().getSimpleName());
                }
            }

            ragSnippets = lookupRagForConversation(recentAsc, quoted);
        } else if (ChatReplyDraftVO.MODE_COACH_STUDENT.equals(contextMode)) {
            SysCoach coach = actor.userId() == null ? null : coachMapper.selectOne(
                    new LambdaQueryWrapper<SysCoach>()
                            .eq(SysCoach::getUserId, actor.userId())
                            .last("LIMIT 1"));
            if (coach != null) {
                // 仅读取 specialty 与脱敏 intro，绝不读取 licenseNo
                String specialty = cleanAndClamp(coach.getSpecialty(), 60);
                if (!specialty.isEmpty()) {
                    promptFacts.add("教练擅长科目：" + specialty);
                    facts.add("擅长：" + specialty);
                }
                String intro = cleanAndClamp(coach.getIntro(), 120);
                if (!intro.isEmpty()) {
                    promptFacts.add("教练简介：" + intro);
                }

                // 1v1 与学员对话：仅已绑定学员注入阶段摘要；待练预约强带 school_id + coach_id
                if (ChatConstants.CONV_DIRECT.equals(conv.getConvType())
                        && peer != null
                        && ParticipantType.USER.name().equals(peer.getIdentityType())
                        && Roles.STUDENT.equals(peer.getRoleCode())
                        && peer.getUserId() != null
                        && coach.getSchoolId() != null) {
                    SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                            .eq(SysStudent::getUserId, peer.getUserId())
                            .last("LIMIT 1"));
                    if (st != null && st.getId() != null) {
                        boolean isBoundStudent = st.getSchoolId() != null
                                && Objects.equals(st.getSchoolId(), coach.getSchoolId())
                                && Objects.equals(st.getCoachId(), coach.getId());
                        if (isBoundStudent && st.getLearningStage() != null) {
                            String stageLabel = CoachStudentDetailFacts.stageChineseLabel(st.getLearningStage());
                            promptFacts.add("绑定学员当前阶段：" + stageLabel);
                            facts.add("学员阶段：" + stageLabel);
                        }
                        List<BizAppointment> appts = safeList(appointmentMapper.selectList(
                                new LambdaQueryWrapper<BizAppointment>()
                                        .eq(BizAppointment::getSchoolId, coach.getSchoolId())
                                        .eq(BizAppointment::getCoachId, coach.getId())
                                        .eq(BizAppointment::getStudentId, st.getId())
                                        .in(BizAppointment::getStatus, ACTIVE_APPT_STATUSES)
                                        .ge(BizAppointment::getAppointmentTime, now)
                                        .orderByAsc(BizAppointment::getAppointmentTime)
                                        .last("LIMIT 2")));
                        if (!appts.isEmpty() && appts.get(0).getAppointmentTime() != null) {
                            BizAppointment next = appts.get(0);
                            String apptDesc = "待练预约：" + RANGE_TIME_FMT.format(next.getAppointmentTime())
                                    + " " + CoachStudentDetailFacts.subjectChineseLabel(next.getSubjectType());
                            promptFacts.add(apptDesc);
                            facts.add(apptDesc);
                        }
                    }
                }
            }

            ragSnippets = lookupRagForConversation(recentAsc, quoted);
        } else {
            // INTERNAL_COLLAB：校内协同模式，严格不加载对外报价、公开口碑或对外招生信息
            facts.add("校内工作协同模式");
        }

        List<String> ragEvidence = ragSnippets.stream()
                .map(DocumentSnippet::title)
                .filter(t -> t != null && !t.isBlank())
                .distinct()
                .toList();

        return new ReplyContextBundle(facts, promptFacts, ragSnippets, ragEvidence);
    }

    private List<DocumentSnippet> lookupRagForConversation(
            List<BizChatMessage> recentAsc,
            @Nullable BizChatMessage quoted) {
        if (ragSnippetLookup == null) {
            return List.of();
        }
        StringBuilder q = new StringBuilder();
        if (quoted != null && quoted.getContent() != null && !quoted.getContent().isBlank()) {
            q.append(quoted.getContent());
        } else if (!recentAsc.isEmpty()) {
            int start = Math.max(0, recentAsc.size() - 2);
            for (int i = start; i < recentAsc.size(); i++) {
                String c = recentAsc.get(i).getContent();
                if (c != null && !c.isBlank()) {
                    if (!q.isEmpty()) q.append(' ');
                    q.append(c);
                }
            }
        }
        String rawQuery = q.toString().trim();
        if (rawQuery.isEmpty()) {
            return List.of();
        }
        return ragSnippetLookup.lookup(rawQuery, null, properties.boundedRagTimeoutMs());
    }

    private List<Message> buildReplyDraftMessages(
            ChatIdentity actor,
            BizChatConversation conv,
            String contextMode,
            String tone,
            String safeHint,
            List<BizChatMessage> recentAsc,
            @Nullable BizChatMessage quoted,
            ReplyContextBundle bundle) {
        String toneDesc = switch (tone) {
            case "CONCISE" -> "简洁高效，直奔要点，不寒暄废话";
            case "WARM" -> "温和安抚，体谅对方顾虑，用亲切鼓励的口吻沟通";
            default -> "专业热情，条理清晰、落落大方";
        };

        StringBuilder sys = new StringBuilder();
        sys.append("你是「驾考直通车」IM 智能答复起草助手，正在协助用户「").append(cleanText(actor.displayName()))
                .append("」（角色：").append(roleCn(actor.roleCode())).append("）起草一条可直接发送的专业答复草稿。\n");
        sys.append("严格要求：\n");
        sys.append("1. 仅输出单个 JSON 对象：{\"draftText\":\"起草的中文答复正文（不超过360字）\"}\n");
        sys.append("2. 语气要求：").append(toneDesc).append("。\n");
        sys.append("3. 聊天记录中标注“(我方)”的是当前用户本人发言，绝对不要回复自己，也不要以他人视角称呼当前用户本人。\n");
        if (ChatReplyDraftVO.MODE_INTERNAL_COLLAB.equals(contextMode)) {
            sys.append("4. 当前为【校内工作协同会话】（双方均为本校驾校/教练同事），严禁输出对外招生报价、客服欢迎语或“欢迎咨询报名/发您报名卡”等对外营销话术！\n");
        } else if (ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL.equals(contextMode)) {
            sys.append("4. 当前为【驾校对外咨询/学员接待】，仅可引用给定公开事实，严禁编造未列出的优惠、包过承诺或联系方式。\n");
        } else {
            sys.append("4. 当前为【教练与学员带教沟通】，聚焦约车安排、实操动作指点与备考节奏，严禁编造未查实的学情分数。\n");
        }
        sys.append("5. 严禁输出手机号、身份证号、邮箱、微信号、数据库表名或英文内部字段名；禁止输出 <think> 思考过程。\n");

        StringBuilder user = new StringBuilder();
        if (!bundle.promptFacts().isEmpty()) {
            user.append("可用核实事实：\n");
            for (String fact : bundle.promptFacts()) {
                user.append("- ").append(fact).append('\n');
            }
        }
        if (!bundle.ragSnippets().isEmpty()) {
            user.append("\n知识库参考资料：\n");
            for (DocumentSnippet s : bundle.ragSnippets()) {
                user.append("- [").append(s.title()).append("] ").append(s.summary()).append('\n');
            }
        }
        user.append("\n最近对话记录（已脱敏）：\n");
        if (recentAsc.isEmpty()) {
            user.append("（暂无历史消息）\n");
        } else {
            for (BizChatMessage m : recentAsc) {
                // 严禁读取 replySnapshotJson
                String text = cleanAndClamp(m.getContent(), 140);
                if (text.isEmpty()) continue;
                boolean mine = isAuthoredBy(actor, m);
                String senderName = cleanText(m.getSenderNameSnapshot());
                if (senderName.isEmpty()) senderName = roleCn(m.getSenderRole());
                user.append("- [").append(roleCn(m.getSenderRole())).append('·').append(senderName)
                        .append(mine ? "(我方)" : "(对方)").append("] ").append(text).append('\n');
            }
        }
        if (quoted != null) {
            String quotedText = cleanAndClamp(quoted.getContent(), 140);
            if (!quotedText.isEmpty()) {
                user.append("\n重点针对用户选中的引用消息回复：").append(quotedText).append('\n');
            }
        }
        if (!safeHint.isEmpty()) {
            user.append("\n起草人补充要点：").append(safeHint).append('\n');
        }
        return List.of(new SystemMessage(sys.toString()), new UserMessage(user.toString()));
    }

    private Optional<String> parseReplyDraftText(String raw, ChatIdentity actor, String contextMode) {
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
            String draft = cleanMultilineText(root.path("draftText").asText(""));
            if (draft.isEmpty()) {
                return Optional.empty();
            }
            draft = TrainingCommentExpandService.clampCodePoints(draft, MAX_DRAFT_CODE_POINTS);
            if (violatesReplyGuard(draft, actor, contextMode)) {
                return Optional.empty();
            }
            return Optional.of(draft);
        } catch (Exception ex) {
            log.warn("chat_reply_draft_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    static boolean violatesReplyGuard(String draft, ChatIdentity actor, String contextMode) {
        if (draft == null || draft.isBlank() || actor == null) {
            return true;
        }
        String name = actor.displayName() == null ? "" : actor.displayName().trim();
        if (name.length() >= 2) {
            if (draft.startsWith(name + "你好")
                    || draft.startsWith(name + "您好")
                    || draft.startsWith(name + "同学")) {
                return true;
            }
            if (Roles.COACH.equals(actor.roleCode())) {
                String surname = name.substring(0, 1);
                if (draft.startsWith(surname + "教练你好") || draft.startsWith(surname + "教练您好")) {
                    return true;
                }
            }
        }
        if (ChatReplyDraftVO.MODE_INTERNAL_COLLAB.equals(contextMode)) {
            String[] forbiddenMarketing = {
                    "随时为您解答", "有需要可随时咨询", "欢迎咨询报名", "发您报名卡",
                    "报班立减", "C1参考价", "C2参考价", "学费优惠"
            };
            for (String kw : forbiddenMarketing) {
                if (draft.contains(kw)) {
                    return true;
                }
            }
        }
        return false;
    }

    private String buildDeterministicReplyDraft(
            ChatIdentity actor,
            String contextMode,
            String tone,
            List<BizChatMessage> recentAsc,
            @Nullable BizChatMessage quoted,
            ReplyContextBundle bundle) {
        String focusText = quoted != null && quoted.getContent() != null
                ? quoted.getContent()
                : (recentAsc.isEmpty() ? "" : String.valueOf(recentAsc.get(recentAsc.size() - 1).getContent()));
        String lower = focusText.toLowerCase(Locale.ROOT);
        String draft;

        if (ChatReplyDraftVO.MODE_INTERNAL_COLLAB.equals(contextMode)) {
            if (Roles.SCHOOL.equals(actor.roleCode())) {
                if ("CONCISE".equals(tone)) {
                    draft = "收到，请确认本周排班与学员约考名单，有调整及时在系统同步。";
                } else if ("WARM".equals(tone)) {
                    draft = "辛苦了，这边已收到同步，排班或带教衔接上有需要校方配合的地方随时在群里沟通。";
                } else {
                    draft = "收到同步！请核对本周排班时段与名下学员备考进度，如有试学承接或调休需求请提前告知，方便校方统一协调。";
                }
            } else {
                if ("CONCISE".equals(tone)) {
                    draft = "收到，我这边排班与学员进度已核对完毕，按计划推进。";
                } else if ("WARM".equals(tone)) {
                    draft = "好的，谢谢校方同步，我这边会及时跟进名下学员状态并配合做好本周排班安排。";
                } else {
                    draft = "收到校方通知，我已核对本周排班与名下学员的约考进度，后续有新增带教反馈会第一时间同步。";
                }
            }
            return TrainingCommentExpandService.clampCodePoints(draft, MAX_DRAFT_CODE_POINTS);
        }

        if (ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL.equals(contextMode)) {
            StringBuilder sb = new StringBuilder();
            if ("CONCISE".equals(tone)) {
                sb.append("您好，为您同步本校公开参考信息：");
            } else if ("WARM".equals(tone)) {
                sb.append("您好，非常理解您选校时的顾虑，先为您透明介绍本校公开情况：");
            } else {
                sb.append("您好！感谢咨询，这边为您整理本校公开透明的班型与服务信息：");
            }
            if (!bundle.referencedFacts().isEmpty()) {
                sb.append(String.join("；", bundle.referencedFacts())).append("。");
            } else {
                sb.append("支持按阶段灵活约车练车，费用明细公开透明。");
            }
            if (lower.contains("价格") || lower.contains("学费") || lower.contains("费用") || lower.contains("班型")) {
                sb.append("您可以结合平时练车时间偏好选择 C1 或 C2，如需进一步核对报名流程我也可以随时为您说明。");
            } else {
                sb.append("请问您计划学习 C1 还是 C2，平时工作日还是周末更方便练车呢？");
            }
            return TrainingCommentExpandService.clampCodePoints(sb.toString(), MAX_DRAFT_CODE_POINTS);
        }

        // COACH_STUDENT
        StringBuilder sb = new StringBuilder();
        if ("CONCISE".equals(tone)) {
            sb.append("收到。");
        } else if ("WARM".equals(tone)) {
            sb.append("同学别着急，一步步来稳着练就很好。");
        } else {
            sb.append("同学你好，收到你的消息！");
        }
        if (lower.contains("约车") || lower.contains("练车") || lower.contains("时间") || lower.contains("预约")) {
            sb.append("你可以在「练车预约」页挑选合适时段提交，我会及时确认；上车前建议提前 10 分钟到场地热身。");
        } else if (lower.contains("错题") || lower.contains("科一") || lower.contains("科四") || lower.contains("考试")) {
            sb.append("理论备考建议先把高频错题清零，连续 3 次模拟考稳定 92 分以上再约正式考试更稳妥。");
        } else {
            sb.append("实操练习重点保持半联动慢速、看清点位且转向灯打满 3 秒，下次上车我带你针对性巩固。");
        }
        if (!bundle.referencedFacts().isEmpty()) {
            String firstFact = bundle.referencedFacts().stream()
                    .filter(f -> f.startsWith("待练预约：") || f.startsWith("学员阶段："))
                    .findFirst().orElse("");
            if (!firstFact.isEmpty()) {
                sb.append("（参考：").append(firstFact).append("）");
            }
        }
        return TrainingCommentExpandService.clampCodePoints(sb.toString(), MAX_DRAFT_CODE_POINTS);
    }

    // ========================== #8B 群聊重点总结 ==========================

    public ChatGroupSummaryVO summarizeGroup(
            ChatIdentity actor,
            Long convId,
            @Nullable ChatGroupSummaryRequest request) {
        if (actor == null || !actor.isUser()) {
            throw new BusinessException(401, "请先登录");
        }
        if (convId == null || convId <= 0) {
            throw new BusinessException(400, "会话 ID 无效");
        }

        // 先验成员再验群类型，防会话类型枚举探测
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(400, "仅固定业务群支持 AI 提炼群重点");
        }

        boolean isLeft = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus());
        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        // 严格对齐 ChatMessageService.java:324-326：READ_ONLY_LEFT 绝不 fail-open
        Long maxVisibleInclusive;
        if (isLeft) {
            maxVisibleInclusive = self.getLeftAtMsgId() == null ? Long.valueOf(0L) : self.getLeftAtMsgId();
        } else {
            maxVisibleInclusive = self.getLeftAtMsgId();
        }

        // 实时计算治理权限与当前置顶精华数（严禁走缓存）
        boolean canPinEssence = ChatConstants.MEMBER_ROLE_OWNER.equals(self.getMemberRole())
                && ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())
                && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus());
        int currentPinnedCount = countVisiblePinnedEssences(convId, isLeft, maxVisibleInclusive);
        int maxPinnedCount = ChatGroupGovernanceService.MAX_PINNED_ESSENCES_PER_GROUP;

        int maxAllowedLimit = properties.boundedMaxSummaryMessages();
        int requestedLimit = (request == null || request.limit() == null) ? maxAllowedLimit : request.limit();
        int safeLimit = Math.max(10, Math.min(maxAllowedLimit, requestedLimit));

        LambdaQueryWrapper<BizChatMessage> msgQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getRecalled, 0)
                .ne(BizChatMessage::getMsgType, ChatConstants.MSG_SYSTEM_TIP)
                .gt(BizChatMessage::getId, minExclusive);
        if (maxVisibleInclusive != null) {
            msgQ.le(BizChatMessage::getId, maxVisibleInclusive);
        }
        List<BizChatMessage> rawDesc = safeList(messageMapper.selectList(msgQ
                .orderByDesc(BizChatMessage::getId)
                .last("LIMIT " + safeLimit)));

        List<BizChatMessage> visibleAsc = new ArrayList<>();
        for (BizChatMessage m : rawDesc) {
            if (isValidVisibleContentMessage(m, minExclusive, maxVisibleInclusive)) {
                visibleAsc.add(m);
            }
        }
        Collections.reverse(visibleAsc);

        LocalDateTime now = nowLocal();
        if (visibleAsc.size() < MIN_SUMMARY_MESSAGES) {
            return new ChatGroupSummaryVO(
                    convId,
                    ChatGroupSummaryVO.STATUS_INSUFFICIENT_MESSAGES,
                    "当前可见有效消息不足 3 条，暂无法提炼群重点",
                    List.of(),
                    List.of(),
                    List.of(),
                    "",
                    visibleAsc.size(),
                    formatTimeRange(visibleAsc),
                    ChatGroupSummaryVO.SOURCE_NONE,
                    canPinEssence,
                    currentPinnedCount,
                    maxPinnedCount,
                    false,
                    0,
                    now);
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

    private int countVisiblePinnedEssences(Long convId, boolean isLeft, @Nullable Long maxVisibleInclusive) {
        LambdaQueryWrapper<BizChatMessage> q = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getIsPinnedEssence, 1)
                .eq(BizChatMessage::getRecalled, 0);
        if (isLeft && maxVisibleInclusive != null) {
            q.le(BizChatMessage::getId, maxVisibleInclusive);
        }
        Long count = messageMapper.selectCount(q);
        return count == null ? 0 : count.intValue();
    }

    private CachedSummaryContent computeGroupSummarySingleFlight(
            ChatIdentity actor,
            String cacheKey,
            BizChatConversation conv,
            List<BizChatMessage> visibleAsc) {
        CompletableFuture<CachedSummaryContent> created = new CompletableFuture<>();
        CompletableFuture<CachedSummaryContent> existing = summaryInFlight.putIfAbsent(cacheKey, created);
        if (existing != null) {
            long waitMs = properties.boundedGroupSummaryTimeoutMs() + 1_000L;
            try {
                CachedSummaryContent shared = existing.get(waitMs, TimeUnit.MILLISECONDS);
                if (shared != null) {
                    return shared;
                }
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
            ChatIdentity actor,
            BizChatConversation conv,
            List<BizChatMessage> visibleAsc) {
        LocalDateTime now = nowLocal();
        CachedSummaryContent baseline = buildDeterministicGroupSummary(conv, visibleAsc, now);
        if (!properties.isLlmEnabled() || homeChatModelResolver == null) {
            return baseline;
        }
        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.CHAT_COPILOT,
                    actor == null ? "SYSTEM" : actor.roleCode(),
                    actor == null ? null : actor.userId(),
                    actor == null ? null : actor.schoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return baseline;
            }
        }
        HomeChatModelResolver.ResolvedHomeChatClient client =
                resolveHomeChatClient(properties.boundedGroupSummaryTimeoutMs());
        if (client == null) {
            return baseline;
        }
        try {
            List<Message> messages = buildGroupSummaryMessages(conv, visibleAsc);
            String raw = callModelWithFallbackOptions(
                    actor == null ? "SYSTEM" : actor.roleCode(),
                    actor == null ? null : actor.userId(),
                    actor == null ? null : actor.schoolId(),
                    properties.boundedGroupSummaryTimeoutMs(),
                    client,
                    messages);
            return parseGroupSummaryOutput(raw, baseline, now).orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("chat_group_summary_llm_failed convId={} errorType={}",
                    conv.getId(), ex.getClass().getSimpleName());
            return baseline;
        }
    }

    private List<Message> buildGroupSummaryMessages(BizChatConversation conv, List<BizChatMessage> visibleAsc) {
        String groupTypeCn = ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())
                ? "驾校-教练内部协同群"
                : "教练-学员练车群";
        String systemPrompt = """
                你是「驾考直通车」业务群聊纪要助手。请严格依据给定的脱敏群聊记录，提炼清晰、结构化的群重点摘要与适合置顶为群精华的正文草稿。
                严格要求：
                1. 仅输出单个 JSON 对象，格式如下：
                   {
                     "headline": "一句话总结近期群聊核心主题（20-60字）",
                     "keyPoints": ["关键共识或通知要点1", "关键共识或通知要点2"],
                     "actionItems": ["待办事项或时间节点1"],
                     "unresolvedQuestions": ["尚未闭环的疑问1"],
                     "essenceDraft": "排版清晰、可直接发群并置顶精华的群纪要（不超过650字）"
                   }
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
            // 严禁读取 replySnapshotJson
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
            String raw,
            CachedSummaryContent baseline,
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
            String headline = cleanAndClamp(root.path("headline").asText(""), 100);
            if (headline.isEmpty()) {
                headline = baseline.headline();
            }
            List<String> keyPoints = parseStringList(root.path("keyPoints"), 5, 100);
            if (keyPoints.isEmpty()) {
                keyPoints = baseline.keyPoints();
            }
            List<String> actionItems = parseStringList(root.path("actionItems"), 4, 100);
            List<String> unresolvedQuestions = parseStringList(root.path("unresolvedQuestions"), 3, 100);

            String essenceDraft = cleanMultilineText(root.path("essenceDraft").asText(""));
            if (essenceDraft.isEmpty()) {
                essenceDraft = formatEssenceDraft(headline, keyPoints, actionItems, unresolvedQuestions);
            }
            essenceDraft = TrainingCommentExpandService.clampCodePoints(essenceDraft, MAX_ESSENCE_DRAFT_CODE_POINTS);

            Instant expiresAt = clock.instant().plusSeconds(properties.boundedGroupSummaryCacheTtlSeconds());
            return Optional.of(new CachedSummaryContent(
                    headline,
                    keyPoints,
                    actionItems,
                    unresolvedQuestions,
                    essenceDraft,
                    baseline.analyzedCount(),
                    baseline.timeRange(),
                    ChatGroupSummaryVO.SOURCE_LLM,
                    now,
                    expiresAt));
        } catch (Exception ex) {
            log.warn("chat_group_summary_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private CachedSummaryContent buildDeterministicGroupSummary(
            BizChatConversation conv,
            List<BizChatMessage> visibleAsc,
            LocalDateTime now) {
        List<String> keyPoints = new ArrayList<>();
        List<String> actionItems = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();

        for (int i = visibleAsc.size() - 1; i >= 0; i--) {
            BizChatMessage m = visibleAsc.get(i);
            if (isLowSignalGroupMessage(m)) {
                continue;
            }
            // 严禁读取 replySnapshotJson
            String content = cleanAndClamp(m.getContent(), 90);
            if (content.isEmpty() || isPureAcknowledgement(content)) {
                continue;
            }
            String sender = cleanText(m.getSenderNameSnapshot());
            String prefix = sender.isEmpty() ? "" : sender + "：";
            if ((content.contains("?") || content.contains("？") || content.contains("请问") || content.contains("怎么"))
                    && unresolved.size() < 2) {
                unresolved.add(prefix + content);
            } else if ((content.contains("请") || content.contains("明天") || content.contains("周")
                    || content.contains("预约") || content.contains("提交") || content.contains("通知")
                    || content.contains("排班") || content.contains("记得"))
                    && actionItems.size() < 3) {
                actionItems.add(prefix + content);
            } else if (keyPoints.size() < 4) {
                keyPoints.add(prefix + content);
            }
            if (keyPoints.size() >= 4 && actionItems.size() >= 3 && unresolved.size() >= 2) {
                break;
            }
        }
        if (keyPoints.isEmpty()) {
            for (int i = Math.max(0, visibleAsc.size() - 3); i < visibleAsc.size(); i++) {
                BizChatMessage m = visibleAsc.get(i);
                if (isLowSignalGroupMessage(m)) continue;
                String content = cleanAndClamp(m.getContent(), 90);
                if (!content.isEmpty() && !isPureAcknowledgement(content)) {
                    keyPoints.add(content);
                }
            }
        }
        if (keyPoints.isEmpty()) {
            for (int i = Math.max(0, visibleAsc.size() - 3); i < visibleAsc.size(); i++) {
                String content = cleanAndClamp(visibleAsc.get(i).getContent(), 90);
                if (!content.isEmpty()) {
                    keyPoints.add(content);
                }
            }
        }

        String groupLabel = ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())
                ? "校内排班与带教协同"
                : "练车安排与备考答疑";
        String headline = "近 " + visibleAsc.size() + " 条群消息主要围绕「" + groupLabel + "」展开，已整理关键要点如下。";
        String essenceDraft = TrainingCommentExpandService.clampCodePoints(
                formatEssenceDraft(headline, keyPoints, actionItems, unresolved),
                MAX_ESSENCE_DRAFT_CODE_POINTS);
        Instant expiresAt = clock.instant().plusSeconds(properties.boundedGroupSummaryCacheTtlSeconds());
        return new CachedSummaryContent(
                headline,
                keyPoints,
                actionItems,
                unresolved,
                essenceDraft,
                visibleAsc.size(),
                formatTimeRange(visibleAsc),
                ChatGroupSummaryVO.SOURCE_FALLBACK,
                now,
                expiresAt);
    }

    private static String formatEssenceDraft(
            String headline,
            List<String> keyPoints,
            List<String> actionItems,
            List<String> unresolved) {
        StringBuilder sb = new StringBuilder();
        sb.append("【群聊重点纪要】\n").append(headline);
        if (!keyPoints.isEmpty()) {
            sb.append("\n\n核心要点：");
            for (int i = 0; i < keyPoints.size(); i++) {
                sb.append('\n').append(i + 1).append(". ").append(keyPoints.get(i));
            }
        }
        if (!actionItems.isEmpty()) {
            sb.append("\n\n待办提醒：");
            for (String item : actionItems) {
                sb.append("\n- ").append(item);
            }
        }
        if (!unresolved.isEmpty()) {
            sb.append("\n\n待跟进问题：");
            for (String q : unresolved) {
                sb.append("\n- ").append(q);
            }
        }
        return sb.toString();
    }

    private ChatGroupSummaryVO toSummaryVo(
            Long convId,
            CachedSummaryContent content,
            boolean canPinEssence,
            int currentPinnedCount,
            int maxPinnedCount,
            boolean cached,
            int cooldownRemainingSeconds) {
        return new ChatGroupSummaryVO(
                convId,
                ChatGroupSummaryVO.STATUS_READY,
                content.headline(),
                content.keyPoints(),
                content.actionItems(),
                content.unresolvedQuestions(),
                content.essenceDraft(),
                content.analyzedCount(),
                content.timeRange(),
                content.source(),
                canPinEssence,
                currentPinnedCount,
                maxPinnedCount,
                cached,
                Math.max(0, cooldownRemainingSeconds),
                content.generatedAt());
    }

    private Optional<CachedSummaryContent> getCachedSummary(String cacheKey) {
        Instant now = clock.instant();
        synchronized (summaryCache) {
            CachedSummaryContent entry = summaryCache.get(cacheKey);
            if (entry == null) {
                return Optional.empty();
            }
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
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        String key = userId + ":" + convId;
        AtomicInteger remainingOut = new AtomicInteger(0);
        summaryRefreshCooldowns.compute(key, (k, existing) -> {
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
        if (summaryRefreshCooldowns.size() > COOLDOWN_CLEANUP_THRESHOLD) {
            Instant cutoff = now.minusSeconds(cooldown);
            summaryRefreshCooldowns.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
        }
        return remainingOut.get();
    }

    @Nullable
    private HomeChatModelResolver.ResolvedHomeChatClient resolveHomeChatClient(long timeoutMs) {
        if (homeChatModelResolver == null) {
            return null;
        }
        try {
            HomeChatModelResolver.ResolvedHomeChatClient client =
                    homeChatModelResolver.resolveChatModel(Duration.ofMillis(timeoutMs));
            if (client != null && client.chatModel() != null && client.config() != null) {
                return client;
            }
        } catch (RuntimeException ex) {
            log.warn("chat_copilot_model_resolve_failed errorType={}", ex.getClass().getSimpleName());
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            String roleCode,
            @Nullable Long userId,
            @Nullable Long schoolId,
            long timeoutMs,
            HomeChatModelResolver.ResolvedHomeChatClient client,
            List<Message> messages) {
        ResolvedAgentModelConfig baseCfg = client.config();
        ResolvedAgentModelConfig cfg = finopsModelTierRouter != null
                ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.CHAT_COPILOT)
                : baseCfg;
        boolean routed = cfg != null && baseCfg != null && !Objects.equals(cfg.modelName(), baseCfg.modelName());
        ChatModel chatModel = (routed && finopsClientCache != null)
                ? finopsClientCache.getOrCreate(cfg, Duration.ofMillis(timeoutMs))
                : client.chatModel();

        boolean dashScopeCompat = cfg.provider() == AgentModelProvider.OPENAI_COMPATIBLE
                && cfg.baseUrl() != null
                && cfg.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");
        ChatOptions structuredOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                cfg.provider(), cfg.modelName(), dashScopeCompat);
        Prompt activePrompt = new Prompt(messages, structuredOpts);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = chatModel.call(activePrompt);
        } catch (RuntimeException ex) {
            if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)) {
                ChatOptions plainOpts = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                        cfg.provider(), cfg.modelName());
                activePrompt = new Prompt(messages, plainOpts);
                response = chatModel.call(activePrompt);
            } else {
                throw ex;
            }
        }
        if (finopsUsageService != null) {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    roleCode,
                    userId,
                    schoolId,
                    FinopsFeatureCode.CHAT_COPILOT,
                    null,
                    cfg,
                    baseCfg,
                    FinopsTierLevel.LIGHT.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private static boolean isLowSignalGroupMessage(@Nullable BizChatMessage m) {
        if (m == null) return true;
        String type = m.getMsgType();
        return ChatConstants.MSG_STICKER.equals(type)
                || (type != null && ChatConstants.CARD_MSG_TYPES.contains(type));
    }

    private static boolean isPureAcknowledgement(String text) {
        if (text == null || text.isBlank()) return true;
        String trimmed = text.trim();
        return trimmed.matches("^(?:收到|好的|好滴|明白|了解|辛苦了|谢谢|感谢|已核对|已收到|收到通知|ok|OK|好的呢)[!！。.,，~～\\s]*$");
    }

    private static boolean isValidVisibleContentMessage(
            @Nullable BizChatMessage m,
            long minExclusive,
            @Nullable Long maxInclusive) {
        if (m == null || m.getId() == null) {
            return false;
        }
        if (m.getId() <= minExclusive) {
            return false;
        }
        if (maxInclusive != null && m.getId() > maxInclusive) {
            return false;
        }
        if (m.getRecalled() != null && m.getRecalled() == 1) {
            return false;
        }
        return !ChatConstants.MSG_SYSTEM_TIP.equals(m.getMsgType());
    }

    private static String buildSummaryCacheKey(Long convId, List<BizChatMessage> orderedAsc) {
        StringBuilder ids = new StringBuilder();
        for (BizChatMessage m : orderedAsc) {
            if (!ids.isEmpty()) ids.append(',');
            ids.append(m.getId());
        }
        return convId + ":" + sha256Hex(ids.toString());
    }

    private static String formatTimeRange(List<BizChatMessage> orderedAsc) {
        if (orderedAsc == null || orderedAsc.isEmpty()) {
            return "";
        }
        LocalDateTime first = null;
        LocalDateTime last = null;
        for (BizChatMessage m : orderedAsc) {
            if (m.getCreateTime() != null) {
                if (first == null) first = m.getCreateTime();
                last = m.getCreateTime();
            }
        }
        if (first == null || last == null) {
            return "";
        }
        return RANGE_TIME_FMT.format(first) + " ~ " + RANGE_TIME_FMT.format(last);
    }

    private static String normalizeDraftTone(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "PROFESSIONAL";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("EMPATHETIC".equals(upper)) {
            return "WARM";
        }
        if ("PROFESSIONAL".equals(upper) || "CONCISE".equals(upper) || "WARM".equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "tone 只能是 PROFESSIONAL、CONCISE 或 WARM");
    }

    private static boolean isAuthoredBy(ChatIdentity actor, BizChatMessage m) {
        if (actor == null || m == null) return false;
        if (actor.isUser()) {
            return ParticipantType.USER.name().equals(m.getSenderIdentityType())
                    && Objects.equals(actor.userId(), m.getSenderUserId());
        }
        return ParticipantType.GUEST.name().equals(m.getSenderIdentityType())
                && Objects.equals(actor.guestSessionId(), m.getSenderGuestSessionId());
    }

    private static String roleCn(@Nullable String roleCode) {
        if (roleCode == null) return "用户";
        return switch (roleCode) {
            case Roles.STUDENT -> "学员";
            case Roles.COACH -> "教练";
            case Roles.SCHOOL -> "驾校";
            case Roles.ADMIN -> "管理员";
            case ChatConstants.ROLE_GUEST -> "访客";
            default -> roleCode;
        };
    }

    private static List<String> parseStringList(JsonNode arrayNode, int maxItems, int maxChars) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : arrayNode) {
            String clean = cleanAndClamp(item.asText(""), maxChars);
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

    private static String cleanAndClamp(@Nullable String raw, int maxLen) {
        return DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(raw), maxLen);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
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

    private record ReplyContextBundle(
            List<String> referencedFacts,
            List<String> promptFacts,
            List<DocumentSnippet> ragSnippets,
            List<String> ragEvidence) {
    }

    /**
     * 仅存纯内容字段，严禁保存权限与实时精华数，确保不同角色成员共享缓存零权限污染。
     */
    private record CachedSummaryContent(
            String headline,
            List<String> keyPoints,
            List<String> actionItems,
            List<String> unresolvedQuestions,
            String essenceDraft,
            int analyzedCount,
            String timeRange,
            String source,
            LocalDateTime generatedAt,
            Instant expiresAt) {
    }
}
