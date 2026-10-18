package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.ai.AiRequestContextFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 每轮模型调用与每次工具调用的结构化日志边界（设计 §11.5）。
 *
 * <p><b>发射点在产生点，不在终态</b>：{@code ai_agent_llm}／{@code ai_agent_tool} 由
 * {@code TracedChatModel.recordModel} 与 {@code GraphToolCallbackFactory.recordToolEvent}
 * 在事件刚写下时就调用本类。因此：挂起的运行（40 s 同步 / 120 s 异步预算）在日志里<em>看得见</em>；
 * 中途被杀的进程、被 {@code recoverStale} 收走的运行也有它们已经发生的调用记录；每行的时间戳
 * 就是那次调用的时间，延迟相关性能被计算；而"条件 {@code UPDATE} 匹配 0 行"不再与日志矛盾
 * （日志描述的是已经发生的调用，代价是它可能描述一条最终没提交的运行——这一点在报告里点名）。</p>
 *
 * <p><b>两种前缀</b>：模型调用是
 * {@code ai_agent_llm requestId=… runId=… graphId=… agent=… model=… llmCallIndex=…
 * inTokens=… outTokens=… durationMs=…}；工具调用沿用既有的 {@code ai_agent_tool} 前缀。</p>
 *
 * <p><b>{@code ai_agent_tool} 现在有两套字段集合</b>（有意保留前缀、字段集合不同）：</p>
 * <ul>
 *   <li>旧链路 {@code DrivingAgentExecutor}：{@code requestId tool subject outcome durationMs}
 *       （subject 是学生科目）；</li>
 *   <li>图链路本类：{@code requestId runId tool outcome durationMs}
 *       （图运行没有"学生科目"概念，但有运行行 ID）。</li>
 * </ul>
 * <p>维护者注意：按 {@code tool=} 建索引的消费者必须容忍这两组键；两者共有的
 * {@code requestId}/{@code tool}/{@code outcome}/{@code durationMs} 是稳定的交集。</p>
 *
 * <p><b>{@code requestId} 的两种来源</b>：调用方传入的 {@code requestId} 优先（生产路径把
 * 入口线程上捕获的请求 ID 绑在 recorder 上，因此模型调用即使将来跑在别的线程上也不会丢），
 * 为空时回落到当前 MDC，仍然为空则写 {@code -}（与既有 {@code ai_agent_tool} 日志同一约定）。
 * 字段只来自 recorder 的脱敏元数据：没有 prompt、没有工具参数、没有模型输出原文。</p>
 *
 * <p><b>本类不写 §11.3 的人读轮次日志</b>：那个文件是<em>整条运行</em>的产物，必须包含
 * {@code route}/{@code model}/{@code tool}/{@code guardrail}/{@code finalize} 全部事件类型。
 * 逐事件发射只覆盖有专属日志方法的两类（route/model、tool），终态 {@code finalize} 与
 * {@code guardrail} 会缺失，文件就成了渲染器的严格子集。因此人读轮次日志由
 * {@link DatabaseTrajectoryRecorder#mirror} 在拿到<strong>全部</strong>事件时一次写出
 * （见 {@link TrajectoryTurnLogWriter#appendRun}），与 {@code renderLines(events)} 逐行相同是
 * 构造性的。本类只负责实时可观测性。</p>
 */
@Component
public class TrajectoryStructuredLogger {

    private static final Logger log = LoggerFactory.getLogger(TrajectoryStructuredLogger.class);

    /** 工具成功/失败的字面量，与历史记录（{@code SUCCEEDED}/{@code FAILED}）保持一致。 */
    private static final String SUCCEEDED = "SUCCEEDED";

    private static final String FAILED = "FAILED";

    /** 一次模型调用的结构化行（§11.5 的字段逐个对应）。 */
    public void logModelCall(long runId, String requestId, AgentTrajectoryEvent event) {
        Objects.requireNonNull(event, "event");
        log.info("ai_agent_llm requestId={} runId={} graphId={} agent={} model={} llmCallIndex={} "
                        + "inTokens={} outTokens={} durationMs={}",
                resolveRequestId(requestId), runId, event.graphId(), event.agent(),
                event.model() == null ? "" : event.model(), event.llmCallIndex(),
                event.promptTokens(), event.completionTokens(), event.durationMs());
    }

    /** 一次工具调用的结构化行；前缀沿用既有的 {@code ai_agent_tool}（字段集合见类注释）。 */
    public void logToolCall(long runId, String requestId, AgentTrajectoryEvent event) {
        Objects.requireNonNull(event, "event");
        log.info("ai_agent_tool requestId={} runId={} tool={} outcome={} durationMs={}",
                resolveRequestId(requestId), runId, toolName(event), outcomeOf(event),
                event.durationMs());
    }

    /**
     * 当前请求 ID：MDC 有值时用它，没有请求上下文时返回 {@code -}。
     *
     * <p>生产路径在<strong>入口线程</strong>上调用它并把结果绑到本次运行的 recorder，
     * 因此将来把模型调用搬到别的线程（异步入口）时 {@code requestId} 仍然正确——不依赖
     * "发射点的线程恰好带着 MDC"这个假设。</p>
     */
    public static String currentRequestId() {
        String requestId = MDC.get(AiRequestContextFilter.REQUEST_ID_KEY);
        return requestId == null || requestId.isBlank() ? "-" : requestId;
    }

    private static String resolveRequestId(String requestId) {
        return requestId == null || requestId.isBlank() ? currentRequestId() : requestId;
    }

    /** 工具事件里的工具名；缺失时回落到节点名（绝不输出参数）。 */
    private static String toolName(AgentTrajectoryEvent event) {
        return event.toolCalls().isEmpty() ? event.agent() : event.toolCalls().get(0).name();
    }

    private static String outcomeOf(AgentTrajectoryEvent event) {
        if (event.toolCalls().isEmpty()) {
            return FAILED;
        }
        return event.toolCalls().get(0).ok() ? SUCCEEDED : FAILED;
    }
}
