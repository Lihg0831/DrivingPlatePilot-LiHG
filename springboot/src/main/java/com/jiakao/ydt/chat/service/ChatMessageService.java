package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.dto.GroupReadDetailVO;
import com.jiakao.ydt.chat.dto.ReactionSummaryVO;
import com.jiakao.ydt.chat.dto.ReadReceiptVO;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatMessageReaction;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageReactionMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatStickerCatalog;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.ws.ChatReadMarker;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.moderation.ContentModerationService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class ChatMessageService implements ChatReadMarker {

    public static final int MAX_TEXT_CODE_POINTS = 1000;
    public static final int GUEST_MAX_TEXT_CODE_POINTS = 500;
    public static final int QUOTE_PREVIEW_CODE_POINTS = 60;
    public static final int CONV_PREVIEW_CODE_POINTS = 80;
    public static final long RECALL_WINDOW_SECONDS = 600L;
    public static final int MAX_FORWARD_TARGETS = 5;

    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final BizChatMessageReactionMapper reactionMapper;
    private final SysUserMapper userMapper;
    private final ChatConversationService conversationService;
    private final ChatPermissionService permissionService;
    private final ChatGuestSessionService guestSessionService;
    private final ChatForwardPolicy forwardPolicy;
    private final ChatRealtimeBroadcaster broadcaster;
    private final ObjectMapper objectMapper;
    private final ChatBusinessCardBuilder businessCardBuilder;
    private final BizAppointmentMapper appointmentMapper;
    private final ContentModerationService contentModerationService;
    private final MediaStorageService mediaStorageService;

    @Autowired
    public ChatMessageService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatMessageReactionMapper reactionMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatForwardPolicy forwardPolicy,
            ChatRealtimeBroadcaster broadcaster,
            ObjectMapper objectMapper,
            ObjectProvider<ChatBusinessCardBuilder> businessCardBuilderProvider,
            ObjectProvider<BizAppointmentMapper> appointmentMapperProvider,
            ObjectProvider<ContentModerationService> contentModerationServiceProvider,
            ObjectProvider<MediaStorageService> mediaStorageServiceProvider) {
        this(conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper,
                businessCardBuilderProvider == null ? null : businessCardBuilderProvider.getIfAvailable(),
                appointmentMapperProvider == null ? null : appointmentMapperProvider.getIfAvailable(),
                contentModerationServiceProvider == null ? null : contentModerationServiceProvider.getIfAvailable(),
                mediaStorageServiceProvider == null ? null : mediaStorageServiceProvider.getIfAvailable());
    }

    public ChatMessageService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatMessageReactionMapper reactionMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatForwardPolicy forwardPolicy,
            ChatRealtimeBroadcaster broadcaster,
            ObjectMapper objectMapper,
            ChatBusinessCardBuilder businessCardBuilder) {
        this(conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper, businessCardBuilder, null, null, null);
    }

    public ChatMessageService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatMessageReactionMapper reactionMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatForwardPolicy forwardPolicy,
            ChatRealtimeBroadcaster broadcaster,
            ObjectMapper objectMapper,
            ChatBusinessCardBuilder businessCardBuilder,
            BizAppointmentMapper appointmentMapper) {
        this(conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper, businessCardBuilder, appointmentMapper, null, null);
    }

    public ChatMessageService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatMessageReactionMapper reactionMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatForwardPolicy forwardPolicy,
            ChatRealtimeBroadcaster broadcaster,
            ObjectMapper objectMapper,
            ChatBusinessCardBuilder businessCardBuilder,
            BizAppointmentMapper appointmentMapper,
            ContentModerationService contentModerationService) {
        this(conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper, businessCardBuilder, appointmentMapper, contentModerationService, null);
    }

    public ChatMessageService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatMessageReactionMapper reactionMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatForwardPolicy forwardPolicy,
            ChatRealtimeBroadcaster broadcaster,
            ObjectMapper objectMapper,
            ChatBusinessCardBuilder businessCardBuilder,
            BizAppointmentMapper appointmentMapper,
            ContentModerationService contentModerationService,
            MediaStorageService mediaStorageService) {
        this.conversationMapper = conversationMapper;
        this.participantMapper = participantMapper;
        this.messageMapper = messageMapper;
        this.reactionMapper = reactionMapper;
        this.userMapper = userMapper;
        this.conversationService = conversationService;
        this.permissionService = permissionService;
        this.guestSessionService = guestSessionService;
        this.forwardPolicy = forwardPolicy;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
        this.businessCardBuilder = businessCardBuilder;
        this.appointmentMapper = appointmentMapper;
        this.contentModerationService = contentModerationService;
        this.mediaStorageService = mediaStorageService;
    }

    @Transactional(rollbackFor = Exception.class)
    public ChatMessageVO sendMessage(ChatIdentity actor, Long convId, SendMessageRequest req, String clientIp) {
        if (req == null) {
            throw new BusinessException(400, "消息内容不能为空");
        }
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        permissionService.assertCanSendMessage(actor, conv, self);

        if (actor.isGuest()) {
            guestSessionService.assertMessageRateLimit(actor.guestSessionId(), clientIp);
        }

        String clientMsgId = (req.clientMsgId() == null || req.clientMsgId().isBlank())
                ? UUID.randomUUID().toString()
                : req.clientMsgId().trim();
        if (clientMsgId.length() > 64) {
            clientMsgId = clientMsgId.substring(0, 64);
        }

        String msgType = (req.msgType() == null || req.msgType().isBlank())
                ? ChatConstants.MSG_TEXT
                : req.msgType().trim().toUpperCase();

        String content = null;
        String payloadJson = null;
        String previewText;
        Long boundMediaFileId = null;

        if (ChatConstants.MSG_TEXT.equals(msgType)) {
            if (req.content() == null || req.content().trim().isEmpty()) {
                throw new BusinessException(400, "消息正文不能为空");
            }
            content = req.content();
            int maxCp = actor.isGuest() ? GUEST_MAX_TEXT_CODE_POINTS : MAX_TEXT_CODE_POINTS;
            if (content.codePointCount(0, content.length()) > maxCp) {
                throw new BusinessException(400, "单条消息不能超过 " + maxCp + " 字");
            }
            if (contentModerationService != null) {
                contentModerationService.assertAllowed(ContentModerationService.ModerationScene.CHAT_MESSAGE, content);
            }
            previewText = truncateCodePoints(content.replaceAll("\\s+", " ").trim(), CONV_PREVIEW_CODE_POINTS);
        } else if (ChatConstants.MSG_STICKER.equals(msgType)) {
            Map<String, Object> p = req.payload() == null ? Map.of() : req.payload();
            String packCode = p.get("packCode") == null ? null : String.valueOf(p.get("packCode"));
            String stickerCode = p.get("stickerCode") == null ? null : String.valueOf(p.get("stickerCode"));
            ChatStickerCatalog.StickerDef def = ChatStickerCatalog.findSticker(packCode, stickerCode);
            if (def == null) {
                throw new BusinessException(400, "不支持的表情包编码");
            }
            payloadJson = toJson(Map.of(
                    "packCode", def.packCode(),
                    "stickerCode", def.stickerCode(),
                    "label", def.label()
            ));
            content = "[" + def.label() + "]";
            previewText = "[表情包] " + def.label();
        } else if (ChatConstants.MSG_IMAGE.equals(msgType) || ChatConstants.MSG_AUDIO.equals(msgType)) {
            if (mediaStorageService == null) {
                throw new BusinessException(503, "媒体存储服务暂不可用");
            }
            Map<String, Object> p = req.payload() == null ? Map.of() : req.payload();
            Long fileId = parsePositiveLong(p.get("fileId"));
            if (fileId == null) {
                throw new BusinessException(400, "媒体消息缺少有效 fileId");
            }
            if (ChatConstants.MSG_AUDIO.equals(msgType) && p.containsKey("durationSec") && p.get("durationSec") != null) {
                Long reqDuration = parsePositiveLong(p.get("durationSec"));
                if (reqDuration == null || reqDuration < 1 || reqDuration > 60) {
                    throw new BusinessException(400, "语音时长须在 1 至 60 秒之间");
                }
            }
            String expectedCategory = ChatConstants.MSG_IMAGE.equals(msgType)
                    ? MediaFileValidator.CATEGORY_IMAGE
                    : MediaFileValidator.CATEGORY_AUDIO;
            SysMediaFile mediaFile = mediaStorageService.verifyChatMediaBeforeSend(actor, fileId, expectedCategory);
            if (MediaStorageService.BIND_BOUND.equals(mediaFile.getBindStatus())) {
                BizChatMessage existing = messageMapper.selectOne(new LambdaQueryWrapper<BizChatMessage>()
                        .eq(BizChatMessage::getConversationId, convId)
                        .eq(BizChatMessage::getClientMsgId, clientMsgId));
                if (existing != null) {
                    return toMessageVOs(conv, self, actor, List.of(existing)).get(0);
                }
                throw new BusinessException(400, "媒体文件已被其他消息使用，请重新上传");
            }
            Map<String, Object> mediaPayload = new LinkedHashMap<>();
            mediaPayload.put("fileId", mediaFile.getId());
            mediaPayload.put("mimeType", mediaFile.getMimeType());
            mediaPayload.put("sizeBytes", mediaFile.getSizeBytes());
            if (ChatConstants.MSG_IMAGE.equals(msgType)) {
                if (mediaFile.getWidth() != null) {
                    mediaPayload.put("width", mediaFile.getWidth());
                }
                if (mediaFile.getHeight() != null) {
                    mediaPayload.put("height", mediaFile.getHeight());
                }
                content = "[图片]";
                previewText = "[图片]";
            } else {
                Integer dur = mediaFile.getDurationSec();
                if (dur == null || dur < 1 || dur > 60) {
                    throw new BusinessException(400, "语音时长须在 1 至 60 秒之间");
                }
                mediaPayload.put("durationSec", dur);
                content = "[语音 " + dur + "\"]";
                previewText = content;
            }
            payloadJson = toJson(mediaPayload);
            boundMediaFileId = mediaFile.getId();
        } else if (ChatConstants.CARD_MSG_TYPES.contains(msgType)) {
            if (businessCardBuilder == null) {
                throw new BusinessException(503, "业务卡片服务暂不可用");
            }
            ChatBusinessCardBuilder.BuiltCard built = businessCardBuilder.buildCard(actor, conv, msgType, req.payload());
            payloadJson = built.payloadJson();
            content = built.previewText();
            previewText = truncateCodePoints(built.previewText(), CONV_PREVIEW_CODE_POINTS);
        } else {
            throw new BusinessException(400, "不支持的消息类型：" + msgType);
        }

        // Mentions (group only)
        boolean mentionAll = Boolean.TRUE.equals(req.mentionAll());
        List<Long> mentionUserIds = req.mentionUserIds() == null ? List.of()
                : req.mentionUserIds().stream().filter(Objects::nonNull).distinct().limit(30).toList();
        if (mentionAll) {
            if (!ChatConstants.isGroupType(conv.getConvType())
                    || !ChatConstants.MEMBER_ROLE_OWNER.equals(self.getMemberRole())) {
                throw new BusinessException(403, "仅群主可在固定业务群内 @所有人");
            }
        }
        if (!ChatConstants.isGroupType(conv.getConvType())) {
            mentionUserIds = List.of();
        }

        // Server-verified quote
        Long replyToMsgId = req.replyToMsgId();
        String replySnapshotJson = null;
        if (replyToMsgId != null) {
            BizChatMessage quoted = messageMapper.selectById(replyToMsgId);
            if (quoted == null || !Objects.equals(quoted.getConversationId(), convId)) {
                throw new BusinessException(403, "无权引用其他会话或不存在的消息");
            }
            if (quoted.getRecalled() != null && quoted.getRecalled() == 1) {
                throw new BusinessException(400, "原消息已撤回，无法引用");
            }
            if (!isMessageVisibleToParticipant(quoted, self)) {
                throw new BusinessException(403, "无权引用不可见的历史消息");
            }
            String qSummary = quoted.getContent() != null && !quoted.getContent().isBlank()
                    ? truncateCodePoints(quoted.getContent().replaceAll("\\s+", " ").trim(), QUOTE_PREVIEW_CODE_POINTS)
                    : "[" + quoted.getMsgType() + "]";
            replySnapshotJson = toJson(Map.of(
                    "msgId", quoted.getId(),
                    "senderName", quoted.getSenderNameSnapshot() == null ? "" : quoted.getSenderNameSnapshot(),
                    "msgType", quoted.getMsgType(),
                    "summary", qSummary
            ));
        }

        LocalDateTime now = LocalDateTime.now();
        BizChatMessage entity = new BizChatMessage();
        entity.setConversationId(convId);
        entity.setClientMsgId(clientMsgId);
        entity.setSenderIdentityType(actor.type().name());
        entity.setSenderUserId(actor.isUser() ? actor.userId() : null);
        entity.setSenderGuestSessionId(actor.isGuest() ? actor.guestSessionId() : null);
        entity.setSenderRole(actor.roleCode());
        entity.setSenderNameSnapshot(actor.displayName());
        entity.setMsgType(msgType);
        entity.setContent(content);
        entity.setPayloadJson(payloadJson);
        entity.setReplyToMsgId(replyToMsgId);
        entity.setReplySnapshotJson(replySnapshotJson);
        entity.setMentionUserIdsJson(mentionUserIds.isEmpty() ? null : toJson(mentionUserIds));
        entity.setMentionAll(mentionAll ? 1 : 0);
        entity.setIsPinnedEssence(0);
        entity.setRecalled(0);
        entity.setCreateTime(now);

        try {
            messageMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            BizChatMessage existing = messageMapper.selectOne(new LambdaQueryWrapper<BizChatMessage>()
                    .eq(BizChatMessage::getConversationId, convId)
                    .eq(BizChatMessage::getClientMsgId, clientMsgId));
            if (existing != null) {
                return toMessageVOs(conv, self, actor, List.of(existing)).get(0);
            }
            throw ex;
        }

        if (boundMediaFileId != null) {
            mediaStorageService.bindChatMediaToMessage(boundMediaFileId, entity.getId());
        }

        // Update conversation summary
        conv.setLastMsgId(entity.getId());
        conv.setLastMsgPreview(previewText);
        conv.setLastMsgTime(now);
        conv.setUpdateTime(now);
        conversationMapper.updateById(conv);

        // Update participants unread / mentionUnread / sender read watermark
        List<BizChatParticipant> participants = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE));
        Set<Long> mentionedSet = new HashSet<>(mentionUserIds);
        String senderKey = actor.identityKey();
        for (BizChatParticipant p : participants) {
            String key = ChatRealtimeBroadcaster.toIdentityKey(p);
            if (senderKey.equals(key)) {
                p.setLastReadMsgId(entity.getId());
                p.setUnreadCount(0);
                p.setMentionUnreadCount(0);
            } else {
                p.setUnreadCount((p.getUnreadCount() == null ? 0 : p.getUnreadCount()) + 1);
                if (mentionAll || (ParticipantType.USER.name().equals(p.getIdentityType()) && mentionedSet.contains(p.getUserId()))) {
                    p.setMentionUnreadCount((p.getMentionUnreadCount() == null ? 0 : p.getMentionUnreadCount()) + 1);
                }
            }
            p.setUpdateTime(now);
            participantMapper.updateById(p);
        }

        ChatMessageVO senderVo = toMessageVOs(conv, self, actor, List.of(entity), participants).get(0);
        broadcastNewMessagePerRecipient(convId, senderKey, senderVo, previewText, now, participants);
        return senderVo;
    }

    private void broadcastNewMessagePerRecipient(
            Long convId,
            String senderKey,
            ChatMessageVO senderVo,
            String previewText,
            LocalDateTime now,
            List<BizChatParticipant> participants) {
        for (BizChatParticipant p : participants) {
            String targetKey = ChatRealtimeBroadcaster.toIdentityKey(p);
            boolean isMineForTarget = senderKey.equals(targetKey);
            ChatMessageVO perTargetVo = new ChatMessageVO(
                    senderVo.id(), senderVo.conversationId(), senderVo.clientMsgId(),
                    senderVo.senderIdentityType(), senderVo.senderUserId(), senderVo.senderGuestSessionId(),
                    senderVo.senderIdentityKey(), senderVo.senderRole(), senderVo.senderName(),
                    isMineForTarget, senderVo.msgType(), senderVo.content(), senderVo.payload(),
                    senderVo.replyToMsgId(), senderVo.replySnapshot(), senderVo.replyRecalled(),
                    senderVo.mentionUserIds(), senderVo.mentionAll(),
                    senderVo.pinnedEssence(), senderVo.pinnedEssenceBy(), senderVo.pinnedEssenceAt(),
                    senderVo.recalled(), senderVo.recalledAt(), senderVo.reactions(),
                    senderVo.readCount(), senderVo.totalReaders(), senderVo.createTime()
            );
            broadcaster.sendToIdentity(targetKey, ChatWsFrame.of("MSG_NEW", convId, Map.of(
                    "message", perTargetVo,
                    "lastMsgPreview", previewText,
                    "lastMsgTime", now.toString(),
                    "unreadCount", p.getUnreadCount() == null ? 0 : p.getUnreadCount(),
                    "mentionUnreadCount", p.getMentionUnreadCount() == null ? 0 : p.getMentionUnreadCount()
            )));
        }
    }

    public List<ChatMessageVO> listMessages(ChatIdentity actor, Long convId, Long beforeId, Long afterId, int limit) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        int safeLimit = Math.max(1, Math.min(100, limit));
        long minVisibleExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        Long maxVisibleInclusive = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus())
                ? (self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId())
                : null;

        LambdaQueryWrapper<BizChatMessage> q = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .gt(BizChatMessage::getId, minVisibleExclusive);
        if (maxVisibleInclusive != null) {
            q.le(BizChatMessage::getId, maxVisibleInclusive);
        }
        if (afterId != null) {
            q.gt(BizChatMessage::getId, afterId)
                    .orderByAsc(BizChatMessage::getId)
                    .last("LIMIT " + safeLimit);
            List<BizChatMessage> rows = messageMapper.selectList(q);
            return toMessageVOs(conv, self, actor, rows);
        }
        if (beforeId != null) {
            q.lt(BizChatMessage::getId, beforeId);
        }
        q.orderByDesc(BizChatMessage::getId).last("LIMIT " + safeLimit);
        List<BizChatMessage> rows = new ArrayList<>(messageMapper.selectList(q));
        Collections.reverse(rows);
        return toMessageVOs(conv, self, actor, rows);
    }

    public List<ChatMessageVO> listMessagesAround(ChatIdentity actor, Long convId, Long targetMsgId, int radius) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        Long maxInclusive = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus())
                ? (self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId())
                : null;
        if (targetMsgId == null || (maxInclusive != null && targetMsgId > maxInclusive)) {
            throw new BusinessException(403, "无权查看该历史消息范围");
        }
        BizChatMessage center = messageMapper.selectById(targetMsgId);
        if (center == null || !Objects.equals(center.getConversationId(), convId)
                || !isMessageVisibleToParticipant(center, self)) {
            throw new BusinessException(403, "目标消息不存在或无权查看");
        }

        int safeRadius = Math.max(5, Math.min(30, radius));
        LambdaQueryWrapper<BizChatMessage> beforeQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .gt(BizChatMessage::getId, minExclusive)
                .lt(BizChatMessage::getId, targetMsgId)
                .orderByDesc(BizChatMessage::getId)
                .last("LIMIT " + safeRadius);
        List<BizChatMessage> before = new ArrayList<>(messageMapper.selectList(beforeQ));
        Collections.reverse(before);

        LambdaQueryWrapper<BizChatMessage> afterQ = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .gt(BizChatMessage::getId, Math.max(minExclusive, targetMsgId));
        if (maxInclusive != null) {
            afterQ.le(BizChatMessage::getId, maxInclusive);
        }
        afterQ.orderByAsc(BizChatMessage::getId).last("LIMIT " + safeRadius);
        List<BizChatMessage> after = messageMapper.selectList(afterQ);

        List<BizChatMessage> combined = new ArrayList<>(before.size() + 1 + after.size());
        for (BizChatMessage m : before) {
            if (isMessageVisibleToParticipant(m, self)) {
                combined.add(m);
            }
        }
        combined.add(center);
        for (BizChatMessage m : after) {
            if (isMessageVisibleToParticipant(m, self)) {
                combined.add(m);
            }
        }
        return toMessageVOs(conv, self, actor, combined);
    }

    public List<ChatMessageVO> searchMessages(
            ChatIdentity actor, Long convId, String keyword, Long senderUserId, boolean cardsOnly, int limit) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        long minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        Long maxInclusive = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus())
                ? (self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId())
                : null;
        int safeLimit = Math.max(1, Math.min(50, limit));

        LambdaQueryWrapper<BizChatMessage> q = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getRecalled, 0)
                .gt(BizChatMessage::getId, minExclusive);
        if (maxInclusive != null) {
            q.le(BizChatMessage::getId, maxInclusive);
        }
        if (keyword != null && !keyword.isBlank()) {
            q.like(BizChatMessage::getContent, keyword.trim());
        }
        if (senderUserId != null) {
            q.eq(BizChatMessage::getSenderUserId, senderUserId);
        }
        if (cardsOnly) {
            q.in(BizChatMessage::getMsgType, ChatConstants.CARD_MSG_TYPES);
        }
        q.orderByDesc(BizChatMessage::getId).last("LIMIT " + safeLimit);
        return toMessageVOs(conv, self, actor, messageMapper.selectList(q));
    }

    @Transactional(rollbackFor = Exception.class)
    public void recallMessage(ChatIdentity actor, Long msgId) {
        BizChatMessage msg = messageMapper.selectById(msgId);
        if (msg == null) {
            throw new BusinessException(404, "消息不存在");
        }
        conversationService.requireParticipant(actor, msg.getConversationId());
        boolean isSender = actor.type().name().equals(msg.getSenderIdentityType())
                && ((actor.isUser() && Objects.equals(actor.userId(), msg.getSenderUserId()))
                || (actor.isGuest() && Objects.equals(actor.guestSessionId(), msg.getSenderGuestSessionId())));
        if (!isSender) {
            throw new BusinessException(403, "仅可撤回自己发送的消息");
        }
        if (msg.getRecalled() != null && msg.getRecalled() == 1) {
            return;
        }
        if (msg.getCreateTime() != null
                && Duration.between(msg.getCreateTime(), LocalDateTime.now()).getSeconds() > RECALL_WINDOW_SECONDS) {
            throw new BusinessException(400, "发送超过 10 分钟的消息不支持撤回");
        }

        boolean wasEssence = msg.getIsPinnedEssence() != null && msg.getIsPinnedEssence() == 1;
        LocalDateTime now = LocalDateTime.now();
        msg.setRecalled(1);
        msg.setRecalledAt(now);
        msg.setIsPinnedEssence(0);
        msg.setPinnedEssenceAt(null);
        msg.setPinnedEssenceBy(null);
        messageMapper.updateById(msg);

        BizChatConversation conv = conversationMapper.selectById(msg.getConversationId());
        String recalledPreview = actor.displayName() + " 撤回了一条消息";
        boolean isLastMsg = conv != null && Objects.equals(conv.getLastMsgId(), msg.getId());
        if (isLastMsg) {
            conv.setLastMsgPreview(recalledPreview);
            conv.setUpdateTime(now);
            conversationMapper.updateById(conv);
        }

        broadcaster.broadcastToActiveMembers(msg.getConversationId(), ChatWsFrame.of("MSG_RECALLED", msg.getConversationId(), Map.of(
                "msgId", msg.getId(),
                "recalledByName", actor.displayName(),
                "recalledAt", now.toString(),
                "wasEssence", wasEssence,
                "isLastMsg", isLastMsg,
                "lastMsgPreview", isLastMsg ? recalledPreview : ""
        )), null);
        if (wasEssence) {
            broadcaster.broadcastToActiveMembers(msg.getConversationId(),
                    ChatWsFrame.of("CONV_UPDATED", msg.getConversationId(), Map.of("reason", "ESSENCE_CHANGED")), null);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public List<ReactionSummaryVO> toggleReaction(ChatIdentity actor, Long msgId, String emojiCode) {
        if (!ChatStickerCatalog.isValidReaction(emojiCode)) {
            throw new BusinessException(400, "不支持的表态表情");
        }
        String normalized = emojiCode.trim();
        BizChatMessage msg = messageMapper.selectById(msgId);
        if (msg == null) {
            throw new BusinessException(404, "消息不存在");
        }
        if (msg.getRecalled() != null && msg.getRecalled() == 1) {
            throw new BusinessException(400, "已撤回的消息无法表态");
        }
        BizChatConversation conv = conversationMapper.selectById(msg.getConversationId());
        BizChatParticipant self = conversationService.requireParticipant(actor, msg.getConversationId());
        permissionService.assertCanSendMessage(actor, conv, self);
        if (!isMessageVisibleToParticipant(msg, self)) {
            throw new BusinessException(403, "无权操作该消息");
        }

        BizChatMessageReaction existing = reactionMapper.selectOne(new LambdaQueryWrapper<BizChatMessageReaction>()
                .eq(BizChatMessageReaction::getMessageId, msgId)
                .eq(BizChatMessageReaction::getIdentityType, actor.type().name())
                .eq(BizChatMessageReaction::getUserId, actor.participantUserId())
                .eq(BizChatMessageReaction::getGuestSessionId, actor.participantGuestSessionId())
                .eq(BizChatMessageReaction::getEmojiCode, normalized));
        if (existing != null) {
            reactionMapper.deleteById(existing.getId());
        } else {
            BizChatMessageReaction r = new BizChatMessageReaction();
            r.setConversationId(msg.getConversationId());
            r.setMessageId(msgId);
            r.setIdentityType(actor.type().name());
            r.setUserId(actor.participantUserId());
            r.setGuestSessionId(actor.participantGuestSessionId());
            r.setEmojiCode(normalized);
            r.setCreateTime(LocalDateTime.now());
            try {
                reactionMapper.insert(r);
            } catch (DuplicateKeyException ignored) {
            }
        }

        List<BizChatMessageReaction> allForMsg = reactionMapper.selectList(new LambdaQueryWrapper<BizChatMessageReaction>()
                .eq(BizChatMessageReaction::getMessageId, msgId));
        List<ReactionSummaryVO> summary = buildReactionSummaries(allForMsg, actor);
        broadcaster.broadcastToActiveMembers(msg.getConversationId(),
                ChatWsFrame.of("MSG_REACTION_UPDATED", msg.getConversationId(), Map.of(
                        "msgId", msgId,
                        "reactions", summary
                )), null);
        return summary;
    }

    @Transactional(rollbackFor = Exception.class)
    public ReadReceiptVO markRead(ChatIdentity actor, Long convId, Long requestedLastReadMsgId) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        long convMax = conv.getLastMsgId() == null ? 0L : conv.getLastMsgId();
        long targetReadId = requestedLastReadMsgId == null ? convMax : Math.min(requestedLastReadMsgId, convMax);
        if (ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus()) && self.getLeftAtMsgId() != null) {
            targetReadId = Math.min(targetReadId, self.getLeftAtMsgId());
        }
        long currentRead = self.getLastReadMsgId() == null ? 0L : self.getLastReadMsgId();
        long joinedAt = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        if (targetReadId > currentRead) {
            self.setLastReadMsgId(targetReadId);
        }
        self.setUnreadCount(0);
        self.setMentionUnreadCount(0);
        self.setUpdateTime(LocalDateTime.now());
        participantMapper.updateById(self);

        ReadReceiptVO vo = new ReadReceiptVO(convId, self.getLastReadMsgId(), actor.identityKey());
        broadcaster.broadcastToActiveMembers(convId, ChatWsFrame.of("READ_RECEIPT", convId, Map.of(
                "readerIdentityKey", actor.identityKey(),
                "prevLastReadMsgId", currentRead,
                "lastReadMsgId", self.getLastReadMsgId(),
                "joinedAtMsgId", joinedAt,
                "convType", conv.getConvType()
        )), null);
        return vo;
    }

    @Override
    public void markReadFromWs(ChatIdentity actor, Long convId, Long lastReadMsgId) {
        try {
            markRead(actor, convId, lastReadMsgId);
        } catch (RuntimeException ex) {
            log.debug("chat_ws_mark_read_ignored convId={} err={}", convId, ex.getMessage());
        }
    }

    public GroupReadDetailVO getGroupReadDetails(ChatIdentity actor, Long msgId) {
        BizChatMessage msg = messageMapper.selectById(msgId);
        if (msg == null) {
            throw new BusinessException(404, "消息不存在");
        }
        BizChatConversation conv = conversationMapper.selectById(msg.getConversationId());
        if (conv == null || !ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(400, "仅固定业务群支持查看已读成员名单");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, conv.getId());
        if (!isMessageVisibleToParticipant(msg, self)) {
            throw new BusinessException(403, "无权查看该消息已读详情");
        }

        List<BizChatParticipant> allParts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conv.getId()));
        List<GroupReadDetailVO.MemberBrief> readMembers = new ArrayList<>();
        List<GroupReadDetailVO.MemberBrief> unreadMembers = new ArrayList<>();

        for (BizChatParticipant p : allParts) {
            if (!isEligibleGroupReader(p, msg)) {
                continue;
            }
            SysUser u = userMapper.selectById(p.getUserId());
            GroupReadDetailVO.MemberBrief brief = new GroupReadDetailVO.MemberBrief(
                    p.getUserId(), ChatPermissionService.resolveDisplayName(u), p.getRoleCode());
            long readWatermark = p.getLastReadMsgId() == null ? 0L : p.getLastReadMsgId();
            if (readWatermark >= msg.getId()) {
                readMembers.add(brief);
            } else {
                unreadMembers.add(brief);
            }
        }
        return new GroupReadDetailVO(msgId, readMembers.size(), unreadMembers.size(), readMembers, unreadMembers);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<ChatMessageVO> forwardMessage(ChatIdentity actor, Long msgId, List<Long> targetConvIds, String clientIp) {
        if (targetConvIds == null || targetConvIds.isEmpty() || targetConvIds.size() > MAX_FORWARD_TARGETS) {
            throw new BusinessException(400, "每次转发请选择 1 到 " + MAX_FORWARD_TARGETS + " 个目标会话");
        }
        BizChatMessage source = messageMapper.selectById(msgId);
        if (source == null) {
            throw new BusinessException(404, "原消息不存在");
        }
        BizChatParticipant srcSelf = conversationService.requireParticipant(actor, source.getConversationId());
        if (!isMessageVisibleToParticipant(source, srcSelf)) {
            throw new BusinessException(403, "无权访问原消息");
        }

        List<ChatMessageVO> createdList = new ArrayList<>();
        Map<String, Object> sourcePayload = parseJsonMap(source.getPayloadJson());
        for (Long targetConvId : targetConvIds.stream().distinct().toList()) {
            BizChatConversation targetConv = conversationMapper.selectById(targetConvId);
            BizChatParticipant targetSelf = conversationService.requireParticipant(actor, targetConvId);
            permissionService.assertCanSendMessage(actor, targetConv, targetSelf);
            forwardPolicy.assertForwardable(actor, source, targetConv);

            if (ChatConstants.MSG_TEXT.equals(source.getMsgType())
                    || ChatConstants.MSG_STICKER.equals(source.getMsgType())) {
                SendMessageRequest fwdReq = new SendMessageRequest(
                        "fwd-" + UUID.randomUUID(), source.getMsgType(), source.getContent(),
                        sourcePayload, null, null, false);
                createdList.add(sendMessage(actor, targetConvId, fwdReq, clientIp));
            } else {
                // Allowed business card (CARD_WRONG_QUESTION / CARD_SCHOOL_INQUIRY) re-emitted preserving verified snapshot
                createdList.add(insertForwardedCard(actor, targetConv, targetSelf, source));
            }
        }
        return createdList;
    }

    private ChatMessageVO insertForwardedCard(
            ChatIdentity actor, BizChatConversation targetConv, BizChatParticipant targetSelf, BizChatMessage source) {
        String forwardedContent = source.getContent();
        String forwardedPayloadJson = source.getPayloadJson();
        if (ChatConstants.MSG_IMAGE.equals(source.getMsgType())) {
            Map<String, Object> srcMap = parseJsonMap(source.getPayloadJson());
            Long srcFileId = srcMap == null ? null : parsePositiveLong(srcMap.get("fileId"));
            if (srcFileId == null) {
                throw new BusinessException(400, "原图片消息缺少有效媒体元数据，无法转发");
            }
            Map<String, Object> cleanPayload = new LinkedHashMap<>();
            cleanPayload.put("fileId", srcFileId);
            if (srcMap.get("mimeType") != null) {
                cleanPayload.put("mimeType", srcMap.get("mimeType"));
            }
            if (srcMap.get("sizeBytes") != null) {
                cleanPayload.put("sizeBytes", srcMap.get("sizeBytes"));
            }
            if (srcMap.get("width") != null) {
                cleanPayload.put("width", srcMap.get("width"));
            }
            if (srcMap.get("height") != null) {
                cleanPayload.put("height", srcMap.get("height"));
            }
            forwardedPayloadJson = toJson(cleanPayload);
            forwardedContent = "[图片]";
        }

        LocalDateTime now = LocalDateTime.now();
        BizChatMessage entity = new BizChatMessage();
        entity.setConversationId(targetConv.getId());
        entity.setClientMsgId("fwd-" + UUID.randomUUID());
        entity.setSenderIdentityType(actor.type().name());
        entity.setSenderUserId(actor.userId());
        entity.setSenderRole(actor.roleCode());
        entity.setSenderNameSnapshot(actor.displayName());
        entity.setMsgType(source.getMsgType());
        entity.setContent(forwardedContent);
        entity.setPayloadJson(forwardedPayloadJson);
        entity.setMentionAll(0);
        entity.setIsPinnedEssence(0);
        entity.setRecalled(0);
        entity.setCreateTime(now);
        messageMapper.insert(entity);

        String preview = truncateCodePoints(forwardedContent == null ? "[转发卡片]" : forwardedContent, CONV_PREVIEW_CODE_POINTS);
        targetConv.setLastMsgId(entity.getId());
        targetConv.setLastMsgPreview(preview);
        targetConv.setLastMsgTime(now);
        targetConv.setUpdateTime(now);
        conversationMapper.updateById(targetConv);

        List<BizChatParticipant> participants = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, targetConv.getId())
                .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE));
        String senderKey = actor.identityKey();
        for (BizChatParticipant p : participants) {
            if (senderKey.equals(ChatRealtimeBroadcaster.toIdentityKey(p))) {
                p.setLastReadMsgId(entity.getId());
                p.setUnreadCount(0);
            } else {
                p.setUnreadCount((p.getUnreadCount() == null ? 0 : p.getUnreadCount()) + 1);
            }
            p.setUpdateTime(now);
            participantMapper.updateById(p);
        }
        ChatMessageVO vo = toMessageVOs(targetConv, targetSelf, actor, List.of(entity), participants).get(0);
        broadcastNewMessagePerRecipient(targetConv.getId(), senderKey, vo, preview, now, participants);
        return vo;
    }

    public boolean isMessageVisibleToParticipant(BizChatMessage msg, BizChatParticipant self) {
        if (msg == null || self == null) {
            return false;
        }
        long joinedAt = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId();
        boolean isLeft = ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus());
        if (isLeft) {
            long leftAt = self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId();
            if (msg.getId() > leftAt) {
                return false;
            }
            return msg.getId() > joinedAt || (msg.getIsPinnedEssence() != null && msg.getIsPinnedEssence() == 1);
        }
        if (msg.getId() > joinedAt) {
            return true;
        }
        // Active group members can view & quote pinned essence messages even if sent before they joined
        return msg.getIsPinnedEssence() != null && msg.getIsPinnedEssence() == 1
                && (msg.getRecalled() == null || msg.getRecalled() == 0);
    }

    public List<ChatMessageVO> toMessageVOs(
            BizChatConversation conv, BizChatParticipant self, ChatIdentity actor, List<BizChatMessage> rows) {
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conv.getId()));
        return toMessageVOs(conv, self, actor, rows, parts);
    }

    private List<ChatMessageVO> toMessageVOs(
            BizChatConversation conv,
            BizChatParticipant self,
            ChatIdentity actor,
            List<BizChatMessage> rows,
            List<BizChatParticipant> participants) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Long> msgIds = rows.stream().map(BizChatMessage::getId).filter(Objects::nonNull).toList();
        Map<Long, List<BizChatMessageReaction>> reactionsByMsg = msgIds.isEmpty() ? Map.of()
                : reactionMapper.selectList(new LambdaQueryWrapper<BizChatMessageReaction>()
                        .in(BizChatMessageReaction::getMessageId, msgIds))
                .stream().collect(Collectors.groupingBy(BizChatMessageReaction::getMessageId));

        // Check if any quoted messages have been recalled
        Set<Long> quotedIds = rows.stream().map(BizChatMessage::getReplyToMsgId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> recalledQuotedIds = new HashSet<>();
        if (!quotedIds.isEmpty()) {
            for (BizChatMessage qm : messageMapper.selectBatchIds(quotedIds)) {
                if (qm != null && qm.getRecalled() != null && qm.getRecalled() == 1) {
                    recalledQuotedIds.add(qm.getId());
                }
            }
        }

        Set<Long> guestSenderIds = new HashSet<>();
        if (actor.isUser()) {
            for (BizChatMessage m : rows) {
                if (ParticipantType.GUEST.name().equals(m.getSenderIdentityType())
                        && m.getSenderGuestSessionId() != null) {
                    guestSenderIds.add(m.getSenderGuestSessionId());
                }
            }
        }
        Map<Long, Long> claimedGuestUserMap = (!guestSenderIds.isEmpty() && guestSessionService != null)
                ? guestSessionService.findClaimedUserIds(guestSenderIds)
                : Map.of();

        // Batch-refresh live appointment statuses for CARD_APPOINTMENT messages (zero N+1)
        Map<Long, Map<String, Object>> parsedPayloads = new HashMap<>();
        Set<Long> apptIds = new HashSet<>();
        for (BizChatMessage m : rows) {
            if (m.getId() != null && (m.getRecalled() == null || m.getRecalled() == 0)) {
                Map<String, Object> payload = parseJsonMap(m.getPayloadJson());
                if (payload != null) {
                    parsedPayloads.put(m.getId(), payload);
                    if (ChatConstants.MSG_CARD_APPOINTMENT.equals(m.getMsgType())) {
                        Object rawApptId = payload.get("appointmentId");
                        if (rawApptId instanceof Number n && n.longValue() > 0) {
                            apptIds.add(n.longValue());
                        } else if (rawApptId != null) {
                            try {
                                long parsedId = Long.parseLong(String.valueOf(rawApptId).trim());
                                if (parsedId > 0) apptIds.add(parsedId);
                            } catch (NumberFormatException ignored) {
                                // ignore malformed id
                            }
                        }
                    }
                }
            }
        }
        Map<Long, BizAppointment> liveAppointments = new HashMap<>();
        if (!apptIds.isEmpty() && appointmentMapper != null) {
            List<BizAppointment> appts = appointmentMapper.selectBatchIds(apptIds);
            if (appts != null) {
                for (BizAppointment appt : appts) {
                    if (appt != null && appt.getId() != null) {
                        liveAppointments.put(appt.getId(), appt);
                    }
                }
            }
        }

        // Batch-resolve claimed student nicknames so claimed guest history shows real name
        Map<Long, SysUser> claimedUsers = new HashMap<>();
        if (!claimedGuestUserMap.isEmpty() && userMapper != null) {
            Set<Long> uids = new HashSet<>(claimedGuestUserMap.values());
            List<SysUser> users = userMapper.selectBatchIds(uids);
            if (users != null) {
                for (SysUser u : users) {
                    if (u != null && u.getId() != null) {
                        claimedUsers.put(u.getId(), u);
                    }
                }
            }
        }

        boolean isGroup = ChatConstants.isGroupType(conv.getConvType());
        String actorKey = actor.identityKey();
        List<ChatMessageVO> result = new ArrayList<>(rows.size());
        for (BizChatMessage m : rows) {
            Long claimedUid = ParticipantType.GUEST.name().equals(m.getSenderIdentityType())
                    && m.getSenderGuestSessionId() != null
                    ? claimedGuestUserMap.get(m.getSenderGuestSessionId())
                    : null;
            String senderKey;
            if (claimedUid != null) {
                senderKey = "USER:" + claimedUid;
            } else if (ParticipantType.GUEST.name().equals(m.getSenderIdentityType())) {
                senderKey = "GUEST:" + m.getSenderGuestSessionId();
            } else if (ParticipantType.USER.name().equals(m.getSenderIdentityType())) {
                senderKey = "USER:" + m.getSenderUserId();
            } else {
                senderKey = "SYSTEM";
            }
            boolean mine = actorKey.equals(senderKey);
            boolean recalled = m.getRecalled() != null && m.getRecalled() == 1;
            String effectiveSenderRole = (claimedUid != null && mine && actor.isUser())
                    ? actor.roleCode()
                    : m.getSenderRole();
            String effectiveSenderName = m.getSenderNameSnapshot();
            if (claimedUid != null && (effectiveSenderName == null || effectiveSenderName.startsWith("访客#"))) {
                if (mine && actor.isUser()) {
                    effectiveSenderName = actor.displayName() + "（访客阶段）";
                } else {
                    SysUser claimedUser = claimedUsers.get(claimedUid);
                    if (claimedUser != null) {
                        effectiveSenderName = ChatPermissionService.resolveDisplayName(claimedUser) + "（访客阶段）";
                    }
                }
            }

            Map<String, Object> effectivePayload = recalled ? null : parsedPayloads.get(m.getId());
            if (!recalled && effectivePayload != null && ChatConstants.MSG_CARD_APPOINTMENT.equals(m.getMsgType()) && appointmentMapper != null) {
                Object rawApptId = effectivePayload.get("appointmentId");
                Long apptId = null;
                if (rawApptId instanceof Number n) apptId = n.longValue();
                else if (rawApptId != null) {
                    try { apptId = Long.parseLong(String.valueOf(rawApptId).trim()); } catch (NumberFormatException ignored) {}
                }
                if (apptId != null && apptId > 0) {
                    Map<String, Object> enriched = new LinkedHashMap<>(effectivePayload);
                    BizAppointment live = liveAppointments.get(apptId);
                    if (live != null) {
                        String liveStatus = live.getStatus() == null ? "" : live.getStatus().toUpperCase();
                        enriched.put("status", live.getStatus());
                        enriched.put("statusLabel", switch (liveStatus) {
                            case "BOOKED" -> "已预约";
                            case "CHECKED_IN" -> "已签到";
                            case "COMPLETED" -> "已完成";
                            case "CANCELLED" -> "已取消";
                            default -> "未知状态";
                        });
                    } else {
                        enriched.put("status", "CANCELLED");
                        enriched.put("statusLabel", "记录已失效");
                    }
                    effectivePayload = enriched;
                }
            } else if (!recalled && effectivePayload != null
                    && (ChatConstants.MSG_IMAGE.equals(m.getMsgType()) || ChatConstants.MSG_AUDIO.equals(m.getMsgType()))
                    && mediaStorageService != null && m.getId() != null) {
                Long mediaFileId = parsePositiveLong(effectivePayload.get("fileId"));
                if (mediaFileId != null) {
                    Map<String, Object> enriched = new LinkedHashMap<>(effectivePayload);
                    enriched.put("url", mediaStorageService.buildSignedChatMediaUrl(mediaFileId, m.getId()));
                    effectivePayload = enriched;
                }
            }

            int readCount = 0;
            int totalReaders = 0;
            if (!ChatConstants.SENDER_SYSTEM.equals(m.getSenderIdentityType()) && m.getId() != null) {
                for (BizChatParticipant p : participants) {
                    if (isGroup) {
                        if (!isEligibleGroupReader(p, m)) {
                            continue;
                        }
                    } else {
                        if (senderKey.equals(ChatRealtimeBroadcaster.toIdentityKey(p))) {
                            continue;
                        }
                    }
                    totalReaders++;
                    long wm = p.getLastReadMsgId() == null ? 0L : p.getLastReadMsgId();
                    if (wm >= m.getId()) {
                        readCount++;
                    }
                }
            }

            result.add(new ChatMessageVO(
                    m.getId(),
                    m.getConversationId(),
                    m.getClientMsgId(),
                    claimedUid != null ? ParticipantType.USER.name() : m.getSenderIdentityType(),
                    claimedUid != null ? claimedUid : m.getSenderUserId(),
                    claimedUid != null ? null : m.getSenderGuestSessionId(),
                    senderKey,
                    effectiveSenderRole,
                    effectiveSenderName,
                    mine,
                    m.getMsgType(),
                    recalled ? "" : m.getContent(),
                    effectivePayload,
                    m.getReplyToMsgId(),
                    parseJsonMap(m.getReplySnapshotJson()),
                    m.getReplyToMsgId() != null && recalledQuotedIds.contains(m.getReplyToMsgId()),
                    parseLongList(m.getMentionUserIdsJson()),
                    m.getMentionAll() != null && m.getMentionAll() == 1,
                    !recalled && m.getIsPinnedEssence() != null && m.getIsPinnedEssence() == 1,
                    m.getPinnedEssenceBy(),
                    m.getPinnedEssenceAt(),
                    recalled,
                    m.getRecalledAt(),
                    recalled ? List.of() : buildReactionSummaries(reactionsByMsg.getOrDefault(m.getId(), List.of()), actor),
                    readCount,
                    totalReaders,
                    m.getCreateTime()
            ));
        }
        return result;
    }

    private boolean isEligibleGroupReader(BizChatParticipant p, BizChatMessage m) {
        if (p == null || m == null || m.getId() == null) {
            return false;
        }
        if (!ParticipantType.USER.name().equals(p.getIdentityType())) {
            return false;
        }
        if (Objects.equals(p.getUserId(), m.getSenderUserId())) {
            return false;
        }
        long joinedAt = p.getJoinedAtMsgId() == null ? 0L : p.getJoinedAtMsgId();
        if (joinedAt >= m.getId()) {
            return false;
        }
        if (ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(p.getMembershipStatus())) {
            long leftAt = p.getLeftAtMsgId() == null ? 0L : p.getLeftAtMsgId();
            return leftAt >= m.getId();
        }
        return true;
    }

    private List<ReactionSummaryVO> buildReactionSummaries(List<BizChatMessageReaction> rows, ChatIdentity actor) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<BizChatMessageReaction>> grouped = new LinkedHashMap<>();
        for (BizChatMessageReaction r : rows) {
            grouped.computeIfAbsent(r.getEmojiCode(), k -> new ArrayList<>()).add(r);
        }
        List<ReactionSummaryVO> list = new ArrayList<>();
        for (Map.Entry<String, List<BizChatMessageReaction>> e : grouped.entrySet()) {
            boolean byMe = false;
            List<String> names = new ArrayList<>();
            for (BizChatMessageReaction r : e.getValue()) {
                boolean matchMe = actor != null
                        && actor.type().name().equals(r.getIdentityType())
                        && Objects.equals(actor.participantUserId(), r.getUserId())
                        && Objects.equals(actor.participantGuestSessionId(), r.getGuestSessionId());
                if (matchMe) {
                    byMe = true;
                }
                if (names.size() < 5) {
                    if (ParticipantType.GUEST.name().equals(r.getIdentityType())) {
                        names.add("访客");
                    } else if (r.getUserId() != null && r.getUserId() > 0) {
                        SysUser u = userMapper.selectById(r.getUserId());
                        names.add(ChatPermissionService.resolveDisplayName(u));
                    }
                }
            }
            list.add(new ReactionSummaryVO(e.getKey(), e.getValue().size(), byMe, names));
        }
        return list;
    }

    public static String truncateCodePoints(String raw, int maxCodePoints) {
        if (raw == null || maxCodePoints <= 0) {
            return "";
        }
        int cpCount = raw.codePointCount(0, raw.length());
        if (cpCount <= maxCodePoints) {
            return raw;
        }
        int endIndex = raw.offsetByCodePoints(0, maxCodePoints);
        return raw.substring(0, endIndex) + "…";
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parsePositiveLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            long val = n.longValue();
            return val > 0 ? val : null;
        }
        try {
            long val = Long.parseLong(String.valueOf(raw).trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private List<Long> parseLongList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }
}
