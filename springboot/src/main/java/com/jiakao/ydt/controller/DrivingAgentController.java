package com.jiakao.ydt.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.service.DrivingAdviceAgentService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Student-only endpoint for theory practice advice.
 *
 * <p>两个入口共用同一条服务端边界：{@link AiRequestGuard} 先做请求/限流校验，
 * {@link DrivingAdviceAgentService} 负责学生 DTO 的字段规范化并固定图 ID 与内部目标
 * {@code STUDY_PLAN}。同步入口等待结果，异步入口只返回已受理的运行句柄
 * （{@code runId}/{@code status=RUNNING}/{@code graphId}），结果统一从运行详情读取。</p>
 *
 * <p><b>边界错误不是降级</b>：参数、权限、限流与队列满都照旧走
 * {@code GlobalExceptionHandler} 的 {@code R.fail(code, msg)}（HTTP 200），绝不被伪装成一次
 * {@code DEGRADED} 的图运行；同步成功与同步降级则都是 HTTP 200 + {@code R.ok(result)}。</p>
 */
@RestController
@RequestMapping("/ai/driving-agent")
public class DrivingAgentController {

    private final DrivingAdviceAgentService drivingAdviceAgentService;
    private final AiRequestGuard requestGuard;
    private final AgentGraphAsyncExecutor asyncExecutor;

    @Autowired
    public DrivingAgentController(
            DrivingAdviceAgentService drivingAdviceAgentService,
            AiRequestGuard requestGuard,
            AgentGraphAsyncExecutor asyncExecutor) {
        this.drivingAdviceAgentService = drivingAdviceAgentService;
        this.requestGuard = requestGuard;
        this.asyncExecutor = asyncExecutor;
    }

    /**
     * Task 16 之前的二参形状（不含异步执行器）。
     *
     * <p>它保留给尚未接线异步入口的旧装配点与轻量单测；生产上下文一律走三参构造器
     * （Spring 只看到 {@code @Autowired} 的那个）。在这条装配下调 {@code /advice/async} 会得到
     * 受控的 {@code 501} 边界错误（{@code R.fail}），而不是一个 {@code NullPointerException}
     * 伪装成 HTTP 500——未装配的执行能力就该是"未实现/不可用"，绝不能是一个可被误读为服务端缺陷的 500。</p>
     */
    public DrivingAgentController(
            DrivingAdviceAgentService drivingAdviceAgentService,
            AiRequestGuard requestGuard) {
        this(drivingAdviceAgentService, requestGuard, null);
    }

    /**
     * Keeps lightweight unit-test construction source-compatible with the old controller contract.
     */
    public DrivingAgentController(DrivingAdviceAgentService drivingAdviceAgentService) {
        this(drivingAdviceAgentService, new AiRequestGuard(new AiRateLimitProperties()));
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DrivingAgentController.class);
    private final java.util.concurrent.atomic.AtomicLong syncCallCount = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong syncDegradedCount = new java.util.concurrent.atomic.AtomicLong();

    /**
     * 学生同步入口（SPEC-02A §8.3 标记废弃，计划下个发布周期退役；请改用 {@code /advice/async}）。
     */
    @Deprecated
    @PostMapping("/advice")
    @PreAuthorize("hasRole('STUDENT')")
    public R<DrivingAgentResponse> advice(@RequestBody(required = false) DrivingAgentRequest request) {
        var user = SecurityUtils.requireUser();
        requestGuard.checkAgent(user, request);
        DrivingAgentResponse response = drivingAdviceAgentService.advise(user, request);
        long calls = syncCallCount.incrementAndGet();
        long degraded = response != null && response.isDegraded()
                ? syncDegradedCount.incrementAndGet() : syncDegradedCount.get();
        log.info("deprecated_sync_endpoint endpoint=/ai/driving-agent/advice calls={} degraded={} degradedRate={}",
                calls, degraded, calls == 0 ? 0.0 : (double) degraded / calls);
        return R.ok(response);
    }

    /**
     * 学生异步入口：规范化请求 → 身份/开关/边界校验（都在
     * {@link AgentGraphAsyncExecutor#submit} 内部、建行之前完成）→ 只有拿到 4+8 容量才建行。
     *
     * <p>{@code submit} 是<strong>唯一</strong>的异步入口，且本方法<strong>不</strong>带
     * {@code @Transactional}：建行走 {@code REQUIRES_NEW} 并在交接之前提交，任何外层长事务都会
     * 重新引入"worker 在外层提交之前读不到行"的窗口。</p>
     *
     * <p><b>未装配执行器时失败关闭</b>：旧的二参/一参构造器（轻量单测与旧装配点）不带执行器，
     * 此时返回受控的 {@code 501} 边界错误，而不是让 {@code null} 执行器冒成 HTTP 500。</p>
     */
    @PostMapping("/advice/async")
    @PreAuthorize("hasRole('STUDENT')")
    public R<AgentAsyncSubmission> adviceAsync(
            @RequestBody(required = false) DrivingAgentRequest request) {
        var user = SecurityUtils.requireUser();
        requestGuard.checkAgent(user, request);
        if (asyncExecutor == null) {
            throw new BusinessException(501, "当前装配未启用 Agent 异步入口");
        }
        // 字段规范化与图/内部目标的选择都留在服务层：同步与异步因此共用同一份边界实现。
        AgentGraphRequest graphRequest = drivingAdviceAgentService.graphRequestFor(user, request);
        return R.ok(asyncExecutor.submit(user, graphRequest));
    }
}
