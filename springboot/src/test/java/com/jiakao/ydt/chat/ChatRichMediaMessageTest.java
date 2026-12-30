package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageReactionMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatBusinessCardBuilder;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatForwardPolicy;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.moderation.ContentModerationService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ChatRichMediaMessageTest {

    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private BizChatMessageReactionMapper reactionMapper;
    private SysUserMapper userMapper;
    private ChatConversationService conversationService;
    private ChatPermissionService permissionService;
    private ChatGuestSessionService guestSessionService;
    private ChatForwardPolicy forwardPolicy;
    private ChatRealtimeBroadcaster broadcaster;
    private ObjectMapper objectMapper;
    private MediaStorageService mediaStorageService;
    private ChatMessageService messageService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        reactionMapper = mock(BizChatMessageReactionMapper.class);
        userMapper = mock(SysUserMapper.class);
        conversationService = mock(ChatConversationService.class);
        permissionService = mock(ChatPermissionService.class);
        guestSessionService = mock(ChatGuestSessionService.class);
        forwardPolicy = new ChatForwardPolicy(
                permissionService, mock(SysCoachMapper.class), mock(SysSchoolMapper.class), participantMapper);
        broadcaster = mock(ChatRealtimeBroadcaster.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        mediaStorageService = mock(MediaStorageService.class);
        messageService = new ChatMessageService(
                conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper, (ChatBusinessCardBuilder) null,
                (BizAppointmentMapper) null, (ContentModerationService) null, mediaStorageService);
    }

    @Test
    void rejectsImageWithClientArbitraryUrlAndMissingOrForeignFileId() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);

        SendMessageRequest externalUrlOnly = new SendMessageRequest(
                "cid-ext-1", ChatConstants.MSG_IMAGE, null,
                Map.of("url", "https://evil.example/fake.png"), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, externalUrlOnly, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);
        verify(messageMapper, never()).insert(any(BizChatMessage.class));

        when(mediaStorageService.verifyChatMediaBeforeSend(stu, 999L, MediaFileValidator.CATEGORY_IMAGE))
                .thenThrow(new BusinessException(403, "无权发送他人上传的媒体文件"));
        SendMessageRequest foreignFile = new SendMessageRequest(
                "cid-foreign-1", ChatConstants.MSG_IMAGE, null,
                Map.of("fileId", 999L, "url", "https://evil.example/hijack.png"), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, foreignFile, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
        verify(messageMapper, never()).insert(any(BizChatMessage.class));
        verify(mediaStorageService, never()).bindChatMediaToMessage(any(), any());
    }

    @Test
    void sendValidImageVerifiesBeforeInsertBindsBeforeConvUpdateAndBroadcastAndHydratesSignedUrl() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        BizChatParticipant coach = userPart(100L, 20L, Roles.COACH);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);
        when(participantMapper.selectList(any())).thenReturn(List.of(self, coach));
        when(reactionMapper.selectList(any())).thenReturn(List.of());

        SysMediaFile pendingImg = mediaFile(701L, "image/png", 20480L, null, 800, 600, MediaStorageService.BIND_PENDING);
        when(mediaStorageService.verifyChatMediaBeforeSend(stu, 701L, MediaFileValidator.CATEGORY_IMAGE))
                .thenReturn(pendingImg);
        when(mediaStorageService.buildSignedChatMediaUrl(701L, 801L))
                .thenReturn("/api/files/private/701?exp=999999&sig=abc&msgId=801");
        doAnswer(inv -> {
            ((BizChatMessage) inv.getArgument(0)).setId(801L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));

        SendMessageRequest req = new SendMessageRequest(
                "cid-img-1", ChatConstants.MSG_IMAGE, "client-fake-text",
                Map.of("fileId", 701L, "url", "https://evil.example/ignored.png"), null, null, false);

        ChatMessageVO vo = messageService.sendMessage(stu, 100L, req, "127.0.0.1");

        InOrder inOrder = inOrder(mediaStorageService, messageMapper, conversationMapper, broadcaster);
        inOrder.verify(mediaStorageService).verifyChatMediaBeforeSend(stu, 701L, MediaFileValidator.CATEGORY_IMAGE);
        inOrder.verify(messageMapper).insert(any(BizChatMessage.class));
        inOrder.verify(mediaStorageService).bindChatMediaToMessage(701L, 801L);
        inOrder.verify(conversationMapper).updateById(conv);
        inOrder.verify(broadcaster, atLeastOnce()).sendToIdentity(anyString(), any());

        ArgumentCaptor<BizChatMessage> msgCaptor = ArgumentCaptor.forClass(BizChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getContent()).isEqualTo("[图片]");
        assertThat(msgCaptor.getValue().getPayloadJson()).contains("\"fileId\":701");
        assertThat(msgCaptor.getValue().getPayloadJson()).contains("\"mimeType\":\"image/png\"");
        assertThat(msgCaptor.getValue().getPayloadJson()).doesNotContain("\"url\"");
        assertThat(msgCaptor.getValue().getPayloadJson()).doesNotContain("evil.example");

        assertThat(vo.id()).isEqualTo(801L);
        assertThat(vo.msgType()).isEqualTo(ChatConstants.MSG_IMAGE);
        assertThat(vo.content()).isEqualTo("[图片]");
        assertThat(vo.payload()).containsEntry("fileId", 701);
        assertThat(vo.payload()).containsEntry("mimeType", "image/png");
        assertThat(vo.payload()).containsEntry("url", "/api/files/private/701?exp=999999&sig=abc&msgId=801");
    }

    @Test
    void bindFailureAfterInsertAbortsBeforeConvUpdateAndBroadcast() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);

        SysMediaFile pendingImg = mediaFile(701L, "image/png", 20480L, null, 800, 600, MediaStorageService.BIND_PENDING);
        when(mediaStorageService.verifyChatMediaBeforeSend(stu, 701L, MediaFileValidator.CATEGORY_IMAGE))
                .thenReturn(pendingImg);
        doAnswer(inv -> {
            ((BizChatMessage) inv.getArgument(0)).setId(802L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));
        doThrow(new BusinessException(400, "媒体文件已被其他消息使用或已过期"))
                .when(mediaStorageService).bindChatMediaToMessage(701L, 802L);

        SendMessageRequest req = new SendMessageRequest(
                "cid-img-race", ChatConstants.MSG_IMAGE, null, Map.of("fileId", 701L), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, req, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        verify(conversationMapper, never()).updateById(any());
        verifyNoInteractions(broadcaster);
    }

    @Test
    void boundFileIdSupportsSameClientMsgIdIdempotencyAndRejectsCrossMessageReuse() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);
        when(participantMapper.selectList(any())).thenReturn(List.of(self));
        when(reactionMapper.selectList(any())).thenReturn(List.of());

        SysMediaFile boundImg = mediaFile(705L, "image/jpeg", 5000L, null, null, null, MediaStorageService.BIND_BOUND);
        when(mediaStorageService.verifyChatMediaBeforeSend(stu, 705L, MediaFileValidator.CATEGORY_IMAGE))
                .thenReturn(boundImg);
        when(mediaStorageService.buildSignedChatMediaUrl(705L, 888L))
                .thenReturn("/api/files/private/705?exp=1&sig=s&msgId=888");

        BizChatMessage existing = new BizChatMessage();
        existing.setId(888L);
        existing.setConversationId(100L);
        existing.setClientMsgId("same-cid-1");
        existing.setSenderIdentityType(ParticipantType.USER.name());
        existing.setSenderUserId(10L);
        existing.setSenderRole(Roles.STUDENT);
        existing.setSenderNameSnapshot("学员甲");
        existing.setMsgType(ChatConstants.MSG_IMAGE);
        existing.setContent("[图片]");
        existing.setPayloadJson("{\"fileId\":705,\"mimeType\":\"image/jpeg\",\"sizeBytes\":5000}");
        existing.setRecalled(0);
        existing.setIsPinnedEssence(0);
        existing.setCreateTime(LocalDateTime.now());
        when(messageMapper.selectOne(any())).thenReturn(existing);

        SendMessageRequest retryReq = new SendMessageRequest(
                "same-cid-1", ChatConstants.MSG_IMAGE, null, Map.of("fileId", 705L), null, null, false);
        ChatMessageVO idempotentVo = messageService.sendMessage(stu, 100L, retryReq, "127.0.0.1");
        assertThat(idempotentVo.id()).isEqualTo(888L);
        assertThat(idempotentVo.payload()).containsEntry("url", "/api/files/private/705?exp=1&sig=s&msgId=888");
        verify(messageMapper, never()).insert(any(BizChatMessage.class));
        verify(mediaStorageService, never()).bindChatMediaToMessage(any(), any());

        // Different clientMsgId trying to reuse BOUND fileId -> 400
        when(messageMapper.selectOne(any())).thenReturn(null);
        SendMessageRequest reuseReq = new SendMessageRequest(
                "different-cid-2", ChatConstants.MSG_IMAGE, null, Map.of("fileId", 705L), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, reuseReq, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);
        verify(messageMapper, never()).insert(any(BizChatMessage.class));
    }

    @Test
    void sendAudioSucceedsForLoggedInUserAndRejectsGuestAndOver60Seconds() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);
        when(participantMapper.selectList(any())).thenReturn(List.of(self));
        when(reactionMapper.selectList(any())).thenReturn(List.of());

        SysMediaFile pendingAudio = mediaFile(710L, "audio/webm", 16000L, 15, null, null, MediaStorageService.BIND_PENDING);
        when(mediaStorageService.verifyChatMediaBeforeSend(stu, 710L, MediaFileValidator.CATEGORY_AUDIO))
                .thenReturn(pendingAudio);
        when(mediaStorageService.buildSignedChatMediaUrl(710L, 901L))
                .thenReturn("/api/files/private/710?exp=2&sig=au&msgId=901");
        doAnswer(inv -> {
            ((BizChatMessage) inv.getArgument(0)).setId(901L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));

        SendMessageRequest audioReq = new SendMessageRequest(
                "cid-audio-1", ChatConstants.MSG_AUDIO, null,
                Map.of("fileId", 710L, "durationSec", 15), null, null, false);
        ChatMessageVO vo = messageService.sendMessage(stu, 100L, audioReq, "127.0.0.1");
        assertThat(vo.msgType()).isEqualTo(ChatConstants.MSG_AUDIO);
        assertThat(vo.content()).isEqualTo("[语音 15\"]");
        assertThat(vo.payload()).containsEntry("durationSec", 15);
        assertThat(vo.payload()).containsEntry("url", "/api/files/private/710?exp=2&sig=au&msgId=901");
        verify(mediaStorageService).bindChatMediaToMessage(710L, 901L);

        // Duration > 60 rejected 400
        SendMessageRequest tooLongReq = new SendMessageRequest(
                "cid-audio-long", ChatConstants.MSG_AUDIO, null,
                Map.of("fileId", 711L, "durationSec", 65), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, tooLongReq, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Guest rejected 403
        ChatIdentity guest = ChatIdentity.guest(88L, "访客#1234");
        BizChatParticipant guestPart = new BizChatParticipant();
        guestPart.setConversationId(100L);
        guestPart.setIdentityType(ParticipantType.GUEST.name());
        guestPart.setGuestSessionId(88L);
        guestPart.setRoleCode(ChatConstants.ROLE_GUEST);
        guestPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        when(conversationService.requireParticipant(guest, 100L)).thenReturn(guestPart);
        when(mediaStorageService.verifyChatMediaBeforeSend(guest, 712L, MediaFileValidator.CATEGORY_AUDIO))
                .thenThrow(new BusinessException(403, "游客暂不支持发送语音消息"));

        SendMessageRequest guestAudioReq = new SendMessageRequest(
                "cid-guest-audio", ChatConstants.MSG_AUDIO, null,
                Map.of("fileId", 712L, "durationSec", 5), null, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(guest, 100L, guestAudioReq, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void forwardAllowsImageWithFreshSignedUrlWithoutUploaderCheckAndRejectsAudio() {
        ChatIdentity student = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation srcConv = directConv(100L);
        BizChatConversation dstConv = directConv(200L);
        BizChatParticipant srcSelf = userPart(100L, 10L, Roles.STUDENT);
        BizChatParticipant dstSelf = userPart(200L, 10L, Roles.STUDENT);
        BizChatParticipant dstPeer = userPart(200L, 30L, Roles.COACH);

        // Original image uploaded by coach (userId=20), forwarded by student (userId=10)
        BizChatMessage srcImg = new BizChatMessage();
        srcImg.setId(500L);
        srcImg.setConversationId(100L);
        srcImg.setSenderIdentityType(ParticipantType.USER.name());
        srcImg.setSenderUserId(20L);
        srcImg.setMsgType(ChatConstants.MSG_IMAGE);
        srcImg.setContent("[图片]");
        srcImg.setPayloadJson("{\"fileId\":701,\"mimeType\":\"image/png\",\"sizeBytes\":20480,\"width\":800,\"height\":600}");
        srcImg.setRecalled(0);

        when(messageMapper.selectById(500L)).thenReturn(srcImg);
        when(conversationMapper.selectById(200L)).thenReturn(dstConv);
        when(conversationService.requireParticipant(student, 100L)).thenReturn(srcSelf);
        when(conversationService.requireParticipant(student, 200L)).thenReturn(dstSelf);
        when(participantMapper.selectList(any())).thenReturn(List.of(dstSelf, dstPeer));
        when(reactionMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            ((BizChatMessage) inv.getArgument(0)).setId(950L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));
        when(mediaStorageService.buildSignedChatMediaUrl(701L, 950L))
                .thenReturn("/api/files/private/701?exp=9&sig=fwd&msgId=950");

        List<ChatMessageVO> forwarded = messageService.forwardMessage(student, 500L, List.of(200L), "127.0.0.1");
        assertThat(forwarded).hasSize(1);
        assertThat(forwarded.get(0).id()).isEqualTo(950L);
        assertThat(forwarded.get(0).msgType()).isEqualTo(ChatConstants.MSG_IMAGE);
        assertThat(forwarded.get(0).payload()).containsEntry("fileId", 701);
        assertThat(forwarded.get(0).payload()).containsEntry("url", "/api/files/private/701?exp=9&sig=fwd&msgId=950");
        verify(mediaStorageService, never()).verifyChatMediaBeforeSend(any(), any(), any());
        verify(mediaStorageService, never()).bindChatMediaToMessage(any(), any());

        // Forwarding AUDIO must be explicitly rejected 403
        BizChatMessage srcAudio = new BizChatMessage();
        srcAudio.setId(501L);
        srcAudio.setConversationId(100L);
        srcAudio.setMsgType(ChatConstants.MSG_AUDIO);
        srcAudio.setContent("[语音 12\"]");
        srcAudio.setPayloadJson("{\"fileId\":710,\"mimeType\":\"audio/webm\",\"durationSec\":12}");
        srcAudio.setRecalled(0);
        when(messageMapper.selectById(501L)).thenReturn(srcAudio);

        assertThatThrownBy(() -> messageService.forwardMessage(student, 501L, List.of(200L), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("语音消息暂不支持转发")
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void recalledMediaMessageClearsPayloadAndSkipsSigning() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT);
        when(participantMapper.selectList(any())).thenReturn(List.of(self));
        when(reactionMapper.selectList(any())).thenReturn(List.of());

        BizChatMessage recalledImg = new BizChatMessage();
        recalledImg.setId(960L);
        recalledImg.setConversationId(100L);
        recalledImg.setSenderIdentityType(ParticipantType.USER.name());
        recalledImg.setSenderUserId(10L);
        recalledImg.setSenderRole(Roles.STUDENT);
        recalledImg.setSenderNameSnapshot("学员甲");
        recalledImg.setMsgType(ChatConstants.MSG_IMAGE);
        recalledImg.setContent("[图片]");
        recalledImg.setPayloadJson("{\"fileId\":701,\"mimeType\":\"image/png\"}");
        recalledImg.setRecalled(1);
        recalledImg.setIsPinnedEssence(0);

        List<ChatMessageVO> vos = messageService.toMessageVOs(conv, self, stu, List.of(recalledImg));
        assertThat(vos).hasSize(1);
        assertThat(vos.get(0).recalled()).isTrue();
        assertThat(vos.get(0).content()).isEmpty();
        assertThat(vos.get(0).payload()).isNull();
        verify(mediaStorageService, never()).buildSignedChatMediaUrl(any(), any());
    }

    private static BizChatConversation directConv(Long id) {
        BizChatConversation c = new BizChatConversation();
        c.setId(id);
        c.setConvType(ChatConstants.CONV_DIRECT);
        c.setStatus(ChatConstants.STATUS_ACTIVE);
        return c;
    }

    private static BizChatParticipant userPart(Long convId, Long userId, String role) {
        BizChatParticipant p = new BizChatParticipant();
        p.setId(userId);
        p.setConversationId(convId);
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(userId);
        p.setGuestSessionId(0L);
        p.setRoleCode(role);
        p.setMemberRole(ChatConstants.MEMBER_ROLE_MEMBER);
        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        p.setJoinedAtMsgId(0L);
        p.setUnreadCount(0);
        p.setMentionUnreadCount(0);
        p.setLastReadMsgId(0L);
        return p;
    }

    private static SysMediaFile mediaFile(
            Long id, String mimeType, Long sizeBytes, Integer durationSec, Integer width, Integer height, String bindStatus) {
        SysMediaFile f = new SysMediaFile();
        f.setId(id);
        f.setBizScope(MediaFileValidator.SCOPE_CHAT_MEDIA);
        f.setVisibility(MediaFileValidator.VISIBILITY_PRIVATE);
        f.setMimeType(mimeType);
        f.setSizeBytes(sizeBytes);
        f.setDurationSec(durationSec);
        f.setWidth(width);
        f.setHeight(height);
        f.setBindStatus(bindStatus);
        f.setDeleted(0);
        return f;
    }
}
