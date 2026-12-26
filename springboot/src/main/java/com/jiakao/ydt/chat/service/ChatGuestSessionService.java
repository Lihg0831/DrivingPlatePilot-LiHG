package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.dto.GuestClaimResultVO;
import com.jiakao.ydt.chat.dto.GuestSessionVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatGuestSession;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatGuestSessionMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ChatGuestSessionService {

    public static final int GUEST_SESSION_TTL_DAYS = 7;
    public static final int MAX_SCHOOL_INQUIRIES_PER_GUEST = 5;
    public static final int MAX_MESSAGES_PER_MINUTE = 10;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BizChatGuestSessionMapper guestSessionMapper;
    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final ChatStateStore stateStore;
    private final ChatRealtimeBroadcaster broadcaster;

    @Autowired
    public ChatGuestSessionService(
            BizChatGuestSessionMapper guestSessionMapper,
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            ChatStateStore stateStore,
            ObjectProvider<ChatRealtimeBroadcaster> broadcasterProvider) {
        this(guestSessionMapper, conversationMapper, participantMapper, messageMapper,
                studentMapper, userMapper, schoolMapper, stateStore,
                broadcasterProvider == null ? null : broadcasterProvider.getIfAvailable());
    }

    public ChatGuestSessionService(
            BizChatGuestSessionMapper guestSessionMapper,
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            ChatStateStore stateStore) {
        this(guestSessionMapper, conversationMapper, participantMapper, messageMapper,
                studentMapper, userMapper, null, stateStore, (ChatRealtimeBroadcaster) null);
    }

    public ChatGuestSessionService(
            BizChatGuestSessionMapper guestSessionMapper,
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            ChatStateStore stateStore) {
        this(guestSessionMapper, conversationMapper, participantMapper, messageMapper,
                studentMapper, userMapper, schoolMapper, stateStore, (ChatRealtimeBroadcaster) null);
    }

    public ChatGuestSessionService(
            BizChatGuestSessionMapper guestSessionMapper,
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            ChatStateStore stateStore,
            ChatRealtimeBroadcaster broadcaster) {
        this.guestSessionMapper = guestSessionMapper;
        this.conversationMapper = conversationMapper;
        this.participantMapper = participantMapper;
        this.messageMapper = messageMapper;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.stateStore = stateStore;
        this.broadcaster = broadcaster;
    }

    @Transactional(rollbackFor = Exception.class)
    public GuestSessionVO createOrRenew(String existingToken, String clientIp) {
        LocalDateTime now = LocalDateTime.now();
        if (existingToken != null && !existingToken.isBlank()) {
            String hash = sha256Hex(existingToken.trim());
            BizChatGuestSession existing = guestSessionMapper.selectOne(new LambdaQueryWrapper<BizChatGuestSession>()
                    .eq(BizChatGuestSession::getTokenHash, hash));
            if (existing != null
                    && existing.getClaimedUserId() == null
                    && existing.getExpireTime() != null
                    && existing.getExpireTime().isAfter(now)) {
                existing.setLastActiveTime(now);
                existing.setExpireTime(now.plusDays(GUEST_SESSION_TTL_DAYS));
                guestSessionMapper.updateById(existing);
                return new GuestSessionVO(existingToken.trim(), existing.getId(), existing.getDisplayName(), existing.getExpireTime());
            }
        }

        byte[] rawBytes = new byte[32];
        SECURE_RANDOM.nextBytes(rawBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes);
        String tokenHash = sha256Hex(rawToken);
        String suffix = tokenHash.substring(0, 4).toUpperCase();

        BizChatGuestSession created = new BizChatGuestSession();
        created.setTokenHash(tokenHash);
        created.setDisplayName("访客#" + suffix);
        created.setClientIpHash(clientIp == null || clientIp.isBlank() ? null : sha256Hex(clientIp.trim()));
        created.setLastActiveTime(now);
        created.setExpireTime(now.plusDays(GUEST_SESSION_TTL_DAYS));
        created.setCreateTime(now);
        guestSessionMapper.insert(created);
        return new GuestSessionVO(rawToken, created.getId(), created.getDisplayName(), created.getExpireTime());
    }

    public BizChatGuestSession validateToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new BusinessException(401, "游客咨询令牌缺失");
        }
        String hash = sha256Hex(rawToken.trim());
        BizChatGuestSession gs = guestSessionMapper.selectOne(new LambdaQueryWrapper<BizChatGuestSession>()
                .eq(BizChatGuestSession::getTokenHash, hash));
        if (gs == null) {
            throw new BusinessException(401, "游客咨询会话无效，请刷新页面重试");
        }
        if (gs.getClaimedUserId() != null) {
            throw new BusinessException(401, "该咨询会话已关联至学员账号，请登录后继续沟通");
        }
        LocalDateTime now = LocalDateTime.now();
        if (gs.getExpireTime() == null || !gs.getExpireTime().isAfter(now)) {
            throw new BusinessException(401, "游客咨询会话已过期，请重新开启咨询");
        }
        gs.setLastActiveTime(now);
        gs.setExpireTime(now.plusDays(GUEST_SESSION_TTL_DAYS));
        guestSessionMapper.updateById(gs);
        return gs;
    }

    public void assertMessageRateLimit(Long guestSessionId, String clientIp) {
        boolean tokenOk = stateStore.tryAcquireRateLimit(
                "chat:rl:guest:" + guestSessionId, MAX_MESSAGES_PER_MINUTE, Duration.ofMinutes(1));
        boolean ipOk = clientIp == null || clientIp.isBlank() || stateStore.tryAcquireRateLimit(
                "chat:rl:ip:" + sha256Hex(clientIp.trim()).substring(0, 16), MAX_MESSAGES_PER_MINUTE * 2, Duration.ofMinutes(1));
        if (!tokenOk || !ipOk) {
            throw new BusinessException(429, "发送过于频繁，请稍后再试");
        }
    }

    public void assertInquiryQuota(Long guestSessionId) {
        Long count = participantMapper.selectCount(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.GUEST.name())
                .eq(BizChatParticipant::getGuestSessionId, guestSessionId));
        if (count != null && count >= MAX_SCHOOL_INQUIRIES_PER_GUEST) {
            throw new BusinessException(400, "单次访客会话最多同时咨询 " + MAX_SCHOOL_INQUIRIES_PER_GUEST + " 家驾校，注册登录后即可无限制咨询");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public GuestClaimResultVO claimForStudent(SecurityUser su, String rawGuestToken) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员账号可认领游客咨询会话");
        }
        if (rawGuestToken == null || rawGuestToken.isBlank()) {
            return new GuestClaimResultVO(0, 0, 0);
        }
        String hash = sha256Hex(rawGuestToken.trim());
        BizChatGuestSession gs = guestSessionMapper.selectOne(new LambdaQueryWrapper<BizChatGuestSession>()
                .eq(BizChatGuestSession::getTokenHash, hash));
        if (gs == null || gs.getClaimedUserId() != null) {
            return new GuestClaimResultVO(0, 0, 0);
        }

        SysUser user = userMapper.selectById(su.getId());
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            throw new BusinessException(403, "账号不存在或已停用");
        }
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId()));
        Long enrolledSchoolId = student != null ? student.getSchoolId() : user.getSchoolId();

        LocalDateTime now = LocalDateTime.now();
        gs.setClaimedUserId(su.getId());
        gs.setClaimedAt(now);
        guestSessionMapper.updateById(gs);

        List<BizChatParticipant> guestParts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.GUEST.name())
                .eq(BizChatParticipant::getGuestSessionId, gs.getId()));
        int claimed = 0;
        int activeUpgraded = 0;
        int readOnlyArchived = 0;
        String claimedDisplayName = ChatPermissionService.resolveDisplayName(user) + "（访客阶段）";

        for (BizChatParticipant gp : guestParts) {
            BizChatConversation conv = conversationMapper.selectById(gp.getConversationId());
            if (conv == null || !ChatConstants.CONV_GUEST_INQUIRY.equals(conv.getConvType())) {
                continue;
            }
            boolean isCrossSchool = enrolledSchoolId != null && !Objects.equals(enrolledSchoolId, conv.getSchoolId());

            // Transfer participant ownership from GUEST to USER
            gp.setIdentityType(ParticipantType.USER.name());
            gp.setUserId(su.getId());
            gp.setGuestSessionId(0L);
            gp.setRoleCode(Roles.STUDENT);
            gp.setUpdateTime(now);
            participantMapper.updateById(gp);

            // Migrate guest-authored messages in this conversation so they render on the student's right side (mine=true)
            List<BizChatMessage> guestMsgs = messageMapper.selectList(new LambdaQueryWrapper<BizChatMessage>()
                    .eq(BizChatMessage::getConversationId, conv.getId())
                    .eq(BizChatMessage::getSenderIdentityType, ParticipantType.GUEST.name())
                    .eq(BizChatMessage::getSenderGuestSessionId, gs.getId()));
            if (guestMsgs != null) {
                for (BizChatMessage gm : guestMsgs) {
                    gm.setSenderIdentityType(ParticipantType.USER.name());
                    gm.setSenderUserId(su.getId());
                    gm.setSenderGuestSessionId(null);
                    gm.setSenderRole(Roles.STUDENT);
                    gm.setSenderNameSnapshot(claimedDisplayName);
                    messageMapper.updateById(gm);
                }
            }

            if (isCrossSchool) {
                conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                conv.setUpdateTime(now);
                insertSystemTip(conv, "以上为您登录前（访客阶段）的咨询记录；因您已报名其他驾校，当前咨询会话已转为只读归档");
                claimed++;
                readOnlyArchived++;
                continue;
            }

            boolean schoolDisabled = false;
            if (schoolMapper != null && conv.getSchoolId() != null) {
                SysSchool school = schoolMapper.selectById(conv.getSchoolId());
                if (school != null && school.getStatus() != null && school.getStatus() == 0) {
                    schoolDisabled = true;
                }
            }

            // Find peer school userId
            BizChatParticipant schoolPeer = participantMapper.selectOne(new LambdaQueryWrapper<BizChatParticipant>()
                    .eq(BizChatParticipant::getConversationId, conv.getId())
                    .eq(BizChatParticipant::getRoleCode, Roles.SCHOOL));
            if (schoolPeer != null && schoolPeer.getUserId() != null && schoolPeer.getUserId() > 0) {
                String directKey = ChatConstants.directRelationKey(su.getId(), schoolPeer.getUserId());
                BizChatConversation existingDirect = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                        .eq(BizChatConversation::getRelationKey, directKey));
                if (existingDirect == null) {
                    conv.setConvType(ChatConstants.CONV_DIRECT);
                    conv.setRelationKey(directKey);
                    conv.setStatus(schoolDisabled ? ChatConstants.STATUS_READ_ONLY : ChatConstants.STATUS_ACTIVE);
                    conv.setUpdateTime(now);
                    insertSystemTip(conv, schoolDisabled
                            ? "游客咨询已关联至当前学员账号（目标驾校当前已停用，会话保持只读）"
                            : "游客咨询已关联至当前学员账号");
                    claimed++;
                    if (schoolDisabled) {
                        readOnlyArchived++;
                    } else {
                        activeUpgraded++;
                    }
                } else {
                    conv.setStatus(ChatConstants.STATUS_CLOSED);
                    conv.setUpdateTime(now);
                    insertSystemTip(conv, "该游客咨询已归档保留，请在当前驾校主会话继续沟通");
                    claimed++;
                    readOnlyArchived++;
                }
            } else {
                conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                conv.setUpdateTime(now);
                conversationMapper.updateById(conv);
                claimed++;
                readOnlyArchived++;
            }
        }
        return new GuestClaimResultVO(claimed, activeUpgraded, readOnlyArchived);
    }

    private void insertSystemTip(BizChatConversation conv, String content) {
        if (conv == null || conv.getId() == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        BizChatMessage tip = new BizChatMessage();
        tip.setConversationId(conv.getId());
        tip.setClientMsgId("sys-" + UUID.randomUUID());
        tip.setSenderIdentityType(ChatConstants.SENDER_SYSTEM);
        tip.setSenderRole(ChatConstants.SENDER_SYSTEM);
        tip.setSenderNameSnapshot("系统提示");
        tip.setMsgType(ChatConstants.MSG_SYSTEM_TIP);
        tip.setContent(content);
        tip.setMentionAll(0);
        tip.setIsPinnedEssence(0);
        tip.setRecalled(0);
        tip.setCreateTime(now);
        messageMapper.insert(tip);

        if (tip.getId() != null) {
            conv.setLastMsgId(tip.getId());
        }
        conv.setLastMsgPreview(ChatMessageService.truncateCodePoints(content, 160));
        conv.setLastMsgTime(now);
        conv.setUpdateTime(now);
        conversationMapper.updateById(conv);

        if (broadcaster != null) {
            broadcaster.broadcastToActiveMembers(conv.getId(),
                    ChatWsFrame.of("CONV_UPDATED", conv.getId(), Map.of("reason", "GUEST_CLAIMED")), null);
        }
    }

    public Map<Long, Long> findClaimedUserIds(Set<Long> guestSessionIds) {
        if (guestSessionIds == null || guestSessionIds.isEmpty()) {
            return Map.of();
        }
        List<BizChatGuestSession> sessions = guestSessionMapper.selectBatchIds(guestSessionIds);
        if (sessions == null || sessions.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> map = new HashMap<>();
        for (BizChatGuestSession s : sessions) {
            if (s != null && s.getId() != null && s.getClaimedUserId() != null) {
                map.put(s.getId(), s.getClaimedUserId());
            }
        }
        return map;
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
