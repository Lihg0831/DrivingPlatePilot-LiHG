package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.agent.contract.AdminDiagnosticView;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.dto.aihistory.AiAgentRunModelAudit;
import com.jiakao.ydt.dto.aihistory.AiAgentRunSummary;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Agent 运行历史只读查询服务（SPEC-06 FR-06-05 / T6-5）。
 *
 * <p>负责列表显式列投影分页、详情查询与兼容解码，并严格在 {@code ADMIN} 调用方时装配
 * {@link AiAgentRunModelAudit} 与 {@link AdminDiagnosticView}（非管理员恒为 {@code null}）。</p>
 */
@Service
public class AgentRunQueryService {

    private static final List<SFunction<BizAiAgentRun, ?>> SUMMARY_COLUMNS = List.of(
            BizAiAgentRun::getId,
            BizAiAgentRun::getAgentType,
            BizAiAgentRun::getTitle,
            BizAiAgentRun::getStatus,
            BizAiAgentRun::getDegraded,
            BizAiAgentRun::getSummary,
            BizAiAgentRun::getStartedAt,
            BizAiAgentRun::getCompletedAt,
            BizAiAgentRun::getDurationMs);

    private final BizAiAgentRunMapper mapper;
    private final AiHistoryJsonCodec jsonCodec;
    private final AgentRunLifecycleService lifecycleService;
    private final AgentObservabilityService observabilityService;

    @Autowired
    public AgentRunQueryService(
            BizAiAgentRunMapper mapper,
            AiHistoryJsonCodec jsonCodec,
            AgentRunLifecycleService lifecycleService,
            ObjectProvider<AgentObservabilityService> observabilityService) {
        this(mapper, jsonCodec, lifecycleService,
                observabilityService == null ? null : observabilityService.getIfAvailable());
    }

