package com.jiakao.ydt.agent.graph.model;

import java.util.List;
import java.util.Objects;

/**
 * 一次图运行的结果。
 *
 * <p>{@code status}/{@code delivery}/{@code orchestration} 是结果装配的落点：
 * {@code trajectory()} 与 {@code orchestration()} 可读，交付物来自
 * {@code final_author_key} 指向的 output key（绝不从 {@code messages} 猜最后一条）。
 * 事实字段与兼容投影由 Task 11/17 在同一记录上补齐。</p>
 *
 * <p><b>Task 9 的降级出口</b>（设计 §12.2）：护栏触发、provider 失败、预算耗尽与
 * final author 失败都<strong>正常返回</strong>本记录，状态为 {@link #STATUS_DEGRADED}，
 * {@code delivery} 非空且写明是哪一条限制或哪一类失败结束了运行。它们绝不是 500，
 * 也绝不回退旧的 {@code Planner}/{@code Executor}/{@code Replanner} 编排（不变式 §13.1）。</p>
 *
 * @param graphId        图 ID
 * @param status         运行状态，见 {@link #STATUS_COMPLETED}/{@link #STATUS_INCOMPLETE}/
 *                       {@link #STATUS_DEGRADED}
 * @param delivery       本图最终交付物原文（来自 final author 的 output key；降级时是显式降级文本）
 * @param orchestration  编排摘要
 * @param trajectory     运行内轨迹事件（有序，seq 连续）
 */
public record AgentGraphResult(
        String graphId,
        String status,
        String delivery,
        AgentOrchestration orchestration,
        List<AgentTrajectoryEvent> trajectory) {

    /** 图跑到 END 且 final author 产出了非空交付物。 */
    public static final String STATUS_COMPLETED = "completed";

    /** 图跑到 END 但 final author 的 output key 为空。 */
    public static final String STATUS_INCOMPLETE = "incomplete";

    /**
     * 本次运行以<strong>显式降级</strong>收场（设计 §12.2）：
     * 护栏触发、provider 失败、运行预算耗尽或 final author 失败。
     *
     * <p>历史的 {@code AiAgentRunService.complete} 把“降级”落库成 {@code DEGRADED} 状态，
     * 本常量与它逐字一致，因此图链路与历史记录不需要第二套映射。</p>
     */
    public static final String STATUS_DEGRADED = "DEGRADED";

    /** 降级交付物的显式标注；所有降级文本都必须带它。 */
    public static final String DEGRADE_LABEL = "[降级]";

    public AgentGraphResult {
        Objects.requireNonNull(graphId, "graphId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(orchestration, "orchestration");
        delivery = delivery == null ? "" : delivery;
        trajectory = List.copyOf(Objects.requireNonNull(trajectory, "trajectory"));
    }

    /** 本次运行是否以显式降级收场。 */
    public boolean degraded() {
        return STATUS_DEGRADED.equals(status);
    }

    /**
     * 本次运行是否产出了<strong>可用的真实交付物</strong>。
     *
     * <p>{@code false} 有两种情形，且它们对调用方是同一件事：显式降级（{@link #degraded()}）
     * 与 {@link #STATUS_INCOMPLETE}（图跑到 END，但 final author 的 output key 为空，
     * 交付物已被替换成最小兜底文案）。</p>
     *
     * <p><b>为什么必须单独有这个方法（2026-09-18 线上缺陷）</b>：调用方普遍用
     * {@code degraded()} 当作"这次运行算不算失败"的唯一判据，于是 {@code incomplete} 的运行
     * 一路被当成成功——角色响应不标降级、{@code AiAgentRunService.complete} 把它落库成
     * {@code status=SUCCEEDED / degraded=0}，而交付物其实是
     * "[降级] 本次运行未产出交付物"。用户连续三次看到"成功"却拿不到报告，根因就在这里。
     * 所以凡是决定"响应是否降级 / 是否算失败"的地方，一律用本方法，而不是 {@code degraded()}。</p>
     *
     * <p><b>不把 {@code degraded()} 改成"非 completed"</b>：该访问器还feed轨迹导出
     * （{@code TrajectoryExportRun} 的终态与 {@code TrajectoryBatchExportService} 的
     * {@code degraded} 列），把 {@code incomplete} 记成 {@code degraded=true} 会让导出文件里的
     * 降级率虚高，那也是一种说谎。两个概念分开表达。</p>
     */
    public boolean deliveredUsableContent() {
        return STATUS_COMPLETED.equals(status);
    }
}
