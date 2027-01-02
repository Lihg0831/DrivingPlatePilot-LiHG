package com.jiakao.ydt.agent.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jiakao.ydt.agent.graph.GraphExecutionFixtures;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.controller.RoleAgentController;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentEndpointSecurityTest {

    @Test
    void endpointUsesTheApiContextPathConventionAndRoleAllowList() throws Exception {
        RequestMapping mapping = RoleAgentController.class.getAnnotation(RequestMapping.class);
        assertThat(mapping.value()).containsExactly("/ai/role-agent");

        Method method = RoleAgentController.class.getMethod("analyzeAsync", com.fasterxml.jackson.databind.JsonNode.class);
        assertThat(method.getAnnotation(PostMapping.class).value()).containsExactly("/analyses/async");
        assertThat(method.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('COACH','SCHOOL','ADMIN')");
        assertThat(method.getParameters()[0].getAnnotation(RequestBody.class).required()).isFalse();
    }

    @Test
    void studentIsDeniedByTheLiveMethodSecurityProxyBeforeTheEndpointRuns() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                MethodSecurityTestConfiguration.class)) {
            SecurityUser student = new SecurityUser(71L, "student", "", "STUDENT", 11L, true);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));
            RoleAgentController controller = context.getBean(RoleAgentController.class);
            RoleAgentRuntime runtime = context.getBean(RoleAgentRuntime.class);
            AgentGraphAsyncExecutor executor = context.getBean(AgentGraphAsyncExecutor.class);
            JsonNode payload = JsonNodeFactory.instance.objectNode()
                    .put("analysisType", "STUDENT_RISK_REVIEW")
                    .put("periodDays", 30);

            assertThatThrownBy(() -> controller.analyzeAsync(payload))
                    .isInstanceOf(AccessDeniedException.class);

            verify(runtime, never()).graphRequestFor(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
            verify(executor, never()).submit(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void entranceDelegatesToTheUnifiedExecutionServiceWithTheServerOwnedGraph() {
        RoleAgentProfileRegistry profiles = new RoleAgentProfileRegistry();
        AgentGraphExecutionService executionService = mock(AgentGraphExecutionService.class);
        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(9001L, "coach_teaching_graph",
                        "COACH", "COACH_TEACHING", null));
        RoleAgentRuntime runtime = new RoleAgentRuntime(profiles, executionService);
        SecurityUser coach = new SecurityUser(7L, "coach", "", "COACH", 11L, true);

        runtime.analyze(coach, new RoleAgentAnalysisRequest("STUDENT_RISK_REVIEW", 30, null));

        ArgumentCaptor<AgentGraphRequest> request = ArgumentCaptor.forClass(AgentGraphRequest.class);
        verify(executionService).executeSync(any(), request.capture());
        assertThat(request.getValue().graphId()).isEqualTo("coach_teaching_graph");
        assertThat(request.getValue().goal()).isEqualTo("STUDENT_RISK_REVIEW");
        assertThat(request.getValue().subject()).isNull();
        assertThat(request.getValue().topK()).isNull();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity(proxyTargetClass = true)
    static class MethodSecurityTestConfiguration {

        @Bean
        RoleAgentRuntime roleAgentRuntime() {
            return mock(RoleAgentRuntime.class);
        }

        @Bean
        AiRequestGuard aiRequestGuard() {
            return mock(AiRequestGuard.class);
        }

        @Bean
        AgentGraphAsyncExecutor agentGraphAsyncExecutor() {
            return mock(AgentGraphAsyncExecutor.class);
        }

        @Bean
        RoleAgentController roleAgentController(
                AiRequestGuard requestGuard, RoleAgentRuntime runtime, AgentGraphAsyncExecutor executor) {
            return new RoleAgentController(requestGuard, runtime, executor);
        }
    }
}
