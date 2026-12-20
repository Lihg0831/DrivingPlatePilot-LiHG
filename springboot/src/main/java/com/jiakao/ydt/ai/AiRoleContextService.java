package com.jiakao.ydt.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Reads only the minimum trusted business data needed by an AI request.
 * The model and the HTTP request never choose the user, school or coach id.
 */
@Service
public class AiRoleContextService {

    private static final int MAX_CONTEXT_LENGTH = 1200;
    private static final Logger log = LoggerFactory.getLogger(AiRoleContextService.class);

    private final SysStudentMapper studentMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizQuestionMapper questionMapper;

    @Autowired
    public AiRoleContextService(
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizQuestionMapper questionMapper) {
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.appointmentMapper = appointmentMapper;
        this.trainingMapper = trainingMapper;
        this.questionMapper = questionMapper;
    }

    AiRoleContextService(
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper) {
        this(studentMapper, schoolMapper, coachMapper, userMapper, null, null, null);
    }

    /**
     * Resolves private context only when the query is about current business data.
     * Public driving knowledge continues through the RAG path and does not cause
     * a private profile lookup on every chat request.
     */
    public RoleContext resolve(SecurityUser user, String query) {
        AiRolePolicy.RoleProfile profile = AiRolePolicy.resolve(user);
        if (user == null) {
            return guestContext(profile);
        }
        if (Roles.ADMIN.equalsIgnoreCase(profile.roleCode())) {
            if (needsPrivateContext(query)) {
                return adminContext(profile.roleCode());
            }
            return new RoleContext(profile.roleCode(), false,
                    "管理员默认不注入个人档案，只能使用公开或脱敏的平台数据。没有明确授权的数据不得查询。", false);
        }
        if (!needsPrivateContext(query)) {
            return new RoleContext(profile.roleCode(), false,
                    "本次问题不需要读取私有业务档案。请只使用公开知识和当前角色允许的能力。", false);
        }
        return resolveProfile(user);
    }

    /**
     * Agent tools use this method because their contract explicitly requests
     * the current role's profile data and does not depend on model intent.
     */
    public RoleContext resolveProfile(SecurityUser user) {
        AiRolePolicy.RoleProfile profile = AiRolePolicy.resolve(user);
        if (user == null) {
            return guestContext(profile);
        }
        return switch (profile.roleCode().toUpperCase(Locale.ROOT)) {
            case Roles.STUDENT -> safeProfileContext(profile.roleCode(), "学员",
                    () -> studentContext(user, profile.roleCode()));
            case Roles.COACH -> safeProfileContext(profile.roleCode(), "教练",
                    () -> coachContext(user, profile.roleCode()));
            case Roles.SCHOOL -> safeProfileContext(profile.roleCode(), "驾校",
                    () -> schoolContext(user, profile.roleCode()));
            case Roles.ADMIN -> adminContext(profile.roleCode());
            default -> new RoleContext(profile.roleCode(), false,
                    "当前身份未被授权读取任何私有业务档案。", false);
        };
    }

    public boolean needsPrivateContext(String query) {
        if (query == null || query.isBlank()) {
            return false;
        }
        String normalized = query.trim().toLowerCase(Locale.ROOT);
        return containsAny(normalized,
                "我的", "我所在", "我报名", "报名状态", "学习阶段", "我的驾校", "我的教练",
                "本驾校", "当前驾校", "当前学员", "学员档案", "我的学员", "负责的学员", "教学方向",
                "教学数据", "预约情况", "平台数据", "运营数据", "系统统计", "题库数量", "驾校数量");
    }

