package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolDefinitions;
import com.jiakao.ydt.agent.graph.tool.GraphToolPermissionGate;
import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.role.tool.RoleToolCatalog;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GraphToolPermissionGateTest {

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();
    private final DrivingAgentTool profileTool = mock(DrivingAgentTool.class);
    private final DrivingAgentTool knowledgeTool = mock(DrivingAgentTool.class);
    private final RoleAgentTool coachReadiness = mock(RoleAgentTool.class);

    private DrivingAgentToolRegistry drivingTools;
    private RoleAgentToolRegistry roleTools;
    private GraphToolDefinitions definitions;
    private GraphToolPermissionGate gate;

    @BeforeEach
    void setUp() {
        when(profileTool.name()).thenReturn(StudentProfileTool.NAME);
        when(knowledgeTool.name()).thenReturn(DrivingKnowledgeTool.NAME);
        when(coachReadiness.name()).thenReturn("COACH_READINESS");
        when(coachReadiness.owner()).thenReturn(RoleAgentType.COACH_TEACHING);

        drivingTools = new DrivingAgentToolRegistry(List.of(profileTool, knowledgeTool));
        roleTools = new RoleAgentToolRegistry(List.of(coachReadiness));
        definitions = new GraphToolDefinitions(drivingTools, roleTools);
        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        gate = new GraphToolPermissionGate(definitions, roleTools, objectMapper);
    }

    @Test
    void definitionsExposeSchemasAndCanonicalAnalysisMappings() {
        assertThat(definitions.supports(StudentProfileTool.NAME)).isTrue();
        assertThat(definitions.supports("COACH_READINESS")).isTrue();
        assertThat(definitions.supports("MISSING")).isFalse();

        ToolDefinition studentDef = definitions.requireDefinition(StudentProfileTool.NAME);
        assertThat(studentDef.inputSchema()).contains("\"additionalProperties\":false");

        ToolDefinition roleDef = definitions.requireDefinition("COACH_READINESS");
        assertThat(roleDef.inputSchema()).contains("\"additionalProperties\":true");

        assertThat(GraphToolDefinitions.requiredScope(StudentProfileTool.NAME))
                .isEqualTo(GraphToolScope.STUDENT_DRIVING);
        assertThat(GraphToolDefinitions.requiredScope(DrivingKnowledgeTool.NAME)).isNull();
        for (String roleToolName : RoleToolCatalog.names()) {
            assertThat(GraphToolDefinitions.requiredScope(roleToolName)).isNotNull();
            assertThat(GraphToolDefinitions.canonicalAnalysisType(roleToolName)).isNotNull();
        }
        assertThat(GraphToolDefinitions.canonicalAnalysisType("COACH_READINESS"))
                .isEqualTo(RoleAgentAnalysisType.EXAM_READINESS);
        assertThatThrownBy(() -> GraphToolDefinitions.canonicalAnalysisType(DrivingKnowledgeTool.NAME))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void gateEnforcesWhitelistScopeOwnershipAndInputRules() {
        GraphToolCallbackFactory.GraphToolContext studentCtx = GraphToolCallbackFactory.GraphToolContext.of(
                "student_driving_graph", "STUDENT", null,
                resolver.resolve(new SecurityUser(42L, "student", "", "STUDENT", null, true)),
                Set.of(StudentProfileTool.NAME, DrivingKnowledgeTool.NAME));

        // Gate 1: missing from whitelist
        assertThatThrownBy(() -> gate.authorizeInvocation(studentCtx, "COACH_READINESS", "{}"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("角色卡未声明");

        // Gate 2: cross-role scope check runs before registration check
        GraphToolCallbackFactory.GraphToolContext coachWithStudentTool = GraphToolCallbackFactory.GraphToolContext.of(
                "coach_teaching_graph", "COACH",
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围"),
                null, Set.of("MOCK_EXAM_STATS"));
        assertThatThrownBy(() -> gate.authorizeInvocation(coachWithStudentTool, "MOCK_EXAM_STATS", "{}"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("身份范围");

        // Gate 3: declared and in scope, but unregistered -> BusinessException
        GraphToolCallbackFactory.GraphToolContext studentWithUnregistered = GraphToolCallbackFactory.GraphToolContext.of(
                "student_driving_graph", "STUDENT", null,
                resolver.resolve(new SecurityUser(42L, "student", "", "STUDENT", null, true)),
                Set.of("MOCK_EXAM_STATS"));
        assertThatThrownBy(() -> gate.authorizeInvocation(studentWithUnregistered, "MOCK_EXAM_STATS", "{}"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未注册");

        // Gate 4: client-controlled input rejected
        assertThatThrownBy(() -> gate.authorizeInvocation(studentCtx, StudentProfileTool.NAME, "{\"studentId\":1}"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("客户端可控字段");
        assertThatThrownBy(() -> gate.authorizeInvocation(studentCtx, StudentProfileTool.NAME, "not-json"))
                .isInstanceOf(SecurityException.class);

        // Valid invocation passes Gates 1-4
        GraphToolPermissionGate.AuthorizedToolCall ok =
                gate.authorizeInvocation(studentCtx, StudentProfileTool.NAME, "{}");
        assertThat(ok.skippedWithoutServerSubject()).isFalse();
        assertThat(ok.tool().drivingTool()).isSameAs(profileTool);
        assertThat(ok.inputs()).isEmpty();
    }

    @Test
    void gateFourPointFiveSkipsRoleKnowledgeCallWithoutServerSubject() {
        GraphToolCallbackFactory.GraphToolContext roleWithoutSubject = GraphToolCallbackFactory.GraphToolContext.of(
                "coach_teaching_graph", "COACH",
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围"),
                null, Set.of(DrivingKnowledgeTool.NAME));

        GraphToolPermissionGate.AuthorizedToolCall skipped =
                gate.authorizeInvocation(roleWithoutSubject, DrivingKnowledgeTool.NAME, "{}");
        assertThat(skipped.skippedWithoutServerSubject()).isTrue();
        assertThat(skipped.skipMessage()).contains("题库检索不可用");

        GraphToolCallbackFactory.GraphToolContext roleWithSubject = GraphToolCallbackFactory.GraphToolContext.of(
                "coach_teaching_graph", "COACH",
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围"),
                null, Set.of(DrivingKnowledgeTool.NAME), null, 1, "交通标志");
        GraphToolPermissionGate.AuthorizedToolCall allowed =
                gate.authorizeInvocation(roleWithSubject, DrivingKnowledgeTool.NAME, "{}");
        assertThat(allowed.skippedWithoutServerSubject()).isFalse();
        assertThat(allowed.tool().drivingTool()).isSameAs(knowledgeTool);
    }

    @Test
    void authorizeConstructionValidatesAllRequestedTools() {
        GraphToolCallbackFactory.GraphToolContext coachCtx = GraphToolCallbackFactory.GraphToolContext.of(
                "coach_teaching_graph", "COACH",
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围"),
                null, Set.of("COACH_READINESS", DrivingKnowledgeTool.NAME));

        assertThat(gate.authorizeConstruction(coachCtx, List.of(" COACH_READINESS ", DrivingKnowledgeTool.NAME)))
                .containsExactly("COACH_READINESS", DrivingKnowledgeTool.NAME);
    }
}
