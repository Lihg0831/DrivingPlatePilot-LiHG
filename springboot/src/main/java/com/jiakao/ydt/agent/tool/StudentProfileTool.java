package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * Reads the current student's enrollment profile through the server-side
 * role-context service. It never accepts a studentId from Agent input.
 */
@Component
public class StudentProfileTool implements DrivingAgentTool {

    public static final String NAME = "STUDENT_PROFILE";

    private final AiRoleContextService roleContextService;

    public StudentProfileTool(AiRoleContextService roleContextService) {
        this.roleContextService = roleContextService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Result execute(DrivingAgentToolContext context) {
        if (!Roles.STUDENT.equalsIgnoreCase(context.user().getRoleCode())) {
            throw new BusinessException("STUDENT_PROFILE Tool 仅学员可用");
        }
        AiRoleContextService.RoleContext profile = roleContextService.resolveProfile(context.user());
        if (profile == null) {
            return new Result(false, "当前学员档案暂不可用，不得猜测或编造个人信息。");
        }
        AiRoleContextService.StudentProfileSummary summary = profile.studentSummary();
        if (summary == null) {
            return new Result(profile.privateDataAvailable(), profile.content(), profile.displayName());
        }
        return new Result(
                profile.privateDataAvailable(),
                profile.content(),
                profile.displayName(),
                summary.learningStage(),
                summary.enrolled(),
                summary.enrollDate(),
                summary.schoolName(),
                summary.coachName());
    }

    /**
     * @param available     档案是否可读
     * @param content       服务端档案正文
     * @param displayName   服务端显示名（昵称/登录名，可为空串）：Task 11 起随档案一起返回，
     *                      供图链路把它（脱敏后）写进学生事实行的 {@code displayName}，
     *                      于是"报告里写学员姓名"与"写本人"两种措辞都能绑定到同一条事实。
     *                      它<strong>不</strong>进入 {@code content}
     * @param learningStage 学车阶段（1-4 在学，5 已结业，可为空）
     * @param enrolled      是否已报名有效驾校
     * @param enrollDate    报名日期（可为空）
     * @param schoolName    驾校名称（未报名或不可用时为空串）
     * @param coachName     绑定教练名称（未绑定或不可用时为空串）
     */
    public record Result(
            boolean available,
            String content,
            String displayName,
            Integer learningStage,
            boolean enrolled,
            LocalDate enrollDate,
            String schoolName,
            String coachName
    ) {
        public Result {
            content = content == null ? "" : content;
            displayName = displayName == null ? "" : displayName;
            schoolName = schoolName == null ? "" : schoolName;
            coachName = coachName == null ? "" : coachName;
        }

        /** 兼容构造器（Task 11 之前的所有调用方）：没有服务端显示名。 */
        public Result(boolean available, String content) {
            this(available, content, "", null, false, null, "", "");
        }

        /** 兼容构造器（Task 2 之前的所有调用方）：没有结构化学员摘要字段。 */
        public Result(boolean available, String content, String displayName) {
            this(available, content, displayName, null, false, null, "", "");
        }
    }
}
