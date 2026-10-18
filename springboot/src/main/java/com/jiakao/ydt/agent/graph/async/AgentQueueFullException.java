package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.common.exception.BusinessException;

/**
 * 异步入口的<strong>容量边界</strong>错误：4 个工作线程 + 8 个排队任务已经全部占满
 * （设计 §9.2 的"队列满快速拒绝"）。
 *
 * <p>它是边界错误，不是降级：调用方应立即收到失败响应，绝不能被伪装成一次
 * {@code DEGRADED} 的图运行（设计 §8.5 / §12.2）。</p>
 *
 * <p><b>它一定发生在创建运行记录之前</b>：准入令牌先于 {@code AiAgentRunService.start} 获取，
 * 因此队列满时<em>不会</em>留下任何孤儿 {@code RUNNING} 行——这正是本异常与
 * {@link AgentSubmissionException} 的区别：后者发生在行已经创建之后。</p>
 */
public class AgentQueueFullException extends BusinessException {

    /** 稳定的业务状态码：与既有"请求过频/容量不足"边界错误同一档（{@code AiRequestGuard}）。 */
    public static final int CODE = 429;

    /** 固定文案（绝不回显内部状态、线程名或队列内容）。 */
    public static final String MESSAGE = "Agent 异步任务队列已满，请稍后重试";

    public AgentQueueFullException() {
        super(CODE, MESSAGE);
    }
}
