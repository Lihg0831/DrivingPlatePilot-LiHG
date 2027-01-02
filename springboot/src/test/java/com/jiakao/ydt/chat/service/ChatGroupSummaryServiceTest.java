package com.jiakao.ydt.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatGroupSummaryServiceTest {

    private BizChatConversationMapper conversationMapper;
    private ChatConversationService conversationService;
    private ChatCopilotFactBuilder factBuilder;
    private ChatAiCopilotProperties properties;
    private ChatGroupSummaryService groupSummaryService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        conversationService = mock(ChatConversationService.class);
        factBuilder = mock(ChatCopilotFactBuilder.class);
        properties = new ChatAiCopilotProperties();
        properties.setLlmEnabled(false);
        groupSummaryService = new ChatGroupSummaryService(
                conversationMapper, conversationService, factBuilder,
                (HomeChatModelResolver) null, properties, new ObjectMapper(),
                Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void rejectsUnauthenticatedOrDirectConversation() {
        assertThatThrownBy(() -> groupSummaryService.summarizeGroup(null, 1L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(401);

        ChatIdentity student = ChatIdentity.user(40L, Roles.STUDENT, 1L, "张学员");
        BizChatParticipant self = new BizChatParticipant();
        BizChatConversation direct = new BizChatConversation();
        direct.setId(5L);
        direct.setConvType(ChatConstants.CONV_DIRECT);
        when(conversationService.requireParticipant(student, 5L)).thenReturn(self);
        when(conversationMapper.selectById(5L)).thenReturn(direct);

        assertThatThrownBy(() -> groupSummaryService.summarizeGroup(student, 5L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void returnsInsufficientWhenFewerThanThreeMessagesAndExtractsDeterministicActions() {
        ChatIdentity coach = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        BizChatParticipant owner = new BizChatParticipant();
        owner.setMemberRole(ChatConstants.MEMBER_ROLE_OWNER);
        owner.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        owner.setJoinedAtMsgId(0L);
        BizChatConversation group = new BizChatConversation();
        group.setId(88L);
        group.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        group.setStatus(ChatConstants.STATUS_ACTIVE);

        when(conversationService.requireParticipant(coach, 88L)).thenReturn(owner);
        when(conversationMapper.selectById(88L)).thenReturn(group);
        when(factBuilder.countVisiblePinnedEssences(eq(88L), eq(false), any())).thenReturn(1);
        when(factBuilder.loadVisibleGroupMessages(eq(88L), anyLong(), any(), anyInt())).thenReturn(List.of(msg(1L, "早8点集合")));

        ChatGroupSummaryVO insufficient = groupSummaryService.summarizeGroup(coach, 88L, null);
        assertThat(insufficient.status()).isEqualTo(ChatGroupSummaryVO.STATUS_INSUFFICIENT_MESSAGES);

        when(factBuilder.loadVisibleGroupMessages(eq(88L), anyLong(), any(), anyInt())).thenReturn(List.of(
                msg(1L, "请大家周六早八点到场"),
                msg(2L, "请问需要带身份证吗？"),
                msg(3L, "周六模拟考正常进行")));
        ChatGroupSummaryVO ready = groupSummaryService.summarizeGroup(coach, 88L, new ChatGroupSummaryRequest(30, false));
        assertThat(ready.status()).isEqualTo(ChatGroupSummaryVO.STATUS_READY);
        assertThat(ready.source()).isEqualTo(ChatGroupSummaryVO.SOURCE_FALLBACK);
        assertThat(ready.actionItems()).anyMatch(s -> s.contains("周六早八点"));
        assertThat(ready.unresolvedQuestions()).anyMatch(s -> s.contains("身份证"));
        assertThat(ready.canPinEssence()).isTrue();
    }

    private static BizChatMessage msg(Long id, String content) {
        BizChatMessage m = new BizChatMessage();
        m.setId(id);
        m.setConversationId(88L);
        m.setSenderNameSnapshot("李教练");
        m.setSenderRole(Roles.COACH);
        m.setContent(content);
        m.setMsgType(ChatConstants.MSG_TEXT);
        m.setRecalled(0);
        m.setCreateTime(LocalDateTime.of(2027, 1, 2, 9, id.intValue()));
        return m;
    }
}
