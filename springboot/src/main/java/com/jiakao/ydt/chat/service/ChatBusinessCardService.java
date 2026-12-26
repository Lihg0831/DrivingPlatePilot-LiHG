package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 四类驾考业务卡片服务端防伪造组装服务。
 */
@Service
public class ChatBusinessCardService implements ChatBusinessCardBuilder {

    private static final DateTimeFormatter APPT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final BizQuestionMapper questionMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final ChatPermissionService permissionService;
    private final ObjectMapper objectMapper;
    private final BizChatParticipantMapper participantMapper;

    @Autowired
    public ChatBusinessCardService(
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizQuestionMapper questionMapper,
            BizAppointmentMapper appointmentMapper,
            ChatPermissionService permissionService,
            ObjectMapper objectMapper,
            BizChatParticipantMapper participantMapper) {
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.questionMapper = questionMapper;
        this.appointmentMapper = appointmentMapper;
        this.permissionService = permissionService;
        this.objectMapper = objectMapper;
        this.participantMapper = participantMapper;
    }

    public ChatBusinessCardService(
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            BizQuestionMapper questionMapper,
            BizAppointmentMapper appointmentMapper,
            ChatPermissionService permissionService,
            ObjectMapper objectMapper) {
        this(schoolMapper, coachMapper, studentMapper, userMapper, questionMapper, appointmentMapper, permissionService, objectMapper, null);
    }

    @Override
    public BuiltCard buildCard(
            ChatIdentity actor,
            BizChatConversation conv,
            String msgType,
            Map<String, Object> payloadParams) {
        Map<String, Object> params = payloadParams == null ? Map.of() : payloadParams;
        return switch (msgType) {
            case ChatConstants.MSG_CARD_SCHOOL_INQUIRY -> buildSchoolInquiryCard(actor, conv, params);
            case ChatConstants.MSG_CARD_WRONG_QUESTION -> buildWrongQuestionCard(actor, conv, params);
            case ChatConstants.MSG_CARD_APPOINTMENT -> buildAppointmentCard(actor, conv, params);
            case ChatConstants.MSG_CARD_ENROLL_INVITE -> buildEnrollInviteCard(actor, conv, params);
            default -> throw new BusinessException(400, "不支持的业务卡片类型：" + msgType);
        };
    }

    private BuiltCard buildSchoolInquiryCard(ChatIdentity actor, BizChatConversation conv, Map<String, Object> params) {
        Long schoolId = parseLong(params.get("schoolId"));
        Long coachId = parseLong(params.get("coachId"));
        if (schoolId == null) {
            schoolId = conv.getSchoolId();
        }
        ChatPermissionService.InquiryTarget target = permissionService.assertCanStartGuestInquiry(actor, schoolId, coachId);
        SysSchool school = target.school();
        String schoolName = ChatPermissionService.schoolShortName(school);

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", ChatConstants.MSG_CARD_SCHOOL_INQUIRY);
        card.put("schoolId", school.getId());
        card.put("schoolName", schoolName);
        card.put("city", school.getCity() == null ? "" : school.getCity());
        card.put("priceC1", school.getPriceC1() == null ? null : school.getPriceC1().stripTrailingZeros().toPlainString());
        card.put("priceC2", school.getPriceC2() == null ? null : school.getPriceC2().stripTrailingZeros().toPlainString());
        card.put("workHours", school.getWorkHours() == null ? "" : school.getWorkHours());

        String preview;
        if (target.coach() != null) {
            card.put("coachId", target.coach().getId());
            card.put("coachName", target.coachDisplayName());
            card.put("coachSpecialty", target.coach().getSpecialty() == null ? "" : target.coach().getSpecialty());
            preview = "[招生咨询] " + schoolName + " · 来自" + target.coachDisplayName() + "主页";
        } else {
            preview = "[招生咨询] " + schoolName + (school.getPriceC1() != null ? " C1 ¥" + card.get("priceC1") : "");
        }
        return new BuiltCard(toJson(card), preview);
    }

