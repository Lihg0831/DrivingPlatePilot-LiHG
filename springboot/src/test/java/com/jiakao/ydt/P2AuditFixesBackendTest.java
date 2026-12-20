package com.jiakao.ydt;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.ai.history.AgentRunLifecycleService;
import com.jiakao.ydt.ai.history.AgentRunQueryService;
import com.jiakao.ydt.ai.history.AgentRunTrajectoryWriter;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.controller.QuestionController;
import com.jiakao.ydt.controller.WrongBookController;
import com.jiakao.ydt.dto.CoachStudentVO;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.CoachStudentService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.UserDisplayService;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class P2AuditFixesBackendTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 19, 10, 0);

    @BeforeAll
    static void initMybatisMappings() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "p2-audit-test");
        assistant.setCurrentNamespace(P2AuditFixesBackendTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
        TableInfoHelper.initTableInfo(assistant, BizQuestion.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
        TableInfoHelper.initTableInfo(assistant, BizWrongBook.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------
    // DEF-06: Numeric school_onboarding status "1" / "0" mapping
    // ------------------------------------------------------------------

    @Test
    void def06NumericSchoolStatusMapsToEnabledOrDisabledInsteadOfAbnormal() throws Exception {
        assertThat(AggregateLabelCatalog.safeValue("1")).isEqualTo("1");
        assertThat(AggregateLabelCatalog.safeValue("0")).isEqualTo("0");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("school_onboarding", "1", 8L, AS_OF)))
                .isEqualTo("驾校入驻：已启用");
        assertThat(AggregateLabelCatalog.displayAggregateName(
                new RoleAgentFactRows.AggregateRow("school_onboarding", "0", 1L, AS_OF)))
                .isEqualTo("驾校入驻：已停用");

        Method m = RoleAgentFactMapper.class.getDeclaredMethod("selectAdminOnboarding", LocalDateTime.class);
        String sql = String.join(" ", m.getAnnotation(Select.class).value()).toLowerCase();
        assertThat(sql).doesNotContain("cast(status as char)");
        assertThat(sql).contains("case when status = 1 then 'active' else 'disabled' end");

        BusinessDashboardAssembler assembler = new BusinessDashboardAssembler();
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("school_onboarding", "1", 8L, AS_OF)),
                List.of(), AS_OF);
        BusinessDashboardView view = assembler.assembleRole(
                RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.PLATFORM_PULSE, bundle, null, null, null);
        assertThat(view.metricCards()).anySatisfy(card -> {
            assertThat(card.label()).isEqualTo("驾校入驻·已启用");
            assertThat(card.label()).doesNotContain("异常状态");
            assertThat(card.value()).isEqualTo("8");
        });
    }

    // ------------------------------------------------------------------
    // SCHOOL-UX-02 & COACH-UX-03: Non-admin narrative sanitization
    // ------------------------------------------------------------------

    @Test
    void nonAdminAgentRunDetailSanitizesInternalGuardrailAndEnglishTokensWhileAdminKeepsRaw() throws Exception {
        BizAiAgentRunMapper runMapper = mock(BizAiAgentRunMapper.class);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        AiHistoryJsonCodec codec = new AiHistoryJsonCodec(objectMapper);
        TrajectoryRecorder trajectoryRecorder = mock(TrajectoryRecorder.class);
        AgentRunLifecycleService lifecycle = new AgentRunLifecycleService(
                runMapper, codec, new AgentRunTrajectoryWriter(trajectoryRecorder));
        AgentRunQueryService queryService = new AgentRunQueryService(
                runMapper, codec, lifecycle, new AgentObservabilityService(runMapper, codec));
        when(runMapper.selectList(any())).thenReturn(List.of());
        when(runMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        String rawDelivery = "[降级]本次运行提前结束（交付物事实约束）：交付物未通过事实约束（第4行的数字 2 不在服务端事实中），以下为降级输出。\n"
                + "## 运营概览\n"
                + "theoryPractice中于兰超subject=4, latestScore=70, passRate=0, wrongQuestionCount=41；"
                + "coachReviews中王建国reviewCount=1；coach_count=all, count=5；"
                + "预约状态BOOKED 8条、PENDING 6条、APPROVED 5条、REJECTED 2条。";
        String rawResultJson = """
                {
                  "resultState": "PARTIAL",
                  "summary": "待审核招生积压6人，练车预约BOOKED状态8条",
                  "delivery": %s,
                  "dashboard": {
                    "statusBadge": {
                      "level": "WARNING",
                      "label": "存在高优先运营预警",
                      "headline": "复核6名PENDING状态学员"
                    },
                    "plainActions": [
                      "复核6名PENDING状态学员的审核材料完整性",
                      "跟进BOOKED状态预约安排"
                    ],
                    "highlights": [
                      {
                        "title": "报名待审",
                        "level": "HIGH",
                        "levelLabel": "重点关注",
                        "reason": "PENDING状态积压6条",
                        "action": "处理PENDING状态报名"
                      }
                    ]
                  }
                }
                """.formatted(objectMapper.writeValueAsString(rawDelivery));

        BizAiAgentRun schoolRow = new BizAiAgentRun();
        schoolRow.setId(488L);
        schoolRow.setUserId(1L);
        schoolRow.setRoleCode("SCHOOL");
        schoolRow.setAgentType("SCHOOL_OPERATION");
        schoolRow.setStatus("DEGRADED");
        schoolRow.setDegraded(true);
        schoolRow.setSummary("待审核招生积压6人，练车预约BOOKED状态8条");
        schoolRow.setRequestJson("{\"analysisType\":\"OPERATIONS_PULSE\"}");
        schoolRow.setResultJson(rawResultJson);
        when(runMapper.selectOne(any())).thenReturn(schoolRow);

        SecurityUser school = new SecurityUser(1L, "school_001", "", "SCHOOL", 1L, true);
        AiAgentRunDetail detail = queryService.detail(school, 488L);

        assertThat(detail.delivery())
                .startsWith("## 运营概览")
                .doesNotContain("[降级]", "提示：", "本次运行提前结束", "交付物未通过事实约束", "theoryPractice",
                        "wrongQuestionCount", "latestScore", "passRate", "coachReviews", "reviewCount",
                        "coach_count", "BOOKED", "PENDING", "APPROVED", "REJECTED")
                .contains("理论练习记录", "错题数", "已预约", "待审核");
        assertThat(detail.summary()).doesNotContain("BOOKED").contains("已预约");

        // Provider outage fallback prefix must also be completely stripped for non-admin
        BizAiAgentRun studentRow = new BizAiAgentRun();
        studentRow.setId(490L);
        studentRow.setUserId(2L);
        studentRow.setRoleCode("STUDENT");
        studentRow.setAgentType("STUDENT_DRIVING");
        studentRow.setStatus("DEGRADED");
        studentRow.setDegraded(true);
        studentRow.setSummary("[降级]模型服务调用失败，已切换降级汇总输出");
        studentRow.setRequestJson("{\"subject\":1}");
        studentRow.setResultJson("{\"delivery\":" + objectMapper.writeValueAsString(
                "[降级]模型服务调用失败，已切换降级汇总输出\n\n## 学情诊断与现状定位\n当前平均分84分。") + "}");
        when(runMapper.selectOne(any())).thenReturn(studentRow);
        SecurityUser student = new SecurityUser(2L, "student_002", "", "STUDENT", 1L, true);
        AiAgentRunDetail studentDetail = queryService.detail(student, 490L);
        assertThat(studentDetail.delivery())
                .startsWith("## 学情诊断与现状定位")
                .doesNotContain("[降级]", "模型服务调用失败", "降级汇总输出", "提示：");
        assertThat(studentDetail.summary()).doesNotContain("[降级]", "模型服务调用失败").isNotBlank();
        assertThat(com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper.labelOf("RAG_UNAVAILABLE"))
                .isEqualTo("知识库暂不可用");
        assertThat(detail.result().path("resultState").asText()).isEqualTo("PARTIAL");
        assertThat(detail.result().path("dashboard").path("statusBadge").path("level").asText()).isEqualTo("WARNING");
        assertThat(detail.result().path("dashboard").path("statusBadge").path("headline").asText())
                .doesNotContain("PENDING").contains("待审核");
        assertThat(detail.result().path("dashboard").path("plainActions").get(0).asText())
                .doesNotContain("PENDING").contains("待审核");

        // ADMIN retains raw diagnostic wording
        BizAiAgentRun adminRow = new BizAiAgentRun();
        adminRow.setId(489L);
        adminRow.setUserId(999L);
        adminRow.setRoleCode("ADMIN");
        adminRow.setAgentType("ADMIN_GOVERNANCE");
        adminRow.setStatus("DEGRADED");
        adminRow.setDegraded(true);
        adminRow.setSummary("管理员摘要");
        adminRow.setRequestJson("{\"analysisType\":\"PLATFORM_PULSE\"}");
        adminRow.setResultJson(rawResultJson);
        when(runMapper.selectOne(any())).thenReturn(adminRow);

        SecurityUser admin = new SecurityUser(999L, "admin", "", "ADMIN", null, true);
        AiAgentRunDetail adminDetail = queryService.detail(admin, 489L);
        assertThat(adminDetail.delivery()).contains("交付物未通过事实约束");
    }

    // ------------------------------------------------------------------
    // DEF-16: CoachStudentVO.username & formatted appointmentTime (no 'T')
    // ------------------------------------------------------------------

    @Test
    void def16CoachStudentListIncludesUsernameAndFormatsAppointmentTimeWithoutIsoT() {
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);

        SysCoach coach = new SysCoach();
        coach.setId(2L);
        coach.setUserId(102L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SysStudent st = new SysStudent();
        st.setId(21L);
        st.setUserId(521L);
        st.setCoachId(2L);
        st.setLearningStage(2);
        when(studentMapper.selectList(any())).thenReturn(List.of(st));

        SysUser usr = new SysUser();
        usr.setId(521L);
        usr.setUsername("student_521");
        usr.setNickname("金萱");
        usr.setPhone("15339362341");
        usr.setEmail("student521@jiakao.com");
        when(userMapper.selectList(any())).thenReturn(List.of(usr));

        BizAppointment appt = new BizAppointment();
        appt.setId(10L);
        appt.setStudentId(21L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2026, 5, 25, 13, 0));
        appt.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(appt));
        when(trainingMapper.selectList(any())).thenReturn(List.of());

        CoachStudentService service = new CoachStudentService(
                coachMapper, studentMapper, userMapper, appointmentMapper, trainingMapper);
        SecurityUser coachUser = new SecurityUser(102L, "coach_102", "", "COACH", 1L, true);
        List<CoachStudentVO> result = service.listMyStudents(coachUser);

        assertThat(result).singleElement().satisfies(vo -> {
            assertThat(vo.getUsername()).isEqualTo("student_521");
            assertThat(vo.getNickname()).isEqualTo("金萱");
            assertThat(vo.getRecentAppointments()).singleElement().satisfies(a -> {
                assertThat(a.getAppointmentTime()).isEqualTo("2026-05-25 13:00");
                assertThat(a.getAppointmentTime()).doesNotContain("T");
            });
        });
    }

    // ------------------------------------------------------------------
    // ADMIN-UX-04: QuestionController chapter & keyword filtering
    // ------------------------------------------------------------------

    @Test
    void adminUx04QuestionsPageAcceptsChapterAndKeywordFilters() throws Exception {
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);
        when(questionMapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10));
        QuestionController controller = new QuestionController(questionMapper, mock(QuestionQueryService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/questions")
                        .param("current", "1")
                        .param("size", "10")
                        .param("subject", "1")
                        .param("chapter", "安全行车")
                        .param("keyword", "学校"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(questionMapper).selectPage(any(), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("subject", "chapter", "title");
    }

    // ------------------------------------------------------------------
    // COACH-UX-02: ExamRegistrationController server-side status & keyword filter
    // ------------------------------------------------------------------

    @Test
    void coachUx02ExamRegistrationsSupportsServerSideStatusAndKeywordWithinCoachScope() throws Exception {
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BizExamVenueMapper venueMapper = mock(BizExamVenueMapper.class);
        UserDisplayService userDisplayService = new UserDisplayService(studentMapper, coachMapper, userMapper, venueMapper);

        SysCoach coach = new SysCoach();
        coach.setId(2L);
        coach.setUserId(102L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SysStudent s1 = new SysStudent();
        s1.setId(21L);
        s1.setUserId(521L);
        s1.setCoachId(2L);
        SysStudent s2 = new SysStudent();
        s2.setId(63L);
        s2.setUserId(563L);
        s2.setCoachId(2L);
        when(studentMapper.selectList(any())).thenReturn(List.of(s1, s2));

        SysUser u1 = new SysUser();
        u1.setId(521L);
        u1.setUsername("student_521");
        u1.setNickname("金萱");
        when(userMapper.selectList(any())).thenReturn(List.of(u1));

        Page<BizExamRegistration> page = new Page<>(1, 10);
        page.setRecords(List.of());
        when(regMapper.selectPage(any(), any())).thenReturn(page);

        SecurityUser coachUser = new SecurityUser(102L, "coach_102", "", "COACH", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(coachUser, null, coachUser.getAuthorities()));

        ExamRegistrationController controller = new ExamRegistrationController(
                regMapper, studentMapper, coachMapper, userDisplayService, mock(ExamRegistrationCommandService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/exam-registrations")
                        .param("current", "1")
                        .param("size", "10")
                        .param("status", "PASSED")
                        .param("keyword", "金萱"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(regMapper).selectPage(any(), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("student_id", "status");
    }

    // ------------------------------------------------------------------
    // STUDENT-UX-01: WrongBookController subject filter
    // ------------------------------------------------------------------

    @Test
    void studentUx01WrongBookPageFiltersBySubjectAndRejectsInvalidSubject() throws Exception {
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);

        SecurityUser student = new SecurityUser(521L, "student_521", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        BizWrongBook wb1 = new BizWrongBook();
        wb1.setId(1L);
        wb1.setUserId(521L);
        wb1.setQuestionId(101L);
        BizWrongBook wb2 = new BizWrongBook();
        wb2.setId(2L);
        wb2.setUserId(521L);
        wb2.setQuestionId(401L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wb1, wb2));

        BizQuestion q4 = new BizQuestion();
        q4.setId(401L);
        q4.setSubject(4);
        q4.setTitle("科目四文明驾驶");
        when(questionMapper.selectList(any())).thenReturn(List.of(q4));

        Page<BizWrongBook> filteredPage = new Page<>(1, 10, 1);
        filteredPage.setRecords(List.of(wb2));
        when(wrongBookMapper.selectPage(any(), any())).thenReturn(filteredPage);

        WrongBookController controller = new WrongBookController(wrongBookMapper, questionMapper);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/wrong-book")
                        .param("current", "1")
                        .param("size", "10")
                        .param("subject", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].question.subject").value(4));

        assertThatThrownBy(() -> controller.page(1, 10, 2))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("subject");
    }
}
