package com.jiakao.ydt.ocr;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.ocr.controller.OcrController;
import com.jiakao.ydt.ocr.dto.OcrAuditCompareVO;
import com.jiakao.ydt.ocr.dto.OcrRecognizeVO;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OcrControllerTest {

    private OcrService ocrService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ocrService = mock(OcrService.class);
        OcrController controller = new OcrController(ocrService);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recognizeEndpointReturnsStructuredFieldsAndPropagates429() throws Exception {
        when(ocrService.recognize(any(), any(), any())).thenReturn(new OcrRecognizeVO(
                1001L,
                "BUSINESS_LICENSE",
                "LOCAL_MOCK",
                true,
                95.4,
                false,
                Map.of("companyName", new OcrRecognizeVO.OcrFieldVO("驾校全称", "启航驾校", 96.2, false))
        ));

        mvc.perform(post("/ocr/recognize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"BUSINESS_LICENSE\",\"mediaFileId\":12,\"onboardingBindToken\":\"tok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.taskId").value(1001))
                .andExpect(jsonPath("$.data.fields.companyName.value").value("启航驾校"));

        when(ocrService.recognize(any(), any(), any()))
                .thenThrow(new BusinessException(429, "证件识别请求过于频繁（每分钟最多 6 次），请稍后再试"));
        mvc.perform(post("/ocr/recognize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"BUSINESS_LICENSE\",\"mediaFileId\":12,\"onboardingBindToken\":\"tok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(429));
    }

    @Test
    void compareEndpointRequiresAdminOrSchoolAndReturnsComparisonPayload() throws Exception {
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));

        when(ocrService.compareForAudit(eq(admin), eq("SCHOOL"), eq(88L))).thenReturn(new OcrAuditCompareVO(
                "SCHOOL",
                88L,
                501L,
                "BUSINESS_LICENSE",
                "LOCAL_MOCK",
                95.4,
                1,
                "admin",
                "2027-01-02 12:00:00",
                List.of(new OcrAuditCompareVO.CompareImageVO("营业执照", 31L, "/api/files/private/31?exp=1&sig=x")),
                List.of(new OcrAuditCompareVO.CompareFieldVO("companyName", "驾校全称", "启航驾校", 96.2, false, "改名驾校", false, "存疑"))
        ));

        mvc.perform(get("/admin/ocr/compare")
                        .param("targetType", "SCHOOL")
                        .param("targetId", "88"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.extractedDiffFlag").value(1))
                .andExpect(jsonPath("$.data.items[0].statusLabel").value("存疑"));

        Method m = OcrController.class.getMethod("compare", String.class, Long.class);
        PreAuthorize pre = m.getAnnotation(PreAuthorize.class);
        assertThat(pre).isNotNull();
        assertThat(pre.value()).contains("ADMIN").contains("SCHOOL");
    }
}
