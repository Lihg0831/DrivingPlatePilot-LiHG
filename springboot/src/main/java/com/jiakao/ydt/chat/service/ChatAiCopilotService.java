package com.jiakao.ydt.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Objects;

/**
 * IM 智能副驾驶服务协调门面（#8A 专业答复草稿 / #8B 固定业务群重点总结）。
 *
 * <p>保留全部既有公共构造器与公共方法签名，并将事实组装、答复草稿、群聊总结分别委派至
 * {@link ChatCopilotFactBuilder}、{@link ChatReplyDraftService} 与 {@link ChatGroupSummaryService}。</p>
 */
@Service
public class ChatAiCopilotService {

    private final ChatCopilotFactBuilder factBuilder;
    private final ChatReplyDraftService replyDraftService;
    private final ChatGroupSummaryService groupSummaryService;

    @Autowired
    public ChatAiCopilotService(
            ChatCopilotFactBuilder factBuilder,
            ChatReplyDraftService replyDraftService,
            ChatGroupSummaryService groupSummaryService) {
        this.factBuilder = Objects.requireNonNull(factBuilder, "factBuilder");
        this.replyDraftService = Objects.requireNonNull(replyDraftService, "replyDraftService");
        this.groupSummaryService = Objects.requireNonNull(groupSummaryService, "groupSummaryService");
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
                Clock.system(ChatCopilotFactBuilder.SHANGHAI_ZONE));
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
        Clock effectiveClock = clock == null ? Clock.system(ChatCopilotFactBuilder.SHANGHAI_ZONE) : clock;
        this.factBuilder = new ChatCopilotFactBuilder(
                participantMapper,
                messageMapper,
                schoolMapper,
                coachMapper,
                studentMapper,
                appointmentMapper,
                messageService,
                reviewInsightService,
                ragSnippetLookup,
                properties,
                effectiveClock);
        this.replyDraftService = new ChatReplyDraftService(
                conversationMapper,
                conversationService,
                this.factBuilder,
                homeChatModelResolver,
                properties,
                objectMapper,
                effectiveClock);
        this.groupSummaryService = new ChatGroupSummaryService(
                conversationMapper,
                conversationService,
                this.factBuilder,
                homeChatModelResolver,
                properties,
                objectMapper,
                effectiveClock);
    }

    public ChatReplyDraftVO draftReply(
            ChatIdentity actor,
            Long convId,
            @Nullable ChatReplyDraftRequest request) {
        return replyDraftService.draftReply(actor, convId, request);
    }

    public ChatGroupSummaryVO summarizeGroup(
            ChatIdentity actor,
            Long convId,
            @Nullable ChatGroupSummaryRequest request) {
        return groupSummaryService.summarizeGroup(actor, convId, request);
    }

    static boolean violatesReplyGuard(String draft, ChatIdentity actor, String contextMode) {
        return ChatReplyDraftService.violatesReplyGuard(draft, actor, contextMode);
    }

    ChatCopilotFactBuilder getFactBuilder() {
        return factBuilder;
    }
}
