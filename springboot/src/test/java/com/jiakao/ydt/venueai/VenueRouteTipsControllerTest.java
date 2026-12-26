package com.jiakao.ydt.venueai;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.controller.ExamVenueController;
import com.jiakao.ydt.entity.BizExamRoute;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.AmapDirectionService;
import com.jiakao.ydt.service.AmapGeocodeService;
import com.jiakao.ydt.service.ExamVenueQueryService;
import com.jiakao.ydt.venueai.controller.VenueRouteTipsController;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
import com.jiakao.ydt.venueai.service.VenueRouteTipsCache;
import com.jiakao.ydt.venueai.service.VenueRouteTipsService;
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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class VenueRouteTipsControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesAuthenticationAndRateLimitAndBindsPostRouteTips() throws Exception {
        Method m = VenueRouteTipsController.class.getMethod(
                "routeTips", Long.class, com.jiakao.ydt.venueai.dto.VenueRouteTipsRequest.class);
        assertThat(m.getAnnotation(PreAuthorize.class).value()).isEqualTo("isAuthenticated()");

        VenueRouteTipsService svc = mock(VenueRouteTipsService.class);
        AiRateLimitProperties props = new AiRateLimitProperties();
        props.setVenueTipsRequestsPerWindow(1);
        AiRequestGuard guard = new AiRequestGuard(props);
        VenueRouteTipsController controller = new VenueRouteTipsController(svc, guard);

        SecurityUser student = new SecurityUser(11L, "stu", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        VenueRouteTipsVO sample = new VenueRouteTipsVO(
                12L, 7L, "东城考场", "科三 1 号线", "SUBJECT3",
                "摘要", List.of(), List.of("检查安全带"), List.of(),
                "LLM", false, 0, LocalDateTime.of(2026, 12, 26, 18, 0));
        when(svc.getRouteTips(eq(student), eq(12L), any())).thenReturn(sample);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(post("/ai/venues/routes/12/tips")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.routeId").value(12))
                .andExpect(jsonPath("$.data.subjectHint").value("SUBJECT3"));

        // Second call within window hits 429
        assertThatThrownBy(() -> controller.routeTips(12L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(429);
    }

    @Test
    void examVenueControllerPreservesFiveArgConstructorAndEvictsTipsCacheSafely() {
        BizExamVenueMapper venueMapper = mock(BizExamVenueMapper.class);
        BizExamRouteMapper routeMapper = mock(BizExamRouteMapper.class);
        AmapGeocodeService geocode = mock(AmapGeocodeService.class);
        AmapDirectionService direction = mock(AmapDirectionService.class);
        ExamVenueQueryService query = mock(ExamVenueQueryService.class);
        VenueRouteTipsCache tipsCache = mock(VenueRouteTipsCache.class);

        // Legacy 5-arg constructor still works cleanly
        ExamVenueController legacy = new ExamVenueController(venueMapper, routeMapper, geocode, direction, query);
        assertThatCode(() -> legacy.deleteRoute(1L)).doesNotThrowAnyException();

        // Cache-wired controller evicts on updateRoute / deleteRoute / updateVenue and swallows cache errors
        ExamVenueController wired = new ExamVenueController(venueMapper, routeMapper, geocode, direction, query, tipsCache);

        BizExamRoute route = new BizExamRoute();
        route.setId(55L);
        route.setVenueId(9L);
        when(routeMapper.selectList(any())).thenReturn(List.of(route));

        wired.updateRoute(55L, new BizExamRoute());
        verify(tipsCache).evictByRouteId(55L);

        wired.deleteRoute(56L);
        verify(tipsCache).evictByRouteId(56L);

        wired.updateVenue(9L, new BizExamVenue());
        verify(tipsCache).evictByVenueId(eq(9L), eq(List.of(55L)));

        // Even if cache eviction throws, CRUD must not fail
        doThrow(new RuntimeException("cache error")).when(tipsCache).evictByRouteId(99L);
        assertThatCode(() -> wired.deleteRoute(99L)).doesNotThrowAnyException();
    }
}
