package com.jiakao.ydt.agent.sse;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SPEC-04 FR-04-07 / AC-04-09：角色感知的 SSE 大白话进度映射与安全投影器。
 *
 * <p>核心安全红线：</p>
 * <ul>
 *   <li>非管理员（{@code STUDENT}/{@code COACH}/{@code SCHOOL}）载荷中彻底剔除 {@code node}、
 *       {@code graphId} 与任何内部英文标识符，仅返回通俗中文阶段文案与安全元数据；</li>
 *   <li>管理员（{@code ADMIN}）可查看安全元数据（{@code graphId}/{@code node}/{@code status}/{@code durationMs}），
 *       但所有文本字段仍强制经过 {@link RoleAgentSensitiveDataPolicy#redactModelText(String)} 脱敏。</li>
 * </ul>
 */
public final class AgentRunProgressMapper {

    private static final String DEFAULT_PLAIN_FAILURE_MESSAGE = "本次分析未能完成，请稍后重试";
    private static final int MAX_ADMIN_IDENTIFIER_LEN = 64;
    private static final int MAX_MESSAGE_LEN = 200;

    private static final Pattern HAS_CHINESE = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern SNAKE_OR_KEBAB_IDENTIFIER = Pattern.compile("[a-zA-Z]+[_-][a-zA-Z0-9_-]+");
    private static final Pattern CAMEL_CASE_IDENTIFIER = Pattern.compile("[a-z]+[A-Z][a-zA-Z0-9]*");
    private static final Pattern TECHNICAL_KEYWORD = Pattern.compile(
            "(?i)\\b(node|graph|expert|author|supervisor|tool|react|llm|token|prompt|exception|error|nullpointer|sql|select|from|where|jdbc|bearer)\\b");

    private AgentRunProgressMapper() {
    }

    public static boolean isAdmin(String roleCode) {
        return "ADMIN".equals(normalizeUpper(roleCode));
    }

    /**
     * 将 {@code (roleCode, stage)} 映射为面向前端展示的纯中文通俗文案。
     */
    public static String labelFor(String roleCode, String stage) {
        String role = normalizeUpper(roleCode);
        String normalizedStage = normalizeUpper(stage);
        return switch (normalizedStage) {
            case AgentRunSseEvent.STAGE_ACCEPTED -> "已受理本次分析请求";
            case AgentRunSseEvent.STAGE_COLLECTING_FACTS -> switch (role) {
                case "STUDENT" -> "正在整理练习与错题记录";
                case "COACH" -> "正在核对重点关注名单与训练数据";
                case "SCHOOL" -> "正在汇总驾校经营与负载数据";
                case "ADMIN" -> "正在汇总平台运行与治理指标";
                default -> "正在整理数据与事实";
            };
            case AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH -> switch (role) {
                case "COACH" -> "正在检索备考交规要点";
                default -> "正在检索相关交规要点";
            };
            case AgentRunSseEvent.STAGE_GENERATING_REPORT -> switch (role) {
                case "STUDENT" -> "正在生成个性化练习建议";
                case "COACH" -> "正在生成带教分析建议";
                case "SCHOOL" -> "正在生成驾校运营概览";
                case "ADMIN" -> "正在生成平台经营概览";
                default -> "正在生成简洁建议";
            };
            case AgentRunSseEvent.STAGE_VERIFYING -> "正在核验数据与建议";
            case AgentRunSseEvent.STAGE_COMPLETED -> "分析已完成";
            case AgentRunSseEvent.STAGE_FAILED -> "本次分析未能完成";
            default -> "正在整理数据与事实";
        };
    }

    /**
     * 按订阅者角色把内部事件投影为可安全序列化的 SSE JSON 载荷。
     */
    public static Map<String, Object> toPayload(AgentRunSseEvent event, String viewerRoleCode) {
        boolean adminViewer = isAdmin(viewerRoleCode);
        String effectiveRole = !event.roleCode().isBlank() ? event.roleCode() : viewerRoleCode;
        String stage = resolveStage(event);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", event.runId());
        payload.put("stage", stage);
        payload.put("label", labelFor(effectiveRole, stage));
        payload.put("seq", event.seq());
        payload.put("at", event.at());
        if (event.dashboardPreview() != null) {
            payload.put("dashboardPreview", event.dashboardPreview());
        }

        if (adminViewer) {
            String safeGraphId = sanitizeAdminIdentifier(event.graphId());
            if (!safeGraphId.isEmpty()) {
                payload.put("graphId", safeGraphId);
            }
            String safeNode = sanitizeAdminIdentifier(event.internalNode());
            if (!safeNode.isEmpty()) {
                payload.put("node", safeNode);
            }
            String safeStatus = sanitizeAdminIdentifier(event.status());
            if (!safeStatus.isEmpty()) {
                payload.put("status", safeStatus);
            }
            if (event.degraded() != null) {
                payload.put("degraded", event.degraded());
            }
            if (event.durationMs() != null) {
                payload.put("durationMs", Math.max(0L, event.durationMs()));
            }
            if (!event.message().isBlank()) {
                payload.put("message", sanitizeAdminMessage(event.message()));
            }
            return Map.copyOf(payload);
        }

        // Non-ADMIN: NEVER include graphId or node; include terminal summary fields only when terminal.
        if (event.isTerminal()) {
            String terminalStatus = normalizeTerminalStatus(event);
            if (!terminalStatus.isEmpty()) {
                payload.put("status", terminalStatus);
            }
            if (event.degraded() != null) {
                payload.put("degraded", event.degraded());
            }
            if (event.durationMs() != null) {
                payload.put("durationMs", Math.max(0L, event.durationMs()));
            }
            if (AgentRunSseEvent.EVENT_RUN_FAILED.equals(event.eventName())) {
                payload.put("message", sanitizeNonAdminFailureMessage(event.message()));
            }
        }
        return Map.copyOf(payload);
    }

    private static String resolveStage(AgentRunSseEvent event) {
        String normalized = normalizeUpper(event.stage());
        if (!normalized.isEmpty()) {
            return normalized;
        }
        return switch (event.eventName()) {
            case AgentRunSseEvent.EVENT_RUN_ACCEPTED -> AgentRunSseEvent.STAGE_ACCEPTED;
            case AgentRunSseEvent.EVENT_DASHBOARD_PREVIEW, AgentRunSseEvent.EVENT_AUTHOR_STARTED ->
                    AgentRunSseEvent.STAGE_GENERATING_REPORT;
            case AgentRunSseEvent.EVENT_RUN_COMPLETED -> AgentRunSseEvent.STAGE_COMPLETED;
            case AgentRunSseEvent.EVENT_RUN_FAILED -> AgentRunSseEvent.STAGE_FAILED;
            default -> AgentRunSseEvent.STAGE_COLLECTING_FACTS;
        };
    }

    private static String normalizeTerminalStatus(AgentRunSseEvent event) {
        String status = normalizeUpper(event.status());
        if ("SUCCEEDED".equals(status) || "DEGRADED".equals(status) || "FAILED".equals(status)) {
            return status;
        }
        if (AgentRunSseEvent.EVENT_RUN_FAILED.equals(event.eventName())) {
            return "FAILED";
        }
        return Boolean.TRUE.equals(event.degraded()) ? "DEGRADED" : "SUCCEEDED";
    }

    private static String sanitizeAdminIdentifier(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(raw)
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.length() > MAX_ADMIN_IDENTIFIER_LEN) {
            return redacted.substring(0, MAX_ADMIN_IDENTIFIER_LEN);
        }
        return redacted;
    }

    private static String sanitizeAdminMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.length() > MAX_MESSAGE_LEN) {
            return redacted.substring(0, MAX_MESSAGE_LEN);
        }
        return redacted;
    }

    private static String sanitizeNonAdminFailureMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PLAIN_FAILURE_MESSAGE;
        }
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.isEmpty()
                || redacted.contains("[已隐藏]")
                || !HAS_CHINESE.matcher(redacted).find()
                || SNAKE_OR_KEBAB_IDENTIFIER.matcher(redacted).find()
                || CAMEL_CASE_IDENTIFIER.matcher(redacted).find()
                || TECHNICAL_KEYWORD.matcher(redacted).find()) {
            return DEFAULT_PLAIN_FAILURE_MESSAGE;
        }
        if (redacted.length() > MAX_MESSAGE_LEN) {
            return redacted.substring(0, MAX_MESSAGE_LEN);
        }
        return redacted;
    }

    private static String normalizeUpper(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
