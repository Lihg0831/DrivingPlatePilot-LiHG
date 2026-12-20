package com.jiakao.ydt.agent;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.AgentQueueFullException;
import com.jiakao.ydt.agent.graph.async.AgentSubmissionException;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.controller.DrivingAgentController;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DrivingAgentControllerTest {

    private static final String ADVICE_URI = "/ai/driving-agent/advice";
    private static final String ASYNC_URI = "/ai/driving-agent/advice/async";

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void endpointIsRestrictedToStudents() throws Exception {
        Method method = DrivingAgentController.class.getMethod("advice", DrivingAgentRequest.class);
        PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('STUDENT')");
    }

    @Test
    void passesTheSecurityContextUserToTheAdviceService() {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        DrivingAgentController controller = new DrivingAgentController(service);
        SecurityUser user = new SecurityUser(501L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        DrivingAgentRequest request = new DrivingAgentRequest(1, 30, "复习", 3);
        DrivingAgentResponse response = new DrivingAgentResponse().attachRunId(91L);
        when(service.advise(same(user), same(request))).thenReturn(response);

        R<DrivingAgentResponse> result = controller.advice(request);

        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isSameAs(response);
        assertThat(result.getData().getRunId()).isEqualTo(91L);
        verify(service).advise(same(user), same(request));
        assertThat(SecurityUtils.requireUser()).isSameAs(user);
    }

    // ------------------------------------------------------------------
    // Task 16: the async entrance keeps the old URI untouched, answers the
    // documented submission shape, and keeps every boundary error an error.
    // ------------------------------------------------------------------

    @Test
    void syncUriStaysUnchangedAndDegradedStillAnswersOk() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        DrivingAgentResponse degraded = new DrivingAgentResponse()
                .attachRunId(77L)
                .attachDelivery("降级交付物", "降级摘要", true)
                .attachOrchestration(orchestration("student_driving_graph"));
        when(service.advise(any(), any())).thenReturn(degraded);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        SecurityUser user = student(501L);

        mvc.perform(post(ADVICE_URI)
                        .principal(principal(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"windowDays\":30,\"goal\":\"复习\",\"topK\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").value(77))
                .andExpect(jsonPath("$.data.degraded").value(true))
                .andExpect(jsonPath("$.data.delivery").value("降级交付物"))
                // 设计 §8.3：同步响应也带图编排摘要（运行记录里同一个 AgentOrchestration 的投影）。
                .andExpect(jsonPath("$.data.orchestration.graphId").value("student_driving_graph"))
                .andExpect(jsonPath("$.data.orchestration.turns").value(3))
                .andExpect(jsonPath("$.data.orchestration.llmCallCount").value(6))
                .andExpect(jsonPath("$.data.orchestration.finalAuthor").value("study_plan_author"))
                .andExpect(jsonPath("$.data.orchestration.guardrailTripped").value(""))
                .andExpect(jsonPath("$.data.orchestration.degraded").value(true));

        verify(service).advise(same(user), any());
    }

    @Test
    void asyncEntranceReturnsTheRunHandleAndIsStudentOnly() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        DrivingAgentController controller = new DrivingAgentController(service, guard, executor);
        SecurityUser user = student(501L);
        when(executor.submit(any(), any())).thenReturn(new AgentAsyncSubmission(
                901L, AgentAsyncSubmission.STATUS_RUNNING,
                AgentGraphExecutionService.STUDENT_GRAPH_ID));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"windowDays\":30,\"goal\":\"复习\",\"topK\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").value(901))
                .andExpect(jsonPath("$.data.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.graphId")
                        .value(AgentGraphExecutionService.STUDENT_GRAPH_ID));

        Method method = DrivingAgentController.class.getMethod("adviceAsync", DrivingAgentRequest.class);
        assertThat(method.getAnnotation(PreAuthorize.class)).isNotNull();
        assertThat(method.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");
    }

    @Test
    void asyncEntranceSubmitsTheServerOwnedGraphAndInternalGoal() throws Exception {
        // 真实服务：图 ID、内部目标与字段缺省都由服务层的 graphRequestFor 决定，
        // mock 掉它就无法锁定"异步入口交出去的到底是什么请求"。
        DrivingAdviceAgentService service = new DrivingAdviceAgentService(
                enabledProperties(), mock(AgentGraphExecutionService.class));
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        DrivingAgentController controller = new DrivingAgentController(service, guard, executor);
        SecurityUser user = student(501L);
        ArgumentCaptor<AgentGraphRequest> submitted = ArgumentCaptor.forClass(AgentGraphRequest.class);
        when(executor.submit(same(user), submitted.capture())).thenReturn(
                new AgentAsyncSubmission(902L, AgentGraphExecutionService.STUDENT_GRAPH_ID));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":4,\"goal\":\"提升理论考试通过率\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value(902));

        InOrder order = inOrder(guard, executor);
        order.verify(guard).checkAgent(same(user), any());
        order.verify(executor).submit(same(user), any());
        AgentGraphRequest request = submitted.getValue();
        assertThat(request.graphId()).isEqualTo(AgentGraphExecutionService.STUDENT_GRAPH_ID);
        // agentType 由执行服务的 prepare 阶段用服务端目录补齐（与同步入口同一份逻辑，
        // 由 AgentGraphExecutionServiceTest 锁定），入口只负责固定图与内部目标。
        assertThat(request.goal()).isEqualTo(AgentGraphExecutionService.STUDENT_GOAL);
        assertThat(request.analysisType()).isNull();
        assertThat(request.subject()).isEqualTo(4);
        // The client omitted windowDays/topK: the server fills the documented defaults.
        assertThat(request.periodDays()).isNull();
        assertThat(request.topK()).isEqualTo(3);
        assertThat(request.input()).isEqualTo("提升理论考试通过率");
    }

    @Test
    void asyncEntranceRejectsTheMalformedSubjectBeforeAdmission() throws Exception {
        // 边界校验在服务层的 graphRequestFor 里（与同步入口同一份实现），因此这里用真实服务：
        // mock 掉它就会把这条契约一起 mock 掉。
        DrivingAdviceAgentService service = new DrivingAdviceAgentService(
                enabledProperties(), mock(AgentGraphExecutionService.class));
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service, guard, executor))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(student(501L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":2,\"goal\":\"复习\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.data").doesNotExist());

        verify(executor, org.mockito.Mockito.never()).submit(any(), any());
    }

    @Test
    void asyncEntranceForwardsTheQueueFullBoundaryCodeThroughTheEnvelope() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        when(executor.submit(any(), any())).thenThrow(new AgentQueueFullException());
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service, guard, executor))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(student(501L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"goal\":\"复习\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(AgentQueueFullException.CODE))
                .andExpect(jsonPath("$.message").value(AgentQueueFullException.MESSAGE))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void asyncEntranceForwardsTheSubmissionFailureThroughTheEnvelope() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        when(executor.submit(any(), any())).thenThrow(new AgentSubmissionException());
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service, guard, executor))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(student(501L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"goal\":\"复习\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(AgentSubmissionException.MESSAGE));
    }

    /**
     * Fix round 1（Minor 6）：旧的二参构造器不带异步执行器，此时异步入口必须<strong>失败关闭</strong>
     * ——受控 {@code 501} 边界错误，而不是 {@code null} 执行器冒成 HTTP 500。
     */
    @Test
    void asyncEntranceWithoutAWiredExecutorFailsClosedInsteadOfThrowingNpe() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service, mock(AiRequestGuard.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(student(501L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"goal\":\"复习\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(501))
                .andExpect(jsonPath("$.message").value("当前装配未启用 Agent 异步入口"))
                .andExpect(jsonPath("$.data").doesNotExist());

        // 失败关闭发生在构造图请求之前：未装配的执行能力不会被当成一次正常提交处理。
        verify(service, org.mockito.Mockito.never()).graphRequestFor(any(), any());
    }

    @Test
    void malformedTargetExamDateJsonReturnsControlled400InsteadOf500() throws Exception {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        AgentGraphAsyncExecutor asyncExecutor = mock(AgentGraphAsyncExecutor.class);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new DrivingAgentController(service, mock(AiRequestGuard.class), asyncExecutor))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(student(501L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"preferences\":{\"targetExamDate\":\"not-a-date\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请求参数格式错误"))
                .andExpect(jsonPath("$.data").doesNotExist());

        verify(service, org.mockito.Mockito.never()).graphRequestFor(any(), any());
    }

    private static SecurityUser student(long id) {
        SecurityUser user = new SecurityUser(id, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    /** The request principal must be an Authentication: SecurityUtils reads its SecurityUser. */
    private static Authentication principal(SecurityUser user) {
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static com.jiakao.ydt.config.AiAgentProperties enabledProperties() {
        com.jiakao.ydt.config.AiAgentProperties properties =
                new com.jiakao.ydt.config.AiAgentProperties();
        properties.setEnabled(true);
        return properties;
    }

    private static AgentOrchestration orchestration(String graphId) {
        return new AgentOrchestration(graphId, "STUDENT", 3, 6, 30, 40, 70,
                "study_plan_author", "", true, "护栏触发");
    }
}
