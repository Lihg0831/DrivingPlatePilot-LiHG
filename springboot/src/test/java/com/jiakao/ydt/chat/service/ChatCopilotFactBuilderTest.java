package com.jiakao.ydt.chat.service;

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
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatCopilotFactBuilderTest {

    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private SysSchoolMapper schoolMapper;
    private ChatMessageService messageService;
    private ChatCopilotFactBuilder factBuilder;

    @BeforeEach
    void setUp() {
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        messageService = mock(ChatMessageService.class);
        factBuilder = new ChatCopilotFactBuilder(
                participantMapper, messageMapper, schoolMapper,
                mock(SysCoachMapper.class), mock(SysStudentMapper.class), mock(BizAppointmentMapper.class),
                messageService, mock(ReviewInsightService.class), mock(DocumentRagSnippetLookup.class),
                new ChatAiCopilotProperties(),
                Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void resolveAndValidateQuotedMessageRejectsCrossConvAndIgnoresRecalled() {
        BizChatParticipant self = new BizChatParticipant();
        BizChatMessage foreign = new BizChatMessage();
        foreign.setId(9L);
        foreign.setConversationId(999L);
        when(messageMapper.selectById(9L)).thenReturn(foreign);

        assertThatThrownBy(() -> factBuilder.resolveAndValidateQuotedMessage(10L, self, 9L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        BizChatMessage recalled = new BizChatMessage();
        recalled.setId(10L);
        recalled.setConversationId(10L);
        recalled.setRecalled(1);
        when(messageMapper.selectById(10L)).thenReturn(recalled);
        when(messageService.isMessageVisibleToParticipant(recalled, self)).thenReturn(true);

        assertThat(factBuilder.resolveAndValidateQuotedMessage(10L, self, 10L)).isNull();
    }

    @Test
    void resolveReplyContextModeIsolatesInternalCollabAndSchoolExternal() {
        ChatIdentity schoolActor = ChatIdentity.user(30L, Roles.SCHOOL, 1L, "星辰驾校");
        BizChatConversation group = new BizChatConversation();
        group.setId(1L);
        group.setConvType(ChatConstants.CONV_SCHOOL_COACH_GROUP);

        assertThat(factBuilder.resolveReplyContextMode(schoolActor, group, null))
                .isEqualTo(ChatReplyDraftVO.MODE_INTERNAL_COLLAB);

        BizChatConversation direct = new BizChatConversation();
        direct.setId(2L);
        direct.setConvType(ChatConstants.CONV_DIRECT);
        BizChatParticipant guestPeer = new BizChatParticipant();
        guestPeer.setIdentityType(ParticipantType.GUEST.name());
        guestPeer.setRoleCode(ChatConstants.ROLE_GUEST);

        assertThat(factBuilder.resolveReplyContextMode(schoolActor, direct, guestPeer))
                .isEqualTo(ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL);

        SysSchool sysSchool = new SysSchool();
        sysSchool.setId(1L);
        sysSchool.setName("星辰驾校");
        sysSchool.setPriceC1(new BigDecimal("3580"));
        sysSchool.setContactPhone("13900001111");
        when(schoolMapper.selectById(1L)).thenReturn(sysSchool);

        var bundle = factBuilder.assembleReplyContext(
                schoolActor, direct, guestPeer, ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL,
                List.of(), null, LocalDateTime.now());
        assertThat(bundle.referencedFacts()).contains("C1参考价 3580 元");
        assertThat(bundle.promptFacts()).noneMatch(s -> s.contains("13900001111"));
    }

    @Test
    void loadVisibleGroupMessagesFiltersWaterlineRecalledAndSystemTips() {
        BizChatMessage m1 = msg(1L, "早8点练车", 0, ChatConstants.MSG_TEXT);
        BizChatMessage m2 = msg(2L, "系统提示", 0, ChatConstants.MSG_SYSTEM_TIP);
        BizChatMessage m3 = msg(3L, "已撤回", 1, ChatConstants.MSG_TEXT);
        BizChatMessage m4 = msg(4L, "退群后不可见", 0, ChatConstants.MSG_TEXT);
        when(messageMapper.selectList(any())).thenReturn(List.of(m4, m3, m2, m1));

        List<BizChatMessage> visible = factBuilder.loadVisibleGroupMessages(88L, 0L, 3L, 20);
        assertThat(visible).extracting(BizChatMessage::getId).containsExactly(1L);
    }

    private static BizChatMessage msg(Long id, String content, int recalled, String msgType) {
        BizChatMessage m = new BizChatMessage();
        m.setId(id);
        m.setConversationId(88L);
        m.setContent(content);
        m.setRecalled(recalled);
        m.setMsgType(msgType);
        return m;
    }
}
