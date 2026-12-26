package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.dto.ChatMemberVO;
import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.dto.PinnedEssenceToggleVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class ChatGroupGovernanceService {

    public static final int MAX_PINNED_ESSENCES_PER_GROUP = 5;
    public static final int MAX_ANNOUNCEMENT_CODE_POINTS = 500;

    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysUserMapper userMapper;
    private final ChatConversationService conversationService;
    private final ChatMessageService messageService;
    private final ChatRealtimeBroadcaster broadcaster;
    private final ChatPresenceLookup presenceLookup;

    @Autowired
    public ChatGroupGovernanceService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            ChatRealtimeBroadcaster broadcaster,
            ObjectProvider<ChatPresenceLookup> presenceLookupProvider) {
        this(conversationMapper, participantMapper, messageMapper, userMapper,
                conversationService, messageService, broadcaster,
                presenceLookupProvider == null ? null : presenceLookupProvider.getIfAvailable());
    }

    public ChatGroupGovernanceService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysUserMapper userMapper,
            ChatConversationService conversationService,
            ChatMessageService messageService,
            ChatRealtimeBroadcaster broadcaster,
            ChatPresenceLookup presenceLookup) {
        this.conversationMapper = conversationMapper;
        this.participantMapper = participantMapper;
        this.messageMapper = messageMapper;
        this.userMapper = userMapper;
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.broadcaster = broadcaster;
        this.presenceLookup = presenceLookup;
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateAnnouncement(ChatIdentity actor, Long convId, String announcement) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null || !ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(400, "仅固定业务群支持设置群公告");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        if (!ChatConstants.MEMBER_ROLE_OWNER.equals(self.getMemberRole())
                || !ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())) {
            throw new BusinessException(403, "仅群主可发布或修改群公告");
        }
        String trimmed = announcement == null ? "" : announcement.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_ANNOUNCEMENT_CODE_POINTS) {
            throw new BusinessException(400, "群公告长度不能超过 " + MAX_ANNOUNCEMENT_CODE_POINTS + " 字");
        }
        LocalDateTime now = LocalDateTime.now();
        conv.setAnnouncement(trimmed.isEmpty() ? null : trimmed);
        conv.setAnnouncementUpdatedBy(actor.userId());
        conv.setAnnouncementUpdatedAt(now);
        conv.setUpdateTime(now);
        conversationMapper.updateById(conv);

        if (!trimmed.isEmpty()) {
            String tipText = actor.displayName() + " 更新了群公告：" + ChatMessageService.truncateCodePoints(trimmed, 80);
            BizChatMessage tip = new BizChatMessage();
            tip.setConversationId(convId);
            tip.setClientMsgId("ann-" + UUID.randomUUID());
            tip.setSenderIdentityType(ChatConstants.SENDER_SYSTEM);
            tip.setSenderRole(ChatConstants.SENDER_SYSTEM);
            tip.setSenderNameSnapshot("群公告");
            tip.setMsgType(ChatConstants.MSG_SYSTEM_TIP);
            tip.setContent(tipText);
            tip.setMentionAll(0);
            tip.setIsPinnedEssence(0);
            tip.setRecalled(0);
            tip.setCreateTime(now);
            messageMapper.insert(tip);

            if (tip.getId() != null) {
                conv.setLastMsgId(tip.getId());
            }
            conv.setLastMsgPreview(ChatMessageService.truncateCodePoints(tipText, 160));
            conv.setLastMsgTime(now);
            conversationMapper.updateById(conv);
        }

        broadcaster.broadcastToActiveMembers(convId, ChatWsFrame.of("CONV_UPDATED", convId, Map.of(
                "reason", "ANNOUNCEMENT_UPDATED",
                "announcement", trimmed
        )), null);
    }

    @Transactional(rollbackFor = Exception.class)
    public PinnedEssenceToggleVO togglePinnedEssence(ChatIdentity actor, Long msgId) {
        BizChatMessage msg = messageMapper.selectById(msgId);
        if (msg == null) {
            throw new BusinessException(404, "消息不存在");
        }
        BizChatConversation conv = conversationMapper.selectById(msg.getConversationId());
        if (conv == null || !ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(400, "仅固定业务群支持设置群精华置顶消息");
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, conv.getId());
        if (!ChatConstants.MEMBER_ROLE_OWNER.equals(self.getMemberRole())
                || !ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())) {
            throw new BusinessException(403, "仅群主可设置或取消群精华消息");
        }
        if (!ParticipantType.USER.name().equals(msg.getSenderIdentityType())
                || !Objects.equals(msg.getSenderUserId(), actor.userId())) {
            throw new BusinessException(403, "群主仅可将自己发出的消息设为群精华");
        }
        if (msg.getRecalled() != null && msg.getRecalled() == 1) {
            throw new BusinessException(400, "已撤回的消息无法设为群精华");
        }
        if (ChatConstants.MSG_SYSTEM_TIP.equals(msg.getMsgType())) {
            throw new BusinessException(400, "系统提示无法设为群精华");
        }

        boolean currentlyPinned = msg.getIsPinnedEssence() != null && msg.getIsPinnedEssence() == 1;
        Long currentCount = messageMapper.selectCount(new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, conv.getId())
                .eq(BizChatMessage::getIsPinnedEssence, 1)
                .eq(BizChatMessage::getRecalled, 0));
        int pinnedCount = currentCount == null ? 0 : currentCount.intValue();

        LocalDateTime now = LocalDateTime.now();
        if (currentlyPinned) {
            msg.setIsPinnedEssence(0);
            msg.setPinnedEssenceBy(null);
            msg.setPinnedEssenceAt(null);
            messageMapper.updateById(msg);
            pinnedCount = Math.max(0, pinnedCount - 1);
        } else {
            if (pinnedCount >= MAX_PINNED_ESSENCES_PER_GROUP) {
                throw new BusinessException(400, "每个群最多置顶 " + MAX_PINNED_ESSENCES_PER_GROUP + " 条群精华，请先取消一条旧精华");
            }
            msg.setIsPinnedEssence(1);
            msg.setPinnedEssenceBy(actor.userId());
            msg.setPinnedEssenceAt(now);
            messageMapper.updateById(msg);
            pinnedCount += 1;
        }

        broadcaster.broadcastToActiveMembers(conv.getId(), ChatWsFrame.of("CONV_UPDATED", conv.getId(), Map.of(
                "reason", "ESSENCE_CHANGED",
                "messageId", msg.getId(),
                "pinnedEssence", !currentlyPinned
        )), null);

        return new PinnedEssenceToggleVO(msg.getId(), conv.getId(), !currentlyPinned, msg.getPinnedEssenceAt(), pinnedCount);
    }

    /**
     * 获取当前群的置顶精华列表：
     * - 活跃成员（含晚入群的新成员）直览全部有效精华；
     * - 退群只读成员（READ_ONLY_LEFT）严格过滤仅保留 id <= left_at_msg_id 的精华。
     */
    public List<ChatMessageVO> listPinnedEssences(ChatIdentity actor, Long convId) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null || !ChatConstants.isGroupType(conv.getConvType())) {
            return List.of();
        }
        BizChatParticipant self = conversationService.requireParticipant(actor, convId);
        LambdaQueryWrapper<BizChatMessage> q = new LambdaQueryWrapper<BizChatMessage>()
                .eq(BizChatMessage::getConversationId, convId)
                .eq(BizChatMessage::getIsPinnedEssence, 1)
                .eq(BizChatMessage::getRecalled, 0)
                .orderByDesc(BizChatMessage::getPinnedEssenceAt)
                .orderByDesc(BizChatMessage::getId);

        List<BizChatMessage> rows = messageMapper.selectList(q);
        if (ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus())) {
            long leftAt = self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId();
            rows = rows.stream().filter(m -> m.getId() != null && m.getId() <= leftAt).toList();
        }
        return messageService.toMessageVOs(conv, self, actor, rows);
    }

    public List<ChatMemberVO> listGroupMembers(ChatIdentity actor, Long convId) {
        BizChatConversation conv = conversationMapper.selectById(convId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        conversationService.requireParticipant(actor, convId);
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE));

        List<ChatMemberVO> out = new ArrayList<>();
        for (BizChatParticipant p : parts) {
            if (!ParticipantType.USER.name().equals(p.getIdentityType())) {
                continue;
            }
            SysUser u = userMapper.selectById(p.getUserId());
            String key = "USER:" + p.getUserId();
            out.add(new ChatMemberVO(
                    p.getUserId(),
                    key,
                    ChatPermissionService.resolveDisplayName(u),
                    u == null ? null : u.getAvatar(),
                    p.getRoleCode(),
                    p.getMemberRole(),
                    p.getMembershipStatus(),
                    presenceLookup != null && presenceLookup.isOnline(key)
            ));
        }
        out.sort((a, b) -> {
            int ownerCmp = Boolean.compare(
                    ChatConstants.MEMBER_ROLE_OWNER.equals(b.memberRole()),
                    ChatConstants.MEMBER_ROLE_OWNER.equals(a.memberRole()));
            if (ownerCmp != 0) return ownerCmp;
            return Boolean.compare(b.online(), a.online());
        });
        return out;
    }
}
