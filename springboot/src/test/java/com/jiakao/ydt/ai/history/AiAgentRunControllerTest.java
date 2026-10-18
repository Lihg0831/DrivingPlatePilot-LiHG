package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.databind.node.NullNode;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.controller.AiAgentRunController;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiAgentRunControllerTest {

    private AiAgentRunService service;
    private AiAgentRunController controller;

    @BeforeEach
    void setUp() {
        service = mock(AiAgentRunService.class);
        controller = new AiAgentRunController(service);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listUsesOnlyTheAuthenticatedIdentity() {
        SecurityUser user = authenticate();
        AiAgentRunListResponse response = new AiAgentRunListResponse(List.of(), 0, 1, 20);
        when(service.list(user, "STUDENT_DRIVING", 1, 20, null)).thenReturn(response);

        var result = controller.list("STUDENT_DRIVING", 1, 20, null);

        assertThat(result.getData()).isSameAs(response);
        verify(service).list(user, "STUDENT_DRIVING", 1, 20, null);
    }

    @Test
    void detailUsesOnlyTheAuthenticatedIdentity() {
        SecurityUser user = authenticate();
        LocalDateTime now = LocalDateTime.now();
        AiAgentRunDetail detail = new AiAgentRunDetail(
                91L, "STUDENT_DRIVING", "练习建议", "SUCCEEDED", false,
                NullNode.getInstance(), NullNode.getInstance(), List.of(), "摘要",
                null, null, now, now, 10L, "# 交付物", "student_driving_graph",
                new AgentOrchestration("student_driving_graph", "STUDENT", 1, 2, 3, 4, 7,
                        "study_plan_author", "", false, ""),
                List.of());
        when(service.detail(user, 91L)).thenReturn(detail);

        var result = controller.detail(91L);

        assertThat(result.getData()).isSameAs(detail);
        assertThat(result.getData().delivery()).isEqualTo("# 交付物");
        assertThat(result.getData().graphId()).isEqualTo("student_driving_graph");
        assertThat(result.getData().orchestration().finalAuthor()).isEqualTo("study_plan_author");
        assertThat(result.getData().trajectory()).isEmpty();
        verify(service).detail(user, 91L);
    }

    // ------------------------------------------------------------------
    // Task 16: page recovery reads the current identity's RUNNING row and the
    // detail read keeps the graph contract over HTTP.
    // ------------------------------------------------------------------

    @Test
    void pageRecoveryFiltersByAgentTypeStatusAndPageSize() throws Exception {
        SecurityUser user = authenticate();
        AiAgentRunListResponse running = new AiAgentRunListResponse(
                List.of(new com.jiakao.ydt.dto.aihistory.AiAgentRunSummary(
                        5L, "STUDENT_DRIVING", "练习建议", "RUNNING", false, null,
                        LocalDateTime.now(), null, 0L)),
                1, 1, 1);
        when(service.list(user, "STUDENT_DRIVING", 1, 1, "RUNNING")).thenReturn(running);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs")
                        .principal(principal(user))
                        .param("agentType", "STUDENT_DRIVING")
                        .param("status", "RUNNING")
                        .param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].id").value(5))
                .andExpect(jsonPath("$.data.items[0].status").value("RUNNING"))
                .andExpect(jsonPath("$.data.pageSize").value(1));

        verify(service).list(user, "STUDENT_DRIVING", 1, 1, "RUNNING");
    }

    @Test
    void listWithoutStatusKeepsTheUnfilteredContract() throws Exception {
        SecurityUser user = authenticate();
        when(service.list(user, "STUDENT_DRIVING", 1, 20, null))
                .thenReturn(new AiAgentRunListResponse(List.of(), 0, 1, 20));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs")
                        .principal(principal(user))
                        .param("agentType", "STUDENT_DRIVING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(service).list(user, "STUDENT_DRIVING", 1, 20, null);
    }

    @Test
    void listStatusIsCaseFoldedByTheServiceAndOtherwiseRejected() throws Exception {
        SecurityUser user = authenticate();
        // 记录口径（fix round 1，Minor 4）：status 由服务层的 normalizeStatus 做 Locale.ROOT
        // 大写折叠，因此小写 running 是**合法**输入；只有闭集之外的值才是边界错误。
        // 控制器原样透传（它没有第二份状态闭集），因此这里用一个捕获参数的应答模拟服务层。
        ArgumentCaptor<String> forwarded = ArgumentCaptor.forClass(String.class);
        when(service.list(eq(user), eq("STUDENT_DRIVING"), eq(1), eq(1), forwarded.capture()))
                .thenAnswer(invocation -> {
                    if ("not-a-status".equals(forwarded.getValue())) {
                        throw new com.jiakao.ydt.common.exception.BusinessException(
                                "Agent 运行状态不受支持");
                    }
                    return new AiAgentRunListResponse(List.of(), 0, 1, 1);
                });
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs")
                        .principal(principal(user))
                        .param("agentType", "STUDENT_DRIVING")
                        .param("status", "running")
                        .param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/ai/agent-runs")
                        .principal(principal(user))
                        .param("agentType", "STUDENT_DRIVING")
                        .param("status", "not-a-status")
                        .param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Agent 运行状态不受支持"));

        assertThat(forwarded.getAllValues()).containsExactly("running", "not-a-status");
    }

    @Test
    void listNeverAcceptsAClientSuppliedOwner() throws Exception {
        SecurityUser user = authenticate();
        when(service.list(user, "STUDENT_DRIVING", 1, 20, null))
                .thenReturn(new AiAgentRunListResponse(List.of(), 0, 1, 20));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs")
                        .principal(principal(user))
                        .param("agentType", "STUDENT_DRIVING")
                        .param("ownerId", "999")
                        .param("userId", "999")
                        .param("roleCode", "ADMIN"))
                .andExpect(status().isOk());

        verify(service).list(user, "STUDENT_DRIVING", 1, 20, null);

        // The read surface has no parameter that can carry a client-chosen identity:
        // both methods take only the page selector plus the path id.
        assertThat(method("list").getParameterTypes())
                .containsExactly(String.class, int.class, int.class, String.class);
        assertThat(method("detail").getParameterTypes()).containsExactly(Long.class);
    }

    private static Method method(String name) {
        for (Method candidate : AiAgentRunController.class.getDeclaredMethods()) {
            if (candidate.getName().equals(name)) {
                return candidate;
            }
        }
        throw new AssertionError("AiAgentRunController 缺少方法 " + name);
    }

    @Test
    void detailReturnsTheGraphContractAndRejectsAnUnknownRunWithTheBoundaryEnvelope()
            throws Exception {
        SecurityUser user = authenticate();
        LocalDateTime now = LocalDateTime.now();
        AiAgentRunDetail running = new AiAgentRunDetail(
                92L, "STUDENT_DRIVING", "练习建议", "SUCCEEDED", false,
                NullNode.getInstance(), NullNode.getInstance(), List.of(), "摘要",
                null, null, now, now, 10L, "# 交付物", "student_driving_graph",
                new AgentOrchestration("student_driving_graph", "STUDENT", 2, 4, 3, 4, 7,
                        "study_plan_author", "", false, ""),
                List.of(new AgentTrajectoryEvent(0, AgentTrajectoryEvent.ROUTE,
                        "student_driving_graph", "STUDENT", "student_supervisor", null, 1, 0,
                        "", "study_plan_author", 10, "", 0, "", 1, 2, 3,
                        AgentTrajectoryEvent.USAGE_PROVIDER, "", 5L, "路由", List.of(), false)));
        when(service.detail(user, 92L)).thenReturn(running);
        when(service.detail(user, 93L))
                .thenThrow(new com.jiakao.ydt.common.exception.BusinessException(
                        "Agent 运行不存在或无权访问"));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs/92").principal(principal(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.graphId").value("student_driving_graph"))
                .andExpect(jsonPath("$.data.delivery").value("# 交付物"))
                .andExpect(jsonPath("$.data.orchestration.finalAuthor").value("study_plan_author"))
                .andExpect(jsonPath("$.data.orchestration.turns").value(2))
                .andExpect(jsonPath("$.data.trajectory[0].event")
                        .value(AgentTrajectoryEvent.ROUTE))
                .andExpect(jsonPath("$.data.trajectory[0].graphId")
                        .value("student_driving_graph"));

        mvc.perform(get("/ai/agent-runs/93").principal(principal(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Agent 运行不存在或无权访问"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void expiredRunningRunReadsBackAsFailedThroughTheDetailEndpoint() throws Exception {
        SecurityUser user = authenticate();
        LocalDateTime now = LocalDateTime.now();
        // The service is the only place that calls recoverStale; the controller must hand the
        // identity over untouched so a stale RUNNING row can never leak as RUNNING.
        AiAgentRunDetail recovered = new AiAgentRunDetail(
                94L, "STUDENT_DRIVING", "练习建议", "FAILED", false,
                NullNode.getInstance(), NullNode.getInstance(), List.of(), null,
                AiAgentRunService.FAILURE_INTERRUPTED, AiAgentRunService.MESSAGE_INTERRUPTED,
                now, now, 10L, "", "student_driving_graph", null, List.of());
        when(service.detail(user, 94L)).thenReturn(recovered);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(get("/ai/agent-runs/94").principal(principal(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.errorType")
                        .value(AiAgentRunService.FAILURE_INTERRUPTED))
                .andExpect(jsonPath("$.data.graphId").value("student_driving_graph"));

        verify(service).detail(user, 94L);
    }

    // ------------------------------------------------------------------
    // Task 7（设计 §3-D6 / §5-W6）：历史删除入口。与两个读入口同形状——路径上只有运行 ID，
    // 身份只来自登录主体；"不存在 / 非本人"沿用读取的错误语义，活动运行有自己的消息。
    // ------------------------------------------------------------------

    @Test
    void deleteUsesOnlyTheAuthenticatedIdentity() {
        SecurityUser user = authenticate();

        var result = controller.delete(91L);

        verify(service).delete(user, 91L);
        assertThat(result.getCode()).isEqualTo(0);
    }

    @Test
    void deleteReturnsTheBoundaryEnvelopeForANonOwnerAndForAnActiveRun() throws Exception {
        SecurityUser user = authenticate();
        doThrow(new com.jiakao.ydt.common.exception.BusinessException(
                "Agent 运行不存在或无权访问")).when(service).delete(user, 93L);
        doThrow(new com.jiakao.ydt.common.exception.BusinessException(
                "本次分析仍在进行中，无法删除")).when(service).delete(user, 92L);
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(delete("/ai/agent-runs/93").principal(principal(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Agent 运行不存在或无权访问"))
                .andExpect(jsonPath("$.data").doesNotExist());

        mvc.perform(delete("/ai/agent-runs/92").principal(principal(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("本次分析仍在进行中，无法删除"));
    }

    @Test
    void deleteNeverAcceptsAClientSuppliedOwner() throws Exception {
        SecurityUser user = authenticate();
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new com.jiakao.ydt.common.exception.GlobalExceptionHandler())
                .build();

        mvc.perform(delete("/ai/agent-runs/91")
                        .principal(principal(user))
                        .param("ownerId", "999")
                        .param("userId", "999")
                        .param("roleCode", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(service).delete(user, 91L);
        // 删除入口没有任何能承载"客户端指定身份"的入参：只有路径上的运行 ID。
        assertThat(method("delete").getParameterTypes()).containsExactly(Long.class);
    }

    private SecurityUser authenticate() {
        SecurityUser user = new SecurityUser(7L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    /** The request principal must be an Authentication: SecurityUtils reads its SecurityUser. */
    private static org.springframework.security.core.Authentication principal(SecurityUser user) {
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }
}
