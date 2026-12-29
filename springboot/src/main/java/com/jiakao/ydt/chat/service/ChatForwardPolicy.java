package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 消息转发白名单策略（工程裁决）：
 * 允许 TEXT、STICKER、IMAGE、CARD_WRONG_QUESTION 及仅 SCHOOL 转发至本校教练/本校教练群的 CARD_SCHOOL_INQUIRY；
 * 严禁转发 AUDIO、CARD_APPOINTMENT、CARD_ENROLL_INVITE、SYSTEM_TIP 与已撤回消息。
 */
@Service
public class ChatForwardPolicy {

    private final ChatPermissionService permissionService;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizChatParticipantMapper participantMapper;

    @Autowired
    public ChatForwardPolicy(
            ChatPermissionService permissionService,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizChatParticipantMapper participantMapper) {
        this.permissionService = permissionService;
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.participantMapper = participantMapper;
    }

    public ChatForwardPolicy(
            ChatPermissionService permissionService,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper) {
        this(permissionService, coachMapper, schoolMapper, null);
    }

    public void assertForwardable(ChatIdentity actor, BizChatMessage source, BizChatConversation targetConv) {
        if (actor == null || actor.isGuest()) {
            throw new BusinessException(403, "游客不支持转发消息");
        }
        if (source == null || (source.getRecalled() != null && source.getRecalled() == 1)) {
            throw new BusinessException(403, "该消息已撤回，无法转发");
        }
        if (targetConv == null || !ChatConstants.STATUS_ACTIVE.equals(targetConv.getStatus())) {
            throw new BusinessException(403, "目标会话不可转发");
        }

        String type = source.getMsgType();
        if (ChatConstants.MSG_AUDIO.equals(type)) {
            throw new BusinessException(403, "语音消息暂不支持转发");
        }
        if (ChatConstants.MSG_TEXT.equals(type)
                || ChatConstants.MSG_STICKER.equals(type)
                || ChatConstants.MSG_IMAGE.equals(type)
                || ChatConstants.MSG_CARD_WRONG_QUESTION.equals(type)) {
            return;
        }
        if (ChatConstants.MSG_CARD_SCHOOL_INQUIRY.equals(type)) {
            if (!Roles.SCHOOL.equals(actor.roleCode())) {
                throw new BusinessException(403, "仅驾校可将招生咨询名片转发至本校教练协同跟进");
            }
            SysSchool mySchool = permissionService.findSchoolByUserId(actor.userId());
            Long mySchoolId = mySchool != null ? mySchool.getId() : actor.schoolId();
            boolean targetIsOwnSchoolGroup = ChatConstants.CONV_SCHOOL_COACH_GROUP.equals(targetConv.getConvType())
                    && Objects.equals(mySchoolId, targetConv.getSchoolId());
            boolean targetIsOwnSchoolCoachDirect = isOwnSchoolCoachDirect(actor.userId(), mySchoolId, targetConv);
            if (!targetIsOwnSchoolGroup && !targetIsOwnSchoolCoachDirect) {
                throw new BusinessException(403, "招生咨询名片仅可转发给本校教练或本校教练群");
            }
            return;
        }
        throw new BusinessException(403, "当前消息类型不支持转发");
    }

    private boolean isOwnSchoolCoachDirect(Long schoolUserId, Long mySchoolId, BizChatConversation targetConv) {
        if (!ChatConstants.CONV_DIRECT.equals(targetConv.getConvType())
                || !Objects.equals(mySchoolId, targetConv.getSchoolId())) {
            return false;
        }
        if (participantMapper == null) {
            return true;
        }
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, targetConv.getId()));
        for (BizChatParticipant p : parts) {
            if (p.getUserId() != null && !Objects.equals(p.getUserId(), schoolUserId)) {
                if (!Roles.COACH.equals(p.getRoleCode())) {
                    return false;
                }
                SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                        .eq(SysCoach::getUserId, p.getUserId()));
                return coach == null || Objects.equals(mySchoolId, coach.getSchoolId());
            }
        }
        return false;
    }
}
