package com.jiakao.ydt.reviewinsight;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.reviewinsight.controller.ReviewInsightController;
import com.jiakao.ydt.reviewinsight.dto.InsightDimensionVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.dto.WorkspaceReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReviewInsightControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void publicEndpointsReturnSingleAndBatchInsightsWithoutAuthentication() {
        ReviewInsightService svc = mock(ReviewInsightService.class);
        AiRequestGuard guard = new AiRequestGuard(new AiRateLimitProperties());
        ReviewInsightController controller = new ReviewInsightController(svc, guard);

        ReviewInsightVO sample = new ReviewInsightVO(
                "SCHOOL", 1L, "READY", 10, 8, 4.8, "口碑良好",
                List.of(), List.of(), List.of(), true, LocalDateTime.of(2026, 12, 26, 12, 0));
        when(svc.getPublicInsight("SCHOOL", 1L)).thenReturn(sample);
        when(svc.getPublicBatch("SCHOOL", List.of(1L, 2L))).thenReturn(Map.of(1L, sample));

        R<ReviewInsightVO> single = controller.publicInsight("SCHOOL", 1L);
        R<Map<Long, ReviewInsightVO>> batch = controller.publicBatch("SCHOOL", List.of(1L, 2L));

        assertThat(single.getCode()).isZero();
        assertThat(single.getData().targetId()).isEqualTo(1L);
        assertThat(batch.getCode()).isZero();
        assertThat(batch.getData()).containsKey(1L);
    }

    @Test
    void workspaceEndpointsEnforceRoleAuthorizationAndPerMinuteRateLimitOnRefresh() throws Exception {
        Method wsGet = ReviewInsightController.class.getMethod("workspaceInsight");
        Method wsRefresh = ReviewInsightController.class.getMethod("refreshWorkspaceInsight");
        assertThat(wsGet.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('SCHOOL','COACH','ADMIN')");
        assertThat(wsRefresh.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAnyRole('SCHOOL','COACH','ADMIN')");

        ReviewInsightService svc = mock(ReviewInsightService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setReviewInsightRefreshRequestsPerWindow(3);
        AiRequestGuard guard = new AiRequestGuard(props);
        ReviewInsightController controller = new ReviewInsightController(svc, guard);

        SecurityUser school = new SecurityUser(30L, "school", "", "SCHOOL", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(school, null, school.getAuthorities()));

        WorkspaceReviewInsightVO expected = new WorkspaceReviewInsightVO(
                new ReviewInsightVO("SCHOOL", 1L, "READY", 5, 4, 4.6, "好评",
                        List.of(), List.of(), List.of(), true, LocalDateTime.now()),
                List.of(), List.of(), 0);
        when(svc.getWorkspaceInsight(school)).thenReturn(expected);
        when(svc.refreshWorkspaceInsight(school)).thenReturn(expected);

        assertThat(controller.workspaceInsight().getData()).isEqualTo(expected);
        // 3 refreshes succeed within 1-minute window
        assertThat(controller.refreshWorkspaceInsight().getData()).isEqualTo(expected);
        assertThat(controller.refreshWorkspaceInsight().getData()).isEqualTo(expected);
        assertThat(controller.refreshWorkspaceInsight().getData()).isEqualTo(expected);
        // 4th refresh within same minute must be rate-limited (429)
        assertThatThrownBy(controller::refreshWorkspaceInsight)
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
        verify(svc).getWorkspaceInsight(school);
    }

    @Test
    void mockMvcBindsCommaSeparatedAndEmptyBatchIdsCleanly() throws Exception {
        ReviewInsightService svc = mock(ReviewInsightService.class);
        AiRequestGuard guard = new AiRequestGuard(new AiRateLimitProperties());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ReviewInsightController(svc, guard)).build();

        ReviewInsightVO sample = new ReviewInsightVO(
                "SCHOOL", 1L, "READY", 8, 6, 4.75, "口碑优良",
                List.of(new InsightDimensionVO("PATIENCE", "教学耐心", 4.9, 5),
                        new InsightDimensionVO("FACILITY", "场地车况", null, 0)),
                List.of(new InsightTagVO("教学耐心", 5)),
                List.of(),
                true,
                LocalDateTime.of(2026, 12, 26, 12, 0));
        when(svc.getPublicBatch("SCHOOL", List.of(1L, 2L))).thenReturn(Map.of(1L, sample));
        when(svc.getPublicBatch("SCHOOL", List.of())).thenReturn(Map.of());

        mvc.perform(get("/reviews/public/insights/batch")
                        .param("targetType", "SCHOOL")
                        .param("ids", "1,2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.1.status").value("READY"))
                .andExpect(jsonPath("$.data.1.dimensions[1].score").isEmpty())
                .andExpect(jsonPath("$.data.1.pros[0].label").value("教学耐心"));

        mvc.perform(get("/reviews/public/insights/batch")
                        .param("targetType", "SCHOOL")
                        .param("ids", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
