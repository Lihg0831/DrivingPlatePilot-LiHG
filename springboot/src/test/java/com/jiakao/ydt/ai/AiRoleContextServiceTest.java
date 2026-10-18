package com.jiakao.ydt.ai;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiRoleContextServiceTest {

    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizTrainingMapper trainingMapper;
    private BizQuestionMapper questionMapper;
    private AiRoleContextService service;

    @BeforeEach
    void setUp() {
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        questionMapper = mock(BizQuestionMapper.class);
        service = new AiRoleContextService(
                studentMapper, schoolMapper, coachMapper, userMapper,
                appointmentMapper, trainingMapper, questionMapper);
    }

    @Test
    void studentCanAskTheAssistantForTheCurrentSchoolAndCoach() {
        SysStudent student = student(501L, 10L, 20L, 2);
        SysSchool school = school(10L, "安全驾校", "武汉市");
        SysCoach coach = coach(20L, 701L, 10L, "科目二和科目三");
        SysUser coachUser = user(701L, "李教练");
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(coachMapper.selectById(20L)).thenReturn(coach);
        when(userMapper.selectById(701L)).thenReturn(coachUser);

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(501L, "student", "", "STUDENT", 10L, true),
                "我的驾校是哪个驾校？我的教练是谁？");

        assertThat(context.privateDataAvailable()).isTrue();
        assertThat(context.content()).contains("当前学员所属驾校：安全驾校")
                .contains("当前学员所在城市：武汉市")
                .contains("当前绑定教练：李教练")
                .contains("当前学习阶段：第 2 阶段")
                .doesNotContain("701")
                .doesNotContain("10");
        verify(studentMapper).selectOne(any());
        verify(schoolMapper).selectById(10L);
    }

    @Test
    void studentWithoutEnrollmentGetsAnExplicitNoDataResult() {
        SysStudent student = student(501L, null, null, 1);
        when(studentMapper.selectOne(any())).thenReturn(student);

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(501L, "student", "", "STUDENT", null, true),
                "我的驾校是哪家？");

        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("当前学员尚未报名驾校")
                .contains("不得猜测或编造驾校名称");
        verify(schoolMapper, never()).selectById(any());
    }

    @Test
    void aMismatchedStudentRowCannotExposeAnotherStudentsSchool() {
        when(studentMapper.selectOne(any())).thenReturn(student(502L, 99L, null, 3));

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(501L, "student", "", "STUDENT", null, true),
                "我的驾校是哪家？");

        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("当前学员档案不存在或未完成关联")
                .doesNotContain("99");
        verify(schoolMapper, never()).selectById(any());
    }

    @Test
    void guestCannotReadPrivateSchoolData() {
        AiRoleContextService.RoleContext context = service.resolve(null, "我的驾校是哪家？");

        assertThat(context.roleCode()).isEqualTo("GUEST");
        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("游客没有可读取的私有业务档案")
                .doesNotContain("驾校名称");
        verify(studentMapper, never()).selectOne(any());
    }

    @Test
    void coachSchoolAndAdminReceiveDifferentBoundedScopes() {
        SysSchool school = school(10L, "安全驾校", "武汉市");
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(coachMapper.selectOne(any())).thenReturn(coach(20L, 701L, 10L, "科目三"));

        AiRoleContextService.RoleContext coachContext = service.resolve(
                new SecurityUser(701L, "coach", "", "COACH", 10L, true),
                "我的驾校和教学方向是什么？");
        AiRoleContextService.RoleContext schoolContext = service.resolve(
                new SecurityUser(801L, "school", "", "SCHOOL", 10L, true),
                "我的驾校信息是什么？");
        AiRoleContextService.RoleContext adminContext = service.resolve(
                new SecurityUser(1L, "admin", "", "ADMIN", null, true),
                "平台数据怎么样？");

        assertThat(coachContext.roleCode()).isEqualTo("COACH");
        assertThat(coachContext.content()).contains("当前驾校：安全驾校", "教学方向：科目三");
        assertThat(schoolContext.roleCode()).isEqualTo("SCHOOL");
        assertThat(schoolContext.content()).contains("当前驾校：安全驾校")
                .doesNotContain("手机号", "身份证");
        assertThat(adminContext.roleCode()).isEqualTo("ADMIN");
        assertThat(adminContext.privateDataAvailable()).isFalse();
        assertThat(adminContext.content()).contains("管理员默认不注入个人档案");
    }

    @Test
    void coachReceivesOnlyCurrentSchoolAggregates() {
        SysSchool school = school(10L, "安全驾校", "武汉市");
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(coachMapper.selectOne(any())).thenReturn(coach(20L, 701L, 10L, "科目二"));
        when(studentMapper.selectCount(any())).thenReturn(3L);
        when(appointmentMapper.selectCount(any())).thenReturn(2L);
        when(trainingMapper.selectCount(any())).thenReturn(8L);

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(701L, "coach", "", "COACH", 10L, true),
                "我的教学数据怎么样？");

        assertThat(context.content())
                .contains("负责学员数：3", "未来预约数：2", "历史培训次数：8")
                .doesNotContain("手机号", "身份证");
        verify(studentMapper).selectCount(any());
    }

    @Test
    void coachReceivesTheMostRecentTrainingSubjectWithinTheCurrentSchool() {
        SysSchool school = school(10L, "安全驾校", "武汉市");
        BizTraining latest = new BizTraining();
        latest.setSubjectType("科目三");
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(coachMapper.selectOne(any())).thenReturn(coach(20L, 701L, 10L, "科目二和科目三"));
        when(trainingMapper.selectList(any())).thenReturn(List.of(latest));

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(701L, "coach", "", "COACH", 10L, true),
                "我的教学数据怎么样？");

        assertThat(context.content()).contains("最近培训科目：科目三");
        ArgumentCaptor<LambdaQueryWrapper<BizTraining>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(trainingMapper).selectList(wrapperCaptor.capture());
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), "role-context-test"),
                BizTraining.class);
        LambdaQueryWrapper<BizTraining> wrapper = wrapperCaptor.getValue();
        assertThat(wrapper.getSqlSegment()).contains("coach_id", "school_id");
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains(20L, 10L);
    }

    @Test
    void studentProfileQueryFailureReturnsExplicitUnavailableContext() {
        when(studentMapper.selectOne(any())).thenThrow(new RuntimeException("database unavailable"));

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(501L, "student", "", "STUDENT", 10L, true),
                "我的驾校是哪家？");

        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("学员档案暂不可用", "不得猜测或编造");
    }

    @Test
    void coachProfileQueryFailureReturnsExplicitUnavailableContext() {
        when(coachMapper.selectOne(any())).thenThrow(new RuntimeException("database unavailable"));

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(701L, "coach", "", "COACH", 10L, true),
                "我的教学数据怎么样？");

        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("教练档案暂不可用", "不得猜测或编造");
    }

    @Test
    void schoolProfileQueryFailureReturnsExplicitUnavailableContext() {
        when(schoolMapper.selectById(10L)).thenThrow(new RuntimeException("database unavailable"));

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(801L, "school", "", "SCHOOL", 10L, true),
                "我的驾校信息是什么？");

        assertThat(context.privateDataAvailable()).isFalse();
        assertThat(context.content()).contains("驾校档案暂不可用", "不得猜测或编造");
    }

    @Test
    void adminReceivesCountsButNoPersonalRows() {
        when(userMapper.selectCount(any())).thenReturn(100L);
        when(schoolMapper.selectCount(any())).thenReturn(5L);
        when(coachMapper.selectCount(any())).thenReturn(20L);
        when(studentMapper.selectCount(any())).thenReturn(80L);
        when(questionMapper.selectCount(any())).thenReturn(1200L);
        when(appointmentMapper.selectCount(any())).thenReturn(300L);
        when(trainingMapper.selectCount(any())).thenReturn(500L);

        AiRoleContextService.RoleContext context = service.resolve(
                new SecurityUser(1L, "admin", "", "ADMIN", null, true),
                "平台运营数据怎么样？");

        assertThat(context.content())
                .contains("平台用户数：100", "题库题目数：1200")
                .doesNotContain("密码", "Token", "手机号");
    }

    /**
     * M5：学生显示名的读取失败只记<strong>结构化告警</strong>，绝不把 throwable 记进日志。
     *
     * <p>mapper 异常可能把 SQL/JDBC 原文（含连接串与凭据）嵌进 message，而这条日志不在
     * {@code SensitiveDataLogbackFilter} 保护的 {@code com.alibaba.cloud.ai.graph} 前缀内，
     * 因此必须与图运行时自己的约定一致：只记异常类名。</p>
     */
    @Test
    void studentDisplayNameFailureIsLoggedWithoutTheThrowable() {
        when(userMapper.selectById(501L)).thenThrow(new IllegalStateException(
                "### Error querying database. Cause: java.sql.SQLException: "
                        + "jdbc:mysql://db/app?password=SuperSecret123 13800138000"));

        Logger logger = (Logger) LoggerFactory.getLogger(AiRoleContextService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        String displayName;
        try {
            displayName = service.studentDisplayName(
                    new SecurityUser(501L, "student", "", "STUDENT", 10L, true));
        }
        finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertThat(displayName)
                .as("显示名缺失只影响报告措辞，绝不让整个档案读取失败")
                .isEmpty();
        assertThat(appender.list).as("失败必须留下恰好一条告警").hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("ai_role_context", "field=student_display_name", "outcome=failed",
                        "errorType=IllegalStateException")
                .doesNotContain("13800138000", "SuperSecret123", "jdbc:", "password=");
        assertThat(event.getThrowableProxy())
                .as("原始异常绝不进日志：它可能携带 SQL/JDBC 文本")
                .isNull();
    }

    private SysStudent student(Long userId, Long schoolId, Long coachId, Integer stage) {
        SysStudent value = new SysStudent();
        value.setUserId(userId);
        value.setSchoolId(schoolId);
        value.setCoachId(coachId);
        value.setLearningStage(stage);
        return value;
    }

    private SysSchool school(Long id, String name, String city) {
        SysSchool value = new SysSchool();
        value.setId(id);
        value.setName(name);
        value.setCity(city);
        value.setStatus(1);
        return value;
    }

    private SysCoach coach(Long id, Long userId, Long schoolId, String specialty) {
        SysCoach value = new SysCoach();
        value.setId(id);
        value.setUserId(userId);
        value.setSchoolId(schoolId);
        value.setSpecialty(specialty);
        return value;
    }

    private SysUser user(Long id, String nickname) {
        SysUser value = new SysUser();
        value.setId(id);
        value.setNickname(nickname);
        value.setUsername("coach");
        return value;
    }
}