    private RoleContext studentContext(SecurityUser user, String roleCode) {
        if (user.getId() == null) {
            return missingContext(roleCode, "当前登录学员身份缺少用户编号，无法读取个人档案。", true);
        }
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, user.getId()));
        // A mapper or stale database must never turn into cross-user data.
        if (student == null || !Objects.equals(student.getUserId(), user.getId())) {
            return missingContext(roleCode, "当前学员档案不存在或未完成关联，不能猜测或编造个人信息。", true);
        }
        if (student.getSchoolId() == null) {
            StudentProfileSummary summary = new StudentProfileSummary(
                    student.getLearningStage(), false, student.getEnrollDate(), "", "");
            return new RoleContext(roleCode, false,
                    bounded("当前学员尚未报名驾校，不得猜测或编造驾校名称。"), true,
                    studentDisplayName(user), summary);
        }
        SysSchool school = schoolMapper.selectById(student.getSchoolId());
        if (!validSchool(school, student.getSchoolId())) {
            StudentProfileSummary summary = new StudentProfileSummary(
                    student.getLearningStage(), false, student.getEnrollDate(), "", "");
            return new RoleContext(roleCode, false,
                    bounded("当前学员已记录驾校关联，但驾校档案不存在或已停用。"), true,
                    studentDisplayName(user), summary);
        }

        StringBuilder content = new StringBuilder("当前学员档案（服务端查询结果，仅供当前学员本人使用）：\n")
                .append("当前学员所属驾校：").append(text(school.getName(), "未填写")).append('\n')
                .append("当前学员所在城市：").append(text(school.getCity(), "未填写")).append('\n');
        if (hasText(school.getAddress())) {
            content.append("驾校地址：").append(text(school.getAddress(), "未填写")).append('\n');
        }
        if (hasText(school.getWorkHours())) {
            content.append("驾校工作时间：").append(text(school.getWorkHours(), "未填写")).append('\n');
        }
        content.append("当前学习阶段：").append(stage(student.getLearningStage())).append('\n');

        String coachName = "";
        if (student.getCoachId() == null) {
            content.append("当前绑定教练：暂未绑定");
        } else {
            SysCoach coach = coachMapper.selectById(student.getCoachId());
            if (coach == null || !Objects.equals(coach.getSchoolId(), student.getSchoolId())) {
                content.append("当前绑定教练：档案未找到或不属于当前驾校");
            } else {
                SysUser coachUser = coach.getUserId() == null ? null : userMapper.selectById(coach.getUserId());
                coachName = text(displayName(coachUser, ""), "");
                content.append("当前绑定教练：").append(displayName(coachUser, "已绑定教练")).append('\n')
                        .append("教练教学方向：").append(text(coach.getSpecialty(), "未填写"));
            }
        }
        StudentProfileSummary summary = new StudentProfileSummary(
                student.getLearningStage(), true, student.getEnrollDate(),
                text(school.getName(), ""), coachName);
        return new RoleContext(roleCode, true, bounded(content.toString()), true,
                studentDisplayName(user), summary);
    }

    /**
     * 当前学员的服务端显示名（Task 11）：取自<strong>已经读到的</strong>学生行对应的用户昵称/登录名，
     * 只做空白折叠与限长，随 {@link RoleContext} 一起返回给调用方。
     *
     * <p>它<em>不</em>进入提示词正文（{@code content} 是一个字节都没改的），只用于图链路学生事实行
     * 的显示名；真正落进交付物相关结构前，消费方仍会经
     * {@code RoleAgentSensitiveDataPolicy} 与 {@code RoleAgentFactRows} 的脱敏边界。
     * 查询失败一律回落成空串——显示名缺失只影响"报告里写学员姓名"这一种措辞，
     * 绝不能因此让整个档案读取失败。</p>
     */
    public String studentDisplayName(SecurityUser user) {
        if (user == null || user.getId() == null) {
            return "";
        }
        try {
            SysUser studentUser = userMapper.selectById(user.getId());
            return text(displayName(studentUser, ""), "");
        } catch (RuntimeException e) {
            // M5：只记异常类名，绝不记 throwable。mapper 异常可能把 SQL/JDBC 文本（含连接串或
            // 凭据）嵌在 message 里，而 SensitiveDataLogbackFilter 只守图运行时的前缀，
            // 这条日志不在它的保护范围内——与图链路 DatabaseTrajectoryRecorder 的自律同一形状。
            log.warn("ai_role_context field=student_display_name outcome=failed errorType={}",
                    e.getClass().getSimpleName());
            return "";
        }
    }

    private RoleContext coachContext(SecurityUser user, String roleCode) {
        if (user.getId() == null || user.getSchoolId() == null) {
            return missingContext(roleCode, "当前教练身份未绑定有效驾校，不能读取组织数据。", true);
        }
        SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getUserId, user.getId()));
        if (coach == null || !Objects.equals(coach.getUserId(), user.getId())
                || !Objects.equals(coach.getSchoolId(), user.getSchoolId())) {
            return missingContext(roleCode, "当前教练档案不存在或不属于当前驾校。", true);
        }
        SysSchool school = schoolMapper.selectById(user.getSchoolId());
        if (!validSchool(school, user.getSchoolId())) {
            return missingContext(roleCode, "当前驾校档案不存在或已停用。", true);
        }
        StringBuilder content = new StringBuilder("当前教练组织档案（仅当前驾校范围）：\n")
                .append("当前驾校：").append(text(school.getName(), "未填写")).append('\n')
                .append("城市：").append(text(school.getCity(), "未填写")).append('\n')
                .append("教学方向：").append(text(coach.getSpecialty(), "未填写"));
        appendCoachAggregates(content, coach.getId(), user.getSchoolId());
        return new RoleContext(roleCode, true, bounded(content.toString()), true);
    }

    private RoleContext schoolContext(SecurityUser user, String roleCode) {
        if (user.getSchoolId() == null) {
            return missingContext(roleCode, "当前驾校身份未绑定有效驾校，不能读取组织数据。", true);
        }
        SysSchool school = schoolMapper.selectById(user.getSchoolId());
        if (!validSchool(school, user.getSchoolId())) {
            return missingContext(roleCode, "当前驾校档案不存在或已停用。", true);
        }
        StringBuilder content = new StringBuilder("当前驾校组织档案（仅当前驾校范围）：\n")
                .append("当前驾校：").append(text(school.getName(), "未填写")).append('\n')
                .append("城市：").append(text(school.getCity(), "未填写")).append('\n')
                .append("地址：").append(text(school.getAddress(), "未填写")).append('\n')
                .append("工作时间：").append(text(school.getWorkHours(), "未填写"));
        appendSchoolAggregates(content, user.getSchoolId());
        return new RoleContext(roleCode, true, bounded(content.toString()), true);
    }

    private RoleContext adminContext(String roleCode) {
        StringBuilder content = new StringBuilder("管理员默认不注入个人档案，只提供平台脱敏统计：");
        appendCount(content, "平台用户数", safeCount("admin_users",
                () -> userMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "驾校数", safeCount("admin_schools",
                () -> schoolMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "教练数", safeCount("admin_coaches",
                () -> coachMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "学员数", safeCount("admin_students",
                () -> studentMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "题库题目数", questionMapper == null ? null : safeCount("admin_questions",
                () -> questionMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "预约总数", appointmentMapper == null ? null : safeCount("admin_appointments",
                () -> appointmentMapper.selectCount(new LambdaQueryWrapper<>())));
        appendCount(content, "培训记录数", trainingMapper == null ? null : safeCount("admin_trainings",
                () -> trainingMapper.selectCount(new LambdaQueryWrapper<>())));
        return new RoleContext(roleCode, false, bounded(content.toString()), true);
    }

    private void appendCoachAggregates(StringBuilder content, Long coachId, Long schoolId) {
        if (appointmentMapper == null || trainingMapper == null) {
            content.append("\n业务统计：暂不可用");
            return;
        }
        appendCount(content, "负责学员数", safeCount("coach_students",
                () -> studentMapper.selectCount(new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getCoachId, coachId)
                        .eq(SysStudent::getSchoolId, schoolId))));
        appendCount(content, "未来预约数", safeCount("coach_appointments",
                () -> appointmentMapper.selectCount(new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getCoachId, coachId)
                        .eq(BizAppointment::getSchoolId, schoolId)
                        .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                        .gt(BizAppointment::getAppointmentTime, LocalDateTime.now()))));
        appendCount(content, "历史培训次数", safeCount("coach_trainings",
                () -> trainingMapper.selectCount(new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getCoachId, coachId)
                        .eq(BizTraining::getSchoolId, schoolId))));
        String recentSubject = safeRecentTrainingSubject(coachId, schoolId);
        content.append('\n').append("最近培训科目：")
                .append(recentSubject == null ? "统计数据暂不可用" : recentSubject);
    }

    private void appendSchoolAggregates(StringBuilder content, Long schoolId) {
        if (appointmentMapper == null || trainingMapper == null) {
            content.append("\n业务统计：暂不可用");
            return;
        }
        appendCount(content, "在册学员数", safeCount("school_students",
                () -> studentMapper.selectCount(new LambdaQueryWrapper<SysStudent>()
                        .eq(SysStudent::getSchoolId, schoolId))));
        appendCount(content, "教练数", safeCount("school_coaches",
                () -> coachMapper.selectCount(new LambdaQueryWrapper<SysCoach>()
                        .eq(SysCoach::getSchoolId, schoolId))));
        appendCount(content, "未来预约数", safeCount("school_appointments",
                () -> appointmentMapper.selectCount(new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getSchoolId, schoolId)
                        .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                        .gt(BizAppointment::getAppointmentTime, LocalDateTime.now()))));
        appendCount(content, "培训记录数", safeCount("school_trainings",
                () -> trainingMapper.selectCount(new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getSchoolId, schoolId))));
    }

    private Long safeCount(String metric, Supplier<Long> query) {
        try {
            return query.get();
        } catch (RuntimeException e) {
            log.warn("ai_role_context aggregate={} outcome=failed", metric, e);
            return null;
        }
    }

    private String safeRecentTrainingSubject(Long coachId, Long schoolId) {
        try {
            List<BizTraining> records = trainingMapper.selectList(new LambdaQueryWrapper<BizTraining>()
                    .eq(BizTraining::getCoachId, coachId)
                    .eq(BizTraining::getSchoolId, schoolId)
                    .orderByDesc(BizTraining::getTrainingDate)
                    .orderByDesc(BizTraining::getCreateTime)
                    .orderByDesc(BizTraining::getId)
                    .last("LIMIT 1"));
            if (records == null || records.isEmpty()) {
                return "暂无培训记录";
            }
            return text(records.get(0).getSubjectType(), "未填写");
        } catch (RuntimeException e) {
            log.warn("ai_role_context aggregate=coach_recent_training outcome=failed", e);
            return null;
        }
    }

    private RoleContext safeProfileContext(
            String roleCode,
            String roleLabel,
            Supplier<RoleContext> query) {
        try {
            return query.get();
        } catch (RuntimeException e) {
            log.warn("ai_role_context role={} outcome=failed", roleCode, e);
            return missingContext(roleCode,
                    "当前" + roleLabel + "档案暂不可用，不得猜测或编造任何业务信息。", true);
        }
    }

    private void appendCount(StringBuilder content, String label, Long count) {
        content.append('\n').append(label).append('：')
                .append(count == null ? "统计数据暂不可用" : Math.max(0L, count));
    }

    private RoleContext guestContext(AiRolePolicy.RoleProfile profile) {
        return new RoleContext(profile.roleCode(), false,
                "游客没有可读取的私有业务档案，只能使用公开驾考知识、报名流程和公开服务信息。", false);
    }

    private RoleContext missingContext(String roleCode, String content, boolean requested) {
        return new RoleContext(roleCode, false, bounded(content), requested);
    }

    private boolean validSchool(SysSchool school, Long expectedId) {
        return school != null && Objects.equals(school.getId(), expectedId)
                && !Integer.valueOf(0).equals(school.getStatus());
    }

    private String displayName(SysUser user, String fallback) {
        if (user == null) {
            return fallback;
        }
        return hasText(user.getNickname()) ? text(user.getNickname(), fallback)
                : text(user.getUsername(), fallback);
    }

    private String stage(Integer value) {
        if (value == null || value < 1 || value > 5) {
            return "未填写";
        }
        return value == 5 ? "已结业" : "第 " + value + " 阶段";
    }

    private boolean containsAny(String value, String... terms) {
        for (String term : terms) {
            if (value.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private String text(String value, String fallback) {
        if (!hasText(value)) {
            return fallback;
        }
        return bounded(value.replaceAll("[\\r\\n\\t]+", " ").trim());
    }

    private String bounded(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_CONTEXT_LENGTH ? value : value.substring(0, MAX_CONTEXT_LENGTH);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record StudentProfileSummary(
            Integer learningStage,
            boolean enrolled,
            LocalDate enrollDate,
            String schoolName,
            String coachName
    ) {
        public StudentProfileSummary {
            schoolName = schoolName == null ? "" : schoolName;
            coachName = coachName == null ? "" : coachName;
        }
    }

    public record RoleContext(
            String roleCode,
            boolean privateDataAvailable,
            String content,
            boolean privateContextRequested,
            String displayName,
            StudentProfileSummary studentSummary
    ) {
        public RoleContext {
            content = content == null ? "" : content;
            displayName = displayName == null ? "" : displayName;
        }

        /**
         * 兼容构造器（Task 11 之前的所有调用方）：没有服务端显示名。
         *
         * <p>显示名是 Task 11 为图链路的学生事实行补的服务端字段（详见
         * {@code AgentGraphExecutionService}）：它来自本服务已经读到的档案行，
         * 不是新的一次查询，也不会进入提示词正文。</p>
         */
        public RoleContext(
                String roleCode,
                boolean privateDataAvailable,
                String content,
                boolean privateContextRequested) {
            this(roleCode, privateDataAvailable, content, privateContextRequested, "", null);
        }

        /** 兼容构造器（Task 2 之前的所有调用方）：没有结构化学员摘要。 */
        public RoleContext(
                String roleCode,
                boolean privateDataAvailable,
                String content,
                boolean privateContextRequested,
                String displayName) {
            this(roleCode, privateDataAvailable, content, privateContextRequested, displayName, null);
        }
    }
}
