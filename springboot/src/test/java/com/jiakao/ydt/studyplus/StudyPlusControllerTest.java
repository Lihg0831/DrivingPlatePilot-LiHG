package com.jiakao.ydt.studyplus;

import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.studyplus.controller.StudyPlusController;
import com.jiakao.ydt.studyplus.dto.OfflinePackVO;
import com.jiakao.ydt.studyplus.dto.OfflineSyncRequest;
import com.jiakao.ydt.studyplus.dto.OfflineSyncVO;
import com.jiakao.ydt.studyplus.dto.PracticeProgressRequest;
import com.jiakao.ydt.studyplus.dto.PracticeProgressVO;
import com.jiakao.ydt.studyplus.dto.StudyCatalogVO;
import com.jiakao.ydt.studyplus.dto.StudyHeatmapVO;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionItemVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionPageVO;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StudyPlusControllerTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void publicAndAuthenticatedEndpointsReturnAdr0002EnvelopeAndEnforceRateLimits() throws Exception {
        StudyPlusService service = mock(StudyPlusService.class);
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        props.setStudyPlusPublicPerMinute(3);
        props.setStudyPlusMnemonicPerMinute(2);
        PublicRateLimitGuard guard = new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), props);
        StudyPlusController controller = new StudyPlusController(service, guard);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        when(service.catalog()).thenReturn(new StudyCatalogVO(10, 5, List.of(), List.of(), List.of()));
        mvc.perform(get("/study-plus/catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.subject1Total").value(10));

        StudyQuestionItemVO item = new StudyQuestionItemVO();
        item.setId(1L);
        item.setQType(1);
        item.setTitle("题干");
        when(service.questions(any(), eq(1), eq("C1"), eq("HB"), eq("ALL"), eq("RECITE"), eq(0), eq(20)))
                .thenReturn(new StudyQuestionPageVO(1, 0, List.of(item)));
        mvc.perform(get("/study-plus/questions")
                        .param("subject", "1")
                        .param("licenseType", "C1")
                        .param("regionCode", "HB")
                        .param("mode", "RECITE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].qType").value(1));

        when(service.offlinePack(any(), eq(1), eq("C1"), eq("ALL"), eq(300)))
                .thenReturn(new OfflinePackVO("S1:C1:ALL", "pkg4-v1", LocalDateTime.now(), 1, "C1", "ALL", 1, List.of(item)));
        mvc.perform(get("/study-plus/offline-pack"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.packKey").value("S1:C1:ALL"));

        // 4th public call triggers rate limit (HTTP 200 + code 429)
        mvc.perform(get("/study-plus/catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(429));

        when(service.mnemonic(any(), any())).thenReturn(new StudyMnemonicVO(1L, "口诀内容", "RULE"));
        mvc.perform(post("/study-plus/mnemonic")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.mnemonic").value("口诀内容"));

        // Authenticated endpoints
        SecurityUser student = new SecurityUser(12L, "stu12", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        when(service.saveProgress(eq(12L), any(PracticeProgressRequest.class)))
                .thenReturn(new PracticeProgressVO(1, "C1", "ALL", "ALL", "SEQUENTIAL", 1L, 5, 20, 6, 5, LocalDateTime.now()));
        mvc.perform(put("/study-plus/progress")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"licenseType\":\"C1\",\"lastIndex\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.lastIndex").value(5));

        when(service.heatmap(eq(12L), eq(180)))
                .thenReturn(new StudyHeatmapVO(3, 5, 25, 18, 3, true, List.of()));
        mvc.perform(get("/study-plus/heatmap"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.currentStreak").value(3));

        when(service.offlineSync(eq(12L), any(OfflineSyncRequest.class)))
                .thenReturn(new OfflineSyncVO(2, 0, 3));
        mvc.perform(post("/study-plus/offline-sync")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionsAttempted\":5,\"studyMinutes\":3,\"wrongItems\":[{\"questionId\":1,\"userAnswer\":\"B\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.syncedWrongCount").value(2));
    }

    @Test
    void privateStudyPlusEndpointsDeclarePreAuthorizeGuards() throws Exception {
        assertThat(StudyPlusController.class.getMethod("getProgress", Integer.class, String.class, String.class, String.class, String.class, String.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("isAuthenticated()");
        assertThat(StudyPlusController.class.getMethod("saveProgress", PracticeProgressRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("isAuthenticated()");
        assertThat(StudyPlusController.class.getMethod("checkin", com.jiakao.ydt.studyplus.dto.StudyCheckinRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("isAuthenticated()");
        assertThat(StudyPlusController.class.getMethod("heatmap", int.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("isAuthenticated()");
        assertThat(StudyPlusController.class.getMethod("offlineSync", OfflineSyncRequest.class)
                .getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");
    }
}
