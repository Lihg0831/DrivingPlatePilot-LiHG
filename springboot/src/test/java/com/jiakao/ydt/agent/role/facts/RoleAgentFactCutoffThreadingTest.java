package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * <strong>2026-09-20（线上 runs 353/357 实测降级）</strong>：报告引用的 AI 运行计数来自
 * {@code biz_ai_agent_run}——一张<em>自我引用且 append-only</em>的表。同一次运行里它被读两次：
 *
 * <ol>
 *   <li><b>运行开始</b>：{@code AgentGraphExecutionService#readRoleFacts} 通过
 *       {@link RoleAgentFactCollector} 预读事实集，这份事实集就是事实门禁唯一认可的"服务端事实"；</li>
 *   <li><b>运行中途</b>：模型调用 {@code ADMIN_AI_GOVERNANCE} 工具，同一批计数被<em>再读一次</em>，
 *       这次的结果直接进模型上下文。</li>
 * </ol>
 *
 * <p>两次读取之间，并发批次里的兄弟运行会结束（实测 run 352 在 run 353 运行期间于 00:33:58 完成，
 * 冻结事实 {@code ai_request_total = 344}、工具输出 345），于是模型照抄工具输出的数字反而被判成
 * "编造"。修复要求两次读取共用服务端在运行开始时捕获的<em>同一个截止点</em>；本用例钉住的正是
 * 这个截止点<strong>有没有被真的传下去</strong>（而不是只写在 SQL 里）。</p>
 */
class RoleAgentFactCutoffThreadingTest {

    /** 服务端在运行开始时捕获的 AI 运行统计截止点。 */
    private static final LocalDateTime RUN_CUTOFF = LocalDateTime.of(2026, 8, 20, 8, 0);

    private final AgentScope admin = new AgentScope(
            RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");

    @Test
    void factCollectorHandsTheRunCutoffToEveryPreReadToolContext() {
        RoleAgentTool factsTool = mock(RoleAgentTool.class);
        when(factsTool.name()).thenReturn("ADMIN_FACTS");
        when(factsTool.owner()).thenReturn(RoleAgentType.ADMIN_GOVERNANCE);
        RoleAgentFactRows.AggregateRow frozenTotal = new RoleAgentFactRows.AggregateRow(
                "ai_request_total", "ALL", 344L, RUN_CUTOFF);
        when(factsTool.execute(any())).thenReturn(new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), List.of(frozenTotal), List.of(), RUN_CUTOFF));
        RoleAgentFactCollector collector = new RoleAgentFactCollector(
                new RoleAgentToolRegistry(List.of(factsTool)), new RoleAgentResultAssembler());

        RoleAgentFactCollector.RoleFacts facts =
                collector.collect(admin, RoleAgentAnalysisType.PLATFORM_PULSE, 30, RUN_CUTOFF);

        ArgumentCaptor<RoleAgentToolContext> captured = ArgumentCaptor.forClass(RoleAgentToolContext.class);
        verify(factsTool).execute(captured.capture());
        assertThat(captured.getValue().factCutoffAt())
                .as("预读进事实集的工具上下文必须带着本次运行的截止点")
                .isEqualTo(RUN_CUTOFF);
        assertThat(captured.getValue()).isEqualTo(new RoleAgentToolContext(
                admin, RoleAgentAnalysisType.PLATFORM_PULSE, 30, false, RUN_CUTOFF));
        assertThat(facts.bundle().aggregates()).containsExactly(frozenTotal);
    }

    @Test
    void retentionOfTheCutoffSurvivesTheRetryContext() {
        RoleAgentToolContext initial = new RoleAgentToolContext(
                admin, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 30, false, RUN_CUTOFF);

        assertThat(initial.forRetry(true).factCutoffAt()).isEqualTo(RUN_CUTOFF);
        assertThat(initial.forRetry(true).retry()).isTrue();
    }
}
