package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 图链路四道门授权验收：同一 {@code scope + cardWhitelist} 的授权结果与任何
 * {@code analysisType} 无关——{@code executeForGraph} 根本没有该入参。
 *
 * <p>每个拒绝路径都断言原工具调用次数为 0：拒绝发生在下游工具被调用之前。</p>
 */
class GraphToolAuthorizationTest {

    private static final String COACH_GRAPH = "coach_teaching_graph";
    private static final String ADMIN_GRAPH = "admin_governance_graph";
    private static final String STUDENT_GRAPH = "student_driving_graph";

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();

    private final RoleAgentTool adminDataQuality = mock(RoleAgentTool.class);
    private final RoleAgentTool adminAiGovernance = mock(RoleAgentTool.class);
    private final RoleAgentTool adminFacts = mock(RoleAgentTool.class);
    private final DrivingAgentTool knowledgeSearch = mock(DrivingAgentTool.class);
    private final DrivingAgentTool profileTool = mock(DrivingAgentTool.class);

    private GraphToolCallbackFactory factory;

    @BeforeEach
    void registerTools() {
        when(adminDataQuality.name()).thenReturn("ADMIN_DATA_QUALITY");
        when(adminDataQuality.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        when(adminDataQuality.execute(any())).thenReturn(bundle(RoleAgentAnalysisType.DATA_QUALITY_REVIEW));
        when(adminAiGovernance.name()).thenReturn("ADMIN_AI_GOVERNANCE");
        when(adminAiGovernance.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        when(adminAiGovernance.execute(any())).thenReturn(bundle(RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW));
        when(adminFacts.name()).thenReturn("ADMIN_FACTS");
        when(adminFacts.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        when(adminFacts.execute(any())).thenReturn(bundle(RoleAgentAnalysisType.PLATFORM_PULSE));
        when(knowledgeSearch.name()).thenReturn(DrivingKnowledgeTool.NAME);
        when(knowledgeSearch.execute(any())).thenReturn(new DrivingKnowledgeTool.Result(List.of()));
        when(profileTool.name()).thenReturn(StudentProfileTool.NAME);
        factory = new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(knowledgeSearch, profileTool)),
                new RoleAgentToolRegistry(List.of(adminDataQuality, adminAiGovernance, adminFacts)),
                objectMapper());
    }

    @Test
    void adminCanCallDataQualityAndAiGovernanceBecauseAuthorizationDoesNotReadAnalysisType() {
        assertThat(factory.executeForGraph("ADMIN_DATA_QUALITY", adminScope(), Set.of("ADMIN_DATA_QUALITY")))
                .isNotNull();
        assertThat(factory.executeForGraph("ADMIN_AI_GOVERNANCE", adminScope(), Set.of("ADMIN_AI_GOVERNANCE")))
                .isNotNull();
        assertThat(factory.executeForGraph(adminContext(Set.of("ADMIN_DATA_QUALITY")),
                "ADMIN_DATA_QUALITY")).isNotNull();
        assertThat(factory.executeForGraph(adminContext(Set.of("ADMIN_AI_GOVERNANCE")),
                "ADMIN_AI_GOVERNANCE")).isNotNull();

        verify(adminDataQuality, times(2)).execute(any());
        verify(adminAiGovernance, times(2)).execute(any());
    }

    @Test
    void coachCanCallThePublicKnowledgeEvidenceTool() {
        List<ToolCallback> callbacks = factory.callbacks(
                coachContext(Set.of(DrivingKnowledgeTool.NAME)), List.of(DrivingKnowledgeTool.NAME));

        assertThat(callbacks).hasSize(1);
        // 裁定 P46：角色图没有服务端科目时，授权仍然通过，但结果是诚实的"证据不可用"，
        // 而不是让 DrivingKnowledgeTool 抛出运行致命异常。
        assertThat(factory.executeForGraph(DrivingKnowledgeTool.NAME, coachScope(),
                Set.of(DrivingKnowledgeTool.NAME)))
                .as("角色图没有服务端科目")
                .contains("题库检索不可用");
        verify(knowledgeSearch, never()).execute(any());

        // 服务端给出科目时（正是 P43 学生通道的形状），公开题库工具照常被调用。
        assertThat(factory.executeForGraph(
                coachContextWithServerSubject(Set.of(DrivingKnowledgeTool.NAME)),
                DrivingKnowledgeTool.NAME))
                .isNotBlank();
        verify(knowledgeSearch).execute(any());
    }

    @Test
    void studentCallingAdminFactsIsRejectedWithZeroInvocationsOfTheOriginalTool() {
        assertThatThrownBy(() -> factory.executeForGraph(studentContext(Set.of("ADMIN_FACTS")),
                "ADMIN_FACTS"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.executeForGraph("ADMIN_FACTS", studentScope(),
                Set.of("ADMIN_FACTS"))).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.callbacks(studentContext(Set.of("ADMIN_FACTS")),
                List.of("ADMIN_FACTS"))).isInstanceOf(SecurityException.class);

        verify(adminFacts, never()).execute(any());
    }

    @Test
    void studentFactToolsAllRequireTheStudentScopeAndNoWriteToolExists() {
        // 归属表的唯一来源是 requiredScope(...)：四个学生工具里，三个业务工具必须要求学生范围，
        // 公开题库证据不附加业务归属，但仍然要过其余三道门。
        assertThat(GraphToolCallbackFactory.requiredScope(StudentProfileTool.NAME))
                .isEqualTo(GraphToolScope.STUDENT_DRIVING);
        assertThat(GraphToolCallbackFactory.requiredScope("WRONG_BOOK"))
                .isEqualTo(GraphToolScope.STUDENT_DRIVING);
        assertThat(GraphToolCallbackFactory.requiredScope("MOCK_EXAM_STATS"))
                .isEqualTo(GraphToolScope.STUDENT_DRIVING);
        assertThat(GraphToolCallbackFactory.requiredScope(DrivingKnowledgeTool.NAME)).isNull();
        assertThat(GraphToolCallbackFactory.requiredScope("ADMIN_FACTS"))
                .isEqualTo(GraphToolScope.ADMIN_GOVERNANCE);

        // 写操作类工具名不会被授权：它不在任何注册表里，因此门 2 的“未注册”分支确定性拒绝。
        assertThatThrownBy(() -> factory.executeForGraph("NOTIFY_STUDENT", studentScope(),
                Set.of("NOTIFY_STUDENT")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未注册");

        assertThat(factory.supports(StudentProfileTool.NAME)).isTrue();
        assertThat(factory.supports("ADMIN_FACTS")).isTrue();

        // 未注册的学生工具名即使出现在角色卡里，也会在调用前被拒。
        assertThatThrownBy(() -> factory.executeForGraph("MOCK_EXAM_STATS", studentScope(),
                Set.of("MOCK_EXAM_STATS")))
                .isInstanceOf(BusinessException.class);

        verify(adminFacts, never()).execute(any());
        verify(profileTool, never()).execute(any());
    }

    @Test
    void aCardDeclaringAWriteToolIsRejectedAtStartupByTheConfigurationValidator() {
        // Minor 2：工厂不再自带“写操作工具名”拒绝表，卡片声明写工具必须由别处确定性拒绝。
        // 实际机制就是启动期 validator：它要求每张卡的每个工具名都已注册（§5.2 fail-fast），
        // 而写操作工具名在两张注册表里都不存在，因此坏 YAML 会让应用启动失败。
        AgentGraphDefinition definition = new AgentGraphDefinition(
                "student_driving_graph", "STUDENT", "STUDENT_DRIVING",
                new AgentGraphDefinition.Supervisor("supervisor", "路由", "选择下一个专家",
                        List.of("writer_expert", "FINISH")),
                List.of(new AgentGraphDefinition.Expert("writer_expert", "写操作专家",
                        "只输出 Markdown", "writer_digest", List.of("NOTIFY_STUDENT"), false),
                        new AgentGraphDefinition.Expert("author", "作者",
                                "只输出 Markdown", "student_study_plan", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60000));
        AgentGraphConfigurationValidator validator = new AgentGraphConfigurationValidator(
                new DrivingAgentToolRegistry(List.of(knowledgeSearch, profileTool)).names(),
                new RoleAgentToolRegistry(List.of(adminFacts)).names(),
                Map.of("STUDENT_DRIVING", true));

        assertThatThrownBy(() -> validator.validate(List.of(definition)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("引用未注册工具: NOTIFY_STUDENT");

        // 工厂侧对同一张卡的运行期结论也必须一致：声明过也拿不到任何回调（未注册）。
        assertThatThrownBy(() -> factory.callbacks(studentContext(Set.of("NOTIFY_STUDENT")),
                List.of("NOTIFY_STUDENT")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未注册");
    }

    @Test
    void executeForGraphHasNoAnalysisTypeParameterSoAnalysisTypeCannotChangeTheResult() {
        assertThat(Arrays.stream(GraphToolCallbackFactory.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("executeForGraph"))
                .flatMap(method -> Arrays.stream(method.getParameterTypes()))
                .toList())
                .doesNotContain(RoleAgentAnalysisType.class);
        assertThat(Arrays.stream(GraphToolCallbackFactory.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("callbacks"))
                .flatMap(method -> Arrays.stream(method.getParameterTypes()))
                .toList())
                .doesNotContain(RoleAgentAnalysisType.class);

        // 同一 scope + cardWhitelist 两次独立调用都授权同一工具；工具上下文里的 analysisType
        // 由服务端按工具名查表，与调用方传入的任何分析类型无关。
        Set<String> whitelist = Set.of("ADMIN_AI_GOVERNANCE");
        assertThat(factory.executeForGraph("ADMIN_AI_GOVERNANCE", adminScope(), whitelist)).isNotNull();
        assertThat(factory.executeForGraph("ADMIN_AI_GOVERNANCE", adminScope(), whitelist)).isNotNull();
        verify(adminAiGovernance, times(2)).execute(any());
    }

    @Test
    void registriesExposeImmutableNamesAndRejectUnknownRequire() {
        DrivingAgentToolRegistry driving = new DrivingAgentToolRegistry(List.of(knowledgeSearch));
        RoleAgentToolRegistry role = new RoleAgentToolRegistry(List.of(adminFacts));

        assertThat(driving.names()).containsExactly(DrivingKnowledgeTool.NAME);
        assertThat(role.names()).containsExactly("ADMIN_FACTS");
        assertThat(driving.require(DrivingKnowledgeTool.NAME).name()).isEqualTo(DrivingKnowledgeTool.NAME);
        assertThat(role.require("ADMIN_FACTS").name()).isEqualTo("ADMIN_FACTS");
        assertThatThrownBy(() -> driving.require("NOPE")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> role.require("NOPE")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> driving.require(null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> role.require(null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> driving.names().add("X")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> role.names().add("X")).isInstanceOf(UnsupportedOperationException.class);
    }

    private GraphToolCallbackFactory.GraphToolContext adminContext(Set<String> cardTools) {
        return GraphToolCallbackFactory.GraphToolContext.of(
                ADMIN_GRAPH, "ADMIN", adminScope(), null, cardTools);
    }

    private GraphToolCallbackFactory.GraphToolContext coachContext(Set<String> cardTools) {
        return GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, cardTools);
    }

    /** 带<strong>服务端</strong>知识科目的角色上下文（P43 通道形状；生产目前只对学生图写入）。 */
    private GraphToolCallbackFactory.GraphToolContext coachContextWithServerSubject(Set<String> cardTools) {
        return GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, cardTools, null, 1, "交通标志");
    }

    private GraphToolCallbackFactory.GraphToolContext studentContext(Set<String> cardTools) {
        return GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                studentScope(), cardTools);
    }

    private static AgentScope adminScope() {
        return new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
    }

    private static AgentScope coachScope() {
        return new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");
    }

    private StudentAgentScopeResolver.StudentScope studentScope() {
        return resolver.resolve(new SecurityUser(42L, "student", "", "STUDENT", null, true));
    }

    /** 与线上自动配置的 ObjectMapper 对齐：工具事实里带 LocalDateTime 字段。 */
    private static ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private static RoleAgentFactBundle bundle(RoleAgentAnalysisType type) {
        return new RoleAgentFactBundle(type, List.of(), List.of(), List.of(), List.of(), LocalDateTime.now());
    }
}
