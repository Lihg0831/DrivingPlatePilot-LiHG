package com.jiakao.ydt.questionai;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.questionai.controller.QuestionAiController;
import com.jiakao.ydt.questionai.dto.BatchAnalysisDraftRequest;
import com.jiakao.ydt.questionai.dto.QuestionAnalysisDraftVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistRequest;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditRequest;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO;
import com.jiakao.ydt.questionai.dto.QuestionSnapshotVO;
import com.jiakao.ydt.questionai.service.QuestionAiService;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class QuestionAiControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesAdminRoleSerializesQTypeCamelCaseAndEnforcesRateLimit() throws Exception {
        assertThat(QuestionAiController.class.getMethod("detail", Long.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(QuestionAiController.class.getMethod("assist", QuestionAssistRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(QuestionAiController.class.getMethod("audit", QuestionAuditRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");
        assertThat(QuestionAiController.class.getMethod("batchAnalysisDrafts", BatchAnalysisDraftRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('ADMIN')");

        QuestionAiService svc = mock(QuestionAiService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setQuestionCopilotRequestsPerWindow(1);
        AiRequestGuard guard = new AiRequestGuard(props);
        QuestionAiController controller = new QuestionAiController(svc, guard);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));

        QuestionSnapshotVO snap = new QuestionSnapshotVO(
                10L, 1, 2, "红灯停绿灯行？", "正确", "错误", null, null, "A", null, "交通信号", null, false, null);
        when(svc.getQuestionSnapshot(10L)).thenReturn(snap);
        when(svc.assist(any())).thenReturn(new QuestionAssistVO(
                "规范解析", "交通信号",
                new QuestionAssistVO.AnswerAuditVO("MATCH", "A", "A", "一致"),
                List.of(), List.of(), List.of(), "RULE", LocalDateTime.of(2026, 12, 26, 12, 0)));
        when(svc.audit(any())).thenReturn(new QuestionAuditVO(
                1, 10, 10, false, 95, 1, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), LocalDateTime.of(2026, 12, 26, 12, 0)));
        when(svc.batchAnalysisDrafts(any())).thenReturn(List.of(
                new QuestionAnalysisDraftVO(10L, snap, false, null, "解析草稿", "交通信号", "RULE")));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/ai/questions/10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.qType").value(2));

        mvc.perform(post("/ai/questions/assist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"qType\":2,\"title\":\"红灯停？\",\"answer\":\"A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suggestedChapter").value("交通信号"));

        // Second AI call within window hits 429
        assertThatThrownBy(() -> controller.audit(new QuestionAuditRequest(1)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }
}
