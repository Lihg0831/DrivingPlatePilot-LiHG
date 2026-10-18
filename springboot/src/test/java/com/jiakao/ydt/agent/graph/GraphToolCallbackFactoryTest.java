package com.jiakao.ydt.agent.graph;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.CoachReadinessTool;
import com.jiakao.ydt.agent.role.tool.CoachTheoryWeaknessTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.time.LocalDateTime;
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
 * 图链路工具适配器合同：客户端不可越权、白名单与 Scope 双校验、原工具在拒绝路径上
 * 调用次数为 0、结果脱敏后才返回并写 tool 轨迹。
 */
class GraphToolCallbackFactoryTest {

    private static final String STUDENT_GRAPH = "student_driving_graph";
    private static final String COACH_GRAPH = "coach_teaching_graph";
    private static final String ADMIN_GRAPH = "admin_governance_graph";
    private static final Set<String> STUDENT_CARD_TOOLS = Set.of(
            StudentProfileTool.NAME, WrongBookTool.NAME, "MOCK_EXAM_STATS", DrivingKnowledgeTool.NAME);

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();
    private final DrivingAgentTool profileTool = mock(DrivingAgentTool.class);
    private final RoleAgentTool readinessTool = mock(RoleAgentTool.class);
    private final DrivingAgentTool knowledgeTool = mock(DrivingAgentTool.class);
    private GraphToolCallbackFactory factory;

