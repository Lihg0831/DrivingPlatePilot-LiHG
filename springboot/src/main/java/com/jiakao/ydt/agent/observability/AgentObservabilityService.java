package com.jiakao.ydt.agent.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.contract.AdminDiagnosticView;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.observability.AdminAgentRunObservabilityView;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 管理员运行观测只读查询服务（SPEC-03 T3-4, FR-03-03, AC-03-07）。
 *
 * <p>跨角色/跨用户只读 {@code biz_ai_agent_run}，但仅返回脱敏后的模型元数据、聚合指标与最多 200 条分段 Span；
 * 绝不返回 {@code requestJson}、{@code resultJson}、{@code delivery}、{@code modelBaseUrl}、{@code title} 或 {@code summary}。</p>
 */
@Slf4j
@Service
public class AgentObservabilityService {

    public static final int MAX_SPANS = 200;
    private static final int MAX_ERROR_MESSAGE_CHARS = 512;

    private final BizAiAgentRunMapper mapper;
    private final AiHistoryJsonCodec jsonCodec;

    public AgentObservabilityService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec jsonCodec) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    public AdminAgentRunObservabilityView getRunObservability(Long runId) {
        BizAiAgentRun row = runId == null ? null : mapper.selectById(runId);
        if (row == null) {
            throw new BusinessException(404, "Agent 运行不存在");
        }
        return buildObservabilityView(row);
    }

    /**
     * 从运行行直接构建管理员诊断视图（SPEC-06 FR-06-01, T6-1）。
     */
    public AdminDiagnosticView buildAdminDiagnosticView(BizAiAgentRun row) {
        if (row == null) {
            return null;
        }
        return toAdminDiagnosticView(buildObservabilityView(row));
    }

    /**
     * 将观测视图投影为双层契约中的 {@link AdminDiagnosticView}（SPEC-06 FR-06-01, T6-1）。
     */
    public AdminDiagnosticView toAdminDiagnosticView(AdminAgentRunObservabilityView view) {
        if (view == null) {
            return null;
        }
        return AdminDiagnosticView.from(view, extractNodeFlow(view.spans()));
    }

    private AdminAgentRunObservabilityView buildObservabilityView(BizAiAgentRun row) {
        List<AgentTrajectoryEvent> events = parseEvents(row.getId(), row.getTrajectoryJson());
        SpanExtraction extracted = extractSpans(events);

        String reasonCode = DegradedReasonCodeMapper.normalizeCode(row.getDegradedReasonCode());
        String reasonLabel = DegradedReasonCodeMapper.labelOf(reasonCode);

        AdminAgentRunObservabilityView.ModelInfo modelInfo = new AdminAgentRunObservabilityView.ModelInfo(
                row.getModelName(),
                row.getModelConfigSource(),
                row.getModelScopeCode(),
                row.getModelGlobalRevision(),
                row.getModelRoleRevision());

        AdminAgentRunObservabilityView.MetricsInfo metricsInfo = new AdminAgentRunObservabilityView.MetricsInfo(
                row.getQueuedAt(),
                row.getStartedAt(),
                row.getCompletedAt(),
                row.getQueueWaitMs(),
                row.getFirstFeedbackMs(),
                row.getDurationMs(),
                row.getLlmCalls(),
                row.getToolCalls(),
                row.getInputTokens(),
                row.getOutputTokens(),
                row.getCachedTokens(),
                row.getUsageSource());

        return new AdminAgentRunObservabilityView(
                row.getId(),
                row.getRoleCode(),
                row.getAgentType(),
                row.getGraphId(),
                row.getStatus(),
                Boolean.TRUE.equals(row.getDegraded()),
                reasonCode,
                reasonLabel,
                modelInfo,
                metricsInfo,
                extracted.spans(),
                extracted.truncated(),
                row.getErrorType(),
                redactBounded(row.getErrorMessage(), MAX_ERROR_MESSAGE_CHARS));
    }

    private static List<String> extractNodeFlow(List<AdminAgentRunObservabilityView.SpanView> spans) {
        if (spans == null || spans.isEmpty()) {
            return List.of();
        }
        List<String> flow = new ArrayList<>();
        for (AdminAgentRunObservabilityView.SpanView span : spans) {
            if (span == null) {
                continue;
            }
            String node = span.agent();
            if (node == null || node.isBlank()) {
                continue;
            }
            if (flow.isEmpty() || !flow.get(flow.size() - 1).equals(node)) {
                flow.add(node);
            }
        }
        return List.copyOf(flow);
    }

    private List<AgentTrajectoryEvent> parseEvents(Long runId, String trajectoryJson) {
        if (trajectoryJson == null || trajectoryJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode tree = jsonCodec.readTree(trajectoryJson, "Agent 观测轨迹");
            if (tree == null || !tree.isArray()) {
                return List.of();
            }
            List<AgentTrajectoryEvent> parsed = new ArrayList<>();
            for (JsonNode item : tree) {
                if (!item.isObject()) {
                    continue;
                }
                parsed.add(jsonCodec.readObject(item, AgentTrajectoryEvent.class, "Agent 观测轨迹"));
            }
            return parsed;
        } catch (BusinessException ex) {
            log.warn("ai_agent_observability_trajectory_unreadable runId={} errorType={}",
                    runId, ex.getClass().getSimpleName());
            return List.of();
        }
    }

    private SpanExtraction extractSpans(List<AgentTrajectoryEvent> events) {
        if (events.isEmpty()) {
            return new SpanExtraction(List.of(), false);
        }
        boolean hasExplicitSpans = events.stream()
                .anyMatch(e -> AgentTrajectoryEvent.SPAN.equals(e.event()));
        List<AgentTrajectoryEvent> source = hasExplicitSpans
                ? events.stream().filter(e -> AgentTrajectoryEvent.SPAN.equals(e.event())).toList()
                : events;

        boolean truncated = source.size() > MAX_SPANS
                || source.stream().anyMatch(e -> "TRAJECTORY_TRUNCATED".equals(e.decision()));
        int limit = Math.min(source.size(), MAX_SPANS);
        List<AdminAgentRunObservabilityView.SpanView> views = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            AgentTrajectoryEvent event = source.get(i);
            views.add(toSpanView(event, hasExplicitSpans));
        }
        return new SpanExtraction(List.copyOf(views), truncated);
    }

    private AdminAgentRunObservabilityView.SpanView toSpanView(AgentTrajectoryEvent event, boolean explicitSpan) {
        String spanType = event.spanType();
        if ((spanType == null || spanType.isEmpty()) && !explicitSpan) {
            spanType = inferLegacySpanType(event);
        }
        String status = event.status();
        if ((status == null || status.isEmpty()) && !explicitSpan) {
            status = event.degraded() ? AgentTrajectoryEvent.SPAN_FAILED : AgentTrajectoryEvent.SPAN_SUCCEEDED;
        }
        String toolName = event.toolCalls().isEmpty() ? "" : event.toolCalls().get(0).name();
        if ((toolName == null || toolName.isEmpty()) && AgentTrajectoryEvent.SPAN_TOOL.equals(spanType)) {
            toolName = event.agent();
        }
        return new AdminAgentRunObservabilityView.SpanView(
                event.seq(),
                event.spanId() == null ? "" : event.spanId(),
                event.parentSpanId() == null ? "" : event.parentSpanId(),
                spanType == null ? "" : spanType,
                event.event(),
                event.agent(),
                status == null ? "" : status,
                event.startedAtMs(),
                event.durationMs(),
                event.turn(),
                event.llmCallIndex(),
                event.promptTokens(),
                event.completionTokens(),
                event.usageSource() == null ? "" : event.usageSource(),
                toolName == null ? "" : toolName,
                event.errorCategory() == null ? "" : event.errorCategory(),
                redactBounded(event.summary(), AgentTrajectoryEvent.SUMMARY_MAX_CHARS),
                event.degraded());
    }

    private static String inferLegacySpanType(AgentTrajectoryEvent event) {
        return switch (event.event()) {
            case AgentTrajectoryEvent.ROUTE -> AgentTrajectoryEvent.SPAN_ROUTE;
            case AgentTrajectoryEvent.MODEL -> AgentTrajectoryEvent.SPAN_EXPERT;
            case AgentTrajectoryEvent.TOOL -> AgentTrajectoryEvent.SPAN_TOOL;
            case AgentTrajectoryEvent.FINALIZE -> AgentTrajectoryEvent.SPAN_FINAL_AUTHOR;
            default -> "";
        };
    }

    private static String redactBounded(String text, int maxChars) {
        if (text == null || text.isEmpty()) {
            return text == null ? null : "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text);
        return redacted.length() <= maxChars ? redacted : redacted.substring(0, maxChars);
    }

    private record SpanExtraction(List<AdminAgentRunObservabilityView.SpanView> spans, boolean truncated) {
    }
}
