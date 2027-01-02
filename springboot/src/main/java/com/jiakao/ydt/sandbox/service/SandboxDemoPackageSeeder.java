package com.jiakao.ydt.sandbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.evalarena.dto.ArenaArmSummary;
import com.jiakao.ydt.evalarena.entity.BizAiEvalCaseResult;
import com.jiakao.ydt.evalarena.entity.BizAiEvalRun;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalCaseResultMapper;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalRunMapper;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.sandbox.dto.DemoSeedResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * {@code dev/demo} 受控演示套餐与基线报告播种协作者（OPT-07）。
 *
 * <p>严格受 {@code @Profile({"dev", "demo"})} 与 {@code app.sandbox.enabled=true} 双控隔离，
 * 严禁写入 Flyway {@code V*.sql}；支持幂等补齐现存驾校的 2 套默认班型套餐（全款+分期）、
 * 默认电子培训协议模板、1 条确定性模拟黄金评测基线报告与 5 条脱敏审计日志样本。</p>
 */
@Slf4j
@Service
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SandboxDemoPackageSeeder {

    private final SysSchoolMapper schoolMapper;
    private final BizTrainingPackageMapper packageMapper;
    private final BizAgreementTemplateMapper agreementTemplateMapper;
    @Nullable
    private final BizAiEvalRunMapper evalRunMapper;
    @Nullable
    private final BizAiEvalCaseResultMapper evalCaseResultMapper;
    @Nullable
    private final SysAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public SandboxDemoPackageSeeder(
            SysSchoolMapper schoolMapper,
            BizTrainingPackageMapper packageMapper,
            BizAgreementTemplateMapper agreementTemplateMapper,
            ObjectProvider<BizAiEvalRunMapper> evalRunMapperProvider,
            ObjectProvider<BizAiEvalCaseResultMapper> evalCaseResultMapperProvider,
            ObjectProvider<SysAuditLogMapper> auditLogMapperProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(
                schoolMapper,
                packageMapper,
                agreementTemplateMapper,
                evalRunMapperProvider == null ? null : evalRunMapperProvider.getIfAvailable(),
                evalCaseResultMapperProvider == null ? null : evalCaseResultMapperProvider.getIfAvailable(),
                auditLogMapperProvider == null ? null : auditLogMapperProvider.getIfAvailable(),
                objectMapperProvider == null || objectMapperProvider.getIfAvailable() == null
                        ? new ObjectMapper()
                        : objectMapperProvider.getIfAvailable());
    }

    public SandboxDemoPackageSeeder(
            SysSchoolMapper schoolMapper,
            BizTrainingPackageMapper packageMapper,
            BizAgreementTemplateMapper agreementTemplateMapper,
            @Nullable BizAiEvalRunMapper evalRunMapper,
            @Nullable BizAiEvalCaseResultMapper evalCaseResultMapper,
            @Nullable SysAuditLogMapper auditLogMapper,
            @Nullable ObjectMapper objectMapper) {
        this.schoolMapper = schoolMapper;
        this.packageMapper = packageMapper;
        this.agreementTemplateMapper = agreementTemplateMapper;
        this.evalRunMapper = evalRunMapper;
        this.evalCaseResultMapper = evalCaseResultMapper;
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    /**
     * 供 {@link SandboxResetService#resetSandbox()} 尾部调用，为演示驾校补齐班型套餐、默认协议及基线评测/审计样本。
     */
    public void seedDuringSandboxReset(
            List<Long> schoolIds,
            Long adminUserId,
            Set<String> existingTables,
            LocalDateTime now) {
        if (schoolIds != null && existingTables.contains("biz_training_package") && packageMapper != null) {
            for (Long schoolId : schoolIds) {
                if (schoolId != null) {
                    ensurePackagesForSchool(schoolId, now);
                }
            }
        }
        if (existingTables.contains("biz_agreement_template") && agreementTemplateMapper != null) {
            ensureDefaultTemplate(now);
        }
        if (existingTables.contains("biz_ai_eval_run") && evalRunMapper != null) {
            ensureDeterministicEvalBaseline(adminUserId, existingTables.contains("biz_ai_eval_case_result"), now);
        }
        if (existingTables.contains("sys_audit_log") && auditLogMapper != null) {
            ensureMaskedAuditLogSamples(adminUserId, now);
        }
    }

    /**
     * 管理员受控一键初始化入口：幂等扫描全部活跃驾校，为无活跃套餐的驾校补齐默认 2 套班型套餐与协议模板，
     * 并可选补齐确定性黄金评测基线与脱敏审计日志样本。
     */
    @Transactional(rollbackFor = Exception.class)
    public DemoSeedResultVO seedForExistingSchools(boolean includeBaselines, @Nullable Long operatorAdminId) {
        LocalDateTime now = LocalDateTime.now();
        List<SysSchool> activeSchools = schoolMapper == null ? List.of() : schoolMapper.selectList(
                new LambdaQueryWrapper<SysSchool>().eq(SysSchool::getStatus, 1));
        if (activeSchools == null) {
            activeSchools = List.of();
        }

        int schoolsSeeded = 0;
        int packagesCreated = 0;
        for (SysSchool school : activeSchools) {
            if (school == null || school.getId() == null) {
                continue;
            }
            int created = ensurePackagesForSchool(school.getId(), now);
            if (created > 0) {
                schoolsSeeded++;
                packagesCreated += created;
            }
        }

        int templatesCreated = ensureDefaultTemplate(now);
        int evalRunsCreated = 0;
        int auditLogsCreated = 0;
        if (includeBaselines) {
            evalRunsCreated = ensureDeterministicEvalBaseline(
                    operatorAdminId == null ? 1L : operatorAdminId,
                    evalCaseResultMapper != null,
                    now);
            auditLogsCreated = ensureMaskedAuditLogSamples(
                    operatorAdminId == null ? 1L : operatorAdminId,
                    now);
        }

        String msg = String.format(
                "已扫描 %d 所活跃驾校，新初始化 %d 所驾校共 %d 个演示套餐（模板+%d，评测基线+%d，审计样本+%d）",
                activeSchools.size(), schoolsSeeded, packagesCreated, templatesCreated, evalRunsCreated, auditLogsCreated);
        log.info("sandbox_demo_seed_completed schoolsScanned={} schoolsSeeded={} packagesCreated={}",
                activeSchools.size(), schoolsSeeded, packagesCreated);
        return DemoSeedResultVO.builder()
                .schoolsScanned(activeSchools.size())
                .schoolsSeeded(schoolsSeeded)
                .packagesCreated(packagesCreated)
                .templatesCreated(templatesCreated)
                .evalRunsCreated(evalRunsCreated)
                .auditLogsCreated(auditLogsCreated)
                .message(msg)
                .build();
    }

    int ensurePackagesForSchool(Long schoolId, LocalDateTime now) {
        if (packageMapper == null || schoolId == null) {
            return 0;
        }
        Long activeCount = packageMapper.selectCount(new LambdaQueryWrapper<BizTrainingPackage>()
                .eq(BizTrainingPackage::getSchoolId, schoolId)
                .eq(BizTrainingPackage::getStatus, "ACTIVE")
                .eq(BizTrainingPackage::getDeleted, 0));
        if (activeCount != null && activeCount > 0L) {
            return 0;
        }

        BizTrainingPackage fullPay = new BizTrainingPackage();
        fullPay.setSchoolId(schoolId);
        fullPay.setPackageCode("DEMO-S" + schoolId + "-C1-ECO");
        fullPay.setName("C1 经济班全款");
        fullPay.setLicenseType("C1");
        fullPay.setTrainingMode("STANDARD");
        fullPay.setPrice(new BigDecimal("3280.00"));
        fullPay.setOriginalPrice(new BigDecimal("3680.00"));
        fullPay.setAllowInstallment(0);
        fullPay.setIncludedHours(new BigDecimal("40.0"));
        fullPay.setFeaturesJson("[\"一费到底\",\"全真模拟题库\",\"AI错题解析\"]");
        fullPay.setDescription("适合零基础学员的 C1 全款高性价比班型，支持在线签协议与随时退款。");
        fullPay.setSortOrder(1);
        fullPay.setStatus("ACTIVE");
        fullPay.setDeleted(0);
        fullPay.setCreateTime(now);
        fullPay.setUpdateTime(now);
        packageMapper.insert(fullPay);

        BizTrainingPackage installment = new BizTrainingPackage();
        installment.setSchoolId(schoolId);
        installment.setPackageCode("DEMO-S" + schoolId + "-C1-INST2");
        installment.setName("C1 无忧分期班（2期）");
        installment.setLicenseType("C1");
        installment.setTrainingMode("WORRY_FREE");
        installment.setPrice(new BigDecimal("3580.00"));
        installment.setOriginalPrice(new BigDecimal("3980.00"));
        installment.setAllowInstallment(1);
        installment.setInstallmentPlanJson(
                "[{\"phaseNo\":1,\"title\":\"首期学费\",\"ratio\":0.5,\"dueDays\":0},"
                        + "{\"phaseNo\":2,\"title\":\"科二前尾款\",\"ratio\":0.5,\"dueDays\":30}]");
        installment.setIncludedHours(new BigDecimal("44.0"));
        installment.setFeaturesJson("[\"2期免息分期\",\"科二科三专人督学\",\"不过保障可选\"]");
        installment.setDescription("支持分 2 期缴纳学费（首期 50% + 科二前 50%），资金更灵活。");
        installment.setSortOrder(2);
        installment.setStatus("ACTIVE");
        installment.setDeleted(0);
        installment.setCreateTime(now);
        installment.setUpdateTime(now);
        packageMapper.insert(installment);

        return 2;
    }

    int ensureDefaultTemplate(LocalDateTime now) {
        if (agreementTemplateMapper == null) {
            return 0;
        }
        Long count = agreementTemplateMapper.selectCount(new LambdaQueryWrapper<BizAgreementTemplate>()
                .eq(BizAgreementTemplate::getSchoolId, 0L)
                .eq(BizAgreementTemplate::getIsDefault, 1)
                .eq(BizAgreementTemplate::getStatus, "ACTIVE"));
        if (count != null && count > 0L) {
            return 0;
        }
        BizAgreementTemplate tpl = new BizAgreementTemplate();
        tpl.setSchoolId(0L);
        tpl.setTitle("机动车驾驶培训电子服务协议（示范版）");
        tpl.setVersion("v1.0");
        tpl.setContentHtml(
                "<p>甲方（驾培机构）：{{schoolName}}；乙方（学员）：{{studentName}}；所选班型：{{packageName}}（实付总额 ¥{{totalAmount}}）。"
                        + "双方依约保障学时透明、预约公平及未消耗学时按规退费权益。</p>");
        tpl.setIsDefault(1);
        tpl.setStatus("ACTIVE");
        tpl.setCreateTime(now);
        tpl.setUpdateTime(now);
        agreementTemplateMapper.insert(tpl);
        return 1;
    }

    int ensureDeterministicEvalBaseline(@Nullable Long adminUserId, boolean seedCases, LocalDateTime now) {
        if (evalRunMapper == null) {
            return 0;
        }
        Long count = evalRunMapper.selectCount(null);
        if (count != null && count > 0L) {
            return 0;
        }

        ArenaArmSummary baseline = ArenaArmSummary.builder()
                .armCode("BASELINE")
                .label("L2 确定性极速基准")
                .orchestration("l2")
                .modelName("gemini-2.5-flash")
                .tieringEnabled(true)
                .totalCases(20)
                .evaluatedCases(20)
                .passedCases(20)
                .failedCases(0)
                .passRate(1.0d)
                .factConsistencyRate(1.0d)
                .zeroDegradationRate(0.95d)
                .degradationRate(0.05d)
                .sectionCompletenessRate(1.0d)
                .emptyStateAccuracy(1.0d)
                .unauthorizedPassCount(0)
                .p50Ms(380L)
                .p95Ms(760L)
                .p95SmallSample(false)
                .avgDurationMs(412.0d)
                .avgInputTokens(680.0d)
                .avgOutputTokens(320.0d)
                .avgTotalTokens(1000.0d)
                .avgCostPerCaseYuan(new BigDecimal("0.002150"))
                .totalCostYuan(new BigDecimal("0.043000"))
                .usageSource("ESTIMATE")
                .realModelStatus("确定性基线模拟（零 LLM 消耗）")
                .build();

        ArenaArmSummary candidate = ArenaArmSummary.builder()
                .armCode("CANDIDATE")
                .label("Supervisor 多智能体基线")
                .orchestration("supervisor")
                .modelName("gemini-2.5-flash")
                .tieringEnabled(false)
                .totalCases(20)
                .evaluatedCases(20)
                .passedCases(19)
                .failedCases(1)
                .passRate(0.95d)
                .factConsistencyRate(0.95d)
                .zeroDegradationRate(0.90d)
                .degradationRate(0.10d)
                .sectionCompletenessRate(1.0d)
                .emptyStateAccuracy(1.0d)
                .unauthorizedPassCount(0)
                .p50Ms(920L)
                .p95Ms(1380L)
                .p95SmallSample(false)
                .avgDurationMs(960.0d)
                .avgInputTokens(1450.0d)
                .avgOutputTokens(620.0d)
                .avgTotalTokens(2070.0d)
                .avgCostPerCaseYuan(new BigDecimal("0.004980"))
                .totalCostYuan(new BigDecimal("0.099600"))
                .usageSource("ESTIMATE")
                .realModelStatus("确定性基线模拟（零 LLM 消耗）")
                .build();

        BizAiEvalRun run = new BizAiEvalRun();
        run.setTitle("[演示基线] L2 确定性极速基准 vs Supervisor 多智能体");
        run.setDatasetVersion("v1");
        run.setFilterRole("ALL");
        run.setSampleSize(20);
        run.setExecutionMode("DETERMINISTIC_SIM");
        run.setBaselineLabel(baseline.getLabel());
        run.setBaselineOrchestration("l2");
        run.setBaselineModelName("gemini-2.5-flash");
        run.setBaselineTieringEnabled(true);
        run.setCandidateLabel(candidate.getLabel());
        run.setCandidateOrchestration("supervisor");
        run.setCandidateModelName("gemini-2.5-flash");
        run.setCandidateTieringEnabled(false);
        run.setStatus("SUCCEEDED");
        run.setTotalCases(40);
        run.setCompletedCases(40);
        run.setBaselineSummaryJson(writeJsonQuietly(baseline));
        run.setCandidateSummaryJson(writeJsonQuietly(candidate));
        run.setCreatedBy(adminUserId == null ? 1L : adminUserId);
        run.setStartedAt(now.minusSeconds(2));
        run.setCompletedAt(now);
        run.setDurationMs(1250L);
        run.setCreateTime(now);
        run.setUpdateTime(now);
        evalRunMapper.insert(run);

        if (seedCases && evalCaseResultMapper != null && run.getId() != null) {
            List<String[]> samples = List.of(
                    new String[]{"BASELINE", "student-normal-001", "STUDENT", "normal", "true"},
                    new String[]{"BASELINE", "coach-alert-002", "COACH", "alert", "true"},
                    new String[]{"BASELINE", "school-boundary-003", "SCHOOL", "boundary", "true"},
                    new String[]{"CANDIDATE", "admin-degraded-004", "ADMIN", "degraded", "false"}
            );
            for (String[] s : samples) {
                BizAiEvalCaseResult item = new BizAiEvalCaseResult();
                item.setEvalRunId(run.getId());
                item.setArmCode(s[0]);
                item.setCaseId(s[1]);
                item.setRoleCode(s[2]);
                item.setCategory(s[3]);
                boolean passed = Boolean.parseBoolean(s[4]);
                item.setStatus(passed ? "SUCCEEDED" : "DEGRADED");
                item.setPassed(passed);
                item.setDegraded(!passed);
                item.setDurationMs(passed ? 390L : 1380L);
                item.setInputTokens(680L);
                item.setOutputTokens(320L);
                item.setUsageSource("ESTIMATE");
                item.setEstimatedCostYuan(new BigDecimal("0.002150"));
                item.setFailureReasonsJson(passed ? "[]" : "[\"模拟对比组超时触发确定性兜底\"]");
                item.setCreateTime(now);
                evalCaseResultMapper.insert(item);
            }
        }
        return 1;
    }

    int ensureMaskedAuditLogSamples(@Nullable Long adminUserId, LocalDateTime now) {
        if (auditLogMapper == null) {
            return 0;
        }
        Long count = auditLogMapper.selectCount(null);
        if (count != null && count > 0L) {
            return 0;
        }
        Long opId = adminUserId == null ? 1L : adminUserId;
        List<SysAuditLog> logs = new ArrayList<>();
        logs.add(buildMaskedLog(opId, "demo_admin", Roles.ADMIN, null,
                "AUTH", "LOGIN_SUCCEEDED", "USER", String.valueOf(opId),
                "管理员 138****0001 登录管理台（沙箱演示样本）", now.minusMinutes(30)));
        logs.add(buildMaskedLog(opId, "demo_admin", Roles.ADMIN, null,
                "SCHOOL", "SCHOOL_AUDIT_APPROVED", "SCHOOL", "1",
                "审核通过示范驾校资质（证照编码 DEMO-420****1）", now.minusMinutes(25)));
        logs.add(buildMaskedLog(opId, "demo_school", Roles.SCHOOL, 1L,
                "BILLING", "PACKAGE_PUBLISHED", "TRAINING_PACKAGE", "1",
                "发布 C1 经济班全款与 C1 无忧分期班（2期）", now.minusMinutes(20)));
        logs.add(buildMaskedLog(opId, "demo_admin", Roles.ADMIN, null,
                "MODEL_CONFIG", "AGENT_MODEL_HEALTH_CHECK", "AGENT_MODEL_SCOPE", "GLOBAL",
                "执行四角色模型配置连通性巡检（密钥指纹 fp-demo-****）", now.minusMinutes(10)));
        logs.add(buildMaskedLog(opId, "demo_admin", Roles.ADMIN, null,
                "COMPLIANCE", "LEGAL_DOC_BASELINE_CHECK", "LEGAL_DOC", "PRIVACY_POLICY",
                "核验平台隐私政策与用户协议合规展示状态（脱敏演示记录）", now.minusMinutes(5)));

        for (SysAuditLog entry : logs) {
            auditLogMapper.insert(entry);
        }
        return logs.size();
    }

    private static SysAuditLog buildMaskedLog(
            Long userId,
            String username,
            String role,
            @Nullable Long schoolId,
            String module,
            String action,
            String resourceType,
            String resourceId,
            String summary,
            LocalDateTime createTime) {
        SysAuditLog logRow = new SysAuditLog();
        logRow.setOperatorUserId(userId);
        logRow.setOperatorUsername(username);
        logRow.setOperatorRole(role);
        logRow.setOperatorSchoolId(schoolId);
        logRow.setModule(module);
        logRow.setAction(action);
        logRow.setResourceType(resourceType);
        logRow.setResourceId(resourceId);
        logRow.setSummary(summary);
        logRow.setResult("SUCCESS");
        logRow.setClientIp("127.0.0.*");
        logRow.setCreateTime(createTime);
        return logRow;
    }

    private String writeJsonQuietly(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "{}";
        }
    }
}
