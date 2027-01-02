package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * IM 智能副驾驶事实构建器与脱敏工具：引用校验、水位线消息过滤、校内/对外上下文隔离与模型调用支撑。
 */
@Service
public class ChatCopilotFactBuilder {

    private static final Logger log = LoggerFactory.getLogger(ChatCopilotFactBuilder.class);
    static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter RANGE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final List<String> ACTIVE_APPT_STATUSES = List.of("BOOKED", "CHECKED_IN");

    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final ChatMessageService messageService;
    @Nullable private final ReviewInsightService reviewInsightService;
    @Nullable private final DocumentRagSnippetLookup ragSnippetLookup;
    private final ChatAiCopilotProperties properties;
    private final Clock clock;

    @Autowired
    public ChatCopilotFactBuilder(
            BizChatParticipantMapper participantMapper, BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper, SysCoachMapper coachMapper,
            SysStudentMapper studentMapper, BizAppointmentMapper appointmentMapper,
            ChatMessageService messageService,
            ObjectProvider<ReviewInsightService> reviewInsightServiceProvider,
            ObjectProvider<DocumentRagSnippetLookup> ragSnippetLookupProvider,
            ChatAiCopilotProperties properties) {
        this(participantMapper, messageMapper, schoolMapper, coachMapper, studentMapper, appointmentMapper,
                messageService,
                reviewInsightServiceProvider == null ? null : reviewInsightServiceProvider.getIfAvailable(),
                ragSnippetLookupProvider == null ? null : ragSnippetLookupProvider.getIfAvailable(),
                properties, Clock.system(SHANGHAI_ZONE));
    }

    public ChatCopilotFactBuilder(
            BizChatParticipantMapper participantMapper, BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper, SysCoachMapper coachMapper,
            SysStudentMapper studentMapper, BizAppointmentMapper appointmentMapper,
            ChatMessageService messageService,
            @Nullable ReviewInsightService reviewInsightService,
            @Nullable DocumentRagSnippetLookup ragSnippetLookup,
            ChatAiCopilotProperties properties, @Nullable Clock clock) {
        this.participantMapper = Objects.requireNonNull(participantMapper, "participantMapper");
        this.messageMapper = Objects.requireNonNull(messageMapper, "messageMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.messageService = Objects.requireNonNull(messageService, "messageService");
        this.reviewInsightService = reviewInsightService;
        this.ragSnippetLookup = ragSnippetLookup;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    @Nullable
    public BizChatMessage resolveAndValidateQuotedMessage(Long convId, BizChatParticipant self, @Nullable Long replyToMsgId) {
        if (replyToMsgId == null) return null;
        BizChatMessage candidate = messageMapper.selectById(replyToMsgId);
        if (candidate == null || !Objects.equals(candidate.getConversationId(), convId)
                || !messageService.isMessageVisibleToParticipant(candidate, self)) {
            throw new BusinessException(403, "无权引用其他会话或不可见的历史消息");
        }
        return (candidate.getRecalled() != null && candidate.getRecalled() == 1) ? null : candidate;
    }

    public List<BizChatMessage> loadRecentVisibleReplyMessages(Long convId, BizChatParticipant self, int maxMessages) {
        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        return loadVisibleGroupMessages(convId, minExclusive, self.getLeftAtMsgId(), maxMessages);
    }

    public List<BizChatMessage> loadVisibleGroupMessages(
            Long convId, long minExclusive, @Nullable Long maxVisibleInclusive, int safeLimit) {
        LambdaQueryWrapper<BizChatMessage> msgQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getRecalled, 0)
                .ne(BizChatMessage::getMsgType, ChatConstants.MSG_SYSTEM_TIP)
                .gt(BizChatMessage::getId, minExclusive);
        if (maxVisibleInclusive != null) {
            msgQ.le(BizChatMessage::getId, maxVisibleInclusive);
        }
        List<BizChatMessage> rawDesc = safeList(messageMapper.selectList(
                msgQ.orderByDesc(BizChatMessage::getId).last("LIMIT " + safeLimit)));
        List<BizChatMessage> visibleAsc = new ArrayList<>();
        for (BizChatMessage m : rawDesc) {
            if (isValidVisibleContentMessage(m, minExclusive, maxVisibleInclusive)) visibleAsc.add(m);
        }
        Collections.reverse(visibleAsc);
        return visibleAsc;
    }

    public int countVisiblePinnedEssences(Long convId, boolean isLeft, @Nullable Long maxVisibleInclusive) {
        LambdaQueryWrapper<BizChatMessage> q = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getIsPinnedEssence, 1)
                .eq(BizChatMessage::getRecalled, 0);
        if (isLeft && maxVisibleInclusive != null) q.le(BizChatMessage::getId, maxVisibleInclusive);
        Long count = messageMapper.selectCount(q);
        return count == null ? 0 : count.intValue();
    }

