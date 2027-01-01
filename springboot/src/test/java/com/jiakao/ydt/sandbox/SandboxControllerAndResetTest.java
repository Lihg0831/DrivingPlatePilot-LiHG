package com.jiakao.ydt.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizCoachScheduleMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.sandbox.config.SandboxProperties;
import com.jiakao.ydt.sandbox.controller.SandboxController;
import com.jiakao.ydt.sandbox.dto.SandboxResetResultVO;
import com.jiakao.ydt.sandbox.dto.SandboxStatusVO;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchVO;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.sandbox.service.SandboxRoleService;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.studyplus.dto.SeedBuiltinResultVO;
import com.jiakao.ydt.studyplus.service.MultiLicenseQuestionSeedService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SandboxControllerAndResetTest {

    @Test
    void sandboxPackageContainsZeroAlterTableDdlStatements() throws Exception {
        Path sandboxDir = Path.of("src", "main", "java", "com", "jiakao", "ydt", "sandbox");
        try (Stream<Path> walk = Files.walk(sandboxDir)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                String content = Files.readString(p);
                assertThat(content.toUpperCase())
                        .as("%s must never contain ALTER TABLE", p.getFileName())
                        .doesNotContain("ALTER TABLE");
            }
        }
    }

    @Test
    void controllerEndpointsReturnAdr0002EnvelopesAnd409WhenResetBusy() throws Exception {
        SandboxRoleService roleService = mock(SandboxRoleService.class);
        SandboxResetService resetService = mock(SandboxResetService.class);
        when(roleService.getStatus()).thenReturn(new SandboxStatusVO(true, List.of("dev"), false, List.of()));
        when(roleService.switchRole("GUEST")).thenReturn(SandboxSwitchVO.builder()
                .roleCode("GUEST").guest(true).defaultRoute("/").build());
        when(roleService.switchRole("STUDENT")).thenReturn(SandboxSwitchVO.builder()
                .roleCode("STUDENT").guest(false).token("jwt-stu").refreshToken("rt-stu").defaultRoute("/app/my-driving").build());
        when(resetService.resetSandbox())
                .thenReturn(SandboxResetResultVO.builder().reset(true).seededUsers(10).seededSchools(2).seededCoaches(3).seededStudents(4).build())
                .thenThrow(new BusinessException(409, "沙箱重置正在进行中，请稍后再试"));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SandboxController(roleService, resetService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/sandbox/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true));

        mvc.perform(post("/sandbox/switch-role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCode\":\"GUEST\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.guest").value(true))
                .andExpect(jsonPath("$.data.defaultRoute").value("/"));

        mvc.perform(post("/sandbox/switch-role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCode\":\"STUDENT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").value("jwt-stu"))
                .andExpect(jsonPath("$.data.defaultRoute").value("/app/my-driving"));

        mvc.perform(post("/sandbox/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reset").value(true))
                .andExpect(jsonPath("$.data.seededUsers").value(10));

        mvc.perform(post("/sandbox/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("沙箱重置正在进行中，请稍后再试"));
    }

    @Test
    void roleServiceSwitchesAllFiveRolesAndSeedsIfEmpty() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("demo");
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AuthService authService = mock(AuthService.class);
        SandboxResetService resetService = mock(SandboxResetService.class);

        SandboxRoleService svc = new SandboxRoleService(env, userMapper, authService, resetService);

        SandboxSwitchVO guest = svc.switchRole("guest");
        assertThat(guest.isGuest()).isTrue();
        assertThat(guest.getToken()).isNull();
        assertThat(guest.getDefaultRoute()).isEqualTo("/");

        assertThatThrownBy(() -> svc.switchRole("SUPER_ADMIN"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // Simulate empty DB on first call, then populated after ensureDemoBaselineIfEmpty
        SysUser stuUser = new SysUser();
        stuUser.setId(101L);
        stuUser.setUsername("demo_student");
        stuUser.setRoleCode("STUDENT");
        stuUser.setStatus(1);
        when(userMapper.selectOne(any())).thenReturn(null, stuUser);
        UserProfileVO stuProfile = new UserProfileVO();
        stuProfile.setId(101L);
        stuProfile.setRoleCode("STUDENT");
        when(authService.refreshLogin(101L)).thenReturn(new LoginResponse("jwt-101", stuProfile, "rt-101"));

        SandboxSwitchVO stuSwitch = svc.switchRole("STUDENT");
        verify(resetService).ensureDemoBaselineIfEmpty();
        assertThat(stuSwitch.isGuest()).isFalse();
        assertThat(stuSwitch.getToken()).isEqualTo("jwt-101");
        assertThat(stuSwitch.getRefreshToken()).isEqualTo("rt-101");
        assertThat(stuSwitch.getDefaultRoute()).isEqualTo("/app/my-driving");

        for (String[] pair : new String[][]{
                {"COACH", "/app/my-students"},
                {"SCHOOL", "/app/dashboard"},
                {"ADMIN", "/app/dashboard"}
        }) {
            SysUser u = new SysUser();
            u.setId(200L);
            u.setRoleCode(pair[0]);
            u.setStatus(1);
            when(userMapper.selectOne(any())).thenReturn(u);
            UserProfileVO prof = new UserProfileVO();
            prof.setId(200L);
            prof.setRoleCode(pair[0]);
            when(authService.refreshLogin(200L)).thenReturn(new LoginResponse("jwt-" + pair[0], prof, "rt-" + pair[0]));

            SandboxSwitchVO switched = svc.switchRole(pair[0]);
            assertThat(switched.getDefaultRoute()).isEqualTo(pair[1]);
            assertThat(switched.getToken()).isEqualTo("jwt-" + pair[0]);
        }
    }

    @Test
    void resetSandboxPreservesGovernanceTablesResetsRagStateSeedsDemoDataClearsCachesAndEvictsWs() throws Exception {
        Fixture f = createResetFixture(0L);

        SandboxResetResultVO res = f.service.resetSandbox();

        assertThat(res.isReset()).isTrue();
        assertThat(res.getSeededUsers()).isEqualTo(10);
        assertThat(res.getSeededSchools()).isEqualTo(2);
        assertThat(res.getSeededCoaches()).isEqualTo(3);
        assertThat(res.getSeededStudents()).isEqualTo(4);
        assertThat(res.getClearedTables()).isGreaterThan(50);

        // Must preserve flyway_schema_history, sys_agent_model_config, sys_ai_finops_config, sys_ai_model_pricing, biz_question
        for (String preserved : List.of(
                "flyway_schema_history",
                "sys_agent_model_config",
                "sys_ai_finops_config",
                "sys_ai_model_pricing",
                "biz_question"
        )) {
            assertThat(f.executedSqls)
                    .noneMatch(sql -> sql.equalsIgnoreCase("DELETE FROM " + preserved));
        }

        // Must clear sys_user, sys_school, sys_coach, sys_student, sys_school_invite_code, sys_refresh_token, sys_audit_log, biz_rag_question_index_map, etc.
        assertThat(f.executedSqls).contains(
                "DELETE FROM sys_user",
                "DELETE FROM sys_school",
                "DELETE FROM sys_coach",
                "DELETE FROM sys_student",
                "DELETE FROM sys_school_invite_code",
                "DELETE FROM sys_refresh_token",
                "DELETE FROM sys_audit_log",
                "DELETE FROM biz_rag_question_index_map",
                "DELETE FROM biz_knowledge_document",
                "DELETE FROM biz_knowledge_chunk",
                "DELETE FROM biz_ai_usage_ledger",
                "DELETE FROM biz_ai_eval_run",
                "DELETE FROM biz_ai_eval_case_result"
        );

        // Must reset sys_ai_rag_index_state id=1 to IDLE
        verify(f.jdbcTemplate).update(org.mockito.ArgumentMatchers.contains("UPDATE sys_ai_rag_index_state"));

        // Must seed builtin questions if biz_question count was 0
        verify(f.questionSeedService).seedBuiltinQuestions();

        // Must re-seed 2 schools, 3 coaches, 4 students, 10 users, packages, orders, appointments, wrong book, reviews, IM groups, feedback
        verify(f.schoolMapper, org.mockito.Mockito.times(2)).insert(any(SysSchool.class));
        verify(f.coachMapper, org.mockito.Mockito.times(3)).insert(any(SysCoach.class));
        verify(f.studentMapper, org.mockito.Mockito.times(4)).insert(any(SysStudent.class));
        verify(f.userMapper, org.mockito.Mockito.times(10)).insert(any(SysUser.class));
        verify(f.wrongBookMapper, org.mockito.Mockito.times(2)).insert(any());
        verify(f.reviewMapper, org.mockito.Mockito.times(1)).insert(any());
        verify(f.feedbackMapper, org.mockito.Mockito.times(1)).insert(any());
        verify(f.chatGroupSyncService, org.mockito.Mockito.times(2)).syncSchoolCoachGroup(any());
        verify(f.chatGroupSyncService, org.mockito.Mockito.times(3)).syncCoachStudentGroup(any());

        // Must clear caches & evict WS sessions
        verify(f.cache).clear();
        verify(f.chatSessionEvictor).evictIdentity(eq("USER:99"), anyString());
        verify(f.chatSessionEvictor).evictIdentity(eq("GUEST:55"), anyString());
    }

    @Test
    void resetSandboxSkipsBuiltinQuestionSeedWhenQuestionsAlreadyPresentAndEnforcesSingleFlightMutex() throws Exception {
        Fixture f = createResetFixture(38L);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        doAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(f.jdbcTemplate).execute("DELETE FROM sys_user");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<SandboxResetResultVO> first = pool.submit(f.service::resetSandbox);
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(f.service.isResetInProgress()).isTrue();

            assertThatThrownBy(f.service::resetSandbox)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409));

            release.countDown();
            SandboxResetResultVO result = first.get(5, TimeUnit.SECONDS);
            assertThat(result.isReset()).isTrue();
            assertThat(result.getPreservedQuestionCount()).isEqualTo(38);
            verify(f.questionSeedService, never()).seedBuiltinQuestions();
            assertThat(f.service.isResetInProgress()).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    private Fixture createResetFixture(long existingQuestionCount) throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        DataSource dataSource = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        ResultSet rs = mock(ResultSet.class);

        List<String> allTables = new ArrayList<>();
        allTables.addAll(List.of(
                "flyway_schema_history",
                "sys_agent_model_config",
                "sys_ai_finops_config",
                "sys_ai_model_pricing",
                "biz_question",
                "sys_ai_rag_index_state"
        ));
        allTables.addAll(SandboxResetService.TABLES_TO_CLEAR);

        when(jdbcTemplate.getDataSource()).thenReturn(dataSource);
        when(dataSource.getConnection()).thenReturn(conn);
        when(conn.getCatalog()).thenReturn("jiakao_yidiantong");
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getTables(any(), any(), any(), any())).thenReturn(rs);

        final int[] idx = {-1};
        when(rs.next()).thenAnswer(inv -> {
            idx[0]++;
            return idx[0] < allTables.size();
        });
        when(rs.getString("TABLE_NAME")).thenAnswer(inv -> allTables.get(idx[0]));

        List<String> executedSqls = new ArrayList<>();
        doAnswer(inv -> {
            executedSqls.add(inv.getArgument(0));
            return null;
        }).when(jdbcTemplate).execute(anyString());
        when(jdbcTemplate.update(anyString())).thenReturn(1);
        when(jdbcTemplate.queryForList("SELECT id FROM sys_user", Long.class)).thenReturn(List.of(99L));
        when(jdbcTemplate.queryForList("SELECT id FROM biz_chat_guest_session", Long.class)).thenReturn(List.of(55L));

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        BizExamVenueMapper venueMapper = mock(BizExamVenueMapper.class);
        BizTrainingPackageMapper packageMapper = mock(BizTrainingPackageMapper.class);
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        BizPlatformFeedbackMapper feedbackMapper = mock(BizPlatformFeedbackMapper.class);

        AtomicLong idSeq = new AtomicLong(1);
        when(userMapper.insert(any(SysUser.class))).thenAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(schoolMapper.insert(any(SysSchool.class))).thenAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(coachMapper.insert(any(SysCoach.class))).thenAnswer(inv -> {
            ((SysCoach) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(studentMapper.insert(any(SysStudent.class))).thenAnswer(inv -> {
            ((SysStudent) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(venueMapper.insert(any())).thenAnswer(inv -> {
            ((com.jiakao.ydt.entity.BizExamVenue) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(packageMapper.insert(any())).thenAnswer(inv -> {
            ((com.jiakao.ydt.billing.entity.BizTrainingPackage) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(enrollmentMapper.insert(any())).thenAnswer(inv -> {
            ((com.jiakao.ydt.entity.BizEnrollment) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(orderMapper.insert(any())).thenAnswer(inv -> {
            ((com.jiakao.ydt.billing.entity.BizTuitionOrder) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });
        when(appointmentMapper.insert(any())).thenAnswer(inv -> {
            ((com.jiakao.ydt.entity.BizAppointment) inv.getArgument(0)).setId(idSeq.getAndIncrement());
            return 1;
        });

        when(questionMapper.selectCount(null)).thenReturn(existingQuestionCount, existingQuestionCount == 0 ? 38L : existingQuestionCount);
        BizQuestion q1 = new BizQuestion();
        q1.setId(1001L);
        q1.setAnswer("A");
        BizQuestion q2 = new BizQuestion();
        q2.setId(1002L);
        q2.setAnswer("C");
        when(questionMapper.selectList(any())).thenReturn(List.of(q1, q2));

        MultiLicenseQuestionSeedService questionSeedService = mock(MultiLicenseQuestionSeedService.class);
        when(questionSeedService.seedBuiltinQuestions()).thenReturn(new SeedBuiltinResultVO(38, 0, 38));

        ChatGroupSyncService chatGroupSyncService = mock(ChatGroupSyncService.class);
        ChatSessionEvictor chatSessionEvictor = mock(ChatSessionEvictor.class);
        CacheManager cacheManager = mock(CacheManager.class);
        Cache cache = mock(Cache.class);
        when(cacheManager.getCacheNames()).thenReturn(List.of("schools:public:list"));
        when(cacheManager.getCache("schools:public:list")).thenReturn(cache);

        SandboxProperties props = new SandboxProperties();
        props.setEnabled(true);

        SandboxResetService service = new SandboxResetService(
                jdbcTemplate,
                txManager,
                new BCryptPasswordEncoder(4),
                props,
                userMapper,
                schoolMapper,
                coachMapper,
                studentMapper,
                mock(SysSchoolInviteCodeMapper.class),
                questionMapper,
                venueMapper,
                mock(BizExamRouteMapper.class),
                mock(BizVehicleMapper.class),
                mock(BizCoachScheduleMapper.class),
                packageMapper,
                mock(BizAgreementTemplateMapper.class),
                enrollmentMapper,
                orderMapper,
                mock(BizTuitionBillMapper.class),
                appointmentMapper,
                mock(BizTrainingMapper.class),
                mock(BizExamRegistrationMapper.class),
                mock(BizMockExamMapper.class),
                wrongBookMapper,
                reviewMapper,
                feedbackMapper,
                providerOf(questionSeedService),
                providerOf(PiiCryptoService.noKeyFallback()),
                providerOf(chatGroupSyncService),
                providerOf(chatSessionEvictor),
                providerOf(cacheManager)
        );

        return new Fixture(
                service, jdbcTemplate, executedSqls, questionSeedService,
                userMapper, schoolMapper, coachMapper, studentMapper,
                wrongBookMapper, reviewMapper, feedbackMapper,
                chatGroupSyncService, chatSessionEvictor, cache
        );
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    private record Fixture(
            SandboxResetService service,
            JdbcTemplate jdbcTemplate,
            List<String> executedSqls,
            MultiLicenseQuestionSeedService questionSeedService,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            BizWrongBookMapper wrongBookMapper,
            BizReviewMapper reviewMapper,
            BizPlatformFeedbackMapper feedbackMapper,
            ChatGroupSyncService chatGroupSyncService,
            ChatSessionEvictor chatSessionEvictor,
            Cache cache
    ) {
    }
}
