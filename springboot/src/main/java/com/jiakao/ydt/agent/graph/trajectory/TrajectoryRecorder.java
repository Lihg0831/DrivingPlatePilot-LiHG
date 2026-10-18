package com.jiakao.ydt.agent.graph.trajectory;

/**
 * <strong>持久化面向</strong>的轨迹 recorder 接口（设计 §11.1/§11.4 的 DB/文件落点）。
 *
 * <p><b>与 {@code com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder} 的分工（必须分清）</b>：</p>
 * <table border="1">
 *   <caption>两个 recorder</caption>
 *   <tr><th></th><th>{@code model.AgentTrajectoryRecorder}</th><th>{@code trajectory.TrajectoryRecorder}</th></tr>
 *   <tr><td>角色</td>
 *       <td><b>运行内类型权威</b>：按 {@code seq} 追加内存事件、先脱敏再 hash、维护
 *           {@code turn}/{@code llmCallIndex}，结果装配与轨迹读都只认它</td>
 *       <td><b>持久化缝</b>：只把终态那<em>一份已经脱敏的</em>事件数组编码给运行行、
 *           镜像给可选 JSONL，不做记账、不产生事件</td></tr>
 *   <tr><td>生命周期</td><td>一次运行一个，运行期间持续写入</td>
 *       <td>无状态策略（Spring 单例），终态调用</td></tr>
 *   <tr><td>输入</td><td>prompt/输出/工具参数原文（内部先脱敏）</td>
 *       <td>只接受 {@link TrajectoryRecord}（已经是脱敏结果，没有原文入口）</td></tr>
 * </table>
 *
 * <p>因此本接口<strong>不是</strong>运行内记账的一部分，也绝不能在想记事件时被调用：
 * 它只回答"这一次运行的终态轨迹要落到哪里、以什么形状落"。</p>
 *
 * <p><b>为什么是 encode + mirror 两个方法（而不是一个 record(...)）</b>：数据库写入必须发生在
 * 调用方<em>那一条</em>终态 {@code UPDATE} 里（Task 12 的单写入者合同），而非事务性 sink
 * （JSONL 文件）只能在 {@code UPDATE} 真正提交之后写——否则一次 0 行的 {@code UPDATE} 也会留下
 * 一行"这次运行存在"的导出证据。两个方法把这两个时刻显式分开。</p>
 */
public interface TrajectoryRecorder {

    /**
     * 编码终态轨迹的运行行载荷（<strong>裸</strong>脱敏事件数组，与 {@code trajectory_json}
     * 的历史内容逐字一致）。调用方必须在自己的终态 {@code UPDATE} 里写它。
     *
     * <p><b>失败语义</b>：数据库载荷是终态写入的一部分，编码失败（例如超过存储上限）
     * <strong>必须冒泡</strong>——静默丢掉轨迹就是丢证据。</p>
     *
     * @return 运行行载荷；数据库 sink 关闭时返回空串（调用方因此不写该列）
     */
    String encode(TrajectoryRecord trajectory);

    /**
     * 把同一份终态轨迹镜像到非事务性 sink（JSONL）。调用方必须在终态 {@code UPDATE}
     * 成功之后调用（生产实现用事务同步的 {@code afterCommit}）。
     *
     * <p><b>失败语义</b>：JSONL 是旁路镜像，写入失败只记结构化告警，绝不泄露原文、
     * 绝不改变已经提交的业务结果（brief Step 3 的合同）。</p>
     */
    void mirror(TrajectoryRecord trajectory);
}
