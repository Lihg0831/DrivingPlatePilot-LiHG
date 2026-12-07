package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controlled read-only analysis endpoint for coach, school, and admin agents.
 * The request parser owns the public JSON boundary; role, scope, tools, and
 * history remain server-owned by {@link RoleAgentRuntime}.
 *
 * <p>同步与异步入口共用完全相同的边界顺序：{@link RoleAgentRequestParser#parse}（字段闭集、
 * 身份/工具/重试字段一律拒绝，{@code periodDays} 必须存在且为 1..365 的整数）→
 * {@link AiRequestGuard#checkRoleAgent}（身份/长度/限流）→ {@link RoleAgentRuntime} 的角色目录
 * 判定与图映射。异步入口只把"跑完再回答"换成"返回已受理的运行句柄"。</p>
 *
 * <p><b>边界错误不是降级</b>：参数、权限、限流与队列满照旧走 {@code R.fail(code, msg)}（HTTP 200），
 * 同步成功与同步降级则都是 HTTP 200 + {@code R.ok(result)}。</p>
 */
@RestController
@RequestMapping("/ai/role-agent")
public class RoleAgentController {

    private final RoleAgentRequestParser requestParser;
    private final AiRequestGuard requestGuard;
    private final RoleAgentRuntime runtime;
    private final AgentGraphAsyncExecutor asyncExecutor;

    @Autowired
    public RoleAgentController(AiRequestGuard requestGuard, RoleAgentRuntime runtime,
                              AgentGraphAsyncExecutor asyncExecutor) {
        this(new RoleAgentRequestParser(), requestGuard, runtime, asyncExecutor);
    }

    /**
     * Task 16 之前的二参形状（不含异步执行器）：保留给尚未接线异步入口的旧装配点与轻量单测。
     * 生产上下文走 {@code @Autowired} 的四参构造器。
     */
    public RoleAgentController(AiRequestGuard requestGuard, RoleAgentRuntime runtime) {
        this(requestGuard, runtime, null);
    }

    /** Public for direct request-boundary tests without a Spring context. */
    public RoleAgentController(
            RoleAgentRequestParser requestParser,
            AiRequestGuard requestGuard,
            RoleAgentRuntime runtime) {
        this(requestParser, requestGuard, runtime, null);
    }

    /** 完整装配：同步入口与异步入口（URI 与响应形状见类注释）。 */
    public RoleAgentController(
            RoleAgentRequestParser requestParser,
            AiRequestGuard requestGuard,
            RoleAgentRuntime runtime,
            AgentGraphAsyncExecutor asyncExecutor) {
        this.requestParser = requestParser;
        this.requestGuard = requestGuard;
        this.runtime = runtime;
        this.asyncExecutor = asyncExecutor;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RoleAgentController.class);
    private final java.util.concurrent.atomic.AtomicLong syncCallCount = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong syncDegradedCount = new java.util.concurrent.atomic.AtomicLong();

    /**
     * 角色同步入口（SPEC-02A §8.3 标记废弃，计划下个发布周期退役；请改用 {@code /analyses/async}）。
     */
    @Deprecated
    @PostMapping("/analyses")
    @PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")
    public R<RoleAgentAnalysisResponse> analyze(
            @RequestBody(required = false) JsonNode payload) {
        SecurityUser user = SecurityUtils.requireUser();
        RoleAgentAnalysisRequest request = requestParser.parse(payload);
        requestGuard.checkRoleAgent(user, request);
        RoleAgentAnalysisResponse response = runtime.analyze(user, request);
        long calls = syncCallCount.incrementAndGet();
        long degraded = response != null && response.degraded()
                ? syncDegradedCount.incrementAndGet() : syncDegradedCount.get();
        log.info("deprecated_sync_endpoint endpoint=/ai/role-agent/analyses calls={} degraded={} degradedRate={}",
                calls, degraded, calls == 0 ? 0.0 : (double) degraded / calls);
        return R.ok(response);
    }

    /**
     * 角色异步入口：与同步入口同一个解析器/守卫/角色目录，只把"等结果"换成"拿句柄"。
     *
     * <p>本方法<strong>不</strong>带 {@code @Transactional}：建行在
     * {@link AgentGraphAsyncExecutor#submit} 内部以 {@code REQUIRES_NEW} 提交后才交接任务。</p>
     *
     * <p><b>未装配执行器时失败关闭</b>：旧的三参/二参构造器（轻量单测与旧装配点）不带执行器，
     * 此时返回受控的 {@code 501} 边界错误，而不是让 {@code null} 执行器冒成 HTTP 500。</p>
     */
    @PostMapping("/analyses/async")
    @PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")
    public R<AgentAsyncSubmission> analyzeAsync(
            @RequestBody(required = false) JsonNode payload) {
        SecurityUser user = SecurityUtils.requireUser();
        RoleAgentAnalysisRequest request = requestParser.parse(payload);
        requestGuard.checkRoleAgent(user, request);
        if (asyncExecutor == null) {
            throw new BusinessException(501, "当前装配未启用 Agent 异步入口");
        }
        AgentGraphRequest graphRequest = runtime.graphRequestFor(user, request);
        return R.ok(asyncExecutor.submit(user, graphRequest));
    }
}
