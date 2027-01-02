package com.jiakao.ydt.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatCopilotFactBuilder.ReplyContextBundle;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatReplyDraftServiceTest {

    private BizChatConversationMapper conversationMapper;
    private ChatConversationService conversationService;
    private ChatCopilotFactBuilder factBuilder;
    private ChatAiCopilotProperties properties;
    private ChatReplyDraftService replyDraftService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        conversationService = mock(ChatConversationService.class);
        factBuilder = mock(ChatCopilotFactBuilder.class);
        properties = new ChatAiCopilotProperties();
        properties.setLlmEnabled(false);
        replyDraftService = new ChatReplyDraftService(
                conversationMapper, conversationService, factBuilder,
                (HomeChatModelResolver) null, properties, new ObjectMapper(),
                Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void rejectsNonCoachOrSchoolAndInvalidTone() {
        ChatIdentity student = ChatIdentity.user(40L, Roles.STUDENT, 1L, "张学员");
        assertThatThrownBy(() -> replyDraftService.draftReply(student, 1L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        ChatIdentity coach = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        BizChatParticipant self = new BizChatParticipant();
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        BizChatConversation conv = new BizChatConversation();
        conv.setId(1L);
        conv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationService.requireParticipant(coach, 1L)).thenReturn(self);
        when(conversationMapper.selectById(1L)).thenReturn(conv);

        assertThatThrownBy(() -> replyDraftService.draftReply(coach, 1L, new ChatReplyDraftRequest(null, "INVALID_TONE", null)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void generatesDeterministicFallbackDraftAndEnforcesReplyGuard() {
        ChatIdentity coach = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        BizChatParticipant self = new BizChatParticipant();
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        BizChatConversation conv = new BizChatConversation();
        conv.setId(2L);
        conv.setStatus(ChatConstants.STATUS_ACTIVE);

        when(conversationService.requireParticipant(coach, 2L)).thenReturn(self);
        when(conversationMapper.selectById(2L)).thenReturn(conv);
        when(factBuilder.loadRecentVisibleReplyMessages(eq(2L), eq(self), anyInt())).thenReturn(List.of());
        when(factBuilder.resolveReplyContextMode(eq(coach), eq(conv), any())).thenReturn(ChatReplyDraftVO.MODE_COACH_STUDENT);
        when(factBuilder.assembleReplyContext(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new ReplyContextBundle(List.of("擅长：科二"), List.of(), List.of(), List.of()));

        ChatReplyDraftVO vo = replyDraftService.draftReply(coach, 2L, new ChatReplyDraftRequest(null, "EMPATHETIC", "关注半联动"));
        assertThat(vo.tone()).isEqualTo("WARM");
        assertThat(vo.source()).isEqualTo(ChatReplyDraftVO.SOURCE_FALLBACK);
        assertThat(vo.draftText()).contains("半联动");

        assertThat(ChatReplyDraftService.violatesReplyGuard("李教练您好，请问...", coach, ChatReplyDraftVO.MODE_COACH_STUDENT)).isTrue();
        assertThat(ChatReplyDraftService.violatesReplyGuard("欢迎咨询报名，C1参考价3680元", coach, ChatReplyDraftVO.MODE_INTERNAL_COLLAB)).isTrue();
        assertThat(ChatReplyDraftService.violatesReplyGuard("收到，周六早上八点准时练车。", coach, ChatReplyDraftVO.MODE_INTERNAL_COLLAB)).isFalse();
    }
}
