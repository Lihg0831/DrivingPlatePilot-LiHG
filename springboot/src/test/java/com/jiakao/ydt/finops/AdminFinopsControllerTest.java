package com.jiakao.ydt.finops;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.finops.controller.AdminFinopsController;
import com.jiakao.ydt.finops.dto.FinopsConfigUpdateRequest;
import com.jiakao.ydt.finops.dto.FinopsConfigVO;
import com.jiakao.ydt.finops.dto.FinopsOverviewVO;
import com.jiakao.ydt.finops.dto.ModelPricingUpsertRequest;
import com.jiakao.ydt.finops.dto.ModelPricingVO;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminFinopsControllerTest {

    @Test
    void enforcesAdminPreAuthorizeAndAuditLogOnWriteEndpoints() throws Exception {
        PreAuthorize classAuth = AdminFinopsController.class.getAnnotation(PreAuthorize.class);
        assertThat(classAuth).isNotNull();
        assertThat(classAuth.value()).isEqualTo("hasRole('ADMIN')");

        Method updateConfig = AdminFinopsController.class.getMethod(
                "updateConfig", SecurityUser.class, FinopsConfigUpdateRequest.class);
        AuditLog updateAudit = updateConfig.getAnnotation(AuditLog.class);
        assertThat(updateAudit).isNotNull();
        assertThat(updateAudit.module()).isEqualTo("AI_FINOPS");
        assertThat(updateAudit.action()).isEqualTo("FINOPS_CONFIG_UPDATE");

        Method upsertPricing = AdminFinopsController.class.getMethod(
                "upsertPricing", SecurityUser.class, ModelPricingUpsertRequest.class);
        AuditLog pricingAudit = upsertPricing.getAnnotation(AuditLog.class);
        assertThat(pricingAudit).isNotNull();
        assertThat(pricingAudit.module()).isEqualTo("AI_FINOPS");
        assertThat(pricingAudit.action()).isEqualTo("FINOPS_PRICING_UPSERT");

        Method deletePricing = AdminFinopsController.class.getMethod(
                "deletePricing", SecurityUser.class, Long.class);
        AuditLog deleteAudit = deletePricing.getAnnotation(AuditLog.class);
        assertThat(deleteAudit).isNotNull();
        assertThat(deleteAudit.module()).isEqualTo("AI_FINOPS");
        assertThat(deleteAudit.action()).isEqualTo("FINOPS_PRICING_DELETE");
    }

    @Test
    void delegatesOverviewConfigAndPricingThroughREnvelope() {
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        AdminFinopsController controller = new AdminFinopsController(usageService);
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);

        FinopsConfigVO cfgVo = new FinopsConfigVO(
                true, true, true,
                "gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-pro",
                new BigDecimal("50.0000"), new BigDecimal("1000.0000"),
                new BigDecimal("0.8000"), true, null);
        FinopsOverviewVO overview = new FinopsOverviewVO(
                30, cfgVo, "NORMAL",
                BigDecimal.ZERO, BigDecimal.ZERO,
                0, 0, 0, 0, 0, 0.0, 0, 0, 0, BigDecimal.ZERO,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(usageService.getOverview(30)).thenReturn(overview);

        R<FinopsOverviewVO> ovResp = controller.overview(30);
        assertThat(ovResp.getCode()).isZero();
        assertThat(ovResp.getData()).isEqualTo(overview);

        FinopsConfigUpdateRequest cfgReq = new FinopsConfigUpdateRequest();
        cfgReq.setTieringEnabled(true);
        when(usageService.updateConfig(1L, cfgReq)).thenReturn(cfgVo);
        R<FinopsConfigVO> cfgResp = controller.updateConfig(admin, cfgReq);
        assertThat(cfgResp.getCode()).isZero();
        assertThat(cfgResp.getData().tieringEnabled()).isTrue();

        ModelPricingUpsertRequest pricingReq = new ModelPricingUpsertRequest();
        pricingReq.setModelPattern("gemini-2.5-flash");
        ModelPricingVO pricingVo = new ModelPricingVO(
                1L, "gemini-2.5-flash", "Gemini 2.5 Flash", "STANDARD",
                new BigDecimal("2.1000"), new BigDecimal("17.5000"), BigDecimal.ZERO,
                "CNY", true, false, null, null);
        when(usageService.upsertPricing(1L, pricingReq)).thenReturn(pricingVo);
        R<ModelPricingVO> pResp = controller.upsertPricing(admin, pricingReq);
        assertThat(pResp.getCode()).isZero();
        assertThat(pResp.getData().id()).isEqualTo(1L);

        R<Void> delResp = controller.deletePricing(admin, 1L);
        assertThat(delResp.getCode()).isZero();
        verify(usageService).deletePricing(1L, 1L);
    }
}
