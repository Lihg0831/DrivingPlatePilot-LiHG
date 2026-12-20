package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentToolRegistryTest {

    @Test
    void executesOnlyTheFixedToolOwnedByTheCurrentScope() {
        RoleAgentTool coach = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(coach));
        RoleAgentToolContext context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.TEACHING_PLAN, 14);
        RoleAgentFactBundle expected = empty(RoleAgentAnalysisType.TEACHING_PLAN);
        when(coach.execute(context)).thenReturn(expected);

        assertThat(registry.execute("COACH_FACTS", context)).isSameAs(expected);
        verify(coach).execute(context);
    }

    @Test
    void rejectsUnknownOrCrossRoleToolsBeforeTheyCanExecute() {
        RoleAgentTool school = tool("SCHOOL_FACTS", RoleAgentType.SCHOOL_OPERATION);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(school));
        RoleAgentToolContext coachContext = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.TEACHING_PLAN, 14);

        assertThatThrownBy(() -> registry.execute("UNKNOWN", coachContext)).hasMessageContaining("不支持");
        BusinessException error = catchThrowableOfType(
                () -> registry.execute("SCHOOL_FACTS", coachContext), BusinessException.class);
        assertThat(error).hasMessageContaining("不允许");
        assertThat(error.getCode()).isEqualTo(403);
        verify(school, never()).execute(coachContext);
    }

    @Test
    void rejectsSameRoleToolsOutsideTheSelectedAnalysisAsForbidden() {
        RoleAgentTool schoolLoad = tool("SCHOOL_COACH_LOAD", RoleAgentType.SCHOOL_OPERATION);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(schoolLoad));
        RoleAgentToolContext context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 11L, 31L, "当前驾校"),
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK,
                30);

        BusinessException error = catchThrowableOfType(
                () -> registry.execute("SCHOOL_COACH_LOAD", context), BusinessException.class);

        assertThat(error).hasMessageContaining("不允许");
        assertThat(error.getCode()).isEqualTo(403);
        verify(schoolLoad, never()).execute(context);
    }

    @Test
    void allCanonicalPlanToolsCanBeRegisteredWithTheirAnalysisRole() {
        Map<String, RoleAgentType> expectedOwners = new LinkedHashMap<>();
        Arrays.stream(RoleAgentAnalysisType.values()).forEach(analysisType -> {
            expectedOwners.put(analysisType.toolName(), analysisType.roleAgentType());
            RoleAgentPlan.fixedToolNamesFor(analysisType)
                    .forEach(toolName -> expectedOwners.put(toolName, analysisType.roleAgentType()));
        });

        List<RoleAgentTool> tools = expectedOwners.entrySet().stream()
                .map(entry -> tool(entry.getKey(), entry.getValue()))
                .toList();

        new RoleAgentToolRegistry(tools);
    }

    @Test
    void rejectsDuplicateUnknownAndWriteLikeRegisteredToolNames() {
        RoleAgentTool first = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentTool duplicate = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentTool write = tool("WRITE_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentTool unknown = tool("OTHER_FACTS", RoleAgentType.COACH_TEACHING);

        assertThatThrownBy(() -> new RoleAgentToolRegistry(List.of(first, duplicate)))
                .hasMessageContaining("重复");
        assertThatThrownBy(() -> new RoleAgentToolRegistry(List.of(write)))
                .hasMessageContaining("不支持");
        assertThatThrownBy(() -> new RoleAgentToolRegistry(List.of(unknown)))
                .hasMessageContaining("不支持");
    }

    @Test
    void contextHasNoClientControlledIdentityOverrideMap() {
        // 2026-09-20 主动新增 factCutoffAt：它是**服务端**在运行开始时捕获一次的事实截止点
        // （AI 运行统计的上界，见 RoleAgentFactMapper#AI_RUN_FROZEN_WINDOW_SQL），
        // 客户端无法提供、也不参与任何授权判定——因此"没有客户端可控的身份覆盖映射"这条
        // 不变式依然成立，只是字段表里多了一个服务端字段。
        assertThat(RoleAgentToolContext.class.getRecordComponents())
                .extracting(component -> component.getName())
                .containsExactly("scope", "analysisType", "periodDays", "retry", "factCutoffAt");
    }

    @Test
    void compatibilityContextDefaultsToInitialRunAndForRetryCreatesServerOwnedRetryContext() {
        AgentScope scope = new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");
        RoleAgentToolContext initial = new RoleAgentToolContext(
                scope, RoleAgentAnalysisType.TEACHING_PLAN, 14);

        assertThat(initial.retry()).isFalse();
        assertThat(initial.forRetry(true))
                .isEqualTo(new RoleAgentToolContext(
                        scope, RoleAgentAnalysisType.TEACHING_PLAN, 14, true, initial.factCutoffAt()));
        // 重试上下文必须**原样保留**运行开始时那个截止点：换一个新的"现在"等于把漂移放回去。
        assertThat(initial.forRetry(true).factCutoffAt()).isEqualTo(initial.factCutoffAt());
        assertThat(initial.forRetry(false).retry()).isFalse();
    }

    @Test
    void registryPassesTheServerOwnedRetryFlagToTheTool() {
        RoleAgentTool coach = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(coach));
        RoleAgentToolContext retryContext = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.TEACHING_PLAN,
                14,
                true);
        RoleAgentFactBundle expected = empty(RoleAgentAnalysisType.TEACHING_PLAN);
        when(coach.execute(retryContext)).thenAnswer(invocation -> {
            assertThat(invocation.getArgument(0, RoleAgentToolContext.class).retry()).isTrue();
            return expected;
        });

        assertThat(registry.execute("COACH_FACTS", retryContext)).isSameAs(expected);
        verify(coach).execute(retryContext);
    }

    @Test
    void rejectsNormalizedIdentityOverrideNamesAtRegistryBoundary() {
        RoleAgentTool coach = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(coach));
        RoleAgentToolContext context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.TEACHING_PLAN, 14);

        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("user-id"))).hasMessageContaining("范围");
        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("student_id"))).hasMessageContaining("范围");
        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("schoolId"))).hasMessageContaining("范围");
        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("coach_ids"))).hasMessageContaining("范围");
        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("organization-id-list")))
                .hasMessageContaining("范围");
        verify(coach, never()).execute(context);
    }

    @Test
    void rejectsClientRetryInputNamesAtToolBoundary() {
        RoleAgentTool coach = tool("COACH_FACTS", RoleAgentType.COACH_TEACHING);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(coach));
        RoleAgentToolContext context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.TEACHING_PLAN, 14);

        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("retry")))
                .hasMessageContaining("控制");
        assertThatThrownBy(() -> registry.execute("COACH_FACTS", context, List.of("retry_control")))
                .hasMessageContaining("控制");
        verify(coach, never()).execute(context);
    }

    @SuppressWarnings("unchecked")
    private RoleAgentTool tool(String name, RoleAgentType owner) {
        RoleAgentTool tool = mock(RoleAgentTool.class);
        when(tool.name()).thenReturn(name);
        when(tool.owner()).thenReturn(owner);
        return tool;
    }

    private RoleAgentFactBundle empty(RoleAgentAnalysisType type) {
        return new RoleAgentFactBundle(type, List.of(), List.of(), List.of(), List.of(), LocalDateTime.now());
    }
}
