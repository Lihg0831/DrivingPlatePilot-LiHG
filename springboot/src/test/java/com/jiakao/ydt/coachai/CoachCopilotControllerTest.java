package com.jiakao.ydt.coachai;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.coachai.controller.CoachCopilotController;
import com.jiakao.ydt.coachai.dto.StudentPrepCardRequest;
import com.jiakao.ydt.coachai.dto.StudentPrepCardVO;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandRequest;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandVO;
import com.jiakao.ydt.coachai.service.StudentPrepCardService;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CoachCopilotControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void verifiesPreAuthorizeBindingsAndRateLimits() throws Exception {
        Method expandMethod = CoachCopilotController.class.getMethod(
                "expandTrainingComment", TrainingCommentExpandRequest.class);
        Method prepMethod = CoachCopilotController.class.getMethod(
                "studentPrepCard", Long.class, StudentPrepCardRequest.class);

        assertThat(expandMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('COACH','SCHOOL','ADMIN')");
        assertThat(prepMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasRole('COACH')");

        TrainingCommentExpandService expandSvc = mock(TrainingCommentExpandService.class);
        StudentPrepCardService prepSvc = mock(StudentPrepCardService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setCoachCopilotRequestsPerWindow(2);
        AiRequestGuard guard = new AiRequestGuard(props);
        CoachCopilotController controller = new CoachCopilotController(expandSvc, prepSvc, guard);

        SecurityUser coach = new SecurityUser(201L, "coach1", "", "COACH", 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(coach, null, coach.getAuthorities()));

        when(expandSvc.expand(eq(coach), any())).thenReturn(
                new TrainingCommentExpandVO("结构化评语", List.of("稳离合"), "同学辛苦啦", "LLM"));
        when(prepSvc.getPrepCard(eq(coach), eq(4L), any())).thenReturn(
                new StudentPrepCardVO(
                        4L, "张学员", 2, "科目二", "ATTENTION", "需重点纠偏",
                        "优先巩固倒库",
                        new StudentPrepCardVO.PrepMetrics(91.5, 14, null, 0, 1, "2.0", 76, "2026-12-10", 1, 16, "SUBJECT2", 1),
                        "SUBJECT2", 90, List.of("倒库"), List.of("先热身"), List.of("10分钟热身"),
                        "暖场话术", "LLM", false, 0, LocalDateTime.of(2026, 12, 26, 18, 35)));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/ai/coach/training-comment/expand")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectType\":\"SUBJECT2\",\"tags\":[\"倒库稳\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.content").value("结构化评语"));

        mvc.perform(post("/ai/coach/students/4/prep-card")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.readinessLevel").value("ATTENTION"));

        // 3rd call hits shared coach-copilot rate limit (429)
        assertThatThrownBy(() -> controller.studentPrepCard(4L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }
}
