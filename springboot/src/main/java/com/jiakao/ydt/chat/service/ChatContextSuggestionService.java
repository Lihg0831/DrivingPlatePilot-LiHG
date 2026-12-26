package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.dto.ChatSuggestionsVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * 双视角 + 引用感知上下文推荐引擎：
 * 0 LLM 冷启动 + 规则优先/异步轻量 LLM（3s 硬超时、0 重试、PII 严格脱敏、确定性兜底）。
 */
@Slf4j
@Service
public class ChatContextSuggestionService {

    private static final long LLM_TIMEOUT_MS = 3_000L;
    private static final int MIN_SUGGESTION_CHARS = 4;
    private static final int MAX_SUGGESTION_CHARS = 34;
    private static final Pattern LEADING_MARKER = Pattern.compile("^(?:\\d+[.、)）\\s]+|[-•*·\\s]+)");
    private static final Pattern FORBIDDEN_SENSITIVE = Pattern.compile(
            "(?i)(?:\\b(?:select|drop|insert|update|delete)\\s|api[_-]?key|sk-[a-z0-9_-]+|\\bjwt\\b|\\btoken\\b|密码|身份证|1[3-9]\\d{9})");

    private final BizChatConversationMapper conversationMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final ChatConversationService conversationService;
    private final ChatMessageService messageService;
    private final HomeChatModelResolver modelResolver;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    @Autowired
    public ChatContextSuggestionService(
            BizChatConversationMapper conversationMapper,
            BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            ObjectProvider<HomeChatModelResolver> modelResolverProvider,
            ObjectMapper objectMapper) {
        this(conversationMapper, messageMapper, schoolMapper, coachMapper,
                conversationService, messageService,
                modelResolverProvider == null ? null : modelResolverProvider.getIfAvailable(),
                objectMapper);
    }