    @Nullable
    public BizChatParticipant findDirectPeer(BizChatConversation conv, ChatIdentity actor) {
        if (ChatConstants.isGroupType(conv.getConvType())) return null;
        List<BizChatParticipant> allParts = safeList(participantMapper.selectList(
                new LambdaQueryWrapper<BizChatParticipant>().eq(BizChatParticipant::getConversationId, conv.getId())));
        BizChatParticipant fallbackPeer = null;
        for (BizChatParticipant p : allParts) {
            if (p == null) continue;
            boolean isSelf = actor.type().name().equals(p.getIdentityType())
                    && Objects.equals(actor.participantUserId(), p.getUserId())
                    && Objects.equals(actor.participantGuestSessionId(), p.getGuestSessionId());
            if (!isSelf) {
                if (ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) return p;
                if (fallbackPeer == null) fallbackPeer = p;
            }
        }
        return fallbackPeer;
    }

    public String resolveReplyContextMode(ChatIdentity actor, BizChatConversation conv, @Nullable BizChatParticipant peer) {
        if (ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())) return ChatReplyDraftVO.MODE_INTERNAL_COLLAB;
        if (ChatConstants.CONV_DIRECT.equals(conv.getConvType()) && peer != null) {
            String peerRole = peer.getRoleCode();
            if (Roles.SCHOOL.equals(peerRole) || Roles.COACH.equals(peerRole)) return ChatReplyDraftVO.MODE_INTERNAL_COLLAB;
        }
        return Roles.SCHOOL.equals(actor.roleCode()) ? ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL : ChatReplyDraftVO.MODE_COACH_STUDENT;
    }

    public ReplyContextBundle assembleReplyContext(
            ChatIdentity actor, BizChatConversation conv, @Nullable BizChatParticipant peer,
            String contextMode, List<BizChatMessage> recentAsc, @Nullable BizChatMessage quoted, LocalDateTime now) {
        List<String> facts = new ArrayList<>();
        List<String> promptFacts = new ArrayList<>();
        List<DocumentSnippet> ragSnippets = List.of();
        if (ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL.equals(contextMode)) {
            assembleSchoolExternalFacts(actor, facts, promptFacts);
            ragSnippets = lookupRagForConversation(recentAsc, quoted);
        } else if (ChatReplyDraftVO.MODE_COACH_STUDENT.equals(contextMode)) {
            assembleCoachStudentFacts(actor, conv, peer, now, facts, promptFacts);
            ragSnippets = lookupRagForConversation(recentAsc, quoted);
        } else {
            facts.add("校内工作协同模式");
        }
        List<String> ragEvidence = ragSnippets.stream()
                .map(DocumentSnippet::title).filter(t -> t != null && !t.isBlank()).distinct().toList();
        return new ReplyContextBundle(facts, promptFacts, ragSnippets, ragEvidence);
    }

    private void assembleSchoolExternalFacts(ChatIdentity actor, List<String> facts, List<String> promptFacts) {
        Long schoolId = actor.schoolId();
        SysSchool school = null;
        if (schoolId != null && schoolId > 0) {
            school = schoolMapper.selectById(schoolId);
        } else if (actor.userId() != null) {
            school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, actor.userId()).last("LIMIT 1"));
            if (school != null) schoolId = school.getId();
        }
        if (school != null) {
            String displaySchool = firstNonBlank(cleanText(school.getShortName()), cleanText(school.getName()));
            if (!displaySchool.isEmpty()) promptFacts.add("本校名称：" + displaySchool);
            if (school.getCity() != null && !school.getCity().isBlank()) promptFacts.add("所在城市：" + cleanText(school.getCity()));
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
        if (schoolId != null && schoolId > 0 && reviewInsightService != null) {
            try {
                Map<Long, ReviewInsightVO> batch = reviewInsightService.getPublicBatch("SCHOOL", List.of(schoolId));
                ReviewInsightVO insight = batch == null ? null : batch.get(schoolId);
                if (insight != null && insight.pros() != null && !insight.pros().isEmpty()) {
                    List<String> topPros = insight.pros().stream().filter(Objects::nonNull)
                            .map(InsightTagVO::label).filter(l -> l != null && !l.isBlank())
                            .map(ChatCopilotFactBuilder::cleanText).filter(l -> !l.isEmpty()).limit(2).toList();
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
    }

    private void assembleCoachStudentFacts(
            ChatIdentity actor, BizChatConversation conv, @Nullable BizChatParticipant peer,
            LocalDateTime now, List<String> facts, List<String> promptFacts) {
        SysCoach coach = actor.userId() == null ? null : coachMapper.selectOne(
                new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, actor.userId()).last("LIMIT 1"));
        if (coach == null) return;
        String specialty = cleanAndClamp(coach.getSpecialty(), 60);
        if (!specialty.isEmpty()) {
            promptFacts.add("教练擅长科目：" + specialty);
            facts.add("擅长：" + specialty);
        }
        String intro = cleanAndClamp(coach.getIntro(), 120);
        if (!intro.isEmpty()) promptFacts.add("教练简介：" + intro);
        if (ChatConstants.CONV_DIRECT.equals(conv.getConvType()) && peer != null
                && ParticipantType.USER.name().equals(peer.getIdentityType())
                && Roles.STUDENT.equals(peer.getRoleCode()) && peer.getUserId() != null && coach.getSchoolId() != null) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, peer.getUserId()).last("LIMIT 1"));
            if (st != null && st.getId() != null) {
                boolean isBound = st.getSchoolId() != null && Objects.equals(st.getSchoolId(), coach.getSchoolId())
                        && Objects.equals(st.getCoachId(), coach.getId());
                if (isBound && st.getLearningStage() != null) {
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
                                .orderByAsc(BizAppointment::getAppointmentTime).last("LIMIT 2")));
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

    private List<DocumentSnippet> lookupRagForConversation(List<BizChatMessage> recentAsc, @Nullable BizChatMessage quoted) {
        if (ragSnippetLookup == null) return List.of();
        StringBuilder q = new StringBuilder();
        if (quoted != null && quoted.getContent() != null && !quoted.getContent().isBlank()) {
            q.append(quoted.getContent());
        } else if (!recentAsc.isEmpty()) {
            for (int i = Math.max(0, recentAsc.size() - 2); i < recentAsc.size(); i++) {
                String c = recentAsc.get(i).getContent();
                if (c != null && !c.isBlank()) {
                    if (!q.isEmpty()) q.append(' ');
                    q.append(c);
                }
            }
        }
        String rawQuery = q.toString().trim();
        return rawQuery.isEmpty() ? List.of() : ragSnippetLookup.lookup(rawQuery, null, properties.boundedRagTimeoutMs());
    }

    @Nullable
    static HomeChatModelResolver.ResolvedHomeChatClient resolveHomeChatClient(
            @Nullable HomeChatModelResolver resolver, long timeoutMs) {
        if (resolver == null) return null;
        try {
            HomeChatModelResolver.ResolvedHomeChatClient client = resolver.resolveChatModel(Duration.ofMillis(timeoutMs));
            if (client != null && client.chatModel() != null && client.config() != null) return client;
        } catch (RuntimeException ex) {
            log.warn("chat_copilot_model_resolve_failed errorType={}", ex.getClass().getSimpleName());
        }
        return null;
    }

    static String callModelWithFallbackOptions(
            String roleCode, @Nullable Long userId, @Nullable Long schoolId, long timeoutMs,
            HomeChatModelResolver.ResolvedHomeChatClient client, List<Message> messages,
            @Nullable FinopsModelTierRouter router, @Nullable AgentModelClientCache cache,
            @Nullable FinopsUsageService usageService) {
        ResolvedAgentModelConfig baseCfg = client.config();
        ResolvedAgentModelConfig cfg = router != null
                ? router.resolveForFeature(baseCfg, FinopsFeatureCode.CHAT_COPILOT) : baseCfg;
        boolean routed = cfg != null && baseCfg != null && !Objects.equals(cfg.modelName(), baseCfg.modelName());
        ChatModel chatModel = (routed && cache != null)
                ? cache.getOrCreate(cfg, Duration.ofMillis(timeoutMs)) : client.chatModel();
        boolean dashScopeCompat = cfg.provider() == AgentModelProvider.OPENAI_COMPATIBLE
                && cfg.baseUrl() != null && cfg.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");
        ChatOptions structuredOpts = FactGroundedAuthorOptions.buildStructuredOptions(cfg.provider(), cfg.modelName(), dashScopeCompat);
        Prompt activePrompt = new Prompt(messages, structuredOpts);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = chatModel.call(activePrompt);
        } catch (RuntimeException ex) {
            if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)) {
                activePrompt = new Prompt(messages, FactGroundedAuthorOptions.buildPlainFallbackOptions(cfg.provider(), cfg.modelName()));
                response = chatModel.call(activePrompt);
            } else {
                throw ex;
            }
        }
        if (usageService != null) {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            usageService.recordChatCall(roleCode, userId, schoolId, FinopsFeatureCode.CHAT_COPILOT,
                    null, cfg, baseCfg, FinopsTierLevel.LIGHT.name(), activePrompt, response, null, durationMs);
        }
        return extractText(response);
    }

    static boolean isValidVisibleContentMessage(@Nullable BizChatMessage m, long minExclusive, @Nullable Long maxInclusive) {
        if (m == null || m.getId() == null || m.getId() <= minExclusive) return false;
        if (maxInclusive != null && m.getId() > maxInclusive) return false;
        if (m.getRecalled() != null && m.getRecalled() == 1) return false;
        return !ChatConstants.MSG_SYSTEM_TIP.equals(m.getMsgType());
    }

    static String formatTimeRange(List<BizChatMessage> orderedAsc) {
        if (orderedAsc == null || orderedAsc.isEmpty()) return "";
        LocalDateTime first = null, last = null;
        for (BizChatMessage m : orderedAsc) {
            if (m.getCreateTime() != null) {
                if (first == null) first = m.getCreateTime();
                last = m.getCreateTime();
            }
        }
        return (first == null || last == null) ? "" : RANGE_TIME_FMT.format(first) + " ~ " + RANGE_TIME_FMT.format(last);
    }

    static boolean isAuthoredBy(ChatIdentity actor, BizChatMessage m) {
        if (actor == null || m == null) return false;
        if (actor.isUser()) {
            return ParticipantType.USER.name().equals(m.getSenderIdentityType())
                    && Objects.equals(actor.userId(), m.getSenderUserId());
        }
        return ParticipantType.GUEST.name().equals(m.getSenderIdentityType())
                && Objects.equals(actor.guestSessionId(), m.getSenderGuestSessionId());
    }

    static String roleCn(@Nullable String roleCode) {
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

    static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) return "";
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    static String extractJsonObject(String text) {
        String s = text;
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            if (firstNewline > 0) s = s.substring(firstNewline + 1);
            int fenceEnd = s.lastIndexOf("```");
            if (fenceEnd >= 0) s = s.substring(0, fenceEnd);
            s = s.trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        return (start < 0 || end <= start) ? "" : s.substring(start, end + 1);
    }

    static String cleanText(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return "";
        return RoleAgentSensitiveDataPolicy.readableTableNames(RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
    }

    static String cleanMultilineText(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return "";
        return RoleAgentSensitiveDataPolicy.readableTableNames(RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replace("\r\n", "\n").replace('\r', '\n').replaceAll("\\n{3,}", "\n\n").trim();
    }

    static String cleanAndClamp(@Nullable String raw, int maxLen) {
        return DocumentRagSnippetLookup.safeUtf16Truncate(cleanText(raw), maxLen);
    }

    static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return "";
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    static <T> List<T> safeList(@Nullable List<T> list) {
        return list == null ? List.of() : list;
    }

    public record ReplyContextBundle(
            List<String> referencedFacts,
            List<String> promptFacts,
            List<DocumentSnippet> ragSnippets,
            List<String> ragEvidence) {
    }
}