    /**
     * 工具名必须在注册表构造<em>之前</em>打好桩：注册表构造期就要读 {@code name()} 建索引。
     */
    @BeforeEach
    void registerTools() {
        when(profileTool.name()).thenReturn(StudentProfileTool.NAME);
        when(readinessTool.name()).thenReturn(CoachReadinessTool.NAME);
        when(readinessTool.owner()).thenReturn(RoleAgentType.COACH_TEACHING);
        when(knowledgeTool.name()).thenReturn(DrivingKnowledgeTool.NAME);
        factory = new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(profileTool, knowledgeTool)),
                new RoleAgentToolRegistry(List.of(readinessTool)),
                objectMapper());
    }

    @Test
    void rejectsAToolMissingFromTheRoleCardWhitelistEvenIfGloballyRegistered() {
        // 门 1：工具在服务端注册表里存在，但没被这张卡片声明（学生卡只有 4 个学生工具）。
        // 走单工具入口，白名单固定在上下文里，因此失败点就是门 1 本身。
        assertThatThrownBy(() -> factory.call("{}", studentContext(), CoachReadinessTool.NAME))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("角色卡未声明");
        verify(readinessTool, never()).execute(any());
        verify(profileTool, never()).execute(any());
    }

    @Test
    void rejectsACrossRoleToolBeforeItCanExecute() {
        // 教练上下文里声明一个**学生链路**的工具：拒绝点必须是门 3（身份 Scope），
        // 因为学生工具不属于教练范围。断言精确类型 + 精确失败点。
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "ok"));
        GraphToolCallbackFactory.GraphToolContext coach = GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, List.of(StudentProfileTool.NAME));

        assertThatThrownBy(() -> factory.call("{}", coach, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("身份范围");
        assertThatThrownBy(() -> factory.callbacks(coach, List.of(StudentProfileTool.NAME)))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("身份范围");
        verify(profileTool, never()).execute(any());
    }

    @Test
    void rejectsAToolWhoseOwnerDisagreesWithItsRequiredScope() {
        // 门 2 的 graphOwnershipCheck 拒绝分支：该工具在卡片里声明过（门 1 通过）、
        // 身份范围也对（门 3 通过）、注册表里也有（门 2 查表通过），但注册实现的 owner()
        // 与 requiredScope(toolName) 不一致，因此必须在调用前被门 2 拒绝。
        //
        // 真实 RoleAgentToolRegistry 的构造期会强制 owner() == ownerOf(name)，所以这里按
        // RoleAgentExecutorTest 的既有做法 mock 注册表，直接构造这一矛盾（注册表是 final，
        // 但可被 mock）。
        RoleAgentTool mismatched = mock(RoleAgentTool.class);
        when(mismatched.name()).thenReturn(CoachReadinessTool.NAME);
        when(mismatched.owner()).thenReturn(RoleAgentType.SCHOOL_OPERATION);
        RoleAgentToolRegistry mockedRegistry = mock(RoleAgentToolRegistry.class);
        when(mockedRegistry.names()).thenReturn(Set.of(CoachReadinessTool.NAME));
        when(mockedRegistry.require(CoachReadinessTool.NAME)).thenReturn(mismatched);
        GraphToolCallbackFactory factoryWithMockedRegistry = new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(profileTool, knowledgeTool)),
                mockedRegistry,
                objectMapper());
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, List.of(CoachReadinessTool.NAME));

        assertThatThrownBy(() -> factoryWithMockedRegistry.callbacks(context, List.of(CoachReadinessTool.NAME)))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("工具归属与图身份不一致");
        assertThatThrownBy(() -> factoryWithMockedRegistry.call("{}", context, CoachReadinessTool.NAME))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("工具归属与图身份不一致");
        verify(mismatched, never()).execute(any());
    }

    @Test
    void rejectsUnknownWriteLikeAndBlankToolNamesBeforeTheyCanExecute() {
        GraphToolCallbackFactory.GraphToolContext student = studentContext();

        // 未知/写操作类的工具名过不了门 1（白名单里没有）。
        assertThatThrownBy(() -> factory.call("{}", student, "NOTIFY_STUDENT"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("角色卡未声明");
        assertThatThrownBy(() -> factory.call("{}", student, " "))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.callbacks(student, null))
                .isInstanceOf(IllegalArgumentException.class);
        // 空工具名在上下文构造期就拒绝。
        assertThatThrownBy(() -> GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L)), List.of(" ")))
                .isInstanceOf(SecurityException.class);

        verify(profileTool, never()).execute(any());
        verify(readinessTool, never()).execute(any());
    }

    @Test
    void rejectsAContextWhoseRoleCodeDisagreesWithTheResolvedScope() {
        // 一致性不变量：教练角色码 + 驾校范围的组合必须在构造期就失败，
        // 否则门 3 会按一个身份授权、门 5 却用另一个范围取数。
        assertThatThrownBy(() -> GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "ADMIN", coachScope(), null, List.of(CoachReadinessTool.NAME)))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("不匹配");
        assertThatThrownBy(() -> GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, "COACH", null, resolver.resolve(studentUser(42L)),
                List.of(StudentProfileTool.NAME)))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("不匹配");
    }

    @Test
    void invokesTheRegisteredStudentToolWithTheServerOwnedScopeAndRecordsOneRedactedToolEvent() {
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "学员档案正常"));
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(STUDENT_GRAPH, "STUDENT");
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L), 30), STUDENT_CARD_TOOLS, recorder);

        Object result = factory.executeForGraph(context, StudentProfileTool.NAME);

        assertThat(String.valueOf(result)).contains("学员档案正常");
        ArgumentCaptor<DrivingAgentToolContext> captured = ArgumentCaptor.forClass(DrivingAgentToolContext.class);
        verify(profileTool).execute(captured.capture());
        assertThat(captured.getValue().user().getId()).isEqualTo(42L);
        assertThat(captured.getValue().request().windowDays()).isEqualTo(30);

        assertThat(recorder.events()).hasSize(1);
        AgentTrajectoryEvent event = recorder.events().get(0);
        assertThat(event.event()).isEqualTo(AgentTrajectoryEvent.TOOL);
        assertThat(event.agent()).isEqualTo(StudentProfileTool.NAME);
        assertThat(event.outputChars()).isPositive();
        assertThat(event.outputHash()).hasSize(64);
    }

    @Test
    void redactsCredentialsOutOfTheResultBeforeRecordingOrReturningIt() {
        when(profileTool.execute(any()))
                .thenReturn(new StudentProfileTool.Result(true, "联系 13800138000 或 a@b.com"));
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(STUDENT_GRAPH, "STUDENT");
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L)), STUDENT_CARD_TOOLS, recorder);

        Object result = factory.executeForGraph(context, StudentProfileTool.NAME);

        String redacted = String.valueOf(result);
        assertThat(redacted).doesNotContain("13800138000").doesNotContain("a@b.com").contains("[已隐藏]");

        // “先脱敏再 hash”必须被真正钉住：记录下来的 hash 等于**脱敏后**文本的 SHA-256，
        // 而不是原文的 hash（raw 的摘要不同）。
        AgentTrajectoryEvent event = recorder.events().get(0);
        assertThat(event.outputHash()).isEqualTo(sha256(redacted));
        assertThat(event.outputHash()).isNotEqualTo(sha256("联系 13800138000 或 a@b.com"));
        assertThat(event.outputChars()).isEqualTo(redacted.length());
    }

    /** 与 {@code AgentTrajectoryRecorder} 相同的 SHA-256（小写十六进制）。 */
    private static String sha256(String text) {
        try {
            byte[] hashed = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte value : hashed) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        }
        catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void canonicalAnalysisTypeForOneToolIsServerOwnedAndIndependentOfAnyIncomingAnalysisType() {
        when(readinessTool.execute(any())).thenReturn(factBundle(RoleAgentAnalysisType.EXAM_READINESS));

        factory.executeForGraph(coachContext(), CoachReadinessTool.NAME);

        ArgumentCaptor<RoleAgentToolContext> captured = ArgumentCaptor.forClass(RoleAgentToolContext.class);
        verify(readinessTool).execute(captured.capture());
        // 图链路没有 analysisType 入参；工具上下文里的 analysisType 由服务端按工具名查表得到。
        assertThat(captured.getValue().analysisType()).isEqualTo(RoleAgentAnalysisType.EXAM_READINESS);
        assertThat(captured.getValue().scope()).isEqualTo(coachScope());
        assertThat(captured.getValue().periodDays())
                .isEqualTo(StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS);
        assertThat(captured.getValue().retry()).isFalse();
    }

    @Test
    void canonicalAnalysisTypeCoversEveryRegisteredRoleToolWithItsOwningAnalysis() {
        // 覆盖全部 14 张服务端目录条目：每个工具名都必须映射到一个**真正拥有它**的分析类型
        // （factToolName 或 fixedToolNames 里出现），共享工具（COACH_THEORY_STATS 等）允许取
        // 其中任一，但绝不允许映射到一句都不声明它的分析类型。
        Map<String, List<RoleAgentAnalysisType>> owners = new java.util.LinkedHashMap<>();
        for (RoleAgentAnalysisType analysis : RoleAgentAnalysisType.values()) {
            owners.computeIfAbsent(analysis.factToolName(), key -> new java.util.ArrayList<>()).add(analysis);
        }
        for (RoleAgentAnalysisType analysis : RoleAgentAnalysisType.values()) {
            for (String toolName : analysis.fixedToolNames()) {
                owners.computeIfAbsent(toolName, key -> new java.util.ArrayList<>()).add(analysis);
            }
        }
        assertThat(owners).hasSize(14);
        owners.forEach((toolName, owningAnalyses) -> assertThat(
                GraphToolCallbackFactory.canonicalAnalysisType(toolName))
                .as("规范 analysisType 必须真正拥有 %s", toolName)
                .isIn(owningAnalyses));

        // 三个事实主工具与只属于一个分析的工具必须精确相等（无歧义）。
        assertThat(GraphToolCallbackFactory.canonicalAnalysisType("COACH_FACTS"))
                .isEqualTo(RoleAgentAnalysisType.STUDENT_RISK_REVIEW);
        assertThat(GraphToolCallbackFactory.canonicalAnalysisType("SCHOOL_COACH_LOAD"))
                .isEqualTo(RoleAgentAnalysisType.COACH_LOAD_REVIEW);
        assertThat(GraphToolCallbackFactory.canonicalAnalysisType("ADMIN_AI_GOVERNANCE"))
                .isEqualTo(RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW);
        assertThat(GraphToolCallbackFactory.canonicalAnalysisType(CoachReadinessTool.NAME))
                .isEqualTo(RoleAgentAnalysisType.EXAM_READINESS);

        assertThatThrownBy(() -> GraphToolCallbackFactory.canonicalAnalysisType("KNOWLEDGE_SEARCH"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> GraphToolCallbackFactory.canonicalAnalysisType(null))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void rejectsClientControllableInputFieldsWithoutInvokingTheOriginalTool() {
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "ok"));
        GraphToolCallbackFactory.GraphToolContext context = studentContext();

        assertThatThrownBy(() -> factory.call("{\"studentId\":42}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"userId\":7}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"tool\":\"STUDENT_PROFILE\"}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        // 客户端重试开关：精确名 retries 与 retry 前缀族 retryCount / retry_flag 都必须被拒。
        assertThatThrownBy(() -> factory.call("{\"retries\":3}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"retryCount\":3}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"retry_flag\":true}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"sql\":\"select 1\"}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        // 写操作类字段名同样不得进入工具调用。
        assertThatThrownBy(() -> factory.call("{\"notifyStudent\":true}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);

        verify(profileTool, never()).execute(any());
        verify(readinessTool, never()).execute(any());
    }

    @Test
    void appliesTheExistingServerInputNamePolicyWithoutInventingNewBlocks() {
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "ok"));
        GraphToolCallbackFactory.GraphToolContext context = studentContext();

        // 门 4 唯一的规则来源是 RoleAgentToolRegistry.validateInputNames（旧链路与图链路共用），
        // 因此这里断言的就是那份真实策略：client 可控名与身份覆盖名一律被拒，
        // 图链路只把它转换成自己的拒绝类型。
        assertThatThrownBy(() -> factory.call("{\"query\":\"科目一易错点\"}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("客户端可控字段");
        assertThatThrownBy(() -> factory.call("{\"subject\":1}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        verify(profileTool, never()).execute(any());
    }

    @Test
    void rejectsMalformedToolArgumentsWithoutInvokingTheOriginalTool() {
        GraphToolCallbackFactory.GraphToolContext context = studentContext();

        assertThatThrownBy(() -> factory.call("not-json", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("[]", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> factory.call("{\"query\":[\"a\"]", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);

        verify(profileTool, never()).execute(any());
    }

    @Test
    void acceptsTheNoArgumentCallTheModelProducesForContextFreeTools() {
        when(profileTool.execute(any())).thenReturn(new StudentProfileTool.Result(true, "ok"));
        GraphToolCallbackFactory.GraphToolContext context = studentContext();

        // 无工具参数时模型给 null / 空串 / {}；这不是越权，必须照常执行。
        assertThat(factory.call(null, context, StudentProfileTool.NAME)).contains("ok");
        assertThat(factory.call("", context, StudentProfileTool.NAME)).contains("ok");
        assertThat(factory.call("{}", context, StudentProfileTool.NAME)).contains("ok");
        verify(profileTool, times(3)).execute(any());
    }

    @Test
    void rejectsAProposedToolThatIsNotDeclaredByTheRoleCardEvenWhenTheRegistryKnowsIt() {
        // 角色卡白名单里没有 STUDENT_PROFILE，即使它在服务端注册表里也必须先被拒。
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L)), Set.of(WrongBookTool.NAME));

        assertThatThrownBy(() -> factory.call("{}", context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining(StudentProfileTool.NAME);
        assertThatThrownBy(() -> factory.executeForGraph(context, StudentProfileTool.NAME))
                .isInstanceOf(SecurityException.class);
        verify(profileTool, never()).execute(any());
    }

    @Test
    void exposesToolMetadataWithoutRunningTheTool() {
        GraphToolCallbackFactory.GraphToolContext context = studentContext();

        List<ToolCallback> callbacks = factory.callbacks(context,
                List.of(StudentProfileTool.NAME, DrivingKnowledgeTool.NAME));

        assertThat(callbacks).hasSize(2);
        assertThat(callbacks.get(0).getToolDefinition().name()).isEqualTo(StudentProfileTool.NAME);
        assertThat(factory.supports(DrivingKnowledgeTool.NAME)).isTrue();

        ToolDefinition studentDefinition = factory.requireDefinition(StudentProfileTool.NAME);
        assertThat(studentDefinition.name()).isEqualTo(StudentProfileTool.NAME);
        assertThat(studentDefinition.description()).isNotBlank();
        assertThat(studentDefinition.inputSchema())
                .contains("\"type\":\"object\"")
                .contains(StudentProfileTool.NAME);
        verify(profileTool, never()).execute(any());
        verify(readinessTool, never()).execute(any());
    }

    @Test
    void studentScopeDrivesStudentToolAuthorizationAndRoleScopeDrivesRoleToolAuthorization() {
        // 门 3 的身份标签来自已解析 Scope 本身（AgentScope.toolScope() 的生产调用点）。
        assertThat(GraphToolScope.STUDENT_DRIVING.matches(
                resolver.resolve(studentUser(42L)).toolScope())).isTrue();
        assertThat(GraphToolScope.COACH_TEACHING.matches(coachScope().toolScope())).isTrue();

        assertThatThrownBy(() -> factory.executeForGraph(studentContext(),
                CoachReadinessTool.NAME)).isInstanceOf(SecurityException.class);
        verify(readinessTool, never()).execute(any());
    }

    @Test
    void rejectsADeclaredButUnregisteredToolNameWithoutInvokingAnything() {
        // STUDENT_PROFILE 已注册、也是学生工具，但没有任何 stub 注册成 MOCK_EXAM_STATS，
        // 因此这里专门用一个名字已声明却未注册的卡片，并只对“真正被测的那个工具”做零调用断言。
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L)), Set.of("MOCK_EXAM_STATS"));

        assertThatThrownBy(() -> factory.callbacks(context, List.of("MOCK_EXAM_STATS")))
                .isInstanceOf(com.jiakao.ydt.common.exception.BusinessException.class)
                .hasMessageContaining("未注册");
        // MOCK_EXAM_STATS 没有实现可调用；同时确认同上下文里已注册的学生工具也没被顺带调用。
        verify(profileTool, never()).execute(any());
    }

    /**
     * <strong>2026-09-20（线上 runs 353/357 实测降级）</strong>：图链路里模型<em>运行中途</em>
     * 调用的角色工具，必须从运行上下文拿到服务端在运行开始时捕获的 AI 运行统计截止点。
     *
     * <p>{@code ADMIN_AI_GOVERNANCE} 读的 {@code biz_ai_agent_run} 是自我引用且 append-only 的：
     * 只用 {@code CURRENT_TIMESTAMP} 之类的活动上界时，运行中途结束的兄弟运行会把计数推高一名
     * （run 353：冻结事实 344 / 工具输出 345），报告随即以「数字 345 不在服务端事实中」降级。
     * 截止点必须在<em>上下文</em>里随运行传递，而不是在工具调用点重新取"现在"。</p>
     */
    @Test
    void roleToolContextCarriesTheRunFactCutoffSoAMidRunToolReadMatchesTheFrozenFacts() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentTool governanceTool = mock(RoleAgentTool.class);
        when(governanceTool.name()).thenReturn("ADMIN_AI_GOVERNANCE");
        when(governanceTool.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        when(governanceTool.execute(any())).thenReturn(factBundle(RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW));
        GraphToolCallbackFactory adminFactory = new GraphToolCallbackFactory(
                new DrivingAgentToolRegistry(List.of(profileTool, knowledgeTool)),
                new RoleAgentToolRegistry(List.of(governanceTool)),
                objectMapper());
        GraphToolCallbackFactory.GraphToolContext context = GraphToolCallbackFactory.GraphToolContext.of(
                ADMIN_GRAPH, "ADMIN", adminScope(), null, List.of("ADMIN_AI_GOVERNANCE"),
                null, null, "", cutoff);

        adminFactory.executeForGraph(context, "ADMIN_AI_GOVERNANCE");

        ArgumentCaptor<RoleAgentToolContext> captured = ArgumentCaptor.forClass(RoleAgentToolContext.class);
        verify(governanceTool).execute(captured.capture());
        assertThat(captured.getValue().factCutoffAt()).isEqualTo(cutoff);

        // 缺省（嵌入式/无运行上下文）也必须退化成一个可用的截止点，绝不把 null 交给 SQL——
        // null 会让上下界比较恒为 NULL，AI 运行计数被静默清零。
        when(readinessTool.execute(any())).thenReturn(factBundle(RoleAgentAnalysisType.EXAM_READINESS));
        factory.executeForGraph(coachContext(), CoachReadinessTool.NAME);
        ArgumentCaptor<RoleAgentToolContext> withoutRun = ArgumentCaptor.forClass(RoleAgentToolContext.class);
        verify(readinessTool).execute(withoutRun.capture());
        assertThat(withoutRun.getValue().factCutoffAt()).isNotNull();
    }

    private GraphToolCallbackFactory.GraphToolContext studentContext() {
        return GraphToolCallbackFactory.GraphToolContext.of(
                STUDENT_GRAPH, StudentAgentScopeResolver.STUDENT_ROLE_CODE, null,
                resolver.resolve(studentUser(42L)), STUDENT_CARD_TOOLS);
    }

    private GraphToolCallbackFactory.GraphToolContext coachContext() {
        return GraphToolCallbackFactory.GraphToolContext.of(
                COACH_GRAPH, "COACH", coachScope(), null, Set.of(CoachReadinessTool.NAME));
    }

    private static AgentScope adminScope() {
        return new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
    }

    private static AgentScope coachScope() {
        return new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");
    }

    private static RoleAgentFactBundle factBundle(RoleAgentAnalysisType type) {
        return new RoleAgentFactBundle(type, List.of(), List.of(), List.of(), List.of(), LocalDateTime.now());
    }

    /** 与线上自动配置的 ObjectMapper 对齐：工具事实里带 LocalDateTime 字段。 */
    private static ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private static SecurityUser studentUser(Long id) {
        return new SecurityUser(id, "tester", "", "STUDENT", null, true);
    }
}
