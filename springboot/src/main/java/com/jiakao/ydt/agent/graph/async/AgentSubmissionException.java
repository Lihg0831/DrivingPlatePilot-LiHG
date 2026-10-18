package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.common.exception.BusinessException;

/**
 * 异步入口的<strong>提交失败</strong>错误：容量已经拿到、运行记录也已经创建，但任务没能交接给
 * 工作线程（执行器正在关闭，或线程池在重试窗口内始终拒绝这次提交）。
 *
 * <p>抛出它之前，刚创建的那条运行记录已经被立即写成 {@code FAILED}
 * （{@code AiAgentRunService.FAILURE_INTERRUPTED}），容量也已经释放，因此<strong>不会</strong>
 * 留下一条谁也执行不了的 {@code RUNNING} 行。</p>
 *
 * <p><strong>调用方可以拿到那条已经失败的行</strong>：{@link #runId()} 给出刚创建的运行记录 ID，
 * 详情接口因此能把它展示成一次受控失败，而不是让调用方拿着一个不存在的句柄。执行器在
 * "还没建行就拒绝"的路径上（应用正在关闭）给出 {@code null}。</p>
 *
 * <p>它同样是边界错误而不是降级：调用方拿到的是一次明确的失败，而不是一个永远查不到终态的
 * {@code runId}。</p>
 */
public class AgentSubmissionException extends BusinessException {

    /** 与 {@code BusinessException(String)} 一致的稳定状态码（服务端未能受理这次提交）。 */
    public static final String MESSAGE = "Agent 异步任务提交失败";

    /** 已建行但交接失败时那条运行记录的 ID；{@code null} 表示这次提交没有创建任何行。 */
    private final Long runId;

    /** 应用正在关闭：还没有创建任何运行记录，因此没有 {@code runId}。 */
    public AgentSubmissionException() {
        this(null, null);
    }

    /**
     * @param runId 已经创建并已被写成 {@code FAILED} 的运行记录 ID；{@code null} 表示没有建行
     */
    public AgentSubmissionException(Long runId) {
        this(runId, null);
    }

    /**
     * @param runId 已经创建并已被写成 {@code FAILED} 的运行记录 ID；{@code null} 表示没有建行
     * @param cause 交接失败的底层原因（线程池拒绝、执行器已关闭）。它不写入用户可见文案：
     *              {@link BusinessException} 的消息只有 {@value #MESSAGE}
     */
    public AgentSubmissionException(Long runId, Throwable cause) {
        super(MESSAGE);
        this.runId = runId;
        if (cause != null) {
            initCause(cause);
        }
    }

    /** 刚创建并已收成 {@code FAILED} 的运行记录 ID；{@code null} 表示这次提交没有创建行。 */
    public Long runId() {
        return runId;
    }
}
