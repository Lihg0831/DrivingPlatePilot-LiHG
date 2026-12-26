package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.dto.ChatConversationVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatGuestSession;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatGuestSessionMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
public class ChatConversationService {

    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final BizChatGuestSessionMapper guestSessionMapper;
    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final ChatPermissionService permissionService;
    private final ChatGuestSessionService guestSessionService;
    private final ChatGroupSyncService groupSyncService;
    private final ChatPresenceLookup presenceLookup;

    @Autowired
    public ChatConversationService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatGuestSessionMapper guestSessionMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatGroupSyncService groupSyncService,
            ObjectProvider<ChatPresenceLookup> presenceLookupProvider) {
        this(conversationMapper, participantMapper, messageMapper, guestSessionMapper,
                userMapper, schoolMapper, coachMapper, permissionService, guestSessionService,
                groupSyncService, presenceLookupProvider == null ? null : presenceLookupProvider.getIfAvailable());
    }

    public ChatConversationService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            BizChatGuestSessionMapper guestSessionMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            ChatPermissionService permissionService,
            ChatGuestSessionService guestSessionService,
            ChatGroupSyncService groupSyncService,
            ChatPresenceLookup presenceLookup) {
        this.conversationMapper = conversationMapper;
        this.participantMapper = participantMapper;
        this.messageMapper = messageMapper;
        this.guestSessionMapper = guestSessionMapper;
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.permissionService = permissionService;
        this.guestSessionService = guestSessionService;
        this.groupSyncService = groupSyncService;
        this.presenceLookup = presenceLookup;
    }

    @Transactional(rollbackFor = Exception.class)
    public ChatConversationVO openOrGetDirect(ChatIdentity actor, Long targetUserId) {
        SysUser target = permissionService.assertCanStartDirect(actor, targetUserId);
        String relationKey = ChatConstants.directRelationKey(actor.userId(), targetUserId);
        BizChatConversation conv = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getRelationKey, relationKey));

        Long convSchoolId = resolveDirectSchoolId(actor, target);
        LocalDateTime now = LocalDateTime.now();
        if (conv == null) {
            BizChatConversation created = new BizChatConversation();
            created.setConvType(ChatConstants.CONV_DIRECT);
            created.setRelationKey(relationKey);
            created.setSchoolId(convSchoolId);
            created.setStatus(ChatConstants.STATUS_ACTIVE);
            created.setCreateTime(now);
            created.setUpdateTime(now);
            try {
                conversationMapper.insert(created);
                conv = created;
            } catch (DuplicateKeyException ex) {
                conv = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                        .eq(BizChatConversation::getRelationKey, relationKey));
            }
        } else if (ChatConstants.STATUS_READ_ONLY.equals(conv.getStatus())) {
            // Permission check passed (e.g., renewed appointment), restore active
            conv.setStatus(ChatConstants.STATUS_ACTIVE);
            conv.setUpdateTime(now);
            conversationMapper.updateById(conv);
        }

        ensureParticipant(conv.getId(), ParticipantType.USER, actor.userId(), 0L, actor.roleCode());
        ensureParticipant(conv.getId(), ParticipantType.USER, target.getId(), 0L, target.getRoleCode());
        return toConversationVO(conv, actor);
    }

    @Transactional(rollbackFor = Exception.class)
    public ChatConversationVO openOrGetGuestInquiry(ChatIdentity actor, Long schoolId, Long coachId) {
        ChatPermissionService.InquiryTarget target = permissionService.assertCanStartGuestInquiry(actor, schoolId, coachId);
        SysSchool school = target.school();
        if (actor.isUser()) {
            return openOrGetDirect(actor, school.getUserId());
        }

        String relationKey = ChatConstants.guestInquiryRelationKey(actor.guestSessionId(), school.getId());
        BizChatConversation conv = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getRelationKey, relationKey));
        LocalDateTime now = LocalDateTime.now();
        if (conv == null) {
            guestSessionService.assertInquiryQuota(actor.guestSessionId());
            BizChatConversation created = new BizChatConversation();
            created.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
            created.setRelationKey(relationKey);
            created.setSchoolId(school.getId());
            created.setStatus(ChatConstants.STATUS_ACTIVE);
            created.setCreateTime(now);
            created.setUpdateTime(now);
            try {
                conversationMapper.insert(created);
                conv = created;
            } catch (DuplicateKeyException ex) {
                conv = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                        .eq(BizChatConversation::getRelationKey, relationKey));
            }
        }
        ensureParticipant(conv.getId(), ParticipantType.GUEST, 0L, actor.guestSessionId(), ChatConstants.ROLE_GUEST);
        ensureParticipant(conv.getId(), ParticipantType.USER, school.getUserId(), 0L, Roles.SCHOOL);
        return toConversationVO(conv, actor);
    }

    public List<ChatConversationVO> listMyConversations(ChatIdentity actor) {
        groupSyncService.syncForIdentity(actor);
        LambdaQueryWrapper<BizChatParticipant> q = new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, actor.type().name());
        if (actor.isUser()) {
            q.eq(BizChatParticipant::getUserId, actor.userId());
        } else {
            q.eq(BizChatParticipant::getGuestSessionId, actor.guestSessionId());
        }
        List<BizChatParticipant> myParts = participantMapper.selectList(q);
        List<ChatConversationVO> result = new ArrayList<>();
        for (BizChatParticipant part : myParts) {
            BizChatConversation conv = conversationMapper.selectById(part.getConversationId());
            if (conv != null) {
                result.add(toConversationVO(conv, actor));
            }
        }
        result.sort(Comparator
                .comparing(ChatConversationVO::pinned).reversed()
                .thenComparing(ChatConversationVO::lastMsgTime, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ChatConversationVO::id, Comparator.reverseOrder()));
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public ChatConversationVO updateSettings(ChatIdentity actor, Long convId, Boolean pinned, Boolean muted) {
        BizChatParticipant self = requireParticipant(actor, convId);
        if (pinned != null) {
            self.setPinned(pinned ? 1 : 0);
        }
        if (muted != null) {
            self.setMuted(muted ? 1 : 0);
        }
        self.setUpdateTime(LocalDateTime.now());
        participantMapper.updateById(self);
        BizChatConversation conv = conversationMapper.selectById(convId);
        return toConversationVO(conv, actor);
    }

    public BizChatParticipant requireParticipant(ChatIdentity actor, Long convId) {
        if (actor == null || convId == null) {
            throw new BusinessException(403, "无权访问该会话");
        }
        LambdaQueryWrapper<BizChatParticipant> q = new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getIdentityType, actor.type().name());
        if (actor.isUser()) {
            q.eq(BizChatParticipant::getUserId, actor.userId());
        } else {
            q.eq(BizChatParticipant::getGuestSessionId, actor.guestSessionId());
        }
        BizChatParticipant self = participantMapper.selectOne(q);
        if (self == null) {
            throw new BusinessException(403, "您不是该会话的成员");
        }
        return self;
    }

    public ChatConversationVO toConversationVO(BizChatConversation conv, ChatIdentity actor) {
        List<BizChatParticipant> allParts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conv.getId()));
        BizChatParticipant self = null;
        BizChatParticipant peer = null;
        int activeMembers = 0;
        for (BizChatParticipant p : allParts) {
            if (ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) {
                activeMembers++;
            }
            boolean isSelf = actor.type().name().equals(p.getIdentityType())
                    && Objects.equals(actor.participantUserId(), p.getUserId())
                    && Objects.equals(actor.participantGuestSessionId(), p.getGuestSessionId());
            if (isSelf) {
                self = p;
            } else if (peer == null) {
                peer = p;
            }
        }

        String title = conv.getTitle();
        String peerRole = null;
        Long peerUserId = null;
        Long peerGuestId = null;
        String peerIdentityKey = null;
        String peerAvatar = null;
        boolean online = false;
        Long peerLastReadMsgId = null;

        if (!ChatConstants.isGroupType(conv.getConvType()) && peer != null) {
            peerRole = peer.getRoleCode();
            peerLastReadMsgId = peer.getLastReadMsgId();
            if (ParticipantType.GUEST.name().equals(peer.getIdentityType())) {
                peerGuestId = peer.getGuestSessionId();
                peerIdentityKey = "GUEST:" + peerGuestId;
                BizChatGuestSession gs = guestSessionMapper.selectById(peerGuestId);
                title = gs != null ? gs.getDisplayName() : "访客";
            } else {
                peerUserId = peer.getUserId();
                peerIdentityKey = "USER:" + peerUserId;
                SysUser pu = userMapper.selectById(peerUserId);
                if (Roles.SCHOOL.equals(peerRole) && conv.getSchoolId() != null) {
                    SysSchool s = schoolMapper.selectById(conv.getSchoolId());
                    title = s != null ? ChatPermissionService.schoolShortName(s) : ChatPermissionService.resolveDisplayName(pu);
                } else {
                    title = ChatPermissionService.resolveDisplayName(pu);
                }
                peerAvatar = pu == null ? null : pu.getAvatar();
            }
            online = presenceLookup != null && peerIdentityKey != null && presenceLookup.isOnline(peerIdentityKey);
        }

        String schoolName = "";
        if (conv.getSchoolId() != null) {
            SysSchool s = schoolMapper.selectById(conv.getSchoolId());
            schoolName = ChatPermissionService.schoolShortName(s);
        }

        return new ChatConversationVO(
                conv.getId(),
                conv.getConvType(),
                conv.getStatus(),
                title == null || title.isBlank() ? "聊天会话" : title,
                peerRole,
                peerUserId,
                peerGuestId,
                peerIdentityKey,
                peerAvatar,
                schoolName,
                conv.getSchoolId(),
                conv.getCoachId(),
                online,
                self == null ? ChatConstants.MEMBER_ROLE_MEMBER : self.getMemberRole(),
                self == null ? ChatConstants.MEMBERSHIP_ACTIVE : self.getMembershipStatus(),
                activeMembers,
                self == null || self.getUnreadCount() == null ? 0 : self.getUnreadCount(),
                self == null || self.getMentionUnreadCount() == null ? 0 : self.getMentionUnreadCount(),
                self != null && self.getPinned() != null && self.getPinned() == 1,
                self != null && self.getMuted() != null && self.getMuted() == 1,
                conv.getAnnouncement(),
                conv.getLastMsgId(),
                conv.getLastMsgPreview(),
                conv.getLastMsgTime(),
                self == null ? 0L : (self.getLastReadMsgId() == null ? 0L : self.getLastReadMsgId()),
                peerLastReadMsgId
        );
    }

    private Long resolveDirectSchoolId(ChatIdentity actor, SysUser target) {
        if (Roles.SCHOOL.equals(target.getRoleCode())) {
            SysSchool s = permissionService.findSchoolByUserId(target.getId());
            if (s != null) {
                return s.getId();
            }
        }
        if (Roles.SCHOOL.equals(actor.roleCode())) {
            SysSchool s = permissionService.findSchoolByUserId(actor.userId());
            if (s != null) {
                return s.getId();
            }
        }
        return actor.schoolId() != null ? actor.schoolId() : target.getSchoolId();
    }

    private void ensureParticipant(Long convId, ParticipantType type, Long userId, Long guestId, String roleCode) {
        BizChatParticipant existing = participantMapper.selectOne(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getIdentityType, type.name())
                .eq(BizChatParticipant::getUserId, userId)
                .eq(BizChatParticipant::getGuestSessionId, guestId));
        if (existing != null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        BizChatParticipant p = new BizChatParticipant();
        p.setConversationId(convId);
        p.setIdentityType(type.name());
        p.setUserId(userId);
        p.setGuestSessionId(guestId);
        p.setRoleCode(roleCode);
        p.setMemberRole(ChatConstants.MEMBER_ROLE_MEMBER);
        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        p.setJoinedAtMsgId(0L);
        p.setUnreadCount(0);
        p.setMentionUnreadCount(0);
        p.setLastReadMsgId(0L);
        p.setPinned(0);
        p.setMuted(0);
        p.setJoinedAt(now);
        p.setUpdateTime(now);
        try {
            participantMapper.insert(p);
        } catch (DuplicateKeyException ignored) {
        }
    }
}