    private BuiltCard buildWrongQuestionCard(ChatIdentity actor, BizChatConversation conv, Map<String, Object> params) {
        if (actor.isGuest() || !Roles.STUDENT.equals(actor.roleCode())) {
            throw new BusinessException(403, "仅学员可发送错题求助卡片");
        }
        if (conv != null && ChatConstants.CONV_GUEST_INQUIRY.equals(conv.getConvType())) {
            throw new BusinessException(403, "错题求助卡片仅可在与教练的私聊或练车群中发送");
        }
        Long questionId = parseLong(params.get("questionId"));
        if (questionId == null) {
            throw new BusinessException(400, "请指定要发送的错题编号");
        }
        BizQuestion q = questionMapper.selectById(questionId);
        if (q == null) {
            throw new BusinessException(404, "题目不存在");
        }
        String subjectLabel = q.getSubject() != null && q.getSubject() == 4 ? "科目四" : "科目一";
        String typeLabel = switch (q.getQType() == null ? 1 : q.getQType()) {
            case 2 -> "判断题";
            case 3 -> "多选题";
            default -> "单选题";
        };
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", ChatConstants.MSG_CARD_WRONG_QUESTION);
        card.put("questionId", q.getId());
        card.put("subject", q.getSubject());
        card.put("subjectLabel", subjectLabel);
        card.put("typeLabel", typeLabel);
        card.put("chapter", q.getChapter() == null ? "综合题" : q.getChapter());
        card.put("title", ChatMessageService.truncateCodePoints(q.getTitle(), 120));
        card.put("optionA", q.getOptionA());
        card.put("optionB", q.getOptionB());
        card.put("optionC", q.getOptionC());
        card.put("optionD", q.getOptionD());
        card.put("answer", q.getAnswer());
        card.put("analysis", q.getAnalysis() == null ? "" : ChatMessageService.truncateCodePoints(q.getAnalysis(), 200));

        String preview = "[错题求助] " + subjectLabel + "·" + card.get("chapter") + "："
                + ChatMessageService.truncateCodePoints(q.getTitle(), 32);
        return new BuiltCard(toJson(card), preview);
    }

