package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.async.AgentQueueFullException;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.security.SecurityUser;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RoleAgentControllerTest {

    private static final String RETIRED_SYNC_URI = "/ai/role-agent/analyses";
    private static final String ASYNC_URI = "/ai/role-agent/analyses/async";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void parsesGuardsAndSubmitsAsyncInOrder() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        RoleAgentRequestParser parser = mock(RoleAgentRequestParser.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                parser, guard, runtime, executor);
        SecurityUser coach = authenticated("COACH");
        JsonNode requestPayload = payload(
                "{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30,\"focus\":\"优先关注\"}");
        RoleAgentAnalysisRequest request = new RoleAgentAnalysisRequest(
                "STUDENT_RISK_REVIEW", 30, "优先关注");
        AgentGraphRequest graphRequest = new AgentGraphRequest(
                "coach_teaching_graph", "COACH_TEACHING", "STUDENT_RISK_REVIEW",
                "STUDENT_RISK_REVIEW", null, 30, null, "优先关注");
        AgentAsyncSubmission submission = new AgentAsyncSubmission(
                17L, AgentAsyncSubmission.STATUS_RUNNING, "coach_teaching_graph");
        when(parser.parse(requestPayload)).thenReturn(request);
        when(runtime.graphRequestFor(eq(coach), eq(request))).thenReturn(graphRequest);
        when(executor.submit(eq(coach), eq(graphRequest))).thenReturn(submission);

        R<AgentAsyncSubmission> result = controller.analyzeAsync(requestPayload);

        assertThat(result.getData()).isSameAs(submission);
        InOrder order = inOrder(parser, guard, runtime, executor);
        order.verify(parser).parse(requestPayload);
        order.verify(guard).checkRoleAgent(coach, request);
        order.verify(runtime).graphRequestFor(coach, request);
        order.verify(executor).submit(coach, graphRequest);
    }

    @Test
    void rejectsIdentityActionToolAndAgentTypeOverridesBeforeRuntime() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);
        authenticated("COACH");

        for (String field : List.of("agentType", "studentId", "action", "tool")) {
            JsonNode payload = payload("{\"analysisType\":\"STUDENT_RISK_REVIEW\","
                    + "\"periodDays\":30,\"" + field + "\":\"x\"}");

            assertThatThrownBy(() -> controller.analyzeAsync(payload))
                    .isInstanceOf(BusinessException.class);
        }

        verify(guard, never()).checkRoleAgent(any(), any());
        verify(runtime, never()).graphRequestFor(any(), any());
        verify(executor, never()).submit(any(), any());
    }

    @Test
    void requiresAnAuthenticatedUserBeforeParsingOrRunning() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);

        assertThatThrownBy(() -> controller.analyzeAsync(payload(
                "{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30}")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未登录");

        verify(guard, never()).checkRoleAgent(any(), any());
        verify(runtime, never()).graphRequestFor(any(), any());
        verify(executor, never()).submit(any(), any());
    }

    @Test
    void retiredSyncAnalysesEndpointIsRemovedAndNoLongerMapped() throws Exception {
        assertThatThrownBy(() -> RoleAgentController.class.getMethod("analyze", JsonNode.class))
                .isInstanceOf(NoSuchMethodException.class);

        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new RoleAgentController(guard, runtime))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        SecurityUser coach = authenticated("COACH");

        MvcResult result = mvc.perform(post(RETIRED_SYNC_URI)
                        .principal(principal(coach))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30}"))
                .andReturn();

        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        assertThat(status != 200 || !body.contains("\"code\":0")).isTrue();
        verify(runtime, never()).analyze(any(), any());
    }

    @Test
    void asyncEntranceReturnsTheRunHandleAndSharesTheRoleAllowList() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);
        SecurityUser coach = authenticated("COACH");
        when(executor.submit(any(), any())).thenReturn(new AgentAsyncSubmission(
                902L, AgentAsyncSubmission.STATUS_RUNNING, "coach_teaching_graph"));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(coach))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30,"
                                + "\"focus\":\"优先关注\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").value(902))
                .andExpect(jsonPath("$.data.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.graphId").value("coach_teaching_graph"));

        Method method = RoleAgentController.class.getMethod(
                "analyzeAsync", com.fasterxml.jackson.databind.JsonNode.class);
        PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasAnyRole('COACH','SCHOOL','ADMIN')");
        assertThat(method.getParameters()[0]
                .getAnnotation(org.springframework.web.bind.annotation.RequestBody.class).required())
                .isFalse();
        verify(runtime, never()).analyze(any(), any());
    }

    @Test
    void asyncEntranceSubmitsTheServerOwnedGraphAndNormalizedRequest() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        // 真实 Runtime：图 ID 与 focus 规范化都由服务端目录给出，mock 掉它就无法锁定
        // "异步入口交出去的到底是什么请求"。
        RoleAgentRuntime runtime = new RoleAgentRuntime(
                new com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry(),
                mock(com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService.class));
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);
        SecurityUser coach = authenticated("COACH");
        ArgumentCaptor<AgentGraphRequest> submitted = ArgumentCaptor.forClass(AgentGraphRequest.class);
        when(executor.submit(eq(coach), submitted.capture()))
                .thenReturn(new AgentAsyncSubmission(903L, "coach_teaching_graph"));
        JsonNode payload = payload("{\"analysisType\":\"EXAM_READINESS\",\"periodDays\":14,"
                + "\"focus\":\"科目一\"}");

        controller.analyzeAsync(payload);

        InOrder order = inOrder(guard, executor);
        order.verify(guard).checkRoleAgent(eq(coach), any());
        order.verify(executor).submit(eq(coach), any());
        AgentGraphRequest request = submitted.getValue();
        assertThat(request.graphId()).isEqualTo("coach_teaching_graph");
        assertThat(request.agentType()).isEqualTo("COACH_TEACHING");
        assertThat(request.goal()).isEqualTo("EXAM_READINESS");
        assertThat(request.analysisType()).isEqualTo("EXAM_READINESS");
        assertThat(request.periodDays()).isEqualTo(14);
        assertThat(request.input()).isEqualTo("科目一");
    }

    @Test
    void asyncEntranceRejectsOverridesBeforeAdmission() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        // 真实 Runtime：角色目录判定（角色 → 分析任务 → 图）与同步入口共用同一份实现，
        // mock 掉它会把这条契约一起 mock 掉。
        RoleAgentRuntime runtime = new RoleAgentRuntime(
                new com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry(),
                mock(com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService.class));
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);
        authenticated("COACH");
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        for (String field : List.of("agentType", "studentId", "action", "tool", "retry")) {
            mvc.perform(post(ASYNC_URI)
                            .principal(principal(currentUser()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30,\""
                                    + field + "\":\"x\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));
        }
        mvc.perform(post(ASYNC_URI)
                        .principal(principal(currentUser()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"NOT_A_ROLE_ANALYSIS\",\"periodDays\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        // 别的角色的分析任务也不在这张卡的服务端目录里。
        mvc.perform(post(ASYNC_URI)
                        .principal(principal(currentUser()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"PLATFORM_PULSE\",\"periodDays\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(executor, never()).submit(any(), any());
    }

    @Test
    void asyncEntranceForwardsTheQueueFullBoundaryCodeThroughTheEnvelope() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        RoleAgentRuntime runtime = mock(RoleAgentRuntime.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        when(executor.submit(any(), any())).thenThrow(new AgentQueueFullException());
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new RoleAgentController(
                        new RoleAgentRequestParser(), guard, runtime, executor))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(authenticated("COACH")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(AgentQueueFullException.CODE))
                .andExpect(jsonPath("$.message").value(AgentQueueFullException.MESSAGE))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    /**
     * 2026-09-18 起 {@code periodDays} 在公开边界上是<strong>可选</strong>的：缺省/ null 由服务端按
     * 分析类型补齐目录缺省（全部 9 个分析都是 365 = 全部历史），而不是像以前那样报
     * {@code periodDays 必须是整数}。非法值（越界、非整数、小数）仍然逐字拒绝。
     */
    @Test
    void periodDaysIsOptionalAtTheBoundaryAndFallsBackToTheRoleCatalogDefault() throws Exception {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        // 真实 Runtime：图 ID 与周期缺省都由服务端目录给出，mock 掉它就无法锁定
        // "客户端不传周期时服务端到底补了什么"。
        RoleAgentRuntime runtime = new RoleAgentRuntime(
                new com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry(),
                mock(com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService.class));
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        RoleAgentController controller = new RoleAgentController(
                new RoleAgentRequestParser(), guard, runtime, executor);
        SecurityUser coach = authenticated("COACH");
        ArgumentCaptor<AgentGraphRequest> submitted = ArgumentCaptor.forClass(AgentGraphRequest.class);
        when(executor.submit(eq(coach), submitted.capture()))
                .thenReturn(new AgentAsyncSubmission(904L, "coach_teaching_graph"));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post(ASYNC_URI)
                        .principal(principal(coach))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(submitted.getValue().periodDays())
                .isEqualTo(RoleAgentAnalysisType.STUDENT_RISK_REVIEW.defaultPeriodDays())
                .isEqualTo(365);

        // JSON null 与"字段缺失"同义，走的也是同一条服务端缺省。
        controller.analyzeAsync(payload("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":null}"));
        assertThat(submitted.getAllValues()).hasSize(2);
        assertThat(submitted.getValue().periodDays()).isEqualTo(365);

        // 非法值仍然逐字拒绝：越界、非整数、小数一个都不能被"缺省"吞掉。
        for (String invalid : List.of("0", "366", "\"abc\"", "1.5")) {
            mvc.perform(post(ASYNC_URI)
                            .principal(principal(currentUser()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":"
                                    + invalid + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value(invalid.equals("0") || invalid.equals("366")
                            ? "periodDays 必须在 1 到 365 之间"
                            : "periodDays 必须是整数"));
        }

        // 只有那两次合法提交走到了执行器：四个非法值都在解析阶段被拒绝。
        assertThat(submitted.getAllValues()).hasSize(2);
    }

    private JsonNode payload(String json) throws Exception {
        return objectMapper.readTree(json);
    }

    private SecurityUser authenticated(String role) {
        SecurityUser user = new SecurityUser(7L, role.toLowerCase(), "", role, 11L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    private SecurityUser currentUser() {
        return (SecurityUser) SecurityContextHolder.getContext()
                .getAuthentication().getPrincipal();
    }

    /** The request principal must be an Authentication: SecurityUtils reads its SecurityUser. */
    private static Authentication principal(SecurityUser user) {
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static AgentOrchestration orchestration() {
        return new AgentOrchestration("coach_teaching_graph", "COACH", 4, 9, 100, 200, 300,
                "teaching_plan_author", "maxRounds", true, "轮次护栏触发");
    }
}
