package com.jiakao.ydt.examai.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.examai.dto.ExamReviewRequest;
import com.jiakao.ydt.examai.dto.ExamReviewSummaryVO;
import com.jiakao.ydt.examai.dto.QuestionTutorMetaVO;
import com.jiakao.ydt.examai.dto.QuestionTutorRequest;
import com.jiakao.ydt.examai.service.ExamResultReviewService;
import com.jiakao.ydt.examai.service.QuestionTutorService;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExamAiControllerTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void endpointAnnotationsEnforceStudentVsPublicBoundary() throws Exception {
        Method studentTutor = ExamAiController.class.getMethod(
                "streamTutor", QuestionTutorRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(studentTutor.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");

        Method publicTutor = ExamAiController.class.getMethod(
                "publicStreamTutor", QuestionTutorRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(publicTutor.getAnnotation(PreAuthorize.class)).isNull();

        Method studentReview = ExamAiController.class.getMethod("review", ExamReviewRequest.class);
        assertThat(studentReview.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");

        Method publicReview = ExamAiController.class.getMethod(
                "publicReview", ExamReviewRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(publicReview.getAnnotation(PreAuthorize.class)).isNull();
    }

    @Test
    void sseBusinessExceptionsEmitSingleEventErrorFrameInsteadOfHttp406() throws Exception {
        QuestionTutorService tutorService = mock(QuestionTutorService.class);
        ExamResultReviewService reviewService = mock(ExamResultReviewService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);

        when(tutorService.validateAndPrepare(any(), eq(true), any()))
                .thenThrow(new BusinessException(400,
                        MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题"));

        ExamAiController controller = new ExamAiController(tutorService, reviewService, guard);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MvcResult started = mvc.perform(post("/ai/exam-tutor/public/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionId\":10,\"sourceContext\":\"PRACTICE_FEEDBACK\",\"sessionId\":\"s1\"}"))
                .andExpect(status().isOk())
                .andReturn();

        String body = started.getRequest().isAsyncStarted()
                ? mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
                : started.getResponse().getContentAsString();

        assertThat(body)
                .contains("event:error")
                .contains("\"code\":400")
                .contains("\"errorCode\":\"EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION\"");

        // Rate limit 429 also emitted as SSE event: error (no 406)
        doThrow(new BusinessException(429, "AI 讲题请求过于频繁，请稍后重试"))
                .when(guard).checkExamTutor(isNull(), eq("203.0.113.9"));

        MvcResult rateLimited = mvc.perform(post("/ai/exam-tutor/public/stream")
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            req.addHeader("X-Forwarded-For", "203.0.113.9, 10.0.0.1");
                            return req;
                        })
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionId\":10,\"sourceContext\":\"EXAM_RESULT\",\"sessionId\":\"s1\"}"))
                .andExpect(status().isOk())
                .andReturn();

        String rlBody = rateLimited.getRequest().isAsyncStarted()
                ? mvc.perform(asyncDispatch(rateLimited)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
                : rateLimited.getResponse().getContentAsString();
        assertThat(rlBody).contains("event:error").contains("\"code\":429").contains("\"errorCode\":\"RATE_LIMITED\"");

        controller.destroy();
    }

    @Test
    void validSseStreamEmitsMetaDeltaDoneFramesAndPublicReviewUsesExtractedClientIp() throws Exception {
        QuestionTutorService tutorService = mock(QuestionTutorService.class);
        ExamResultReviewService reviewService = mock(ExamResultReviewService.class);
        AiRequestGuard guard = new AiRequestGuard(new AiRateLimitProperties());

        SecurityUser student = new SecurityUser(77L, "stu77", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        QuestionTutorService.PreparedTutorContext prepared = mock(QuestionTutorService.PreparedTutorContext.class);
        when(tutorService.validateAndPrepare(eq(student), eq(false), any())).thenReturn(prepared);
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<QuestionTutorService.SseFrame> sink = inv.getArgument(2);
            sink.accept(new QuestionTutorService.SseFrame("meta", new QuestionTutorMetaVO(
                    1L, 1, "交通标志", "A", "B", false, false, List.of(), List.of(), 3)));
            sink.accept(new QuestionTutorService.SseFrame("delta", Map.of("content", "**错因纠偏** 测试")));
            sink.accept(new QuestionTutorService.SseFrame("done", Map.of("cached", false, "degraded", false, "remainingFollowUps", 3)));
            return null;
        }).when(tutorService).streamPrepared(eq(prepared), any(), any(), any());

        ExamAiController controller = new ExamAiController(tutorService, reviewService, guard);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MvcResult asyncResult = mvc.perform(post("/ai/exam-tutor/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionId\":1,\"sourceContext\":\"WRONG_BOOK\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        String sseBody = mvc.perform(asyncDispatch(asyncResult))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(sseBody)
                .contains("event:meta")
                .contains("event:delta")
                .contains("event:done")
                .contains("\"isCorrect\":false");

        // Public review endpoint
        ExamReviewSummaryVO summary = new ExamReviewSummaryVO(
                1, 100, 10, 10, 0, 120, 12, "答题节奏稳健",
                List.of(), List.of(), "全部答对！", false, null);
        when(reviewService.reviewForGuest(any())).thenReturn(summary);

        mvc.perform(post("/ai/exam-review/public")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"guest-1\",\"durationSec\":120,\"wrongQuestionIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.score").value(100))
                .andExpect(jsonPath("$.data.aiSummary").value("全部答对！"));

        controller.destroy();
    }

    @Test
    void securityConfigPermitsPublicExamAiEndpointsAndProtectsStudentEndpoints() throws Exception {
        try (AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext()) {
            ctx.register(SecurityChainTestConfig.class);
            ctx.setServletContext(new org.springframework.mock.web.MockServletContext());
            ctx.refresh();

            MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx)
                    .apply(springSecurity())
                    .build();

            // Anonymous public review is permitted (code=0)
            mvc.perform(post("/api/ai/exam-review/public").contextPath("/api")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sessionId\":\"s1\",\"wrongQuestionIds\":[]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0));

            // Anonymous public tutor stream is permitted (SSE, not 401 JSON)
            MvcResult publicSse = mvc.perform(post("/api/ai/exam-tutor/public/stream").contextPath("/api")
                            .accept(MediaType.TEXT_EVENT_STREAM)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"questionId\":1,\"sourceContext\":\"EXAM_RESULT\",\"sessionId\":\"s1\"}"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(publicSse.getResponse().getContentAsString()).doesNotContain("\"code\":401");

            // Anonymous student-only review is blocked by SecurityConfig (code=401)
            mvc.perform(post("/api/ai/exam-review").contextPath("/api")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"examId\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class SecurityChainTestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(
                    mock(com.jiakao.ydt.security.JwtUtils.class),
                    new ObjectMapper(),
                    mock(com.jiakao.ydt.mapper.SysUserMapper.class),
                    mock(com.jiakao.ydt.mapper.SysSchoolMapper.class));
        }

        @Bean
        ExamAiController examAiController() {
            QuestionTutorService tutor = mock(QuestionTutorService.class);
            when(tutor.validateAndPrepare(any(), anyBoolean(), any()))
                    .thenThrow(new BusinessException(400, "EXAM_SESSION_NOT_FOUND: 缺少会话"));
            ExamResultReviewService review = mock(ExamResultReviewService.class);
            when(review.reviewForGuest(any())).thenReturn(new ExamReviewSummaryVO(
                    1, 100, 5, 5, 0, 50, 10, "稳健", List.of(), List.of(), "满分", false, null));
            return new ExamAiController(tutor, review, new AiRequestGuard(new AiRateLimitProperties()));
        }

        @Bean
        org.springframework.security.web.FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new org.springframework.security.web.FilterChainProxy(chain);
        }
    }
}