    private BuiltCard buildAppointmentCard(ChatIdentity actor, BizChatConversation conv, Map<String, Object> params) {
        if (actor.isGuest() || (!Roles.STUDENT.equals(actor.roleCode()) && !Roles.COACH.equals(actor.roleCode()))) {
            throw new BusinessException(403, "仅学员或教练可发送练车预约卡片");
        }
        if (conv == null || !ChatConstants.CONV_DIRECT.equals(conv.getConvType())) {
            throw new BusinessException(403, "练车预约卡片仅可在对应学员与教练的 1v1 单聊中发送");
        }
        Long appointmentId = parseLong(params.get("appointmentId"));
        if (appointmentId == null) {
            throw new BusinessException(400, "请指定预约编号");
        }
        BizAppointment appt = appointmentMapper.selectById(appointmentId);
        if (appt == null) {
            throw new BusinessException(404, "预约记录不存在");
        }
        if (Roles.STUDENT.equals(actor.roleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, actor.userId()));
            if (st == null || !Objects.equals(st.getId(), appt.getStudentId())) {
                throw new BusinessException(403, "无权发送他人的练车预约卡片");
            }
        } else {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, actor.userId()));
            if (c == null || !Objects.equals(c.getId(), appt.getCoachId())) {
                throw new BusinessException(403, "无权发送其他教练的预约卡片");
            }
        }

        SysCoach coach = coachMapper.selectById(appt.getCoachId());
        SysStudent st = studentMapper.selectById(appt.getStudentId());
        if (participantMapper != null) {
            Long expectedPeerUserId = Roles.STUDENT.equals(actor.roleCode())
                    ? (coach == null ? null : coach.getUserId())
                    : (st == null ? null : st.getUserId());
            if (expectedPeerUserId != null && !hasPeerUser(conv.getId(), actor.userId(), expectedPeerUserId)) {
                throw new BusinessException(403, "仅可向该预约对应的教练或学员发送此预约卡片");
            }
        }
        SysUser coachUser = coach == null ? null : userMapper.selectById(coach.getUserId());
        SysUser stuUser = st == null ? null : userMapper.selectById(st.getUserId());

        String subjectLabel = "SUBJECT3".equalsIgnoreCase(appt.getSubjectType()) ? "科目三" : "科目二";
        String statusLabel = switch (appt.getStatus() == null ? "" : appt.getStatus().toUpperCase()) {
            case "BOOKED" -> "已预约";
            case "CHECKED_IN" -> "已签到";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            default -> "未知状态";
        };
        String timeText = appt.getAppointmentTime() == null ? "" : appt.getAppointmentTime().format(APPT_TIME_FMT);

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", ChatConstants.MSG_CARD_APPOINTMENT);
        card.put("appointmentId", appt.getId());
        card.put("subjectType", appt.getSubjectType());
        card.put("subjectLabel", subjectLabel);
        card.put("appointmentTime", timeText);
        card.put("status", appt.getStatus());
        card.put("statusLabel", statusLabel);
        card.put("coachName", ChatPermissionService.resolveDisplayName(coachUser));
        card.put("studentName", ChatPermissionService.resolveDisplayName(stuUser));
        card.put("remark", appt.getRemark() == null ? "" : ChatMessageService.truncateCodePoints(appt.getRemark(), 80));

        String preview = "[练车预约] " + subjectLabel + " " + timeText + "（" + statusLabel + "）";
        return new BuiltCard(toJson(card), preview);
    }

    private BuiltCard buildEnrollInviteCard(ChatIdentity actor, BizChatConversation conv, Map<String, Object> params) {
        if (actor.isGuest() || !Roles.SCHOOL.equals(actor.roleCode())) {
            throw new BusinessException(403, "仅驾校账号可发送快捷报名邀请卡片");
        }
        if (conv == null || ChatConstants.isGroupType(conv.getConvType())) {
            throw new BusinessException(403, "快捷报名邀请卡片仅可在咨询单聊中发送");
        }
        if (ChatConstants.CONV_DIRECT.equals(conv.getConvType()) && participantMapper != null) {
            BizChatParticipant peer = findPeerParticipant(conv.getId(), actor.userId());
            if (peer == null || !Roles.STUDENT.equals(peer.getRoleCode())) {
                throw new BusinessException(403, "快捷报名邀请卡片仅可发送给咨询游客或未报名学员");
            }
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, peer.getUserId()));
            if (st != null && st.getSchoolId() != null) {
                throw new BusinessException(403, "对方已完成驾校报名，无需再次发送报名邀请卡");
            }
        }
        SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getUserId, actor.userId()));
        if (school == null || (school.getStatus() != null && school.getStatus() == 0)) {
            throw new BusinessException(403, "当前驾校不可发起报名邀请");
        }
        String remark = params.get("remark") == null ? "欢迎报名本校，支持线上预约练车与全流程学车辅导"
                : ChatMessageService.truncateCodePoints(String.valueOf(params.get("remark")).trim(), 80);
        if (remark.isBlank()) {
            remark = "欢迎报名本校，支持线上预约练车与全流程学车辅导";
        }
        String schoolName = ChatPermissionService.schoolShortName(school);
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", ChatConstants.MSG_CARD_ENROLL_INVITE);
        card.put("schoolId", school.getId());
        card.put("schoolName", schoolName);
        card.put("city", school.getCity() == null ? "" : school.getCity());
        card.put("priceC1", school.getPriceC1() == null ? null : school.getPriceC1().stripTrailingZeros().toPlainString());
        card.put("priceC2", school.getPriceC2() == null ? null : school.getPriceC2().stripTrailingZeros().toPlainString());
        card.put("remark", remark);

        return new BuiltCard(toJson(card), "[报名邀请] " + schoolName + " 邀请您一键报名");
    }

    private boolean hasPeerUser(Long convId, Long selfUserId, Long expectedPeerUserId) {
        BizChatParticipant peer = findPeerParticipant(convId, selfUserId);
        return peer != null && Objects.equals(peer.getUserId(), expectedPeerUserId);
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

    private static Long parseLong(Object val) {
        if (val == null) return null;
        if (val instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(val).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("业务卡片序列化失败", e);
        }
    }
}
