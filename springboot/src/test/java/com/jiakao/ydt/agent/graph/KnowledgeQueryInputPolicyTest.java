package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 7 对 Task 6 遗留项 3 的<strong>显式决定与锁定</strong>：图链路对工具参数字段的策略
 * 与旧 {@code RoleAgentExecutor} 链路完全一致，<em>不</em>为知识检索专家开口子。
 *
 * <p>决定：保持 {@code RoleAgentToolRegistry.validateInputNames} 是唯一权威，四张图的
 * <strong>每一个</strong>工具（含 {@code KNOWLEDGE_SEARCH}）都继续拒绝 {@code query} 与
 * {@code subject}。理由：</p>
 * <ol>
 *   <li>共享策略是安全边界的一部分，“为某一个工具放宽”必须是一次显式、集中的策略变更，
 *       而不是图链路自己悄悄绕过（那会让门 4 的语义随调用方漂移）；</li>
 *   <li>{@code KNOWLEDGE_SEARCH} 的参数只能来自模型，而模型提出的检索词属于用户可控文本；
 *       在知识检索专家真正需要它之前，让检索词由服务端构造更安全；</li>
 *   <li>当前 {@code DrivingKnowledgeTool} 还需要一个库内没有的 {@code subject}（1/4），
 *       这个值必须由服务端按图/科目确定，绝不能由模型指定（避免跨科目取材）。</li>
 * </ol>
 *
 * <p>本测试同时锁定“拒绝发生在原工具被调用之前”（调用次数为 0），并把
 * {@code KNOWLEDGE_SEARCH} 从“任何身份都可访问”这一条与“可带 query”区分开：
 * 它可以被授权、可以被调用，但参数仍是空对象。</p>
 */
class KnowledgeQueryInputPolicyTest {

    private static final String STUDENT_GRAPH = "student_driving_graph";
    private static final String COACH_GRAPH = "coach_teaching_graph";

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();
    private final DrivingAgentTool knowledgeSearch = mock(DrivingAgentTool.class);

    private GraphToolCallbackFactory factory() {
        when(knowledgeSearch.name()).thenReturn(DrivingKnowledgeTool.NAME);
        when(knowledgeSearch.execute(any()))
                .thenReturn(new DrivingKnowledgeTool.Result(List.of()));
        return new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(knowledgeSearch)),
                new RoleAgentToolRegistry(List.of()),
                new ObjectMapper());
    }

    @Test
    void studentGraphKnowledgeSearchStillRejectsAModelSuppliedQueryBeforeTheToolRuns() {
        GraphToolCallbackFactory factory = factory();
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null, studentScope(),
                Set.of(DrivingKnowledgeTool.NAME));

        assertThatThrownBy(() -> factory.executeForGraph(context, DrivingKnowledgeTool.NAME,
                "{\"query\":\"科目一易错点\"}"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("客户端可控字段");

        verify(knowledgeSearch, never()).execute(any());
    }

    @Test
    void coachGraphKnowledgeSearchAlsoRejectsQueryAndSubject() {
        GraphToolCallbackFactory factory = factory();
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, Set.of(DrivingKnowledgeTool.NAME));

        assertThatThrownBy(() -> factory.executeForGraph(context, DrivingKnowledgeTool.NAME, "{\"query\":\"x\"}"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.executeForGraph(context, DrivingKnowledgeTool.NAME, "{\"subject\":1}"))
                .isInstanceOf(SecurityException.class);

        verify(knowledgeSearch, never()).execute(any());
    }

    @Test
    void thePublicKnowledgeToolRemainsCallableWithAnEmptyArgumentObject() {
        GraphToolCallbackFactory factory = factory();
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null, studentScope(),
                Set.of(DrivingKnowledgeTool.NAME));

        reset(knowledgeSearch);
        when(knowledgeSearch.name()).thenReturn(DrivingKnowledgeTool.NAME);
        when(knowledgeSearch.execute(any())).thenReturn(new DrivingKnowledgeTool.Result(List.of()));

        Object result = factory.executeForGraph(context, DrivingKnowledgeTool.NAME, "{}");

        assertThat(result).isInstanceOf(String.class);
        assertThat((String) result).isNotBlank();
        verify(knowledgeSearch, times(1)).execute(any());
    }

    /**
     * <strong>2026-09-19（学员角色真实运行 run 243/264 的硬失败）</strong>：门 4 对**任何**字段名
     * 都抛 {@code SecurityException}，而学生工具对外公布的 schema 却是
     * {@code additionalProperties: true}——等于在邀请模型递参数，递了就整条运行中止
     * （{@code 未识别的失败类型 SecurityException}）。
     *
     * <p>权限边界本身没错（既有的拒绝用例继续有效），错的是<strong>公布的契约与执行的契约不一致</strong>：
     * 学生工具的参数只能来自服务端（{@code studentRequest(context)}），模型递什么都不影响取材，
     * 因此 schema 应当明确声明"不要参数"，而不是"参数随便给"。</p>
     */
    @Test
    void studentToolsAdvertiseAnEmptyParameterObjectBecauseModelArgumentsAreIgnored() {
        GraphToolCallbackFactory factory = factory();
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null, studentScope(),
                Set.of(DrivingKnowledgeTool.NAME));

        String schema = factory.requireDefinition(DrivingKnowledgeTool.NAME).inputSchema();

        assertThat(schema)
                .as("学生工具不得邀请模型提供参数：schema=%s", schema)
                .contains("\"additionalProperties\":false")
                .doesNotContain("\"additionalProperties\":true");
    }

    /**
     * 配对：角色工具**确实**接收模型参数（{@code inputSchemaCheck} 对角色上下文会返回解析后的
     * inputs），因此它们的宽松 schema 是正确契约，不能被一起收紧。
     */
    @Test
    void roleToolsKeepThePermissiveSchemaBecauseTheyReceiveModelArguments() {
        when(knowledgeSearch.name()).thenReturn(DrivingKnowledgeTool.NAME);
        GraphToolCallbackFactory withRoleTool = new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(knowledgeSearch)),
                roleRegistryWith("ADMIN_ONBOARDING"),
                new ObjectMapper());

        String schema = withRoleTool.requireDefinition("ADMIN_ONBOARDING").inputSchema();

        assertThat(schema).contains("\"additionalProperties\":true");
    }

    private static RoleAgentToolRegistry roleRegistryWith(String toolName) {
        com.jiakao.ydt.agent.role.tool.RoleAgentTool tool =
                mock(com.jiakao.ydt.agent.role.tool.RoleAgentTool.class);
        when(tool.name()).thenReturn(toolName);
        when(tool.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        return new RoleAgentToolRegistry(List.of(tool));
    }

    private StudentAgentScopeResolver.StudentScope studentScope() {
        return resolver.resolve(new SecurityUser(42L, "student", "", "STUDENT", null, true));
    }

    private static AgentScope coachScope() {
        return new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");
    }
}
