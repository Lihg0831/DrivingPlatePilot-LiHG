package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.dto.ChatContactVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChatPermissionService {

    public static final List<String> ACTIVE_APPOINTMENT_STATUSES = List.of("BOOKED", "CHECKED_IN");

    public record InquiryTarget(SysSchool school, SysCoach coach, String coachDisplayName) {
    }

    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizAppointmentMapper appointmentMapper;

    public SysUser assertCanStartDirect(ChatIdentity actor, Long targetUserId) {
        if (actor == null || actor.isGuest()) {
            throw new BusinessException(403, "游客仅可向公开驾校发起在线咨询");
        }
        if (targetUserId == null || targetUserId <= 0) {
            throw new BusinessException(400, "对话对象不能为空");
        }
        if (Objects.equals(actor.userId(), targetUserId)) {
            throw new BusinessException(400, "不能与自己发起对话");
        }
        SysUser target = userMapper.selectById(targetUserId);
        if (target == null || (target.getStatus() != null && target.getStatus() == 0)) {
            throw new BusinessException(403, "对方账号不存在或已停用");
        }

        String actorRole = actor.roleCode();
        String targetRole = target.getRoleCode();

        if (Roles.ADMIN.equals(actorRole) && Roles.ADMIN.equals(targetRole)) {
            return target;
        }
        if (Roles.ADMIN.equals(targetRole) || Roles.ADMIN.equals(actorRole)) {
            throw new BusinessException(403, "向平台管理员反馈请使用「平台服务通知」反馈通道");
        }

        if (Roles.STUDENT.equals(actorRole)) {
            SysStudent st = findStudentByUserId(actor.userId());
            if (st == null) {
                throw new BusinessException(403, "学员档案不存在");
            }
            if (Roles.COACH.equals(targetRole)) {
                SysCoach coach = findCoachByUserId(targetUserId);
                if (!canStudentChatCoach(st, coach)) {
                    throw new BusinessException(403, "仅可与已绑定教练或存在进行中约车的同校教练沟通");
                }
                return target;
            }
            if (Roles.SCHOOL.equals(targetRole)) {
                SysSchool school = findSchoolByUserId(targetUserId);
                if (school == null || (school.getStatus() != null && school.getStatus() == 0)) {
                    throw new BusinessException(403, "目标驾校不存在或已停用");
                }
                if (st.getSchoolId() != null && !Objects.equals(st.getSchoolId(), school.getId())) {
                    throw new BusinessException(403, "已报名学员仅可与所属驾校沟通");
                }
                return target;
            }
            throw new BusinessException(403, "学员间暂不支持 1v1 私聊，请在教练练车群交流");
        }

        if (Roles.COACH.equals(actorRole)) {
            SysCoach myCoach = findCoachByUserId(actor.userId());
            if (myCoach == null) {
                throw new BusinessException(403, "教练档案不存在");
            }
            if (Roles.STUDENT.equals(targetRole)) {
                SysStudent st = findStudentByUserId(targetUserId);
                if (!canStudentChatCoach(st, myCoach)) {
                    throw new BusinessException(403, "仅可与本人名下学员或存在进行中约车的同校学员沟通");
                }
                return target;
            }
            if (Roles.COACH.equals(targetRole)) {
                SysCoach peerCoach = findCoachByUserId(targetUserId);
                if (peerCoach == null || !Objects.equals(myCoach.getSchoolId(), peerCoach.getSchoolId())) {
                    throw new BusinessException(403, "仅可与同校教练沟通");
                }
                return target;
            }
            if (Roles.SCHOOL.equals(targetRole)) {
                SysSchool school = findSchoolByUserId(targetUserId);
                if (school == null || !Objects.equals(myCoach.getSchoolId(), school.getId())
                        || (school.getStatus() != null && school.getStatus() == 0)) {
                    throw new BusinessException(403, "仅可与所属驾校沟通");
                }
                return target;
            }
            throw new BusinessException(403, "无权与该角色发起对话");
        }

        if (Roles.SCHOOL.equals(actorRole)) {
            SysSchool mySchool = findSchoolByUserId(actor.userId());
            if (mySchool == null || (mySchool.getStatus() != null && mySchool.getStatus() == 0)) {
                throw new BusinessException(403, "驾校账号已停用或不存在");
            }
            if (Roles.COACH.equals(targetRole)) {
                SysCoach coach = findCoachByUserId(targetUserId);
                if (coach == null || !Objects.equals(mySchool.getId(), coach.getSchoolId())) {
                    throw new BusinessException(403, "仅可与本校教练沟通");
                }
                return target;
            }
            if (Roles.STUDENT.equals(targetRole)) {
                SysStudent st = findStudentByUserId(targetUserId);
                if (st == null || !Objects.equals(mySchool.getId(), st.getSchoolId())) {
                    throw new BusinessException(403, "仅可主动联系本校学员（未报名学员咨询请从既有咨询窗口回复）");
                }
                return target;
            }
            throw new BusinessException(403, "同行驾校之间不可发起私聊");
        }

        throw new BusinessException(403, "无权发起该对话");
    }

    public InquiryTarget assertCanStartGuestInquiry(ChatIdentity actor, Long schoolId, Long coachId) {
        if (actor == null) {
            throw new BusinessException(401, "请先初始化咨询会话或登录");
        }
        if (schoolId == null && coachId == null) {
            throw new BusinessException(400, "请指定要咨询的驾校或教练");
        }

        SysCoach coach = null;
        String coachDisplayName = null;
        Long resolvedSchoolId = schoolId;
        if (coachId != null) {
            coach = coachMapper.selectById(coachId);
            if (coach == null) {
                throw new BusinessException(404, "教练不存在");
            }
            SysUser coachUser = userMapper.selectById(coach.getUserId());
            if (coachUser == null || (coachUser.getStatus() != null && coachUser.getStatus() == 0)) {
                throw new BusinessException(403, "该教练当前不可咨询");
            }
            if (resolvedSchoolId != null && !Objects.equals(resolvedSchoolId, coach.getSchoolId())) {
                throw new BusinessException(400, "教练与指定驾校不匹配");
            }
            resolvedSchoolId = coach.getSchoolId();
            coachDisplayName = resolveDisplayName(coachUser);
        }

        SysSchool school = schoolMapper.selectById(resolvedSchoolId);
        if (school == null || (school.getStatus() != null && school.getStatus() == 0)) {
            throw new BusinessException(403, "目标驾校不存在或已停用");
        }

        if (actor.isUser()) {
            if (!Roles.STUDENT.equals(actor.roleCode())) {
                throw new BusinessException(403, "仅游客或学员可发起驾校招生咨询");
            }
            SysStudent st = findStudentByUserId(actor.userId());
            if (st != null && st.getSchoolId() != null && !Objects.equals(st.getSchoolId(), school.getId())) {
                throw new BusinessException(403, "您已报名其他驾校，不可跨校发起新咨询");
            }
        }
        return new InquiryTarget(school, coach, coachDisplayName);
    }

    public void assertCanSendMessage(ChatIdentity actor, BizChatConversation conv, BizChatParticipant self) {
        if (actor == null || conv == null || self == null) {
            throw new BusinessException(403, "无权操作该会话");
        }
        if (!ChatConstants.MEMBERSHIP_ACTIVE.equals(self.getMembershipStatus())) {
            throw new BusinessException(403, "会话已归档，仅支持查看历史记录");
        }
        if (!ChatConstants.STATUS_ACTIVE.equals(conv.getStatus())) {
            throw new BusinessException(403, "会话已转为只读或关闭，无法发送新消息");
        }
    }

    public boolean canStudentChatCoach(SysStudent st, SysCoach coach) {
        if (st == null || coach == null) {
            return false;
        }
        if (st.getSchoolId() == null || !Objects.equals(st.getSchoolId(), coach.getSchoolId())) {
            return false;
        }
        if (Objects.equals(st.getCoachId(), coach.getId())) {
            return true;
        }
        return hasActiveAppointment(st.getId(), coach.getId());
    }

    public boolean hasActiveAppointment(Long studentId, Long coachId) {
        if (studentId == null || coachId == null) {
            return false;
        }
        Long count = appointmentMapper.selectCount(new LambdaQueryWrapper<BizAppointment>()
                .eq(BizAppointment::getStudentId, studentId)
                .eq(BizAppointment::getCoachId, coachId)
                .in(BizAppointment::getStatus, ACTIVE_APPOINTMENT_STATUSES));
        return count != null && count > 0;
    }

    public List<ChatContactVO> listReachableContacts(ChatIdentity actor, Predicate<String> onlineChecker) {
        if (actor == null || actor.isGuest()) {
            return List.of();
        }
        Predicate<String> isOnline = onlineChecker == null ? k -> false : onlineChecker;
        Map<Long, ChatContactVO> contacts = new LinkedHashMap<>();
        String role = actor.roleCode();

        if (Roles.STUDENT.equals(role)) {
            SysStudent st = findStudentByUserId(actor.userId());
            if (st != null && st.getSchoolId() != null) {
                SysSchool school = schoolMapper.selectById(st.getSchoolId());
                if (school != null && (school.getStatus() == null || school.getStatus() == 1)) {
                    SysUser schoolUser = userMapper.selectById(school.getUserId());
                    addContactIfActive(contacts, schoolUser, school.getId(), schoolShortName(school), "所属驾校", isOnline);
                }
                if (st.getCoachId() != null) {
                    SysCoach boundCoach = coachMapper.selectById(st.getCoachId());
                    if (boundCoach != null) {
                        addContactIfActive(contacts, userMapper.selectById(boundCoach.getUserId()),
                                boundCoach.getSchoolId(), schoolShortName(school), "绑定教练", isOnline);
                    }
                }
                // Active appointment same-school non-bound coaches
                List<BizAppointment> activeAppts = appointmentMapper.selectList(new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getStudentId, st.getId())
                        .in(BizAppointment::getStatus, ACTIVE_APPOINTMENT_STATUSES));
                Set<Long> apptCoachIds = activeAppts.stream()
                        .map(BizAppointment::getCoachId)
                        .filter(cid -> cid != null && !Objects.equals(cid, st.getCoachId()))
                        .collect(Collectors.toSet());
                if (!apptCoachIds.isEmpty()) {
                    for (SysCoach c : coachMapper.selectList(new LambdaQueryWrapper<SysCoach>().in(SysCoach::getId, apptCoachIds))) {
                        if (Objects.equals(c.getSchoolId(), st.getSchoolId())) {
                            addContactIfActive(contacts, userMapper.selectById(c.getUserId()),
                                    c.getSchoolId(), schoolShortName(school), "约车教练", isOnline);
                        }
                    }
                }
            } else {
                // Unenrolled student can inquire any enabled school
                for (SysSchool s : schoolMapper.selectList(new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getStatus, 1))) {
                    SysUser su = userMapper.selectById(s.getUserId());
                    addContactIfActive(contacts, su, s.getId(), schoolShortName(s), "公开驾校", isOnline);
                }
            }
        } else if (Roles.COACH.equals(role)) {
            SysCoach myCoach = findCoachByUserId(actor.userId());
            if (myCoach != null && myCoach.getSchoolId() != null) {
                SysSchool school = schoolMapper.selectById(myCoach.getSchoolId());
                String sName = schoolShortName(school);
                if (school != null && (school.getStatus() == null || school.getStatus() == 1)) {
                    addContactIfActive(contacts, userMapper.selectById(school.getUserId()),
                            school.getId(), sName, "所属驾校", isOnline);
                }
                // Same-school peer coaches
                for (SysCoach peer : coachMapper.selectList(new LambdaQueryWrapper<SysCoach>()
                        .eq(SysCoach::getSchoolId, myCoach.getSchoolId()))) {
                    if (!Objects.equals(peer.getUserId(), actor.userId())) {
                        addContactIfActive(contacts, userMapper.selectById(peer.getUserId()),
                                peer.getSchoolId(), sName, "同校教练", isOnline);
                    }
                }
                // Bound students
                for (SysStudent st : studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getCoachId, myCoach.getId()))) {
                    addContactIfActive(contacts, userMapper.selectById(st.getUserId()),
                            st.getSchoolId(), sName, "名下学员", isOnline);
                }
                // Active appointment same-school students
                List<BizAppointment> activeAppts = appointmentMapper.selectList(new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getCoachId, myCoach.getId())
                        .in(BizAppointment::getStatus, ACTIVE_APPOINTMENT_STATUSES));
                Set<Long> stuIds = activeAppts.stream().map(BizAppointment::getStudentId).filter(Objects::nonNull).collect(Collectors.toSet());
                if (!stuIds.isEmpty()) {
                    for (SysStudent st : studentMapper.selectList(new LambdaQueryWrapper<SysStudent>().in(SysStudent::getId, stuIds))) {
                        if (Objects.equals(st.getSchoolId(), myCoach.getSchoolId()) && !Objects.equals(st.getCoachId(), myCoach.getId())) {
                            addContactIfActive(contacts, userMapper.selectById(st.getUserId()),
                                    st.getSchoolId(), sName, "约车学员", isOnline);
                        }
                    }
                }
            }
        } else if (Roles.SCHOOL.equals(role)) {
            SysSchool mySchool = findSchoolByUserId(actor.userId());
            if (mySchool != null && (mySchool.getStatus() == null || mySchool.getStatus() == 1)) {
                String sName = schoolShortName(mySchool);
                for (SysCoach c : coachMapper.selectList(new LambdaQueryWrapper<SysCoach>()
                        .eq(SysCoach::getSchoolId, mySchool.getId()))) {
                    addContactIfActive(contacts, userMapper.selectById(c.getUserId()),
                            mySchool.getId(), sName, "本校教练", isOnline);
                }
                for (SysStudent st : studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getSchoolId, mySchool.getId()))) {
                    addContactIfActive(contacts, userMapper.selectById(st.getUserId()),
                            mySchool.getId(), sName, "本校学员", isOnline);
                }
            }
        } else if (Roles.ADMIN.equals(role)) {
            for (SysUser admin : userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getRoleCode, Roles.ADMIN)
                    .eq(SysUser::getStatus, 1))) {
                if (!Objects.equals(admin.getId(), actor.userId())) {
                    addContactIfActive(contacts, admin, null, "平台管理", "平台管理员", isOnline);
                }
            }
        }

        return new ArrayList<>(contacts.values());
    }

    private void addContactIfActive(
            Map<Long, ChatContactVO> out,
            SysUser user,
            Long schoolId,
            String schoolName,
            String relationTag,
            Predicate<String> isOnline) {
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            return;
        }
        String name = Roles.SCHOOL.equals(user.getRoleCode()) && schoolName != null && !schoolName.isBlank()
                ? schoolName
                : resolveDisplayName(user);
        out.putIfAbsent(user.getId(), new ChatContactVO(
                user.getId(),
                name,
                user.getAvatar(),
                user.getRoleCode(),
                schoolId,
                schoolName,
                relationTag,
                isOnline.test("USER:" + user.getId())
        ));
    }

    public SysStudent findStudentByUserId(Long userId) {
        return studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, userId));
    }

    public SysCoach findCoachByUserId(Long userId) {
        return coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, userId));
    }

    public SysSchool findSchoolByUserId(Long userId) {
        return schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getUserId, userId));
    }

    public static String resolveDisplayName(SysUser user) {
        if (user == null) {
            return "未知用户";
        }
        if (user.getNickname() != null && !user.getNickname().isBlank()) {
            return user.getNickname().trim();
        }
        return user.getUsername() == null ? "用户" + user.getId() : user.getUsername();
    }

    public static String schoolShortName(SysSchool school) {
        if (school == null) {
            return "";
        }
        if (school.getShortName() != null && !school.getShortName().isBlank()) {
            return school.getShortName().trim();
        }
        return school.getName() == null ? "" : school.getName().trim();
    }
}
