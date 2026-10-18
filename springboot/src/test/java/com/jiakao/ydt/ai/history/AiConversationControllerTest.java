package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.controller.AiConversationController;
import com.jiakao.ydt.dto.aihistory.AiConversationListResponse;
import com.jiakao.ydt.dto.aihistory.AiConversationSummary;
import com.jiakao.ydt.dto.aihistory.AiMessagePage;
import com.jiakao.ydt.dto.aihistory.AiMessageView;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiConversationControllerTest {

    private AiConversationService service;
    private AiConversationController controller;

    @BeforeEach
    void setUp() {
        service = mock(AiConversationService.class);
        controller = new AiConversationController(service);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsAConversationForTheAuthenticatedOwner() {
        SecurityUser user = authenticate(7L, "STUDENT");
        AiConversationSummary summary = summary(31L);
        when(service.create(user)).thenReturn(summary);

        R<AiConversationSummary> result = controller.create();

        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isSameAs(summary);
        verify(service).create(user);
    }

    @Test
    void listsOnlyTheAuthenticatedUsersConversations() {
        SecurityUser user = authenticate(7L, "STUDENT");
        AiConversationListResponse response = new AiConversationListResponse(List.of(), 0, 1, 20);
        when(service.list(user, 1, 20)).thenReturn(response);

        R<AiConversationListResponse> result = controller.list(1, 20);

        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isSameAs(response);
        verify(service).list(user, 1, 20);
    }

    @Test
    void messagesDelegateTheAuthenticatedOwnerAndCursor() {
        SecurityUser user = authenticate(7L, "STUDENT");
        AiMessageView item = new AiMessageView(
                12L, "assistant", "回答", "qwen",
                JsonNodeFactory.instance.arrayNode(), LocalDateTime.now());
        AiMessagePage response = new AiMessagePage(List.of(item), 12L, true);
        when(service.messages(user, 31L, 99L, 50)).thenReturn(response);

        R<AiMessagePage> result = controller.messages(31L, 99L, 50);

        assertThat(result.getData()).isSameAs(response);
        verify(service).messages(user, 31L, 99L, 50);
    }

    @Test
    void deleteDelegatesTheAuthenticatedOwner() {
        SecurityUser user = authenticate(7L, "STUDENT");

        R<Void> result = controller.delete(33L);

        assertThat(result.getCode()).isZero();
        verify(service).delete(user, 33L);
    }

    private SecurityUser authenticate(Long userId, String roleCode) {
        SecurityUser user = new SecurityUser(userId, "user", "", roleCode, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    private AiConversationSummary summary(Long id) {
        LocalDateTime now = LocalDateTime.now();
        return new AiConversationSummary(id, "新对话", 0, null, now, now);
    }
}
