package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Typed Tool input with no client-supplied ID, arbitrary parameter, or action fields.
 *
 * <p><b>{@code factCutoffAt}（2026-09-20 新增）</b>：本次运行的<strong>事实截止点</strong>，
 * 由服务端在运行开始时捕获一次（{@code AgentGraphExecutionService#prepare}），随运行上下文一路
 * 传到每一个事实工具。它是 {@code biz_ai_agent_run} 上所有 AI 运行计数（状态分桶 / 降级分桶 /
 * 总量 / 失败 / 降级 / 两个比率）的上界：这张表是自我引用且 append-only 的，用"数据库的现在"
 * 当上界时，同一次运行里"运行开始预读的冻结事实"与"运行中途的工具输出"会看到不同的行
 * （线上 runs 353/357：冻结事实 344、工具输出 345，报告因精确匹配门禁被判成编造数字）。
 * 截止点是服务端字段，客户端无法提供，也不参与任何授权判定。</p>
 *
 * @param scope          服务端解析出的身份范围
 * @param analysisType   服务端目录选定的分析类型（常量，不是请求字段）
 * @param periodDays     已规范化的时间窗口（1..365）
 * @param retry          是否由服务端的重试路径发起（客户端不可指定）
 * @param factCutoffAt   本次运行的事实截止点；无运行上下文的嵌入式调用取当时时刻
 */
public record RoleAgentToolContext(
        AgentScope scope,
        RoleAgentAnalysisType analysisType,
        int periodDays,
        boolean retry,
        LocalDateTime factCutoffAt) {

    /**
     * 无运行上下文的兼容构造器（嵌入式调用与单测）：截止点取当时时刻，等价于修复前的活动窗口语义。
     *
     * <p>生产图链路<strong>不</strong>走这里：{@code AgentGraphExecutionService}（运行开始时预读事实）
     * 与 {@code GraphToolCallbackFactory}（模型运行中途的工具调用）都从运行上下文取那<em>一个</em>
     * 截止点，因此两侧看到的永远是同一批行。</p>
     */
    public RoleAgentToolContext(
            AgentScope scope,
            RoleAgentAnalysisType analysisType,
            int periodDays) {
        this(scope, analysisType, periodDays, false, LocalDateTime.now());
    }

    /** 同上，并显式给出 {@code retry}。 */
    public RoleAgentToolContext(
            AgentScope scope,
            RoleAgentAnalysisType analysisType,
            int periodDays,
            boolean retry) {
        this(scope, analysisType, periodDays, retry, LocalDateTime.now());
    }

    public RoleAgentToolContext {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(analysisType, "analysisType");
        if (periodDays < 1 || periodDays > 365) {
            throw new IllegalArgumentException("periodDays must be in 1..365");
        }
        // 截止点必须存在：null 会让 SQL 里的上下界比较恒为 NULL，AI 运行计数会被静默清零。
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");
    }

    /** Creates the server-owned context for one initial or retry Tool invocation. */
    public RoleAgentToolContext forRetry(boolean retry) {
        return new RoleAgentToolContext(scope, analysisType, periodDays, retry, factCutoffAt);
    }
}
