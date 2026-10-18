package com.jiakao.ydt.agent.graph.runtime;

/**
 * 闭集路由失败（设计 §6.3 / §6.4）：Supervisor 在限定次数内没有返回当前图 YAML 闭集内的目标，
 * 或者请求了一个已经上锁的 final author。
 *
 * <p>这是一个<strong>编排错误</strong>，不是可降级结果：路由器绝不改选默认专家、绝不回退固定
 * 顺序、也绝不静默返回 {@code FINISH}。调用方（Task 9 的护栏、Task 11 的执行服务）负责把它
 * 映射为明确的降级出口。异常信息里可能出现的模型输出片段一定先经
 * {@code RoleAgentSensitiveDataPolicy#redactModelText} 脱敏并截断
 * （见 {@link TracedSupervisorEdgeAction}）。</p>
 */
public final class GraphRoutingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GraphRoutingException(String message) {
        super(message);
    }
}
