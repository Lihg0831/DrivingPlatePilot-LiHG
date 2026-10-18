package com.jiakao.ydt.ai;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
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
        DrivingAgentController controller = new DrivingAgentController(service, guard);
        SecurityUser user = authenticate();
        DrivingAgentRequest request = new DrivingAgentRequest(1, 30, "复习", 3);
        DrivingAgentResponse response = new DrivingAgentResponse();
        when(service.advise(same(user), same(request))).thenReturn(response);

        controller.advice(request);

        verify(guard).checkAgent(same(user), same(request));
        verify(service).advise(same(user), same(request));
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
