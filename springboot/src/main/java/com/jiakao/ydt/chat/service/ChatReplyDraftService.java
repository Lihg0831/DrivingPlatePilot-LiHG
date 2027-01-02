package com.jiakao.ydt.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.ReplyContextBundle;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.SHANGHAI_ZONE;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.callModelWithFallbackOptions;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanAndClamp;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanMultilineText;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.cleanText;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.extractJsonObject;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.isAuthoredBy;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.resolveHomeChatClient;
import static com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.roleCn;

/**
 * #8A 专业答复草稿协作者服务。
 */
@Service
public class ChatReplyDraftService {

    private static final Logger log = LoggerFactory.getLogger(ChatReplyDraftService.class);
    private static final int MAX_DRAFT_CODE_POINTS = 500;
    private static final int MAX_HINT_CHARS = 120;
    private static final int MAX_RECENT_REPLY_MESSAGES = 10;

    private final BizChatConversationMapper conversationMapper;
    private final ChatConversationService conversationService;
    private final ChatCopilotFactBuilder factBuilder;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ChatAiCopilotProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    @Autowired
    public ChatReplyDraftService(
            BizChatConversationMapper conversationMapper,
            ChatConversationService conversationService,
            ChatCopilotFactBuilder factBuilder,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ChatAiCopilotProperties properties,
            ObjectMapper objectMapper) {
        this(
                conversationMapper,
                conversationService,
                factBuilder,
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public ChatReplyDraftService(
            BizChatConversationMapper conversationMapper,
            ChatConversationService conversationService,
            ChatCopilotFactBuilder factBuilder,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ChatAiCopilotProperties properties,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.conversationMapper = Objects.requireNonNull(conversationMapper, "conversationMapper");
        this.conversationService = Objects.requireNonNull(conversationService, "conversationService");
        this.factBuilder = Objects.requireNonNull(factBuilder, "factBuilder");
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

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
        BizChatMessage quoted = factBuilder.resolveAndValidateQuotedMessage(
                convId, self, request == null ? null : request.replyToMsgId());

        List<BizChatMessage> recentAsc = factBuilder.loadRecentVisibleReplyMessages(
                convId, self, MAX_RECENT_REPLY_MESSAGES);
        BizChatParticipant peer = factBuilder.findDirectPeer(conv, actor);
        String contextMode = factBuilder.resolveReplyContextMode(actor, conv, peer);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), clock.getZone());

        ReplyContextBundle contextBundle = factBuilder.assembleReplyContext(
                actor, conv, peer, contextMode, recentAsc, quoted, now);
        String fallbackDraft = buildDeterministicReplyDraft(
                actor, contextMode, tone, recentAsc, quoted, contextBundle);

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

        HomeChatModelResolver.ResolvedHomeChatClient client =
                resolveHomeChatClient(homeChatModelResolver, properties.boundedReplyDraftTimeoutMs());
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
            List<Message> messages = buildReplyDraftMessages(
                    actor, contextMode, tone, safeHint, recentAsc, quoted, contextBundle);
            String raw = callModelWithFallbackOptions(
                    actor.roleCode(), actor.userId(), actor.schoolId(),
                    properties.boundedReplyDraftTimeoutMs(), client, messages,
                    finopsModelTierRouter, finopsClientCache, finopsUsageService);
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

    private List<Message> buildReplyDraftMessages(
            ChatIdentity actor,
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

        boolean isGraduated = bundle.referencedFacts().stream()
                .anyMatch(f -> f.contains("已结业") || f.contains("拿证"));
        StringBuilder sb = new StringBuilder();
        if ("CONCISE".equals(tone)) {
            sb.append("收到。");
        } else if ("WARM".equals(tone)) {
            sb.append(isGraduated ? "祝你开车平安顺心！" : "同学别着急，一步步来稳着练就很好。");
        } else {
            sb.append("同学你好，收到你的消息！");
        }
        if (isGraduated) {
            sb.append("恭喜你已顺利结业，后续日常上路注意安全、保持车距，有问题随时给我发消息。");
        } else if (lower.contains("约车") || lower.contains("练车") || lower.contains("时间") || lower.contains("预约")) {
            sb.append("你可以在「练车预约」页挑选合适时段提交，我会及时确认；上车前建议提前 10 分钟到场地热身。");
        } else if (lower.contains("错题") || lower.contains("科一") || lower.contains("科四") || lower.contains("考试")) {
            sb.append("理论备考建议先把高频错题清零，连续 3 次模拟考稳定 92 分以上再约正式考试更稳妥。");
        } else {
            sb.append("实操练习重点保持半联动慢速、看清点位且转向灯打满 3 秒，下次上车我带你针对性巩固。");
        }
        return TrainingCommentExpandService.clampCodePoints(sb.toString(), MAX_DRAFT_CODE_POINTS);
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
}
