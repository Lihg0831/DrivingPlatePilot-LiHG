package com.jiakao.ydt.chat;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.chat.controller.ChatAiCopilotController;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatAiCopilotService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatAiCopilotControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesPreAuthorizeFromSecurityUserOnlyAndRateLimit() throws Exception {
        Method draftMethod = ChatAiCopilotController.class.getMethod(
                "replyDraft", Long.class, ChatReplyDraftRequest.class);
        Method summaryMethod = ChatAiCopilotController.class.getMethod(
                "groupSummary", Long.class, ChatGroupSummaryRequest.class);

        assertThat(draftMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('SCHOOL','COACH')");
        assertThat(summaryMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("isAuthenticated()");

        ChatIdentityResolver identityResolver = mock(ChatIdentityResolver.class);
        ChatAiCopilotService copilotService = mock(ChatAiCopilotService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setChatCopilotRequestsPerWindow(2);
        AiRequestGuard guard = new AiRequestGuard(props);
        ChatAiCopilotController controller = new ChatAiCopilotController(identityResolver, copilotService, guard);

        SecurityUser coachUser = new SecurityUser(20L, "coach1", "", Roles.COACH, 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(coachUser, null, coachUser.getAuthorities()));

        ChatIdentity actor = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        when(identityResolver.fromSecurityUser(coachUser)).thenReturn(actor);
        when(copilotService.draftReply(eq(actor), eq(12L), any())).thenReturn(
                new ChatReplyDraftVO(12L, "收到，周六准时练车", "PROFESSIONAL", "COACH_STUDENT",
                        List.of("擅长：科二"), List.of(), "LLM", LocalDateTime.of(2026, 12, 26, 18, 40)));
        when(copilotService.summarizeGroup(eq(actor), eq(88L), any())).thenReturn(
                new ChatGroupSummaryVO(88L, "READY", "周六练车安排", List.of("早8点集合"),
                        List.of("带身份证"), List.of(), "【群纪要】早8点集合", 12,
                        "12-26 09:00 ~ 12-26 18:00", "LLM", true, 1, 5, false, 0,
                        LocalDateTime.of(2026, 12, 26, 18, 45)));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/chat/conversations/12/ai/reply-draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tone\":\"PROFESSIONAL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.draftText").value("收到，周六准时练车"));

        mvc.perform(post("/chat/conversations/88/ai/group-summary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limit\":50,\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.canPinEssence").value(true));

        verify(identityResolver, never()).resolveRequired(any());

        // 3rd call hits 429 rate limit
        assertThatThrownBy(() -> controller.groupSummary(88L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }
}