    public AgentRunQueryService(
            BizAiAgentRunMapper mapper,
            AiHistoryJsonCodec jsonCodec,
            AgentRunLifecycleService lifecycleService,
            AgentObservabilityService observabilityService) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService");
        this.observabilityService = observabilityService != null
                ? observabilityService
                : new AgentObservabilityService(mapper, jsonCodec);
    }

    public boolean isRunning(SecurityUser user, long runId) {
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        return mapper.selectOne(AgentRunCreationService.ownerRun(owner, runId)
                .eq(BizAiAgentRun::getStatus, AgentRunCreationService.RUNNING)) != null;
    }

    @Transactional
    public AiAgentRunListResponse list(
            SecurityUser user,
            String agentType,
            int page,
            int pageSize,
            String status) {
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        String normalizedAgentType = AgentRunCreationService.allowedAgentType(owner, agentType);
        String normalizedStatus = normalizeStatus(status);
        lifecycleService.recoverStale(owner);
        int normalizedPage = Math.max(1, page);
        int normalizedPageSize = clamp(pageSize, 1, 50);
        Page<BizAiAgentRun> request = new Page<>(normalizedPage, normalizedPageSize);
        LambdaQueryWrapper<BizAiAgentRun> query = new LambdaQueryWrapper<BizAiAgentRun>()
                .select(SUMMARY_COLUMNS)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                .eq(BizAiAgentRun::getAgentType, normalizedAgentType);
        if (normalizedStatus != null) {
            query.eq(BizAiAgentRun::getStatus, normalizedStatus);
        }
        Page<BizAiAgentRun> result = mapper.selectPage(
                request,
                query.orderByDesc(BizAiAgentRun::getCreateTime)
                        .orderByDesc(BizAiAgentRun::getId));
        List<BizAiAgentRun> records = result == null || result.getRecords() == null
                ? List.of()
                : result.getRecords();
        boolean isAdmin = "ADMIN".equals(owner.roleCode());
        List<AiAgentRunSummary> items = records.stream()
                .map(row -> summary(row, isAdmin))
                .toList();
        return new AiAgentRunListResponse(
                items,
                result == null ? 0L : result.getTotal(),
                normalizedPage,
                normalizedPageSize);
    }

    private static final List<String> NON_ADMIN_STRIPPED_RESULT_KEYS = List.of(
            "orchestration",
            "trajectory",
            "toolTrace",
            "graphId",
            "modelName",
            "modelAudit",
            "adminDiagnostics");

    private static final List<String> NON_ADMIN_STRIPPED_REQUEST_KEYS = List.of(
            "graphId");

    @Transactional
    public AiAgentRunDetail detail(SecurityUser user, Long runId) {
        AgentRunCreationService.Owner owner = AgentRunCreationService.owner(user);
        lifecycleService.recoverStale(owner);
        BizAiAgentRun row = runId == null
                ? null
                : mapper.selectOne(AgentRunCreationService.ownerRun(owner, runId));
        if (row == null) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
        AgentRunCreationService.allowedAgentType(owner, row.getAgentType());
        boolean isAdmin = "ADMIN".equals(owner.roleCode());
        JsonNode request = jsonCodec.readTree(row.getRequestJson(), "Agent 历史记录");
        JsonNode rawResult = jsonCodec.readTree(row.getResultJson(), "Agent 历史记录");
        List<AiAgentToolTrace> trace = isAdmin ? readTrace(row.getToolTraceJson()) : List.of();
        List<AgentTrajectoryEvent> trajectory = isAdmin ? readTrajectory(row.getTrajectoryJson()) : List.of();
        AdminDiagnosticView adminDiagnostics = isAdmin
                ? observabilityService.buildAdminDiagnosticView(row)
                : null;
        JsonNode exposedResult = isAdmin
                ? rawResult
                : NonAdminNarrativeSanitizer.sanitizeResultNode(stripKeys(rawResult, NON_ADMIN_STRIPPED_RESULT_KEYS));
        String exposedSummary = isAdmin
                ? row.getSummary()
                : NonAdminNarrativeSanitizer.sanitizeText(row.getSummary());
        String exposedDelivery = isAdmin
                ? readDelivery(rawResult)
                : NonAdminNarrativeSanitizer.sanitizeText(readDelivery(rawResult));
        return new AiAgentRunDetail(
                row.getId(),
                row.getAgentType(),
                row.getTitle(),
                row.getStatus(),
                Boolean.TRUE.equals(row.getDegraded()),
                isAdmin ? request : stripKeys(request, NON_ADMIN_STRIPPED_REQUEST_KEYS),
                exposedResult,
                trace,
                exposedSummary,
                row.getErrorType(),
                row.getErrorMessage(),
                row.getStartedAt(),
                row.getCompletedAt(),
                row.getDurationMs() == null ? 0L : row.getDurationMs(),
                exposedDelivery,
                isAdmin ? row.getGraphId() : null,
                isAdmin ? readOrchestration(rawResult) : null,
                trajectory,
                isAdmin ? row.getModelName() : null,
                buildAdminModelAudit(owner, row),
                adminDiagnostics);
    }

    private static JsonNode stripKeys(JsonNode node, List<String> keys) {
        if (node == null || !node.isObject()) {
            return node;
        }
        ObjectNode copy = ((ObjectNode) node).deepCopy();
        copy.remove(keys);
        return copy;
    }

    private static AiAgentRunModelAudit buildAdminModelAudit(
            AgentRunCreationService.Owner owner, BizAiAgentRun row) {
        if (!"ADMIN".equals(owner.roleCode())) {
            return null;
        }
        if (row.getModelScopeCode() == null
                && row.getModelGlobalRevision() == null
                && row.getModelRoleRevision() == null
                && row.getModelBaseUrl() == null
                && row.getModelConfigSource() == null) {
            return null;
        }
        return new AiAgentRunModelAudit(
                row.getModelScopeCode(),
                row.getModelGlobalRevision(),
                row.getModelRoleRevision(),
                row.getModelBaseUrl(),
                row.getModelConfigSource());
    }

    private String readDelivery(JsonNode result) {
        if (result == null || !result.isObject()) {
            return "";
        }
        JsonNode delivery = result.get("delivery");
        return delivery == null || !delivery.isTextual() ? "" : delivery.asText();
    }

    private AgentOrchestration readOrchestration(JsonNode result) {
        if (result == null || !result.isObject()) {
            return null;
        }
        JsonNode orchestration = result.get("orchestration");
        if (orchestration == null || !orchestration.isObject()) {
            return null;
        }
        return jsonCodec.readObject(orchestration, AgentOrchestration.class, "Agent 历史记录");
    }

    private List<AgentTrajectoryEvent> readTrajectory(String json) {
        JsonNode tree = jsonCodec.readTree(json, "Agent 历史记录");
        if (tree == null || tree.isNull() || !tree.isArray()) {
            return List.of();
        }
        List<AgentTrajectoryEvent> trajectory = new ArrayList<>();
        for (JsonNode item : tree) {
            if (!item.isObject()) {
                throw new BusinessException("Agent 历史记录无法解析");
            }
            AgentTrajectoryEvent event = jsonCodec.readObject(item, AgentTrajectoryEvent.class, "Agent 历史记录");
            if (event != null && !AgentTrajectoryEvent.SPAN.equals(event.event())) {
                trajectory.add(event);
            }
        }
        return List.copyOf(trajectory);
    }

    private List<AiAgentToolTrace> readTrace(String json) {
        JsonNode tree = jsonCodec.readTree(json, "Agent 历史记录");
        if (tree == null || tree.isNull()) {
            return List.of();
        }
        if (!tree.isArray()) {
            throw new BusinessException("Agent 历史记录无法解析");
        }
        List<AiAgentToolTrace> trace = new ArrayList<>();
        for (JsonNode item : tree) {
            if (!item.isObject()) {
                throw new BusinessException("Agent 历史记录无法解析");
            }
            trace.add(new AiAgentToolTrace(
                    nullableText(item.get("tool")),
                    nullableText(item.get("status")),
                    nullableText(item.get("error"))));
        }
        return List.copyOf(trace);
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!AiAgentRunService.STATUSES.contains(normalized)) {
            throw new BusinessException("Agent 运行状态不受支持");
        }
        return normalized;
    }

    private AiAgentRunSummary summary(BizAiAgentRun row, boolean isAdmin) {
        String text = isAdmin
                ? row.getSummary()
                : NonAdminNarrativeSanitizer.sanitizeText(row.getSummary());
        return new AiAgentRunSummary(
                row.getId(),
                row.getAgentType(),
                row.getTitle(),
                row.getStatus(),
                Boolean.TRUE.equals(row.getDegraded()),
                text,
                row.getStartedAt(),
                row.getCompletedAt(),
                row.getDurationMs() == null ? 0L : row.getDurationMs());
    }

    private static String nullableText(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
