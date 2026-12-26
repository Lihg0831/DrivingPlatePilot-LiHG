package com.jiakao.ydt.feedbackai;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;
import com.jiakao.ydt.feedbackai.controller.FeedbackAiController;
import com.jiakao.ydt.feedbackai.dto.FeedbackClusterVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftRequest;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackTriageRequest;
import com.jiakao.ydt.feedbackai.service.FeedbackAiTriageService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FeedbackAiControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesAdminRoleOnAllEndpointsAndRateLimitsTriageAndReplyDraft() throws Exception {
        assertThat(FeedbackAiController.class.getMethod("clusters", int.class, int.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(FeedbackAiController.class.getMethod("triage", Long.class, FeedbackTriageRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(FeedbackAiController.class.getMethod("replyDraft", Long.class, FeedbackReplyDraftRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");

        FeedbackAiTriageService svc = mock(FeedbackAiTriageService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setFeedbackCopilotRequestsPerWindow(1);
        AiRequestGuard guard = new AiRequestGuard(props);
        FeedbackAiController controller = new FeedbackAiController(svc, guard);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));

        when(svc.listClusters(30, 6)).thenReturn(List.of(new FeedbackClusterVO(
                "QUESTION_AI:题目解析纠错", "题库/AI答疑纠错 · 题目解析纠错", 3, 4, 2,
                LocalDateTime.of(2026, 12, 26, 12, 0), List.of(10L, 11L))));
        when(svc.triageFeedback(eq(admin), eq(10L), any())).thenReturn(new FeedbackAiTriageVO(
                "FRUSTRATED", "HIGH", true, "QUESTION_AI:题目解析纠错", "题库/AI答疑纠错 · 题目解析纠错",
                "摘要", "LLM", LocalDateTime.of(2026, 12, 26, 12, 0), 2, List.of(), 0));
        when(svc.generateReplyDraft(eq(admin), eq(10L), any())).thenReturn(new FeedbackReplyDraftVO(
                "官方回复草稿", "REPLIED", List.of("核对题号"), List.of(), "RULE",
                LocalDateTime.of(2026, 12, 26, 12, 0)));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/ai/feedback/clusters?days=30&limit=6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].clusterKey").value("QUESTION_AI:题目解析纠错"));

        mvc.perform(post("/ai/feedback/10/triage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"forceRefresh\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiUrgency").value("HIGH"))
                .andExpect(jsonPath("$.data.urgencyMismatch").value(true));

        // Second write/AI call within window triggers 429
        assertThatThrownBy(() -> controller.replyDraft(10L, new FeedbackReplyDraftRequest("OFFICIAL")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }
}
