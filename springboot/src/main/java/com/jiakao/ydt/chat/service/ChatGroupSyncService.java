package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 固定业务群（驾校-教练协同群 / 教练-学员练车群）自动同步与关系变更只读归档引擎。
 */
@Slf4j
@Service
public class ChatGroupSyncService {

    private final BizChatConversationMapper conversationMapper;
    private final BizChatParticipantMapper participantMapper;
    private final BizChatMessageMapper messageMapper;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final ChatPermissionService permissionService;
    private final ChatSessionEvictor sessionEvictor;
    private final ChatPresenceLookup presenceLookup;
    private final BizChatGuestSessionMapper guestSessionMapper;
    private final ChatRealtimeBroadcaster broadcaster;

    @Autowired
    public ChatGroupSyncService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            ChatPermissionService permissionService,
            ObjectProvider<ChatSessionEvictor> sessionEvictorProvider,
            ObjectProvider<ChatPresenceLookup> presenceLookupProvider,
            ObjectProvider<BizChatGuestSessionMapper> guestSessionMapperProvider,
            ObjectProvider<ChatRealtimeBroadcaster> broadcasterProvider) {
        this(conversationMapper, participantMapper, messageMapper, userMapper, studentMapper,
                coachMapper, schoolMapper, permissionService,
                sessionEvictorProvider == null ? null : sessionEvictorProvider.getIfAvailable(),
                presenceLookupProvider == null ? null : presenceLookupProvider.getIfAvailable(),
                guestSessionMapperProvider == null ? null : guestSessionMapperProvider.getIfAvailable(),
                broadcasterProvider == null ? null : broadcasterProvider.getIfAvailable());
    }

    public ChatGroupSyncService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            ChatPermissionService permissionService,
            ChatSessionEvictor sessionEvictor,
            ChatPresenceLookup presenceLookup) {
        this(conversationMapper, participantMapper, messageMapper, userMapper, studentMapper,
                coachMapper, schoolMapper, permissionService, sessionEvictor, presenceLookup,
                (BizChatGuestSessionMapper) null, (ChatRealtimeBroadcaster) null);
    }

    public ChatGroupSyncService(
            BizChatConversationMapper conversationMapper,
            BizChatParticipantMapper participantMapper,
            BizChatMessageMapper messageMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            ChatPermissionService permissionService,
            ChatSessionEvictor sessionEvictor,
            ChatPresenceLookup presenceLookup,
            BizChatGuestSessionMapper guestSessionMapper,
            ChatRealtimeBroadcaster broadcaster) {
        this.conversationMapper = conversationMapper;
        this.participantMapper = participantMapper;
        this.messageMapper = messageMapper;
        this.userMapper = userMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.permissionService = permissionService;
        this.sessionEvictor = sessionEvictor;
        this.presenceLookup = presenceLookup;
        this.guestSessionMapper = guestSessionMapper;
        this.broadcaster = broadcaster;
    }

    /**
     * 打开会话列表时的幂等自检校准，确保老数据或直接改库后仍能自动建群并校准成员。
     */
    public void syncForIdentity(ChatIdentity actor) {
        if (actor == null || actor.isGuest()) {
            return;
        }
        try {
            String role = actor.roleCode();
            if (Roles.SCHOOL.equals(role)) {
                SysSchool school = permissionService.findSchoolByUserId(actor.userId());
                if (school != null && (school.getStatus() == null || school.getStatus() == 1)) {
                    syncSchoolCoachGroup(school.getId());
                }
            } else if (Roles.COACH.equals(role)) {
                SysCoach coach = permissionService.findCoachByUserId(actor.userId());
                if (coach != null) {
                    if (coach.getSchoolId() != null) {
                        syncSchoolCoachGroup(coach.getSchoolId());
                    }
                    syncCoachStudentGroup(coach.getId());
                }
            } else if (Roles.STUDENT.equals(role)) {
                SysStudent st = permissionService.findStudentByUserId(actor.userId());
                if (st != null && st.getCoachId() != null && (st.getLearningStage() == null || st.getLearningStage() < 5)) {
                    syncCoachStudentGroup(st.getCoachId());
                }
            }
        } catch (RuntimeException ex) {
            log.warn("chat_group_sync_for_identity_error userId={} error={}", actor.userId(), ex.getMessage());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BizChatConversation syncSchoolCoachGroup(Long schoolId) {
        if (schoolId == null) {
            return null;
        }
        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null) {
            return null;
        }
        boolean schoolActive = school.getStatus() == null || school.getStatus() == 1;
        String relationKey = ChatConstants.schoolCoachGroupRelationKey(schoolId);
        String groupTitle = ChatPermissionService.schoolShortName(school) + " · 教练协同群";

        BizChatConversation conv = findOrCreateGroup(
                relationKey, ChatConstants.CONV_SCHOOL_COACH_GROUP, groupTitle, schoolId, null,
                schoolActive ? ChatConstants.STATUS_ACTIVE : ChatConstants.STATUS_READ_ONLY);
        if (conv == null) {
            return null;
        }
        if (conv.getTitle() == null || !conv.getTitle().equals(groupTitle)) {
            conv.setTitle(groupTitle);
            conversationMapper.updateById(conv);
        }
        ensureGroupMember(conv, school.getUserId(), Roles.SCHOOL, ChatConstants.MEMBER_ROLE_OWNER, true);

        List<SysCoach> coaches = coachMapper.selectList(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getSchoolId, schoolId));
        for (SysCoach c : coaches) {
            SysUser cu = userMapper.selectById(c.getUserId());
            if (cu != null && (cu.getStatus() == null || cu.getStatus() == 1)) {
                ensureGroupMember(conv, cu.getId(), Roles.COACH, ChatConstants.MEMBER_ROLE_MEMBER, false);
            }
        }
        return conv;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BizChatConversation syncCoachStudentGroup(Long coachId) {
        if (coachId == null) {
            return null;
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null) {
            return null;
        }
        SysUser coachUser = userMapper.selectById(coach.getUserId());
        if (coachUser == null) {
            return null;
        }
        String coachName = ChatPermissionService.resolveDisplayName(coachUser);
        String relationKey = ChatConstants.coachStudentGroupRelationKey(coachId);
        String groupTitle = coachName + " · 练车群";

        BizChatConversation conv = findOrCreateGroup(
                relationKey, ChatConstants.CONV_COACH_STUDENT_GROUP, groupTitle,
                coach.getSchoolId(), coachId, ChatConstants.STATUS_ACTIVE);
        if (conv == null) {
            return null;
        }
        ensureGroupMember(conv, coachUser.getId(), Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, true);

        List<SysStudent> students = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getCoachId, coachId));
        for (SysStudent st : students) {
            if (st.getLearningStage() != null && st.getLearningStage() >= 5) {
                continue;
            }
            SysUser su = userMapper.selectById(st.getUserId());
            if (su != null && (su.getStatus() == null || su.getStatus() == 1)) {
                ensureGroupMember(conv, su.getId(), Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, false);
            }
        }
        return conv;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onStudentEnrolled(Long studentUserId, Long schoolId, Long coachId) {
        if (studentUserId == null) {
            return;
        }
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, studentUserId));
        LocalDateTime now = LocalDateTime.now();
        SysStudent student = permissionService.findStudentByUserId(studentUserId);

        for (BizChatParticipant p : parts) {
            BizChatConversation conv = conversationMapper.selectById(p.getConversationId());
            if (conv == null) {
                continue;
            }
            // 1. Freeze previous cross-school DIRECT inquiry conversations for this student
            if (schoolId != null
                    && ChatConstants.CONV_DIRECT.equals(conv.getConvType())
                    && conv.getSchoolId() != null
                    && !Objects.equals(conv.getSchoolId(), schoolId)
                    && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                conv.setUpdateTime(now);
                insertSystemTip(conv, "学员已报名其他驾校，本咨询会话已自动转为只读归档");
                continue;
            }
            // 2. If student reassigned to another coach, mark previous COACH_STUDENT_GROUP as READ_ONLY_LEFT
            if (coachId != null
                    && ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType())
                    && conv.getCoachId() != null
                    && !Objects.equals(conv.getCoachId(), coachId)
                    && ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) {
                p.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
                p.setLeftAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                p.setUpdateTime(now);
                participantMapper.updateById(p);
                insertSystemTip(conv, "学员已更换带教教练，已离开当前练车群");
                continue;
            }
            // 3. Freeze old coach DIRECT chat if no longer bound and no active appointment
            if (coachId != null
                    && student != null
                    && ChatConstants.CONV_DIRECT.equals(conv.getConvType())
                    && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                BizChatParticipant peer = findPeerParticipant(conv.getId(), studentUserId);
                if (peer != null && Roles.COACH.equals(peer.getRoleCode()) && peer.getUserId() != null) {
                    SysCoach oldCoach = permissionService.findCoachByUserId(peer.getUserId());
                    if (oldCoach != null
                            && !Objects.equals(oldCoach.getId(), coachId)
                            && !permissionService.hasActiveAppointment(student.getId(), oldCoach.getId())) {
                        conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                        conv.setUpdateTime(now);
                        insertSystemTip(conv, "带教关系已变更，原私聊会话已转为只读归档");
                    }
                }
            }
        }
        // 4. Join bound coach's group with current msg watermark
        if (coachId != null) {
            BizChatConversation group = syncCoachStudentGroup(coachId);
            if (group != null) {
                ensureGroupMember(group, studentUserId, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, false);
            }
        }
    }

    /**
     * 学员审批通过更换带教教练：归档原教练群、冻结无活跃预约的原教练私聊、加入新教练练车群（包 2 §6.1）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onStudentCoachChanged(
            Long schoolId, Long fromCoachId, Long toCoachId, Long studentId, Long studentUserId) {
        Long effectiveUserId = studentUserId;
        SysStudent student = studentId != null ? studentMapper.selectById(studentId) : null;
        if (effectiveUserId == null && student != null) {
            effectiveUserId = student.getUserId();
        }
        if (effectiveUserId == null) {
            return;
        }
        if (student == null) {
            student = permissionService.findStudentByUserId(effectiveUserId);
        }
        Long effectiveStudentId = studentId != null ? studentId : (student != null ? student.getId() : null);

        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, effectiveUserId));
        LocalDateTime now = LocalDateTime.now();

        for (BizChatParticipant p : parts) {
            BizChatConversation conv = conversationMapper.selectById(p.getConversationId());
            if (conv == null) {
                continue;
            }
            if (ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType())
                    && ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())
                    && ((fromCoachId != null && Objects.equals(conv.getCoachId(), fromCoachId))
                    || (toCoachId != null && conv.getCoachId() != null && !Objects.equals(conv.getCoachId(), toCoachId)))) {
                p.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
                p.setLeftAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                p.setUpdateTime(now);
                participantMapper.updateById(p);
                insertSystemTip(conv, "学员已更换带教教练，已离开当前练车群");
                continue;
            }
            if (ChatConstants.CONV_DIRECT.equals(conv.getConvType())
                    && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                BizChatParticipant peer = findPeerParticipant(conv.getId(), effectiveUserId);
                if (peer != null && Roles.COACH.equals(peer.getRoleCode()) && peer.getUserId() != null) {
                    SysCoach oldCoach = permissionService.findCoachByUserId(peer.getUserId());
                    boolean isOldCoach = oldCoach != null
                            && ((fromCoachId != null && Objects.equals(oldCoach.getId(), fromCoachId))
                            || (toCoachId != null && !Objects.equals(oldCoach.getId(), toCoachId)));
                    if (isOldCoach && (effectiveStudentId == null
                            || !permissionService.hasActiveAppointment(effectiveStudentId, oldCoach.getId()))) {
                        conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                        conv.setUpdateTime(now);
                        insertSystemTip(conv, "学员已更换带教教练，原私聊会话已转为只读归档");
                    }
                }
            }
        }

        if (toCoachId != null) {
            BizChatConversation newGroup = syncCoachStudentGroup(toCoachId);
            if (newGroup != null) {
                ensureGroupMember(newGroup, effectiveUserId, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, false);
            }
        }
    }

    /**
     * 学员审批通过退学：退出原教练练车群并冻结与原驾校及原教练的私聊会话（包 2 §6.1）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onStudentWithdrawn(Long schoolId, Long coachId, Long studentId, Long studentUserId) {
        Long effectiveUserId = studentUserId;
        if (effectiveUserId == null && studentId != null) {
            SysStudent st = studentMapper.selectById(studentId);
            if (st != null) {
                effectiveUserId = st.getUserId();
            }
        }
        if (effectiveUserId == null) {
            return;
        }
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, effectiveUserId));
        LocalDateTime now = LocalDateTime.now();

        for (BizChatParticipant p : parts) {
            BizChatConversation conv = conversationMapper.selectById(p.getConversationId());
            if (conv == null) {
                continue;
            }
            if (ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType())
                    && ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) {
                p.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
                p.setLeftAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                p.setUpdateTime(now);
                participantMapper.updateById(p);
                insertSystemTip(conv, "学员已办理退学，已自动退出当前练车群");
                continue;
            }
            if (ChatConstants.CONV_DIRECT.equals(conv.getConvType())
                    && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                boolean shouldFreeze = schoolId != null && Objects.equals(conv.getSchoolId(), schoolId);
                if (!shouldFreeze) {
                    BizChatParticipant peer = findPeerParticipant(conv.getId(), effectiveUserId);
                    if (peer != null && peer.getUserId() != null) {
                        if (Roles.COACH.equals(peer.getRoleCode())) {
                            SysCoach peerCoach = permissionService.findCoachByUserId(peer.getUserId());
                            shouldFreeze = peerCoach == null
                                    || Objects.equals(peerCoach.getId(), coachId)
                                    || (schoolId != null && Objects.equals(peerCoach.getSchoolId(), schoolId));
                        } else if (Roles.SCHOOL.equals(peer.getRoleCode())) {
                            SysSchool peerSchool = permissionService.findSchoolByUserId(peer.getUserId());
                            shouldFreeze = peerSchool == null
                                    || (schoolId != null && Objects.equals(peerSchool.getId(), schoolId));
                        }
                    }
                }
                if (shouldFreeze) {
                    conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                    conv.setUpdateTime(now);
                    insertSystemTip(conv, "学员已办理退学，本会话已自动转为只读归档");
                }
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onAppointmentStatusChanged(Long studentId, Long coachId) {
        if (studentId == null || coachId == null) {
            return;
        }
        SysStudent st = studentMapper.selectById(studentId);
        SysCoach coach = coachMapper.selectById(coachId);
        if (st == null || coach == null) {
            return;
        }
        // Bound student-coach 1v1 is never frozen by appointment completion
        if (Objects.equals(st.getCoachId(), coach.getId())) {
            return;
        }
        String relationKey = ChatConstants.directRelationKey(st.getUserId(), coach.getUserId());
        BizChatConversation conv = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getRelationKey, relationKey));
        if (conv == null) {
            return;
        }
        boolean hasActive = permissionService.hasActiveAppointment(studentId, coachId);
        LocalDateTime now = LocalDateTime.now();
        if (hasActive && ChatConstants.STATUS_READ_ONLY.equals(conv.getStatus())) {
            conv.setStatus(ChatConstants.STATUS_ACTIVE);
            conv.setUpdateTime(now);
            insertSystemTip(conv, "新的练车预约已建立，会话已恢复可发送消息");
        } else if (!hasActive && ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
            conv.setStatus(ChatConstants.STATUS_READ_ONLY);
            conv.setUpdateTime(now);
            insertSystemTip(conv, "本次约车已完成，如需继续沟通可重新预约或联系绑定教练");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onStudentStageChanged(Long studentId, int newStage) {
        if (studentId == null) {
            return;
        }
        SysStudent st = studentMapper.selectById(studentId);
        if (st == null || st.getCoachId() == null) {
            return;
        }
        String relationKey = ChatConstants.coachStudentGroupRelationKey(st.getCoachId());
        BizChatConversation group = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getRelationKey, relationKey));
        if (group == null) {
            if (newStage < 5) {
                syncCoachStudentGroup(st.getCoachId());
            }
            return;
        }
        BizChatParticipant part = participantMapper.selectOne(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, group.getId())
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, st.getUserId()));
        long currentWatermark = group.getLastMsgId() == null ? 0L : group.getLastMsgId();
        LocalDateTime now = LocalDateTime.now();

        if (newStage >= 5) {
            if (part != null && ChatConstants.MEMBERSHIP_ACTIVE.equals(part.getMembershipStatus())) {
                part.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
                part.setLeftAtMsgId(currentWatermark);
                part.setUpdateTime(now);
                participantMapper.updateById(part);
                SysUser su = userMapper.selectById(st.getUserId());
                String name = ChatPermissionService.resolveDisplayName(su);
                insertSystemTip(group, "学员 " + name + " 已顺利结业，祝驾考拿证顺利");
            }
        } else {
            if (part == null) {
                ensureGroupMember(group, st.getUserId(), Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, false);
            } else if (ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(part.getMembershipStatus())) {
                // Rejoin with fresh joined_at_msg_id so messages during inactive gap stay sealed
                part.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
                part.setJoinedAtMsgId(currentWatermark);
                part.setLeftAtMsgId(null);
                part.setUpdateTime(now);
                participantMapper.updateById(part);
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onUserStatusChanged(Long userId, int newStatus) {
        if (userId == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, userId));

        if (newStatus == 0) {
            if (sessionEvictor != null) {
                sessionEvictor.evictIdentity("USER:" + userId, "账号已停用");
            }
            for (BizChatParticipant p : parts) {
                BizChatConversation conv = conversationMapper.selectById(p.getConversationId());
                if (conv == null) {
                    continue;
                }
                if (ChatConstants.isGroupType(conv.getConvType())) {
                    if (ChatConstants.MEMBERSHIP_ACTIVE.equals(p.getMembershipStatus())) {
                        p.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
                        p.setLeftAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                        p.setUpdateTime(now);
                        participantMapper.updateById(p);
                    }
                } else if (ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                    conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                    conv.setUpdateTime(now);
                    conversationMapper.updateById(conv);
                }
            }
        } else {
            SysUser user = userMapper.selectById(userId);
            if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
                return;
            }
            ChatIdentity actorIdentity = ChatIdentity.user(
                    user.getId(), user.getRoleCode(), user.getSchoolId(), ChatPermissionService.resolveDisplayName(user));
            for (BizChatParticipant p : parts) {
                BizChatConversation conv = conversationMapper.selectById(p.getConversationId());
                if (conv == null) {
                    continue;
                }
                if (ChatConstants.isGroupType(conv.getConvType())) {
                    if (ChatConstants.MEMBERSHIP_READ_ONLY_LEFT.equals(p.getMembershipStatus())
                            && shouldRejoinGroup(user, conv)) {
                        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
                        p.setJoinedAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                        p.setLeftAtMsgId(null);
                        p.setUpdateTime(now);
                        participantMapper.updateById(p);
                    }
                } else if (ChatConstants.STATUS_READ_ONLY.equals(conv.getStatus())
                        && ChatConstants.CONV_DIRECT.equals(conv.getConvType())) {
                    if (canRestoreDirectConversation(actorIdentity, conv)) {
                        conv.setStatus(ChatConstants.STATUS_ACTIVE);
                        conv.setUpdateTime(now);
                        conversationMapper.updateById(conv);
                    }
                }
            }
        }
    }

    /**
     * 停用驾校仅冻结驾校账号端会话（GUEST_INQUIRY、驾校 1v1、SCHOOL_COACH_GROUP），
     * 不影响本校启用教练与在训学员的 1v1 及 COACH_STUDENT_GROUP（工程裁决）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onSchoolStatusChanged(Long schoolId, int newStatus) {
        if (schoolId == null) {
            return;
        }
        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        boolean disabled = newStatus == 0;
        if (disabled && sessionEvictor != null && school.getUserId() != null) {
            sessionEvictor.evictIdentity("USER:" + school.getUserId(), "驾校已停用");
        }

        List<BizChatConversation> schoolConvs = conversationMapper.selectList(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getSchoolId, schoolId));
        for (BizChatConversation conv : schoolConvs) {
            if (ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType())) {
                continue;
            }
            if (ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(conv.getConvType())) {
                String target = disabled ? ChatConstants.STATUS_READ_ONLY : ChatConstants.STATUS_ACTIVE;
                if (!target.equals(conv.getStatus()) && !ChatConstants.STATUS_CLOSED.equals(conv.getStatus())) {
                    conv.setStatus(target);
                    conv.setUpdateTime(now);
                    conversationMapper.updateById(conv);
                }
            } else if (ChatConstants.CONV_GUEST_INQUIRY.equals(conv.getConvType())) {
                if (disabled) {
                    if (ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                        conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                        conv.setUpdateTime(now);
                        conversationMapper.updateById(conv);
                    }
                } else if (ChatConstants.STATUS_READ_ONLY.equals(conv.getStatus())
                        && canRestoreGuestInquiry(conv, now)) {
                    conv.setStatus(ChatConstants.STATUS_ACTIVE);
                    conv.setUpdateTime(now);
                    conversationMapper.updateById(conv);
                }
            }
        }

        // Also freeze/restore DIRECT conversations involving the school account user_id
        if (school.getUserId() != null) {
            SysUser schoolUser = userMapper.selectById(school.getUserId());
            ChatIdentity schoolIdentity = schoolUser == null ? null : ChatIdentity.user(
                    schoolUser.getId(), Roles.SCHOOL, school.getId(), ChatPermissionService.schoolShortName(school));
            List<BizChatParticipant> schoolUserParts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                    .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                    .eq(BizChatParticipant::getUserId, school.getUserId()));
            for (BizChatParticipant sp : schoolUserParts) {
                BizChatConversation conv = conversationMapper.selectById(sp.getConversationId());
                if (conv != null && ChatConstants.CONV_DIRECT.equals(conv.getConvType())) {
                    if (disabled) {
                        if (ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
                            conv.setStatus(ChatConstants.STATUS_READ_ONLY);
                            conv.setUpdateTime(now);
                            conversationMapper.updateById(conv);
                        }
                    } else if (ChatConstants.STATUS_READ_ONLY.equals(conv.getStatus())
                            && schoolIdentity != null
                            && canRestoreDirectConversation(schoolIdentity, conv)) {
                        conv.setStatus(ChatConstants.STATUS_ACTIVE);
                        conv.setUpdateTime(now);
                        conversationMapper.updateById(conv);
                    }
                }
            }
        }
    }

    private boolean canRestoreDirectConversation(ChatIdentity actorIdentity, BizChatConversation conv) {
        BizChatParticipant peer = findPeerParticipant(conv.getId(), actorIdentity.userId());
        if (peer == null || !ParticipantType.USER.name().equals(peer.getIdentityType()) || peer.getUserId() == null) {
            return false;
        }
        try {
            permissionService.assertCanStartDirect(actorIdentity, peer.getUserId());
            return true;
        } catch (BusinessException ex) {
            return false;
        }
    }

    private boolean canRestoreGuestInquiry(BizChatConversation conv, LocalDateTime now) {
        if (guestSessionMapper == null) {
            return true;
        }
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conv.getId()));
        for (BizChatParticipant p : parts) {
            if (ParticipantType.GUEST.name().equals(p.getIdentityType()) && p.getGuestSessionId() != null) {
                BizChatGuestSession gs = guestSessionMapper.selectById(p.getGuestSessionId());
                return gs != null && gs.getClaimedUserId() == null
                        && (gs.getExpireTime() == null || gs.getExpireTime().isAfter(now));
            }
        }
        return false;
    }

    private BizChatParticipant findPeerParticipant(Long convId, Long selfUserId) {
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId));
        for (BizChatParticipant p : parts) {
            if (p.getUserId() != null && !Objects.equals(p.getUserId(), selfUserId)) {
                return p;
            }
        }
        return null;
    }

    private boolean shouldRejoinGroup(SysUser user, BizChatConversation conv) {
        if (ChatConstants.CONV_COACH_STUDENT_GROUP.equals(conv.getConvType()) && Roles.STUDENT.equals(user.getRoleCode())) {
            SysStudent st = permissionService.findStudentByUserId(user.getId());
            return st != null && Objects.equals(st.getCoachId(), conv.getCoachId())
                    && (st.getLearningStage() == null || st.getLearningStage() < 5);
        }
        return true;
    }

    private BizChatConversation findOrCreateGroup(
            String relationKey, String convType, String title, Long schoolId, Long coachId, String status) {
        BizChatConversation existing = conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                .eq(BizChatConversation::getRelationKey, relationKey));
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = LocalDateTime.now();
        BizChatConversation created = new BizChatConversation();
        created.setConvType(convType);
        created.setRelationKey(relationKey);
        created.setTitle(title);
        created.setSchoolId(schoolId);
        created.setCoachId(coachId);
        created.setStatus(status);
        created.setCreateTime(now);
        created.setUpdateTime(now);
        try {
            conversationMapper.insert(created);
            return created;
        } catch (DuplicateKeyException ex) {
            return conversationMapper.selectOne(new LambdaQueryWrapper<BizChatConversation>()
                    .eq(BizChatConversation::getRelationKey, relationKey));
        }
    }

    private void ensureGroupMember(
            BizChatConversation conv, Long userId, String roleCode, String memberRole, boolean initialOwner) {
        if (conv == null || conv.getId() == null || userId == null) {
            return;
        }
        BizChatParticipant existing = participantMapper.selectOne(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conv.getId())
                .eq(BizChatParticipant::getIdentityType, ParticipantType.USER.name())
                .eq(BizChatParticipant::getUserId, userId));
        if (existing != null) {
            if (!ChatConstants.MEMBERSHIP_ACTIVE.equals(existing.getMembershipStatus())) {
                existing.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
                existing.setJoinedAtMsgId(conv.getLastMsgId() == null ? 0L : conv.getLastMsgId());
                existing.setLeftAtMsgId(null);
                existing.setUpdateTime(LocalDateTime.now());
                participantMapper.updateById(existing);
            }
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        BizChatParticipant p = new BizChatParticipant();
        p.setConversationId(conv.getId());
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(userId);
        p.setGuestSessionId(0L);
        p.setRoleCode(roleCode);
        p.setMemberRole(memberRole);
        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        p.setJoinedAtMsgId(initialOwner ? 0L : (conv.getLastMsgId() == null ? 0L : conv.getLastMsgId()));
        p.setUnreadCount(0);
        p.setMentionUnreadCount(0);
        p.setLastReadMsgId(p.getJoinedAtMsgId());
        p.setPinned(0);
        p.setMuted(0);
        p.setJoinedAt(now);
        p.setUpdateTime(now);
        try {
            participantMapper.insert(p);
        } catch (DuplicateKeyException ignored) {
        }
    }

    private void insertSystemTip(BizChatConversation conv, String text) {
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
        tip.setContent(text);
        tip.setMentionAll(0);
        tip.setIsPinnedEssence(0);
        tip.setRecalled(0);
        tip.setCreateTime(now);
        messageMapper.insert(tip);

        if (tip.getId() != null) {
            conv.setLastMsgId(tip.getId());
        }
        conv.setLastMsgPreview(ChatMessageService.truncateCodePoints(text, 160));
        conv.setLastMsgTime(now);
        conv.setUpdateTime(now);
        conversationMapper.updateById(conv);

        if (broadcaster != null) {
            broadcaster.broadcastToActiveMembers(conv.getId(),
                    ChatWsFrame.of("CONV_UPDATED", conv.getId(), Map.of("reason", "SYSTEM_TIP")), null);
        }
    }
}
