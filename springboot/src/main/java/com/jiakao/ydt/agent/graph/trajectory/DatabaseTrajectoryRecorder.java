package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.config.AiAgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/**
 * 默认的持久化面向 recorder：<strong>数据库载荷（默认开） + 可选 JSONL 镜像（默认关）</strong>。
 *
 * <p><b>命名区分</b>：本类与 {@code com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder}
 * 是两个东西——前者是"终态轨迹以什么形状落到哪里"的持久化策略，后者是运行内按 {@code seq}
 * 追加事件、先脱敏再 hash 的<strong>类型权威</strong>。本类不产生事件、不做记账，只接受已经脱敏的
 * {@link TrajectoryRecord}（见 {@link TrajectoryRecorder} 的对照表）。</p>
 *
 * <p><b>两个 sink 的形状与时机</b>：</p>
 * <ol>
 *   <li>{@link #encode}：用与 Task 12 完全相同的 {@link AiHistoryJsonCodec#writeTrajectory} 编码成
 *       <strong>裸</strong>脱敏数组，交给调用方在<em>同一条</em>终态 {@code UPDATE} 里写
 *       （{@code trajectory_json} 因此保持单写入者、单次写入与裸数组形状）；</li>
 *   <li>{@link #mirror}：仅在 {@code jsonl-enabled=true} 时追加一行，且由调用方在
 *       {@code UPDATE} 提交之后调用；写入失败只记
 *       {@code ai_agent_trajectory_jsonl outcome=failed errorType=…} 的结构化告警，
 *       <strong>绝不泄露原文、绝不改变已经提交的业务结果</strong>（不重抛）。</li>
 * </ol>
 *
 * <p>{@code jsonl-enabled=true} 却没有可用 writer（生产装配缺少 Bean）时同样只告警：
 * 配置错误不能把一条已经提交的业务记录打成失败。</p>
 *
 * <p><b>这里没有日志发射</b>：{@code ai_agent_llm}/{@code ai_agent_tool} 在<em>产生点</em>就发
 * （见 {@link TrajectoryStructuredLogger}、{@code TracedChatModel} 与
 * {@code GraphToolCallbackFactory}），因此挂起的运行也看得见；把这些行挪到终态会产生
 * "运行结束才出现、且整条运行挤在同一个时间戳"的假象。{@code mirror} 写的人读轮次日志则是
 * <strong>整条运行</strong>的产物（含 {@code finalize}/{@code guardrail}），它必须看到全部事件，
 * 因此只能由这里写。</p>
 */
public class DatabaseTrajectoryRecorder implements TrajectoryRecorder {

    private static final Logger log = LoggerFactory.getLogger(DatabaseTrajectoryRecorder.class);

    /** 轨迹 JSONL sink 的告警前缀。 */
    private static final String JSONL_SINK = "ai_agent_trajectory_jsonl";

    /** 人读轮次日志 sink 的告警前缀。 */
    private static final String TURN_LOG_SINK = "ai_agent_trajectory_turnlog";

    private final AiAgentProperties.Graph.Trajectory config;
    private final AiHistoryJsonCodec jsonCodec;
    private final JsonlTrajectoryWriter jsonlWriter;
    private final TrajectoryTurnLogWriter turnLogWriter;

    /**
     * @param config        轨迹开关与路径（{@code ai.agent.graph.trajectory.*}）
     * @param jsonCodec     与运行记录共用的 JSON 编解码器（裸数组形状的唯一来源）
     * @param jsonlWriter   JSONL sink；{@code null} 表示没有可用的 writer
     * @param turnLogWriter 人读轮次日志 sink（§11.3，与 JSONL 同一个开关）；
     *                      {@code null} 表示没有可用的 writer
     */
    public DatabaseTrajectoryRecorder(AiAgentProperties.Graph.Trajectory config,
                                      AiHistoryJsonCodec jsonCodec,
                                      JsonlTrajectoryWriter jsonlWriter,
                                      TrajectoryTurnLogWriter turnLogWriter) {
        this.config = Objects.requireNonNull(config, "config");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
        this.jsonlWriter = jsonlWriter;
        this.turnLogWriter = turnLogWriter;
    }

    @Override
    public String encode(TrajectoryRecord trajectory) {
        Objects.requireNonNull(trajectory, "trajectory");
        if (!config.isDatabaseEnabled()) {
            return "";
        }
        return jsonCodec.writeTrajectory(trajectory.events());
    }

    /**
     * 把同一份终态轨迹镜像到两个文件 sink：轨迹 JSONL（一行一个运行）与 §11.3 的人读轮次日志
     * （整条运行的渲染结果）。
     *
     * <p><b>为什么人读轮次日志在这里写，而不是由 §11.5 的结构化日志发射点逐事件写</b>：这里是
     * <em>唯一</em>拿到"本次运行<strong>全部</strong>事件"的地方。逐事件发射只覆盖有专属日志方法的
     * 事件类型（route/model/tool），终态 {@code finalize} 与 {@code guardrail} 会缺失——文件就成了
     * 渲染器的严格子集。整条运行交给 {@link TrajectoryTurnLogWriter#appendRun} 之后，
     * 文件与 {@code renderLines(events)} 逐行相同是<strong>构造性</strong>的，而不是靠"记得在每个
     * 产生点都调一次日志"。实时可观测性由结构化行负责（它们在产生点发射）。</p>
     *
     * <p>两个 sink 各自隔离失败：JSONL 写不进去不阻止人读日志，反之亦然。</p>
     */
    @Override
    public void mirror(TrajectoryRecord trajectory) {
        Objects.requireNonNull(trajectory, "trajectory");
        if (!config.isJsonlEnabled()) {
            return;
        }
        mirrorJsonl(trajectory);
        mirrorTurnLog(trajectory);
    }

    private void mirrorJsonl(TrajectoryRecord trajectory) {
        if (jsonlWriter == null) {
            warn(JSONL_SINK, "no_writer");
            return;
        }
        try {
            jsonlWriter.append(trajectory);
        }
        catch (RuntimeException failure) {
            warn(JSONL_SINK, failure.getClass().getSimpleName());
        }
    }

    private void mirrorTurnLog(TrajectoryRecord trajectory) {
        if (turnLogWriter == null) {
            warn(TURN_LOG_SINK, "no_writer");
            return;
        }
        try {
            turnLogWriter.appendRun(trajectory.events());
        }
        catch (RuntimeException failure) {
            warn(TURN_LOG_SINK, failure.getClass().getSimpleName());
        }
    }

    /** 结构化告警：字段只来自 sink 名、异常类名与固定文案，绝不回显原文/路径内容。 */
    private void warn(String sink, String errorType) {
        log.warn("{} outcome=failed errorType={}", sink, errorType);
    }
}
