package com.jiakao.ydt.ai.history;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.controller.AiChatController;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiChatControllerPersistenceTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedChatUsesThePersistenceOrchestratorAfterGuarding() {
        OpenAiChatService openAiService = mock(OpenAiChatService.class);
        AiConversationChatService conversationChatService = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAiService, conversationChatService, guard);
        SecurityUser user = authenticate();
        AiChatRequest request = request();
        when(conversationChatService.chat(user, request))
                .thenReturn(new AiChatResponse("回答", "test"));

        controller.chat(request);

        verify(guard).checkChat(user, request);
        verify(conversationChatService).chat(user, request);
        verify(openAiService, never()).chat(any(), any());
    }

    @Test
    void guestChatStillUsesTheExistingStatelessService() {
        OpenAiChatService openAiService = mock(OpenAiChatService.class);
        AiConversationChatService conversationChatService = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAiService, conversationChatService, guard);
        AiChatRequest request = request();
        when(openAiService.chat(null, request)).thenReturn(new AiChatResponse("回答", "test"));

        controller.chat(request);

        verify(openAiService).chat(null, request);
        verify(conversationChatService, never()).chat(any(), any());
    }

    private SecurityUser authenticate() {
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    private AiChatRequest request() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一交通标志");
        return request;
    }
}
