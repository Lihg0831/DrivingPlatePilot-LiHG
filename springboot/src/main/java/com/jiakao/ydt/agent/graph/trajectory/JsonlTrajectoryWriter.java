package com.jiakao.ydt.agent.graph.trajectory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 可选的<strong>轨迹 JSONL</strong> sink（设计 §11.1：{@code ai.agent.graph.trajectory.jsonl-enabled}）。
 *
 * <p>每个运行<strong>一行</strong> JSON，包含行上下文（{@code runId}/{@code graphId}/{@code role}/
 * {@code agentType}）、终态（{@code status}/{@code degraded}）与<strong>裸</strong>脱敏事件数组。
 * 它之所以必须带行上下文：JSONL 一旦离开运行行，事件数组本身再也无法指出它属于哪一次运行
 * ——这正是 §11.2 的 {@code runId} 裁定要解决的问题。</p>
 *
 * <p><b>默认关闭</b>：生产装配只在 {@code jsonl-enabled=true} 时创建本类的 Bean，
 * 因此默认 profile 不会创建文件、也不会创建目录（{@code TrajectoryPersistenceConfiguration}）。</p>
 *
 * <p><b>失败</b>：IO 失败抛 {@link IllegalStateException}（文案固定、不含原文），由
 * {@link DatabaseTrajectoryRecorder} 捕获成结构化告警——本类不自己决定"要不要吞掉"，
 * 那条策略只属于 recorder，这样测试也能直接观察真实写入行为。</p>
 */
public class JsonlTrajectoryWriter {

    private final Path path;
    private final ObjectMapper json;

    public JsonlTrajectoryWriter(Path path, ObjectMapper json) {
        this.path = Objects.requireNonNull(path, "path");
        this.json = Objects.requireNonNull(json, "json");
    }

    /** 追加一个运行的轨迹行；目录不存在时创建。 */
    public void append(TrajectoryRecord trajectory) {
        Objects.requireNonNull(trajectory, "trajectory");
        String line = encode(trajectory) + System.lineSeparator();
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        }
        catch (IOException | UncheckedIOException error) {
            // 文案固定：绝不把路径内容或事件文本嵌进异常信息。
            throw new IllegalStateException("Agent 轨迹 JSONL 写入失败", error);
        }
    }

    /** 一行 JSON 对象；键顺序固定，因此同一输入永远得到逐字相同的行。 */
    public String encode(TrajectoryRecord trajectory) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", trajectory.runId());
        row.put("graphId", trajectory.graphId());
        row.put("role", trajectory.roleCode());
        row.put("agentType", trajectory.agentType());
        row.put("status", trajectory.status());
        row.put("degraded", trajectory.degraded());
        row.put("events", trajectory.events());
        try {
            return json.writeValueAsString(row);
        }
        catch (JsonProcessingException error) {
            throw new IllegalStateException("Agent 轨迹 JSONL 序列化失败", error);
        }
    }

    /** 配置的输出路径。 */
    public Path path() {
        return path;
    }
}
