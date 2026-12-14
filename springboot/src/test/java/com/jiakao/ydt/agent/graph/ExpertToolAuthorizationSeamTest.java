package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.role.tool.RoleToolCatalog;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 关键回归：把<strong>真实的</strong> {@link GraphToolCallbackFactory} 接进
 * {@link AgentGraphBuilder} 的专家建图路径，证明
 *
 * <ol>
 *   <li>生产 YAML 里每个声明了工具的专家都能正常建图并拿到与声明数量一致的回调
 *       （门 1 不会因为运行级上下文的白名单为空而误拒）；</li>
 *   <li>未被该卡片声明的工具仍然被拒，且原工具调用次数为 0。</li>
 * </ol>
 *
 * <p>这里正是上一版缺陷的类别：注册表用 {@code cardWhitelist = null} 建运行级上下文，
 * 归一化成空集后，门 1 会把每个带工具的专家都拒掉——只有注入真实工厂的测试才看得见。
 * 未注入工厂的上下文（{@code GraphTestContext}/最小切片）走的是不授权分支，因此之前全绿。</p>
 */
class ExpertToolAuthorizationSeamTest {

    private static final String GRAPH_YAML = "agent-graphs.yml";
    private static final String COACH_READINESS = RoleToolCatalog.require("COACH_READINESS").name();

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();

    private final DrivingAgentTool profileTool = mock(DrivingAgentTool.class);
    private final DrivingAgentTool wrongBookTool = mock(DrivingAgentTool.class);
    private final DrivingAgentTool mockExamTool = mock(DrivingAgentTool.class);
    private final DrivingAgentTool knowledgeTool = mock(DrivingAgentTool.class);
    private final RoleAgentTool coachReadiness = mock(RoleAgentTool.class);
    private final RoleAgentTool coachFacts = mock(RoleAgentTool.class);
    private final RoleAgentTool coachTheoryStats = mock(RoleAgentTool.class);
    private final RoleAgentTool coachTheoryWeakness = mock(RoleAgentTool.class);
    private final RoleAgentTool schoolCoachLoad = mock(RoleAgentTool.class);
    private final RoleAgentTool schoolFacts = mock(RoleAgentTool.class);
    private final RoleAgentTool schoolCoachReviews = mock(RoleAgentTool.class);
    private final RoleAgentTool schoolStudentTheory = mock(RoleAgentTool.class);
    private final RoleAgentTool schoolEnrollmentFunnel = mock(RoleAgentTool.class);
    private final RoleAgentTool adminFacts = mock(RoleAgentTool.class);
    private final RoleAgentTool adminOnboarding = mock(RoleAgentTool.class);
    private final RoleAgentTool adminEnrollment = mock(RoleAgentTool.class);
    private final RoleAgentTool adminDataQuality = mock(RoleAgentTool.class);
    private final RoleAgentTool adminAiGovernance = mock(RoleAgentTool.class);

    private final List<RoleAgentTool> roleTools = List.of(
            coachReadiness, coachFacts, coachTheoryStats, coachTheoryWeakness,
            schoolCoachLoad, schoolFacts, schoolCoachReviews, schoolStudentTheory, schoolEnrollmentFunnel,
            adminFacts, adminOnboarding, adminEnrollment, adminDataQuality, adminAiGovernance);

    @Test
    void everyProductionExpertThatDeclaresToolsBuildsWithTheRealFactory() throws Exception {
        GraphToolCallbackFactory factory = newFactory();
        int expertsWithTools = 0;

        for (AgentGraphDefinition definition : definitions()) {
            AgentGraphBuilder builder = new AgentGraphBuilder(definition, stubChatModel(),
                    new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode()))
                    .withGraphToolCallbackFactory(factory)
                    .withGraphToolContext(contextFor(definition));
            // 建图本身就会对每个带工具的专家过门 1..3；失败会在这里抛出。
            builder.build();

            for (AgentGraphDefinition.Expert expert : definition.experts()) {
                if (expert.finalAuthor() || expert.tools().isEmpty()) {
                    assertThat(builder.expertToolCallbacks(expert)).isEmpty();
                    continue;
                }
                expertsWithTools++;
                assertThat(builder.expertToolCallbacks(expert))
                        .as("专家 %s 的工具回调", expert.name())
                        .hasSize(expert.tools().size());
            }
        }

