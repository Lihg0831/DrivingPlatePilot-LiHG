package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.agent.modelconfig.AgentModelApiKeyAction;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigService;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.audit.AuditLogMethodInterceptor;
import com.jiakao.ydt.security.audit.AuditLogService;
import com.jiakao.ydt.security.crypto.PiiBackfillService;
import com.jiakao.ydt.security.moderation.ContentModerationReportService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.UserCommandService;
import org.aopalliance.intercept.MethodInvocation;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AC-S1-09: 通用操作审计查询权限隔离、管理员 PII 回填入口与 10 类敏感写入口 @AuditLog 覆盖测试。
 */
class AuditLogControllerTest {

    private SysAuditLogMapper auditLogMapper;
    private AuditLogController controller;
    private MockMvc mvc;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "audit-log-ctrl-test");
        assistant.setCurrentNamespace(AuditLogControllerTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysAuditLog.class);
    }

    @BeforeEach
    void setUp() {
        auditLogMapper = mock(SysAuditLogMapper.class);
        controller = new AuditLogController(auditLogMapper);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminQueriesGlobalLogsWithFiltersAndSchoolIsStrictlyIsolatedToOwnSchool() throws Exception {
        SysAuditLog logRow = new SysAuditLog();
        logRow.setId(1L);
        logRow.setModule("USER");
        logRow.setAction("USER_STATUS_CHANGE");
        logRow.setResult("SUCCESS");
        logRow.setOperatorSchoolId(10L);
        logRow.setCreateTime(LocalDateTime.of(2026, 12, 28, 12, 0));

        Page<SysAuditLog> pageResult = new Page<>(1, 10, 1);
        pageResult.setRecords(List.of(logRow));
        when(auditLogMapper.selectPage(any(), any())).thenReturn(pageResult);

        // ADMIN can query with full filters including flexible date/datetime formats
        setAuth(new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true));
        mvc.perform(get("/audit-logs")
                        .param("module", "USER")
                        .param("operatorUsername", "admin")
                        .param("result", "SUCCESS")
                        .param("startTime", "2026-12-28")
                        .param("endTime", "2026-12-28 23:59:59"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].action").value("USER_STATUS_CHANGE"));

        // SCHOOL is forced to own operatorSchoolId
        setAuth(new SecurityUser(30L, "school10", "", Roles.SCHOOL, 10L, true));
        mvc.perform(get("/audit-logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<LambdaQueryWrapper<SysAuditLog>> wrapperCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(auditLogMapper, times(2)).selectPage(any(), wrapperCaptor.capture());
        String adminSql = wrapperCaptor.getAllValues().get(0).getCustomSqlSegment();
        String schoolSql = wrapperCaptor.getAllValues().get(1).getCustomSqlSegment();
        assertThat(adminSql).doesNotContain("operator_school_id");
        assertThat(schoolSql).contains("operator_school_id");
        assertThat(wrapperCaptor.getAllValues().get(1).getParamNameValuePairs().values()).contains(10L);

        // STUDENT is denied
        setAuth(new SecurityUser(101L, "stu1", "", Roles.STUDENT, 10L, true));
        mvc.perform(get("/audit-logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // Verify @PreAuthorize on controller method
        Method pageMethod = AuditLogController.class.getMethod(
                "page", long.class, long.class, String.class, String.class,
                String.class, String.class, String.class, String.class);
        PreAuthorize pre = pageMethod.getAnnotation(PreAuthorize.class);
        assertThat(pre).isNotNull();
        assertThat(pre.value()).contains("ADMIN").contains("SCHOOL");
    }

    @Test
    void adminSecurityControllerProtectsAndExecutesBackfillPii() throws Exception {
        PiiBackfillService backfillService = mock(PiiBackfillService.class);
        when(backfillService.backfillBatch(200))
                .thenReturn(new PiiBackfillService.PiiBackfillResultVO(5, 3, 4, 2, 5, false));

        AdminSecurityController adminCtrl = new AdminSecurityController(backfillService);
        MockMvc adminMvc = MockMvcBuilders.standaloneSetup(adminCtrl)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        setAuth(new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true));
        adminMvc.perform(post("/admin/security/backfill-pii").param("limit", "200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.studentsMigrated").value(3))
                .andExpect(jsonPath("$.data.enrollmentsMigrated").value(2))
                .andExpect(jsonPath("$.data.totalMigrated").value(5));

        Method method = AdminSecurityController.class.getMethod("backfillPii", int.class);
        PreAuthorize pre = method.getAnnotation(PreAuthorize.class);
        assertThat(pre).isNotNull();
        assertThat(pre.value()).contains("ADMIN");
    }

    @Test
    void sensitiveWriteEntrypointsCarryAuditLogAndSpelEvaluatesCleanlyInReadOnlyContext() throws Throwable {
        // Verify all Wave 2B sensitive write entrypoints have @AuditLog
        assertHasAuditLog(UserCommandService.class.getMethod("updateStatus", Long.class, int.class), "USER");
        assertHasAuditLog(ExamRegistrationCommandService.class.getMethod(
                "updateStatus", SecurityUser.class, Long.class, String.class), "EXAM");
        assertHasAuditLog(ExamRegistrationCommandService.class.getMethod(
                "updateStatus", SecurityUser.class, Long.class, String.class, Integer.class), "EXAM");
        assertHasAuditLog(QuestionController.class.getMethod("update", Long.class, BizQuestion.class), "QUESTION");
        assertHasAuditLog(QuestionController.class.getMethod("delete", Long.class), "QUESTION");
        assertHasAuditLog(QuestionController.class.getMethod("importExcel", MultipartFile.class), "QUESTION");
        assertHasAuditLog(AgentModelConfigService.class.getMethod(
                "saveRevision", String.class, SaveAgentModelConfigRequest.class, SecurityUser.class), "MODEL_CONFIG");
        assertHasAuditLog(ReportController.class.getMethod("exportEnrollments"), "REPORT");
        assertHasAuditLog(ReportController.class.getMethod("exportAppointments"), "REPORT");
        assertHasAuditLog(ReportController.class.getMethod("exportTrainings"), "REPORT");
        assertHasAuditLog(ReportController.class.getMethod("exportExamRegistrations"), "REPORT");
        assertHasAuditLog(ReportController.class.getMethod("exportQuestions"), "REPORT");
        assertHasAuditLog(ReportController.class.getMethod("exportUsers"), "REPORT");
        assertHasAuditLog(ContentModerationReportService.class.getMethod(
                "handleReport", SecurityUser.class, Long.class,
                ContentModerationReportService.HandleContentReportRequest.class), "MODERATION");
        assertHasAuditLog(PiiBackfillService.class.getMethod("backfillBatch", int.class), "USER");

        // Also assert Wave 2A entrypoints once merged onto classpath
        assertHasAuditLogIfPresent("com.jiakao.ydt.service.OnboardingAuditService", "auditSchool", "SCHOOL");
        assertHasAuditLogIfPresent("com.jiakao.ydt.service.OnboardingAuditService", "auditCoach", "USER");
        assertHasAuditLogIfPresent("com.jiakao.ydt.service.SchoolInviteCodeService", "createCode", "SCHOOL");
        assertHasAuditLogIfPresent("com.jiakao.ydt.service.SchoolInviteCodeService", "revokeCode", "SCHOOL");
        assertHasAuditLogIfPresent("com.jiakao.ydt.service.PasswordResetService", "resetPassword", "AUTH");

        // Verify SpEL evaluation works cleanly in AuditLogMethodInterceptor's SimpleEvaluationContext
        AuditLogService auditLogService = mock(AuditLogService.class);
        AuditLogMethodInterceptor interceptor = new AuditLogMethodInterceptor(auditLogService);
        SaveAgentModelConfigRequest modelReq = new SaveAgentModelConfigRequest(
                0, "DASHSCOPE_NATIVE", "https://dashscope.aliyuncs.com", "qwen-plus",
                AgentModelApiKeyAction.REPLACE, "sk-super-secret-value-1234567890", true, "update");
        Method saveRevisionMethod = AgentModelConfigService.class.getMethod(
                "saveRevision", String.class, SaveAgentModelConfigRequest.class, SecurityUser.class);
        interceptor.invoke(stubInvocation(saveRevisionMethod, new Object[]{"STUDENT", modelReq, null}));

        ArgumentCaptor<SysAuditLog> entryCaptor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(auditLogService).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue().getResourceId()).isEqualTo("STUDENT");
        assertThat(entryCaptor.getValue().getSummary()).doesNotContain("sk-super-secret");
    }

    private static void assertHasAuditLog(Method method, String expectedModule) {
        AuditLog ann = method.getAnnotation(AuditLog.class);
        assertThat(ann).as("@AuditLog missing on %s.%s", method.getDeclaringClass().getSimpleName(), method.getName())
                .isNotNull();
        assertThat(ann.module()).isEqualTo(expectedModule);
    }

    private static void assertHasAuditLogIfPresent(String className, String methodName, String expectedModule) {
        try {
            Class<?> clazz = Class.forName(className);
            boolean matched = false;
            for (Method m : clazz.getDeclaredMethods()) {
                if (m.getName().equals(methodName) && m.isAnnotationPresent(AuditLog.class)) {
                    assertThat(m.getAnnotation(AuditLog.class).module()).isEqualTo(expectedModule);
                    matched = true;
                }
            }
            assertThat(matched).as("@AuditLog missing on %s.%s", className, methodName).isTrue();
        } catch (ClassNotFoundException ignored) {
            // Wave 2A class not yet merged into isolated worktree
        }
    }

    private static MethodInvocation stubInvocation(Method method, Object[] args) {
        return new MethodInvocation() {
            @Override public Method getMethod() { return method; }
            @Override public Object[] getArguments() { return args; }
            @Override public Object proceed() { return null; }
            @Override public Object getThis() { return null; }
            @Override public AccessibleObject getStaticPart() { return method; }
        };
    }

    private static void setAuth(SecurityUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}
