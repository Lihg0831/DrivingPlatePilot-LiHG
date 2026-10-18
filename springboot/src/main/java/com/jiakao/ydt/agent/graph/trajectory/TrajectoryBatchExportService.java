package com.jiakao.ydt.agent.graph.trajectory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 批量场景导出（设计 §11.4）：<strong>每个运行一行 JSON</strong>。
 *
 * <p><b>一行里同时满足两处合同</b>（计划 Task 13 Step 4）：</p>
 * <ul>
 *   <li>§11.4 的批量形状：
 *       {@code scenario}/{@code messages}/{@code outputs}/{@code decisions}/{@code final_output}/
 *       {@code orchestration}；</li>
 *   <li>每个运行的证据形状：{@code graphId}/{@code role}/{@code request}/{@code decisions}/
 *       {@code events}/{@code terminal}/{@code deliveryHash}，外加 {@code runId}（行上下文，
 *       §11.2 裁定）。</li>
 * </ul>
 *
 * <p>这两组键合并在同一行是有意的：批量证据需要"场景视角"（人读、对比）与"运行视角"
 * （事件数组、终态、交付物 hash）同时在场，分成两个文件只会让两者悄悄漂移。</p>
 *
 * <p><b>不含原文</b>：{@code events} 是 recorder 的脱敏事件；{@code messages}/{@code outputs}
 * 是它们的脱敏摘要；{@code final_output} 是交付物（再脱敏一次，幂等）。本类<strong>不</strong>
 * 重新执行图、不重新推导决策，也拿不到任何 prompt 或工具参数原文。</p>
 */
@Component
public class TrajectoryBatchExportService {

    private final ObjectMapper json;

    public TrajectoryBatchExportService(ObjectMapper json) {
        this.json = Objects.requireNonNull(json, "json");
    }

    /**
     * 导出成 JSONL 行（顺序与入参一致；同一入参永远得到逐字相同的行）。
     *
     * @throws IllegalArgumentException 场景列表为空——也就是<strong>批量场景文件里一个场景都没有</strong>
     *                                  （空文件、全是空行），因此文案说的是"场景文件为空"
     */
    public List<String> export(List<TrajectoryExportRun> runs) {
        if (runs == null || runs.isEmpty()) {
            throw new IllegalArgumentException("批量场景文件为空：至少需要一个场景");
        }
        List<String> lines = new ArrayList<>();
        for (TrajectoryExportRun run : runs) {
            lines.add(encode(run));
        }
        return List.copyOf(lines);
    }

    /** 一行 JSON；键顺序固定，因此导出行可直接逐字对比。 */
    public String encode(TrajectoryExportRun run) {
        Objects.requireNonNull(run, "run");
        Map<String, Object> row = new LinkedHashMap<>();
        // §11.4 的批量形状
        row.put("scenario", run.scenario());
        row.put("messages", run.messages());
        row.put("outputs", run.outputs());
        row.put("decisions", run.decisions());
        row.put("final_output", run.delivery());
        row.put("orchestration", run.orchestration());
        // 每个运行的证据形状
        row.put("runId", run.runId());
        row.put("graphId", run.graphId());
        row.put("role", run.roleCode());
        row.put("agentType", run.agentType());
        row.put("request", run.request());
        row.put("events", run.events());
        row.put("terminal", terminal(run));
        row.put("deliveryHash", run.deliveryHash());
        try {
            return json.writeValueAsString(row);
        }
        catch (JsonProcessingException error) {
            throw new IllegalStateException("Agent 轨迹批量导出序列化失败", error);
        }
    }

    private static Map<String, Object> terminal(TrajectoryExportRun run) {
        Map<String, Object> terminal = new LinkedHashMap<>();
        terminal.put("status", run.status());
        terminal.put("degraded", run.degraded());
        terminal.put("finalAuthor", run.orchestration().finalAuthor());
        terminal.put("guardrailTripped", run.orchestration().guardrailTripped());
        return terminal;
    }
}
