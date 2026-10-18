package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfile;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 角色 Agent 公开入口（{@code /api/ai/role-agent/analyses}）。
 *
 * <p><b>Task 11 起它只做三件事</b>：服务端角色目录校验（角色 → 分析类型 → 周期/focus 规范化）、
 * 构造带服务端图 ID 的 {@link AgentGraphRequest}、把结果交给唯一的同步执行实现
 * {@link AgentGraphExecutionService#executeSync}。</p>
 *
 * <p><b>{@code analysisType} 只描述目标</b>：它进入内部目标与运行记录，<em>不</em>限制图里
 * 合法专家的闭集——那是 {@code agent-graphs.yml} 的唯一权威。角色工具的事实读取仍按目录固定
 * 工具集进行（与退役前一致），但监督者的合法目标与工具授权都不读它。</p>
 *
 * <p><b>旧编排已退役</b>：本类不再注入也不再调用
 * {@code RoleAgentPlanner}/{@code RoleAgentExecutor}/{@code RoleAgentReplanner}。降级文本只在
 * 明确的降级出口由 {@link RoleAgentNarrativeTemplates} 提供，绝不承担正常路径结论。</p>
 */
@Service
public class RoleAgentRuntime {

    private static final int MAX_FOCUS_CODE_POINTS = 200;

    private final RoleAgentProfileRegistry profileRegistry;
    private final AgentGraphExecutionService executionService;

    @Autowired
    public RoleAgentRuntime(RoleAgentProfileRegistry profileRegistry,
                            AgentGraphExecutionService executionService) {
        this.profileRegistry = Objects.requireNonNull(profileRegistry, "profileRegistry");
        this.executionService = Objects.requireNonNull(executionService, "executionService");
    }

    /**
     * 执行一次角色分析。
     *
     * <p>角色开关（{@code ai.agent.role-agents.*}）由执行服务在任何运行记录创建之前判定。</p>
     */
    public RoleAgentAnalysisResponse analyze(SecurityUser user, RoleAgentAnalysisRequest request) {
        if (request == null) {
            throw new BusinessException("角色 Agent 请求不能为空");
        }
        return executionService.executeSync(user, graphRequestFor(user, request)).roleResponse();
    }

    /**
     * 角色入口的<strong>服务端规范化请求</strong>（同步与异步共用）。
     *
     * <p>它承载角色入口的全部服务端目录判定：角色卡（{@code profileForRole}）、该卡允许的分析任务
     * （{@code requireAnalysis}）、focus 的脱敏与限长，以及"图 ID 只由服务端目录给出"。异步入口因此
     * 不需要（也不允许）自己判断图或工具：它把结果原样交给
     * {@code AgentGraphAsyncExecutor#submit}。</p>
     *
     * <p><b>{@code periodDays} 缺省是服务层能力，并且<em>通过 HTTP 可达</em></b>（2026-09-18 起）：
     * 客户端可以完全不传周期，{@code RoleAgentRequestParser} 会按分析类型补齐目录缺省（全部 9 个
     * 分析都是 365 天 = 全部历史），这里收到的已经是一个具体整数；{@code null} 只可能来自服务端
     * 直接调用，执行服务仍会兜一次后端缺省。</p>
     *
     * @throws BusinessException 角色未授权、分析任务不在该角色目录内
     */
    public AgentGraphRequest graphRequestFor(SecurityUser user, RoleAgentAnalysisRequest request) {
        if (request == null) {
            throw new BusinessException("角色 Agent 请求不能为空");
        }
        RoleAgentProfile profile = profileRegistry.profileForRole(
                user == null ? null : user.getRoleCode());
        RoleAgentAnalysisType analysis = profileRegistry.requireAnalysis(profile, request.analysisType());
        return AgentGraphRequest.forRole(
                AgentGraphExecutionService.graphIdFor(profile.agentType()),
                profile.agentType().agentType(),
                analysis.name(),
                boundedFocus(request.focus()),
                request.periodDays());
    }

    /**
     * focus 的脱敏与限长（与退役前同一口径）：它只作为图输入，不参与身份、工具或重试。
     */
    private String boundedFocus(String focus) {
        if (focus == null || focus.isBlank()) {
            return "";
        }
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(focus.trim())
                .replaceAll("[\\r\\n\\t]+", " ");
        int count = Math.min(MAX_FOCUS_CODE_POINTS, safe.codePointCount(0, safe.length()));
        return safe.substring(0, safe.offsetByCodePoints(0, count));
    }
}
