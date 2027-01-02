package com.jiakao.ydt.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.evalarena.entity.BizAiEvalCaseResult;
import com.jiakao.ydt.evalarena.entity.BizAiEvalRun;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalCaseResultMapper;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalRunMapper;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.sandbox.controller.SandboxController;
import com.jiakao.ydt.sandbox.dto.DemoSeedResultVO;
import com.jiakao.ydt.sandbox.service.SandboxDemoPackageSeeder;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.sandbox.service.SandboxRoleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OPT-07 演示套餐、默认协议模板、黄金评测基线与脱敏审计样本播种单元测试。
 */
class SandboxDemoPackageSeederTest {

    @Test
    void seedsUnseededSchoolsIdempotentlyAndPopulatesBaselineEvalAndMaskedAuditLogs() {
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        BizAgreementTemplateMapper templateMapper = mock(BizAgreementTemplateMapper.class);
        BizAiEvalRunMapper evalRunMapper = mock(BizAiEvalRunMapper.class);
        BizAiEvalCaseResultMapper evalCaseMapper = mock(BizAiEvalCaseResultMapper.class);
        SysAuditLogMapper auditLogMapper = mock(SysAuditLogMapper.class);

        SysSchool s1 = new SysSchool();
        s1.setId(10L);
        s1.setStatus(1);
        SysSchool s2 = new SysSchool();
        s2.setId(20L);
        s2.setStatus(1);
        when(schoolMapper.selectList(any())).thenReturn(List.of(s1, s2));

        // s1 already has packages, s2 has 0
        when(packageMapper.selectCount(any())).thenReturn(2L, 0L);
        when(templateMapper.selectCount(any())).thenReturn(0L);
        when(evalRunMapper.selectCount(null)).thenReturn(0L);
        when(auditLogMapper.selectCount(null)).thenReturn(0L);

        List<BizTrainingPackage> insertedPackages = new ArrayList<>();
        when(packageMapper.insert(any(BizTrainingPackage.class))).thenAnswer(inv -> {
            insertedPackages.add(inv.getArgument(0));
            return 1;
        });

        AtomicLong runSeq = new AtomicLong(500L);
        when(evalRunMapper.insert(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            ((BizAiEvalRun) inv.getArgument(0)).setId(runSeq.getAndIncrement());
            return 1;
        });

        List<SysAuditLog> insertedLogs = new ArrayList<>();
        when(auditLogMapper.insert(any(SysAuditLog.class))).thenAnswer(inv -> {
            insertedLogs.add(inv.getArgument(0));
            return 1;
        });

        SandboxDemoPackageSeeder seeder = new SandboxDemoPackageSeeder(
                schoolMapper, packageMapper, templateMapper,
                evalRunMapper, evalCaseMapper, auditLogMapper, new ObjectMapper());

        DemoSeedResultVO res = seeder.seedForExistingSchools(true, 1L);

        assertThat(res.getSchoolsScanned()).isEqualTo(2);
        assertThat(res.getSchoolsSeeded()).isEqualTo(1);
        assertThat(res.getPackagesCreated()).isEqualTo(2);
        assertThat(res.getTemplatesCreated()).isEqualTo(1);
        assertThat(res.getEvalRunsCreated()).isEqualTo(1);
        assertThat(res.getAuditLogsCreated()).isEqualTo(5);

        assertThat(insertedPackages)
                .extracting(BizTrainingPackage::getName)
                .containsExactly("C1 经济班全款", "C1 无忧分期班（2期）");
        assertThat(insertedPackages.get(0).getAllowInstallment()).isEqualTo(0);
        assertThat(insertedPackages.get(1).getAllowInstallment()).isEqualTo(1);

        verify(templateMapper, times(1)).insert(any(BizAgreementTemplate.class));
        verify(evalRunMapper, times(1)).insert(any(BizAiEvalRun.class));
        verify(evalCaseMapper, times(4)).insert(any(BizAiEvalCaseResult.class));

        // Audit logs must never expose raw unmasked phone/idCard
        assertThat(insertedLogs).hasSize(5);
        for (SysAuditLog logRow : insertedLogs) {
            assertThat(logRow.getSummary()).doesNotContain("13800000001");
            assertThat(logRow.getClientIp()).isEqualTo("127.0.0.*");
        }
    }

    @Test
    void seedDuringSandboxResetSeedsMultipleSchoolsAndBaselines() {
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        BizAgreementTemplateMapper templateMapper = mock(BizAgreementTemplateMapper.class);
        BizAiEvalRunMapper evalRunMapper = mock(BizAiEvalRunMapper.class);
        BizAiEvalCaseResultMapper evalCaseMapper = mock(BizAiEvalCaseResultMapper.class);
        SysAuditLogMapper auditLogMapper = mock(SysAuditLogMapper.class);

        when(packageMapper.selectCount(any())).thenReturn(2L, 0L);
        when(templateMapper.selectCount(any())).thenReturn(1L);
        when(evalRunMapper.selectCount(null)).thenReturn(0L);
        when(evalRunMapper.insert(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            ((BizAiEvalRun) inv.getArgument(0)).setId(88L);
            return 1;
        });
        when(auditLogMapper.selectCount(null)).thenReturn(0L);

        SandboxDemoPackageSeeder seeder = new SandboxDemoPackageSeeder(
                schoolMapper, packageMapper, templateMapper,
                evalRunMapper, evalCaseMapper, auditLogMapper, new ObjectMapper());

        seeder.seedDuringSandboxReset(
                List.of(1L, 2L),
                1L,
                Set.of("biz_training_package", "biz_agreement_template", "biz_ai_eval_run",
                        "biz_ai_eval_case_result", "sys_audit_log"),
                LocalDateTime.now());

        verify(packageMapper, times(2)).insert(any(BizTrainingPackage.class));
        verify(templateMapper, times(0)).insert(any(BizAgreementTemplate.class));
        verify(evalRunMapper, times(1)).insert(any(BizAiEvalRun.class));
        verify(evalCaseMapper, times(4)).insert(any(BizAiEvalCaseResult.class));
        verify(auditLogMapper, times(5)).insert(any(SysAuditLog.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sandboxControllerSeedEndpointEnforcesAdminPreAuthorizeAndReturnsEnvelope() throws Exception {
        Method m = SandboxController.class.getMethod("seedDemoPackages", boolean.class);
        PreAuthorize pre = m.getAnnotation(PreAuthorize.class);
        assertThat(pre).isNotNull();
        assertThat(pre.value()).isEqualTo("hasRole('ADMIN')");

        SandboxDemoPackageSeeder seeder = mock(SandboxDemoPackageSeeder.class);
        when(seeder.seedForExistingSchools(true, null)).thenReturn(DemoSeedResultVO.builder()
                .schoolsScanned(8).schoolsSeeded(6).packagesCreated(12).templatesCreated(0)
                .evalRunsCreated(1).auditLogsCreated(5).message("ok").build());
        ObjectProvider<SandboxDemoPackageSeeder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(seeder);

        SandboxController controller = new SandboxController(
                mock(SandboxRoleService.class), mock(SandboxResetService.class), provider);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/sandbox/seed-demo-packages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.schoolsSeeded").value(6))
                .andExpect(jsonPath("$.data.packagesCreated").value(12));
    }
}
