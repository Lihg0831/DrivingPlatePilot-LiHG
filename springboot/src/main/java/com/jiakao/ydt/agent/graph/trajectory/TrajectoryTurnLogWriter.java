package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;

/**
 * 人可读轮次日志（设计 §11.3）的文件 sink。
 *
 * <p><b>与轨迹 JSONL 共用同一个启用开关</b>：本 Bean 与 {@link JsonlTrajectoryWriter} 由
 * <em>同一个</em> {@code @ConditionalOnProperty(name = "jsonl-enabled")} 生产
 * （{@code TrajectoryPersistenceConfiguration} 的嵌套配置类），因此"轨迹 JSONL 开着"与
 * "人读轮次日志开着"是同一件事，不存在第二个开关可以漂移。</p>
 *
 * <p><b>路径</b>：从 {@code jsonl-path} 派生——同目录、同文件名，扩展名换成 {@code .log}
 * （{@code logs/agent-trajectory.jsonl} → {@code logs/agent-trajectory.log}）。派生规则由
 * {@link #pathFor(Path)} 单点实现，配置只写一次。</p>
 *
 * <p><b>写的是<em>整条运行</em>的渲染结果</b>：{@link #appendRun(List)} 直接取
 * {@link TrajectoryReplayService#renderLines(List)} 的输出，因此</p>
 * <ul>
 *   <li>文件内容与"把本次运行的 recorder 事件交给渲染器"<strong>逐行相同</strong>——包括
 *       {@code route}/{@code model}/{@code tool}/{@code guardrail}/{@code finalize}
 *       <em>全部</em>事件类型，不会因为某个事件类型没有专属日志方法而缺失（例如终态
 *       {@code finalize}）；</li>
 *   <li>渲染只有一份实现（{@link TrajectoryReplayService}），本类不做任何格式化；</li>
 *   <li>行分隔符固定为 {@link TrajectoryReplayService#LINE_SEPARATOR}（{@code "\n"}），
 *       因此文件在 Windows 上也与 {@code render(events)} 的字节一致。</li>
 * </ul>
 *
 * <p>写入失败抛固定文案的 {@link IllegalStateException}（不含原文与路径内容），由
 * {@link DatabaseTrajectoryRecorder} 转成结构化告警。</p>
 */
public class TrajectoryTurnLogWriter {

    /** 轨迹 JSONL 的扩展名；派生人读日志路径时替换它。 */
    private static final String JSONL_SUFFIX = ".jsonl";

    /** 人读轮次日志的扩展名。 */
    private static final String TURN_LOG_SUFFIX = ".log";

    private final Path path;
    private final TrajectoryReplayService replay;

    public TrajectoryTurnLogWriter(Path path) {
        this(path, new TrajectoryReplayService());
    }

    /**
     * @param path   人读轮次日志路径（由 {@link #pathFor(Path)} 从 {@code jsonl-path} 派生）
     * @param replay 唯一的渲染实现；生产装配注入同一个 Bean，缺省构造器使用无状态新实例
     */
    public TrajectoryTurnLogWriter(Path path, TrajectoryReplayService replay) {
        this.path = Objects.requireNonNull(path, "path");
        this.replay = Objects.requireNonNull(replay, "replay");
    }

    /**
     * 追加一次运行的<strong>完整</strong>轮次日志（一次写入；空轨迹不产生空行）。
     *
     * @param events 本次运行的 recorder 事件（权威顺序，含终态事件）
     */
    public void appendRun(List<AgentTrajectoryEvent> events) {
        List<String> lines = replay.renderLines(events == null ? List.of() : events);
        if (lines.isEmpty()) {
            return;
        }
        write(String.join(TrajectoryReplayService.LINE_SEPARATOR, lines)
                + TrajectoryReplayService.LINE_SEPARATOR);
    }

    private void write(String payload) {
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, payload, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        }
        catch (IOException error) {
            // 文案固定：绝不把路径内容或事件文本嵌进异常信息。
            throw new IllegalStateException("Agent 人读轮次日志写入失败", error);
        }
    }

    /** 配置的输出路径。 */
    public Path path() {
        return path;
    }

    /**
     * 从轨迹 JSONL 路径派生人读轮次日志路径：同目录、同主文件名、扩展名换成 {@code .log}。
     *
     * @param jsonlPath {@code ai.agent.graph.trajectory.jsonl-path}
     */
    public static Path pathFor(Path jsonlPath) {
        Objects.requireNonNull(jsonlPath, "jsonlPath");
        String fileName = jsonlPath.getFileName() == null ? "" : jsonlPath.getFileName().toString();
        String base = fileName.endsWith(JSONL_SUFFIX)
                ? fileName.substring(0, fileName.length() - JSONL_SUFFIX.length())
                : fileName;
        String derived = base + TURN_LOG_SUFFIX;
        Path parent = jsonlPath.getParent();
        return parent == null ? Path.of(derived) : parent.resolve(derived);
    }
}