    public ChatContextSuggestionService(
            BizChatConversationMapper conversationMapper,
            BizChatMessageMapper messageMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            HomeChatModelResolver modelResolver,
            ObjectMapper objectMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.modelResolver = modelResolver;
        this.objectMapper = objectMapper;
        AtomicInteger seq = new AtomicInteger(1);
        this.executor = new ThreadPoolExecutor(
                4, 8, 60L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64),
                r -> {
                    Thread t = new Thread(r, "chat-suggestions-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        executor.shutdownNow();
    }

    public ChatSuggestionsVO suggest(ChatIdentity actor, Long convId, Long replyToMsgId) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        if (!ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())
                || !ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())) {
            throw new BusinessException(403, "当前会话处于只读或已归档状态，不可生成对话建议");
        }
        String perspective = resolvePerspective(actor, conv);

        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        LambdaQueryWrapper<BizChatMessage> recentQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getRecalled, 0)
                .ne(BizChatMessage::getMsgType, ChatConstants.MSG_SYSTEM_TIP)
                .gt(BizChatMessage::getId, minExclusive);
        if (self.getLeftAtMsgId() != null) {
            recentQ.le(BizChatMessage::getId, self.getLeftAtMsgId());
        }
        List<BizChatMessage> recentDesc = messageMapper.selectList(recentQ
                .orderByDesc(BizChatMessage::getId)
                .last("LIMIT 6"));

        BizChatMessage quoted = null;
        if (replyToMsgId != null) {
            BizChatMessage candidate = messageMapper.selectById(replyToMsgId);
            if (candidate != null
                    && Objects.equals(candidate.getConversationId(), convId)
                    && (candidate.getRecalled() == null || candidate.getRecalled() == 0)
                    && messageService.isMessageVisibleToParticipant(candidate, self)) {
                quoted = candidate;
            }
        }

        if ((recentDesc == null || recentDesc.isEmpty()) && quoted == null) {
            return new ChatSuggestionsVO(perspective, "COLD_START", coldStartSuggestions(actor, conv, perspective));
        }

        List<BizChatMessage> recentAsc = new ArrayList<>(recentDesc == null ? List.of() : recentDesc);
        Collections.reverse(recentAsc);

        // Try bounded LLM suggestion first; silently fall back to deterministic rule suggestions on any issue
        List<String> llmResult = tryLlmSuggestions(actor, conv, perspective, recentAsc, quoted);
        if (llmResult.size() >= 3) {
            return new ChatSuggestionsVO(perspective, "LLM", llmResult.subList(0, 3));
        }
        return new ChatSuggestionsVO(perspective, "RULE", ruleSuggestions(actor, conv, perspective, recentAsc, quoted));
    }

    private List<String> tryLlmSuggestions(
            ChatIdentity actor,
            BizChatConversation conv,
            String perspective,
            List<BizChatMessage> recentAsc,
            BizChatMessage quoted) {
        if (modelResolver == null) {
            return List.of();
        }
        Future<List<String>> future = null;
        try {
            String systemPrompt = buildSystemPrompt(actor, conv, perspective);
            String userPrompt = buildUserPrompt(recentAsc, quoted);
            future = executor.submit(() -> {
                HomeChatModelResolver.ResolvedHomeChatClient client =
                        modelResolver.resolveChatModel(Duration.ofMillis(LLM_TIMEOUT_MS));
                if (client == null || client.chatModel() == null) {
                    return List.of();
                }
                ChatResponse resp = client.chatModel().call(new Prompt(List.of(
                        new SystemMessage(systemPrompt),
                        new UserMessage(userPrompt))));
                if (resp == null || resp.getResult() == null || resp.getResult().getOutput() == null) {
                    return List.of();
                }
                return parseSuggestions(resp.getResult().getOutput().getText());
            });
            return future.get(LLM_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            if (future != null) {
                future.cancel(true);
            }
            log.debug("chat_suggestions_llm_fallback convId={} reason={}", conv.getId(), ex.getClass().getSimpleName());
            return List.of();
        }
    }

    private String buildSystemPrompt(ChatIdentity actor, BizChatConversation conv, String perspective) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是驾考一点通聊天助手。请严格输出一个合法 JSON 字符串数组，包含恰好 3 条中文自然口语短句（每条 6-28 字），不要任何额外解释或 Markdown。");
        sb.append("严禁包含手机号、微信号、身份证号、虚假优惠或未查实承诺。");
        if ("ASKER".equals(perspective)) {
            sb.append("当前用户是提问方（").append(actor.isGuest() ? "未登录游客" : "学员").append("），请站在提问方视角推荐 3 条下一步最自然的追问或回应。");
        } else if ("RESPONDER".equals(perspective)) {
            sb.append("当前用户是接待/带教方（").append(Roles.SCHOOL.equals(actor.roleCode()) ? "驾校工作人员" : "驾校教练")
                    .append("），请站在专业热情的回复视角草拟 3 条可直接点击发送的回复短句。");
            if (Roles.SCHOOL.equals(actor.roleCode()) && conv.getSchoolId() != null) {
                SysSchool school = schoolMapper.selectById(conv.getSchoolId());
                if (school != null) {
                    sb.append("本校公开参考信息：简称=").append(ChatPermissionService.schoolShortName(school));
                    if (school.getPriceC1() != null) sb.append("，C1参考价=").append(school.getPriceC1().stripTrailingZeros().toPlainString()).append("元");
                    if (school.getPriceC2() != null) sb.append("，C2参考价=").append(school.getPriceC2().stripTrailingZeros().toPlainString()).append("元");
                    if (school.getWorkHours() != null && !school.getWorkHours().isBlank()) sb.append("，营业时间=").append(school.getWorkHours());
                    sb.append("。仅可引用以上公开信息，不得编造未列出的价格。");
                }
            } else if (Roles.COACH.equals(actor.roleCode()) && actor.userId() != null) {
                SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, actor.userId()));
                if (coach != null && coach.getSpecialty() != null && !coach.getSpecialty().isBlank()) {
                    sb.append("教练擅长科目：").append(coach.getSpecialty()).append("。");
                }
            }
        } else {
            sb.append("当前处于固定业务群聊，请给出 3 条简洁礼貌的群内回应或跟进短句。");
        }
        return sb.toString();
    }

    private String buildUserPrompt(List<BizChatMessage> recentAsc, BizChatMessage quoted) {
        StringBuilder sb = new StringBuilder("最近对话记录（已脱敏）：\n");
        for (BizChatMessage m : recentAsc) {
            String safeText = redact(m.getContent());
            if (safeText.isBlank()) continue;
            sb.append("- [").append(m.getSenderRole()).append("] ")
                    .append(ChatMessageService.truncateCodePoints(safeText, 120)).append("\n");
        }
        if (quoted != null) {
            String safeQuoted = redact(quoted.getContent());
            sb.append("\n用户正在【引用】以下这条消息，请重点针对这条被引用消息生成 3 条贴合语境的追问或回复：\n")
                    .append("引用内容：").append(ChatMessageService.truncateCodePoints(safeQuoted, 120)).append("\n");
        }
        return sb.toString();
    }

    private List<String> parseSuggestions(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String trimmed = raw.trim();
        int start = trimmed.indexOf('[');
        int end = trimmed.lastIndexOf(']');
        Set<String> cleaned = new LinkedHashSet<>();
        if (start >= 0 && end > start) {
            try {
                JsonNode node = objectMapper.readTree(trimmed.substring(start, end + 1));
                if (node.isArray()) {
                    for (JsonNode item : node) {
                        addIfSafe(cleaned, item.asText(""));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (cleaned.isEmpty()) {
            for (String line : trimmed.split("\\R")) {
                addIfSafe(cleaned, line);
            }
        }
        return new ArrayList<>(cleaned);
    }

    private void addIfSafe(Set<String> target, String candidate) {
        if (candidate == null) return;
        String s = LEADING_MARKER.matcher(candidate.trim()).replaceFirst("").replaceAll("^[\"“”']+|[\"“”']+$", "").trim();
        int len = s.codePointCount(0, s.length());
        if (len < MIN_SUGGESTION_CHARS || len > MAX_SUGGESTION_CHARS) {
            return;
        }
        if (FORBIDDEN_SENSITIVE.matcher(s).find()) {
            return;
        }
        target.add(s);
    }

    private List<String> coldStartSuggestions(ChatIdentity actor, BizChatConversation conv, String perspective) {
        if (ChatConstants.CONV_GUEST_INQUIRY.equals(conv.getConvType())) {
            if (Roles.SCHOOL.equals(actor.roleCode())) {
                return List.of(
                        "您好！请问您想了解 C1 还是 C2 班型呢？",
                        "欢迎咨询，我们支持周末及工作日灵活约车。",
                        "可以给您发送本校快捷报名卡，线上预约非常方便。");
            }
            return List.of(
                    "请问 C1 和 C2 学费都包含考试费和模拟费吗？",
                    "平时周末和晚上可以灵活预约练车吗？",
                    "从报名到拿证一般最快需要多久？",
                    "可以先预约去驾校场地实地看一下吗？");
        }
        if (ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType())) {
            if (Roles.COACH.equals(actor.roleCode())) {
                return List.of(
                        "大家本周想约科二/科三练车的，尽快在约车页提交时段。",
                        "近期模拟考稳定 90 分以上的同学可以准备约正式考了。",
                        "练车遇到压线或点位问题可以直接在群里发错题或提问。");
            }
            return List.of(
                    "教练好，请问本周还有哪些练车时段可约？",
                    "收到教练通知，我先按群精华要点复习一下。",
                    "请问考前模拟一般提前几天预约比较合适？");
        }
        if (ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())) {
            return List.of(
                    "各位教练本周排班如有调休需求请提前在群里同步。",
                    "近期科二/科三报考名单已更新，请核对名下学员状态。",
                    "有新增招生咨询需要安排试学的我会在群里同步。");
        }
        if ("RESPONDER".equals(perspective)) {
            return List.of(
                    "你好，请问具体哪天方便来练车？",
                    "这道题/这个点位下次练车我重点带你巩固一下。",
                    "收到，我在系统里帮你核对一下最新进度。");
        }
        return List.of(
                "教练，我这周想约科二练车，您哪天有空？",
                "倒车入库和侧方停车总怕压线，下次能重点练一下吗？",
                "请问我现在的进度大概什么时候可以约正式考试？");
    }

    private List<String> ruleSuggestions(
            ChatIdentity actor,
            BizChatConversation conv,
            String perspective,
            List<BizChatMessage> recentAsc,
            BizChatMessage quoted) {
        String focusText = quoted != null && quoted.getContent() != null
                ? quoted.getContent()
                : (recentAsc.isEmpty() ? "" : String.valueOf(recentAsc.get(recentAsc.size() - 1).getContent()));
        String lower = focusText.toLowerCase();

        if (lower.contains("价格") || lower.contains("学费") || lower.contains("费用") || lower.contains("元") || lower.contains("班型")) {
            if ("RESPONDER".equals(perspective)) {
                return List.of(
                        "费用明细透明无隐形消费，支持按阶段预约练车。",
                        "您可以先看下本校公开班型报价，确定后我发您报名卡。",
                        "不同班型练车时段略有区别，您平时周末方便还是工作日方便？");
            }
            return List.of(
                    "请问这个费用包含考试费、补考费和模拟费吗？",
                    "C1 手动挡和 C2 自动挡的收费差多少？",
                    "支持分阶段付款吗，报名后多久能安排科一？");
        }
        if (lower.contains("约车") || lower.contains("练车") || lower.contains("时间") || lower.contains("排班") || lower.contains("预约")) {
            if ("RESPONDER".equals(perspective)) {
                return List.of(
                        "好的，你可以在「练车预约」页选好时段提交，我这边及时确认。",
                        "周六上午还有空档，建议提前 15 分钟到场地热身。",
                        "如需改期直接提前在系统取消重约即可，不影响学时。");
            }
            return List.of(
                    "好的，我马上去「练车预约」提交这个时段。",
                    "请问周六上午和周日下午哪个时段人少一点？",
                    "这次练车需要提前准备什么或重点复习哪项？");
        }
        if (lower.contains("错题") || lower.contains("科一") || lower.contains("科四") || lower.contains("模拟") || lower.contains("考试")) {
            if ("RESPONDER".equals(perspective)) {
                return List.of(
                        "这类题抓住关键词和优先通行原则，多刷两遍错题本就稳了。",
                        "建议连续三次模拟考稳定 92 分以上再约正式考试。",
                        "还有不理解的错题可以直接从错题本发卡片给我看。");
            }
            return List.of(
                    "明白了，我先把错题本里高频错题再巩固两遍。",
                    "我现在模拟考大概 90 分左右，可以约正式考试了吗？",
                    "科二/科三考前模拟一般提前多久去考场看线？");
        }
        return coldStartSuggestions(actor, conv, perspective).subList(0, 3);
    }

    private String resolvePerspective(ChatIdentity actor, BizChatConversation conv) {
        if (ChatConstants.isGroupType(conv.getConvType())) {
            return "GROUP";
        }
        if (actor.isGuest() || Roles.STUDENT.equals(actor.roleCode())) {
            return "ASKER";
        }
        return "RESPONDER";
    }

    private static String redact(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(raw);
    }
}
