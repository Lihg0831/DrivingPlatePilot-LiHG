package com.jiakao.ydt.ai;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiMessage;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class AiRequestGuardTest {

    private AiRequestGuard guard;
    private SecurityUser student;

    @BeforeEach
    void setUp() {
        AiRateLimitProperties properties = new AiRateLimitProperties();
        properties.setEnabled(true);
        properties.setWindowSeconds(60);
        properties.setChatRequestsPerWindow(2);
        properties.setAgentRequestsPerWindow(1);
        properties.setMaxMessageChars(10);
        properties.setMaxHistoryMessages(2);
        properties.setMaxHistoryItemChars(8);
        properties.setMaxAgentGoalChars(12);
        properties.setRoleAgentRequestsPerWindow(1);
        properties.setMaxRoleAgentFocusChars(3);
        properties.setSuggestionsRequestsPerWindow(2);
        guard = new AiRequestGuard(properties);
        student = new SecurityUser(503L, "student", "", "STUDENT", null, true);
    }

    @Test
    void rejectsChatMessageThatExceedsTheConfiguredSize() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("12345678901");

        assertThatThrownBy(() -> guard.checkChat(student, request))
                .hasMessageContaining("消息长度");
    }

    @Test
    void rejectsHistoryThatExceedsCountOrItemSize() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("hello");
        AiMessage first = new AiMessage();
        first.setRole("user");
        first.setContent("123456789");
        request.setHistory(List.of(first));

        assertThatThrownBy(() -> guard.checkChat(student, request))
                .hasMessageContaining("历史消息长度");
    }

    @Test
    void appliesChatRateLimitPerAuthenticatedUser() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("hello");

        guard.checkChat(student, request);
        guard.checkChat(student, request);

        assertThatThrownBy(() -> guard.checkChat(student, request))
                .hasMessageContaining("过于频繁");
    }

    @Test
    void keepsRateLimitBucketsSeparateForDifferentUsers() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("hello");
        SecurityUser anotherStudent = new SecurityUser(504L, "student2", "", "STUDENT", null, true);

        guard.checkChat(student, request);
        guard.checkChat(student, request);
        guard.checkChat(anotherStudent, request);
    }

    @Test
    void rejectsAnOversizedAgentGoalBeforeExecution() {
        DrivingAgentRequest request = new DrivingAgentRequest(1, 30, "1234567890123", 3);

        assertThatThrownBy(() -> guard.checkAgent(student, request))
                .hasMessageContaining("目标长度");
    }

    @Test
    void allowsGuestChatWithoutTreatingTheGuestAsAnAuthenticatedUser() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一交通标志");

        guard.checkChat(null, request);
    }

    @Test
    void rejectsRoleAgentRequestsWithoutAuthentication() {
        assertThatThrownBy(() -> guard.checkRoleAgent(null,
                        new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, null)))
                .hasMessageContaining("未登录");
    }

    @Test
    void validatesRoleAgentPeriodAndCodePointFocusLength() {
        assertThatThrownBy(() -> guard.checkRoleAgent(student,
                        new RoleAgentAnalysisRequest("TEACHING_PLAN", 0, null)))
                .hasMessageContaining("1 到 365");

        assertThatThrownBy(() -> guard.checkRoleAgent(student,
                        new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, "😀😀😀😀")))
                .hasMessageContaining("关注点");

        // 2026-09-18：periodDays 在公开边界上可选，null 是合法输入（解析器已按分析类型补齐缺省 365），
        // 守卫只拒绝越界值——它不再是"必须给出整数"的那道墙。
        assertThatCode(() -> guard.checkRoleAgent(student,
                new RoleAgentAnalysisRequest("TEACHING_PLAN", null, null)))
                .doesNotThrowAnyException();
    }

    @Test
    void keepsRoleAgentRateLimitBucketsSeparateForDifferentUsers() {
        RoleAgentAnalysisRequest request = new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, null);
        SecurityUser anotherStudent = new SecurityUser(504L, "student2", "", "STUDENT", null, true);

        guard.checkRoleAgent(student, request);
        assertThatThrownBy(() -> guard.checkRoleAgent(student, request))
                .hasMessageContaining("过于频繁");
        guard.checkRoleAgent(anotherStudent, request);
    }

    @Test
    void rejectsSensitiveRoleAgentFocusBeforeRateAccounting() {
        assertThatThrownBy(() -> guard.checkRoleAgent(student,
                        new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, "password=secret")))
                .hasMessageContaining("敏感");
    }

    @Test
    void sensitiveRoleAgentFocusDoesNotConsumeTheUserQuota() {
        assertThatThrownBy(() -> guard.checkRoleAgent(student,
                        new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, "password=secret")))
                .hasMessageContaining("敏感");

        RoleAgentAnalysisRequest valid = new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, null);
        assertThatCode(() -> guard.checkRoleAgent(student, valid)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkRoleAgent(student, valid))
                .hasMessageContaining("过于频繁");
    }

    @Test
    void enforcesSuggestionsRateLimitForGuestAndAuthenticatedUsersAndRejectsUnknownRole() {
        assertThatCode(() -> guard.checkSuggestions(null, "127.0.0.1")).doesNotThrowAnyException();
        assertThatCode(() -> guard.checkSuggestions(null, "127.0.0.1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkSuggestions(null, "127.0.0.1"))
                .hasMessageContaining("过于频繁");

        assertThatCode(() -> guard.checkSuggestions(student, null)).doesNotThrowAnyException();
        SecurityUser unknown = new SecurityUser(999L, "weird", "", "STRANGER", null, true);
        assertThatThrownBy(() -> guard.checkSuggestions(unknown, null))
                .hasMessageContaining("未授权");
    }

    @Test
    void enforcesPkg3VenueCoachAndChatCopilotRateLimitsIndependently() {
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setEnabled(true);
        props.setWindowSeconds(60);
        props.setVenueTipsRequestsPerWindow(1);
        props.setCoachCopilotRequestsPerWindow(2);
        props.setChatCopilotRequestsPerWindow(1);
        AiRequestGuard pkg3Guard = new AiRequestGuard(props);

        SecurityUser coach = new SecurityUser(601L, "coach", "", "COACH", 1L, true);

        assertThatThrownBy(() -> pkg3Guard.checkVenueTips(null)).hasMessageContaining("未登录");
        assertThatThrownBy(() -> pkg3Guard.checkCoachCopilot(null)).hasMessageContaining("未登录");
        assertThatThrownBy(() -> pkg3Guard.checkChatCopilot(null)).hasMessageContaining("未登录");

        assertThatCode(() -> pkg3Guard.checkVenueTips(coach)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg3Guard.checkVenueTips(coach)).hasMessageContaining("过于频繁");

        // Independent bucket: coachCopilot still has full quota
        assertThatCode(() -> pkg3Guard.checkCoachCopilot(coach)).doesNotThrowAnyException();
        assertThatCode(() -> pkg3Guard.checkCoachCopilot(coach)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg3Guard.checkCoachCopilot(coach)).hasMessageContaining("过于频繁");

        // Independent bucket: chatCopilot still has full quota
        assertThatCode(() -> pkg3Guard.checkChatCopilot(coach)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg3Guard.checkChatCopilot(coach)).hasMessageContaining("过于频繁");
    }

    @Test
    void enforcesPkg4FeedbackQuestionAndOpsBriefRateLimitsIndependently() {
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setEnabled(true);
        props.setWindowSeconds(60);
        props.setFeedbackCopilotRequestsPerWindow(1);
        props.setQuestionCopilotRequestsPerWindow(2);
        props.setOpsBriefRequestsPerWindow(1);
        AiRequestGuard pkg4Guard = new AiRequestGuard(props);

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);

        assertThatThrownBy(() -> pkg4Guard.checkFeedbackCopilot(null)).hasMessageContaining("未登录");
        assertThatThrownBy(() -> pkg4Guard.checkQuestionCopilot(null)).hasMessageContaining("未登录");
        assertThatThrownBy(() -> pkg4Guard.checkOpsBrief(null)).hasMessageContaining("未登录");

        assertThatCode(() -> pkg4Guard.checkFeedbackCopilot(admin)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg4Guard.checkFeedbackCopilot(admin)).hasMessageContaining("过于频繁");

        // Independent bucket: questionCopilot still has full quota
        assertThatCode(() -> pkg4Guard.checkQuestionCopilot(admin)).doesNotThrowAnyException();
        assertThatCode(() -> pkg4Guard.checkQuestionCopilot(admin)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg4Guard.checkQuestionCopilot(admin)).hasMessageContaining("过于频繁");

        // Independent bucket: opsBrief still has full quota
        assertThatCode(() -> pkg4Guard.checkOpsBrief(admin)).doesNotThrowAnyException();
        assertThatThrownBy(() -> pkg4Guard.checkOpsBrief(admin)).hasMessageContaining("过于频繁");
    }
}