        // 生产 YAML 的 19 张卡里有 15 张声明了工具（学生 4 + 教练 4 + 驾校 4 + 管理员 3）。
        assertThat(expertsWithTools).isEqualTo(15);
        verifyAllToolsNeverInvoked();
    }

    @Test
    void aToolOutsideTheCardIdentityScopeIsRejectedByTheIdentityGateWithZeroInvocations() throws Exception {
        // 学生图里的卡片声明了教练工具 COACH_READINESS：它已注册、也在卡片白名单里，
        // 因此拒绝点是门 3（身份 Scope），不是门 1（白名单）。断言精确失败点 + 零调用。
        AgentGraphDefinition definition = definitions().stream()
                .filter(graph -> "student_driving_graph".equals(graph.graphId()))
                .findFirst()
                .orElseThrow();
        GraphToolCallbackFactory factory = newFactory();
        AgentGraphBuilder builder = new AgentGraphBuilder(definition, stubChatModel(),
                new AgentTrajectoryRecorder(definition.graphId(), definition.roleCode()))
                .withGraphToolCallbackFactory(factory)
                .withGraphToolContext(contextFor(definition));
        builder.build();

        AgentGraphDefinition.Expert declaredCard = definition.experts().stream()
                .filter(expert -> !expert.finalAuthor() && !expert.tools().isEmpty())
                .findFirst()
                .orElseThrow();
        AgentGraphDefinition.Expert cardClaimingACoachTool = new AgentGraphDefinition.Expert(
                declaredCard.name() + "_coach_tool",
                declaredCard.description(),
                declaredCard.systemPrompt(),
                declaredCard.outputKey(),
                List.of(COACH_READINESS),
                false);

        assertThatThrownBy(() -> builder.expertToolCallbacks(cardClaimingACoachTool))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("身份范围");
        verify(coachReadiness, never()).execute(any());
        verify(profileTool, never()).execute(any());
    }

    private List<AgentGraphDefinition> definitions() {
        return new AgentGraphConfigurationLoader(new ClassPathResource(GRAPH_YAML)).load();
    }

    private GraphToolCallbackFactory.GraphToolContext contextFor(AgentGraphDefinition definition) {
        if (StudentAgentScopeResolver.STUDENT_ROLE_CODE.equals(definition.roleCode())) {
            return GraphToolCallbackFactory.GraphToolContext.of(definition.graphId(), definition.roleCode(),
                    null, resolver.resolve(studentUser()), null);
        }
        return GraphToolCallbackFactory.GraphToolContext.of(definition.graphId(), definition.roleCode(),
                agentScope(definition.roleCode()), null, null);
    }

    private static AgentScope agentScope(String roleCode) {
        RoleAgentType type = RoleAgentType.forRole(roleCode);
        return switch (type) {
            case COACH_TEACHING -> new AgentScope(type, 11L, 31L, "本人名下且同校的报名学员");
            case SCHOOL_OPERATION -> new AgentScope(type, 21L, null, "本驾校教练与报名学员");
            case ADMIN_GOVERNANCE -> new AgentScope(type, null, null, "平台聚合数据（不含个人明细）");
        };
    }

    private GraphToolCallbackFactory newFactory() {
        when(profileTool.name()).thenReturn(StudentProfileTool.NAME);
        when(wrongBookTool.name()).thenReturn("WRONG_BOOK");
        when(mockExamTool.name()).thenReturn("MOCK_EXAM_STATS");
        when(knowledgeTool.name()).thenReturn("KNOWLEDGE_SEARCH");

        register(coachReadiness, COACH_READINESS, RoleAgentType.COACH_TEACHING);
        register(coachFacts, "COACH_FACTS", RoleAgentType.COACH_TEACHING);
        register(coachTheoryStats, "COACH_THEORY_STATS", RoleAgentType.COACH_TEACHING);
        register(coachTheoryWeakness, "COACH_THEORY_WEAKNESS", RoleAgentType.COACH_TEACHING);
        register(schoolCoachLoad, "SCHOOL_COACH_LOAD", RoleAgentType.SCHOOL_OPERATION);
        register(schoolFacts, "SCHOOL_FACTS", RoleAgentType.SCHOOL_OPERATION);
        register(schoolCoachReviews, "SCHOOL_COACH_REVIEWS", RoleAgentType.SCHOOL_OPERATION);
        register(schoolStudentTheory, "SCHOOL_STUDENT_THEORY", RoleAgentType.SCHOOL_OPERATION);
        register(schoolEnrollmentFunnel, "SCHOOL_ENROLLMENT_FUNNEL", RoleAgentType.SCHOOL_OPERATION);
        register(adminFacts, "ADMIN_FACTS", RoleAgentType.ADMIN_GOVERNANCE);
        register(adminOnboarding, "ADMIN_ONBOARDING", RoleAgentType.ADMIN_GOVERNANCE);
        register(adminEnrollment, "ADMIN_ENROLLMENT", RoleAgentType.ADMIN_GOVERNANCE);
        register(adminDataQuality, "ADMIN_DATA_QUALITY", RoleAgentType.ADMIN_GOVERNANCE);
        register(adminAiGovernance, "ADMIN_AI_GOVERNANCE", RoleAgentType.ADMIN_GOVERNANCE);

        return new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(profileTool, wrongBookTool, mockExamTool, knowledgeTool)),
                new RoleAgentToolRegistry(new ArrayList<>(roleTools)),
                new ObjectMapper().registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
    }

    private static void register(RoleAgentTool tool, String name, RoleAgentType owner) {
        when(tool.name()).thenReturn(name);
        when(tool.owner()).thenReturn(owner);
    }

    private void verifyAllToolsNeverInvoked() {
        verify(profileTool, never()).execute(any());
        verify(wrongBookTool, never()).execute(any());
        verify(mockExamTool, never()).execute(any());
        verify(knowledgeTool, never()).execute(any());
        roleTools.forEach(tool -> verify(tool, never()).execute(any()));
    }

    private static TracedChatModel stubChatModel() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.getDefaultOptions()).thenReturn(null);
        return new TracedChatModel(delegate, "qwen-plus-stub");
    }

    private static SecurityUser studentUser() {
        return new SecurityUser(42L, "student", "", "STUDENT", null, true);
    }
}
