package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 角色事实读取的<strong>单一实现</strong>（Task 11 fix round 1，finding 8）。
 *
 * <p>旧链路（已退役的 {@code RoleAgentExecutor} + {@code RoleAgentResultAssembler.merge}）与图链路
 * （{@code AgentGraphExecutionService#readRoleFacts}）读的是同一批事实、同一条合并规则。把这段循环
 * 抽成一个真正的生产协作者，而不是让测试再写一份"看起来一样"的副本，是因为跨角色隔离的证明
 * 必须打在<em>生产代码</em>上：测试自己重写一份循环时，生产回归了测试照样是绿的。</p>
 *
 * <p><b>语义</b>（与退役前的缺省路径逐条一致）：</p>
 * <ol>
 *   <li>工具集 = 该分析类型的 {@code factToolName} + {@code fixedToolNames}，顺序稳定；</li>
 *   <li>未注册的工具跳过；归属与当前范围不一致的工具直接拒绝（{@link BusinessException} 403）；</li>
 *   <li>单个工具抛出（{@code SecurityException} 除外，那是授权失败，必须原样冒泡）记为
 *       {@code partial} 并继续；返回 {@code null} 同样记为 {@code partial}；</li>
 *   <li>合并后没有任何可用事实 → 受控的 {@code TOOL_FAILURE}（502）。</li>
 * </ol>
 */
@Slf4j
@Component
public class RoleAgentFactCollector {

    private final RoleAgentToolRegistry tools;
    private final RoleAgentResultAssembler resultAssembler;

    @Autowired
    public RoleAgentFactCollector(RoleAgentToolRegistry tools,
                                  RoleAgentResultAssembler resultAssembler) {
        this.tools = Objects.requireNonNull(tools, "tools");
        this.resultAssembler = Objects.requireNonNull(resultAssembler, "resultAssembler");
    }

    /**
     * @param scope      服务端解析出的身份范围（唯一的数据边界来源）
     * @param analysis   服务端目录选定的分析类型（决定工具集）
     * @param periodDays 已规范化的时间窗口（1..365）
     * @return 合并后的事实集 + 是否发生过部分失败
     */
    public RoleFacts collect(AgentScope scope, RoleAgentAnalysisType analysis, int periodDays) {
        return collect(scope, analysis, periodDays, LocalDateTime.now());
    }

    /**
     * 同上，并带上<strong>本次运行的事实截止点</strong>。
     *
     * <p>它必须与模型运行中途调用工具时用的截止点<em>完全是同一个值</em>（{@code biz_ai_agent_run}
     * 上的 AI 运行计数以此为界）：这批预读的事实就是事实门禁唯一认可的服务端事实，而工具输出是
     * 模型照抄进报告的内容——两者一旦用不同的上界，报告就会以「数字 X 不在服务端事实中」降级
     * （线上 runs 353/357 实测）。</p>
     *
     * @param factCutoffAt 服务端在运行开始时捕获一次的截止点（无运行上下文时取当时时刻）
     */
    public RoleFacts collect(AgentScope scope, RoleAgentAnalysisType analysis, int periodDays,
                             LocalDateTime factCutoffAt) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(analysis, "analysis");
        Objects.requireNonNull(factCutoffAt, "factCutoffAt");

        Set<String> toolNames = new LinkedHashSet<>();
        toolNames.add(analysis.factToolName());
        toolNames.addAll(analysis.fixedToolNames());

        List<RoleAgentFactBundle> bundles = new ArrayList<>();
        boolean partial = false;
        for (String toolName : toolNames) {
            if (!tools.names().contains(toolName)) {
                continue;
            }
            RoleAgentTool tool = tools.require(toolName);
            if (tool.owner() != analysis.roleAgentType()) {
                throw new BusinessException(403, "当前角色不允许该 Tool");
            }
            try {
                RoleAgentFactBundle bundle =
                        tool.execute(new RoleAgentToolContext(scope, analysis, periodDays, false, factCutoffAt));
                if (bundle == null) {
                    partial = true;
                } else {
                    bundles.add(bundle);
                }
            }
            catch (SecurityException authorization) {
                // 授权失败绝不被当成"部分事实"：它必须原样冒泡。
                throw authorization;
            }
            catch (RuntimeException failure) {
                // 2026-09-18：这里原来只置 partial，**完全不记录原因**。于是当所有工具都失败时，
                // 用户看到的只有一句 "TOOL_FAILURE: 角色 Agent 数据读取失败"（502），
                // 排障时无从下手（线上 coach TEACHING_PLAN 就是这样：38ms 失败、零线索）。
                // 记为 partial 的语义不变，只是把<strong>真实原因</strong>写进日志：
                // 工具名 + 异常类型 + 异常 message（仍然是服务端内部日志，不外泄给用户）。
                log.warn("role_agent_fact_tool_failed role={} analysis={} tool={} errorType={} detail={}",
                        analysis.roleAgentType(), analysis, toolName,
                        failure.getClass().getSimpleName(), failure.getMessage());
                partial = true;
            }
        }
        RoleAgentFactBundle merged = resultAssembler.merge(analysis, bundles);
        if (merged == null || merged.isEmpty()) {
            // 2026-09-18（线上 coach_101 的 502，38ms 失败）：
            // "读不到数据"与"这次范围内本来就没有数据"是两件事，此前被合并成同一个 502。
            // 实测 coach_101：四个事实工具全部**成功执行**、返回的都是空集合
            // （role_agent_facts_empty executedBundles=4 bundleEmpty=[true,true,true,true] partial=false）
            // ——那位教练名下确实没有学员。把它报成"数据读取失败"会：
            //   1. 让用户看到误导性的 502，而不是"当前范围暂无可分析数据"；
            //   2. 让 RoleAgentResultAssembler 里那条 NO_DATA 出口永远不可达。
            // 因此只有**真的发生过读取失败**（partial=true，即至少一个工具抛错或返回 null）时才是 502；
            // 干净的空数据按 NO_DATA 收场（未降级、有明确文案）。
            if (partial) {
                log.warn("role_agent_facts_unavailable role={} analysis={} requestedTools={}"
                                + " executedBundles={}",
                        analysis.roleAgentType(), analysis, toolNames, bundles.size());
                throw new BusinessException(502, "TOOL_FAILURE: 角色 Agent 数据读取失败");
            }
            log.info("role_agent_facts_empty_scope role={} analysis={} requestedTools={}"
                            + "（全部工具执行成功但无数据 → NO_DATA）",
                    analysis.roleAgentType(), analysis, toolNames);
            return new RoleFacts(merged, false);
        }
        return new RoleFacts(merged, partial);
    }

    /**
     * @param bundle  合并后的服务端事实
     * @param partial 至少一个事实工具失败（结果只基于成功读取的数据）
     */
    public record RoleFacts(RoleAgentFactBundle bundle, boolean partial) {

        public RoleFacts {
            Objects.requireNonNull(bundle, "bundle");
        }
    }
}
