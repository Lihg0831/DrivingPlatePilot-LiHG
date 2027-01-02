package com.jiakao.ydt.ai;

import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.controller.AiChatController;
import com.jiakao.ydt.controller.DrivingAgentController;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiControllerGuardTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void chatControllerChecksTheRequestBeforeCallingTheChatService() {
        var service = mock(com.jiakao.ydt.service.OpenAiChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(service, guard);
        SecurityUser user = authenticate();
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一交通标志");
        when(service.chat(same(user), same(request)))
                .thenReturn(new AiChatResponse("回答", "test", java.util.List.of()));

        R<AiChatResponse> result = controller.chat(request);

        verify(guard).checkChat(same(user), same(request));
        verify(service).chat(same(user), same(request));
    }

    @Test
    void agentControllerChecksTheRequestBeforeCallingTheAgentService() {
        DrivingAdviceAgentService service = mock(DrivingAdviceAgentService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AgentGraphAsyncExecutor executor = mock(AgentGraphAsyncExecutor.class);
        DrivingAgentController controller = new DrivingAgentController(service, guard, executor);
        SecurityUser user = authenticate();
        DrivingAgentRequest request = new DrivingAgentRequest(1, 30, "复习", 3);
        AgentGraphRequest graphRequest = new AgentGraphRequest(
                AgentGraphExecutionService.STUDENT_GRAPH_ID, null,
                AgentGraphExecutionService.STUDENT_GOAL, null, 1, 30, 3, "复习");
        when(service.graphRequestFor(same(user), same(request))).thenReturn(graphRequest);
        when(executor.submit(same(user), same(graphRequest)))
                .thenReturn(new AgentAsyncSubmission(1L, AgentGraphExecutionService.STUDENT_GRAPH_ID));

        controller.adviceAsync(request);

        verify(guard).checkAgent(same(user), same(request));
        verify(service).graphRequestFor(same(user), same(request));
        verify(executor).submit(same(user), same(graphRequest));
    }

    @Test
    void chatControllerAllowsAVisitorAndPassesNoForgedUserToTheService() {
        var service = mock(com.jiakao.ydt.service.OpenAiChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(service, guard);
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一交通标志");
        when(service.chat(null, request))
                .thenReturn(new AiChatResponse("回答", "test", java.util.List.of()));

        controller.chat(request);

        verify(service).chat(null, request);
    }

    private SecurityUser authenticate() {
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }
}
