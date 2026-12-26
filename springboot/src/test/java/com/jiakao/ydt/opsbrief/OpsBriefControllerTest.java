package com.jiakao.ydt.opsbrief;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.opsbrief.controller.OpsBriefController;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.service.OpsBriefService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpsBriefControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesAdminOrSchoolPreAuthorizeAndRateLimit() throws Exception {
        assertThat(OpsBriefController.class.getMethod("brief", OpsBriefRequest.class)
                .getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('ADMIN','SCHOOL')");

        OpsBriefService svc = mock(OpsBriefService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setOpsBriefRequestsPerWindow(1);
        AiRequestGuard guard = new AiRequestGuard(props);
        OpsBriefController controller = new OpsBriefController(svc, guard);

        SecurityUser school = new SecurityUser(21L, "school", "", Roles.SCHOOL, 5L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(school, null, school.getAuthorities()));

        OpsBriefVO sample = new OpsBriefVO(
                "SCHOOL", "蓝天驾校", "WEEKLY", 7, "近 7 天周度经营简报",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 26),
                "蓝天驾校近7天经营平稳",
                List.of(new OpsBriefVO.BriefFactItem("F1", "新增报名", "5 人", "3 人", "+66.67%", "UP", "待审 1 人")),
                List.of(), List.of(), List.of(),
                new OpsBriefVO.BriefReviewTagsVO(4.8, 3, List.of("耐心"), List.of(), "好评"),
                "# 蓝天驾校", "RULE", false, 0, LocalDateTime.of(2026, 12, 26, 12, 0));
        when(svc.generateBrief(eq(school), any())).thenReturn(sample);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(post("/ai/reports/brief")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodType\":\"WEEKLY\",\"focus\":\"约车\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.scopeType").value("SCHOOL"))
                .andExpect(jsonPath("$.data.facts[0].factId").value("F1"));

        // Second call within window hits 429
        assertThatThrownBy(() -> controller.brief(new OpsBriefRequest("WEEKLY", null, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }
}
