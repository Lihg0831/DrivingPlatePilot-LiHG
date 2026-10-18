package com.jiakao.ydt.agent.service;

import com.jiakao.ydt.agent.graph.GraphExecutionFixtures;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 学生入口（Task 11 之后）只拥有三件事：身份/角色边界、DTO 字段规范化、
 * 构造<strong>只带内部目标 STUDY_PLAN 与固定图 ID</strong>的服务端请求。
 *
 * <p>图运行、护栏、事实门禁、轨迹与运行记录由
 * {@code AgentGraphExecutionServiceTest} 用真实图链路覆盖；这里用 mock 的执行服务
 * 精确锁定"入口交给执行服务的到底是什么"。</p>
 */
class DrivingAdviceAgentServiceTest {

    private AgentGraphExecutionService executionService;
    private DrivingAdviceAgentService service;

    @BeforeEach
    void setUp() {
        AiAgentProperties properties = new AiAgentProperties();
        properties.setEnabled(true);
        executionService = mock(AgentGraphExecutionService.class);
        service = new DrivingAdviceAgentService(properties, executionService);
    }

    @Test
    void mapsTheStudentRequestToTheFixedGraphAndInternalGoal() {
        DrivingAgentResponse expected = new DrivingAgentResponse().attachRunId(90L);
        when(executionService.executeSync(any(), any()))
                .thenReturn(GraphExecutionFixtures.studentExecution(90L, expected));

        DrivingAgentResponse response = service.advise(
                student(501L), new DrivingAgentRequest(4, 30, "强化高速公路", 5));

        AgentGraphRequest request = capturedRequest();
        assertThat(request.graphId()).isEqualTo("student_driving_graph");
        assertThat(request.goal()).isEqualTo("STUDY_PLAN");
        assertThat(request.analysisType()).isNull();
        assertThat(request.periodDays()).isEqualTo(30);
        assertThat(request.subject()).isEqualTo(4);
        assertThat(request.topK()).isEqualTo(5);
        assertThat(request.input()).isEqualTo("强化高速公路");
        assertThat(response).isSameAs(expected);
    }

    @Test
    void omitsTheWindowWhenTheClientDidNotSendOneSoTheServerDefaultsIt() {
        when(executionService.executeSync(any(), any()))
                .thenReturn(GraphExecutionFixtures.studentExecution(90L, new DrivingAgentResponse()));

        service.advise(student(501L), new DrivingAgentRequest(1, null, null, null));

        AgentGraphRequest request = capturedRequest();
        assertThat(request.periodDays()).isNull();
        assertThat(request.input()).isEqualTo("提升理论考试通过率");
        assertThat(request.topK()).isEqualTo(3);
    }

    @Test
    void rejectsAnonymousAndNonStudentCallersBeforeAnyGraphRun() {
        assertThatThrownBy(() -> service.advise(null, new DrivingAgentRequest(1, 30, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("未登录");
        assertThatThrownBy(() -> service.advise(
                new SecurityUser(null, "student", "", "STUDENT", null, true),
                new DrivingAgentRequest(1, 30, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("未登录");
        assertThatThrownBy(() -> service.advise(
                new SecurityUser(7L, "coach", "", "COACH", 11L, true),
                new DrivingAgentRequest(1, 30, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅学生");

        verify(executionService, never()).executeSync(any(), any());
    }

    @Test
    void validatesTheStudentFieldsBeforeDelegating() {
        assertThatThrownBy(() -> service.advise(student(501L), new DrivingAgentRequest(2, 30, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("subject");
        assertThatThrownBy(() -> service.advise(student(501L), new DrivingAgentRequest(1, 400, "x", 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("windowDays");
        assertThatThrownBy(() -> service.advise(student(501L), new DrivingAgentRequest(1, 30, "x", 99)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("topK");

        verify(executionService, never()).executeSync(any(), any());
    }

    @Test
    void identityComesFromTheLoginPrincipalOnly() {
        when(executionService.executeSync(any(), any()))
                .thenReturn(GraphExecutionFixtures.studentExecution(90L, new DrivingAgentResponse()));
        SecurityUser principal = student(501L);

        service.advise(principal, new DrivingAgentRequest(1, 30, "复习", 3));

        verify(executionService).executeSync(same(principal), any());
    }

    private AgentGraphRequest capturedRequest() {
        ArgumentCaptor<AgentGraphRequest> captor = ArgumentCaptor.forClass(AgentGraphRequest.class);
        verify(executionService).executeSync(any(), captor.capture());
        return captor.getValue();
    }

    private static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }
}
