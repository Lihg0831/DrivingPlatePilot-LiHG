package com.jiakao.ydt.agent.graph.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * SPEC-04 FR-04-02 / §8.2：保留 Supervisor 模式下的批量路由解析与闭集校验。
 *
 * <p>期望的结构化响应格式：{@code {"experts":["expert_a","expert_b"],"reason":"..."}}。</p>
 * <ul>
 *   <li>只从回复尾部提取最后一个闭合顶层 JSON 对象（与 {@link TracedSupervisorEdgeAction} 一致，防止推理段劫持）；</li>
 *   <li>严格按闭集 {@code allowedTargets} 校验每个候选专家，拒绝并脱敏记录任何未知/越权目标与 {@code FINISH}；</li>
 *   <li>对有效目标去重保序并按 {@code maxBatchSize} 截断（超出的合法目标记录在 {@code deferredExperts}）；</li>
 *   <li>若 JSON 非法、缺失 {@code experts} 数组或合法目标为空，确定性回退至全部非作者专家，不无限重试。</li>
 * </ul>
 */
public final class BatchSupervisorRouting {

    private static final String FINISH_TARGET = "FINISH";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private BatchSupervisorRouting() {
    }

    public record BatchRoutingDecision(
            List<String> selectedExperts,
            List<String> deferredExperts,
            List<String> rejectedTargets,
            String reason,
            boolean fallback,
            String fallbackReason) {
    }

    /**
     * 基于图定义解析批量路由响应：合法目标集合 = {@code supervisor.allowed_targets} 中的非作者专家，
     * 兜底集合 = 图定义中按顺序排列的全部非作者专家。
     */
    public static BatchRoutingDecision parse(String rawModelOutput,
                                             AgentGraphDefinition definition,
                                             int maxBatchSize) {
        Objects.requireNonNull(definition, "definition");
        Set<String> allowedSupervisorTargets = new LinkedHashSet<>(definition.supervisor().allowedTargets());
        List<String> nonAuthorExperts = new ArrayList<>();
        Set<String> allowedBatchExperts = new LinkedHashSet<>();
        for (AgentGraphDefinition.Expert expert : definition.experts()) {
            if (!expert.finalAuthor()) {
                nonAuthorExperts.add(expert.name());
                if (allowedSupervisorTargets.contains(expert.name())) {
                    allowedBatchExperts.add(expert.name());
                }
            }
        }
        return parse(rawModelOutput, allowedBatchExperts, nonAuthorExperts, maxBatchSize);
    }

    /**
     * 使用显式闭集与回退专家列表解析并校验批量路由响应。
     */
    public static BatchRoutingDecision parse(String rawModelOutput,
                                             Set<String> allowedTargets,
                                             List<String> fallbackNonAuthorExperts,
                                             int maxBatchSize) {
        Set<String> closedAllowed = allowedTargets == null ? Set.of() : Set.copyOf(allowedTargets);
        List<String> fallbackAll = fallbackNonAuthorExperts == null
                ? List.of() : List.copyOf(new LinkedHashSet<>(fallbackNonAuthorExperts));
        int effectiveBatchCap = maxBatchSize <= 0 ? Integer.MAX_VALUE : maxBatchSize;

        if (rawModelOutput == null || rawModelOutput.isBlank()) {
            return fallback(fallbackAll, List.of(), "路由返回为空，已回退至确定性全量专家集合");
        }

        String trailingJson = extractTrailingJsonObject(rawModelOutput);
        if (trailingJson == null) {
            return fallback(fallbackAll, List.of(), "路由返回未包含合法 JSON 对象，已回退至确定性全量专家集合");
        }

        JsonNode root;
        try {
            root = MAPPER.readTree(trailingJson);
        } catch (Exception ex) {
            return fallback(fallbackAll, List.of(), "路由 JSON 解析失败，已回退至确定性全量专家集合");
        }
        if (root == null || !root.isObject()) {
            return fallback(fallbackAll, List.of(), "路由 JSON 顶层非对象，已回退至确定性全量专家集合");
        }

        JsonNode expertsNode = root.get("experts");
        if (expertsNode == null || !expertsNode.isArray()) {
            return fallback(fallbackAll, List.of(), "路由 JSON 缺少 experts 数组，已回退至确定性全量专家集合");
        }

        String safeReason = root.has("reason") && root.get("reason").isTextual()
                ? redact(root.get("reason").asText())
                : "";

        Set<String> acceptedSet = new LinkedHashSet<>();
        List<String> rejected = new ArrayList<>();
        for (JsonNode item : expertsNode) {
            if (item == null || !item.isTextual()) {
                rejected.add("<non-string>");
                continue;
            }
            String candidate = item.asText().trim();
            if (candidate.isEmpty() || FINISH_TARGET.equals(candidate) || !closedAllowed.contains(candidate)) {
                rejected.add(redact(candidate));
            } else {
                acceptedSet.add(candidate);
            }
        }

        if (acceptedSet.isEmpty()) {
            return fallback(fallbackAll, rejected, "路由未返回任何闭集内的合法专家，已回退至确定性全量专家集合");
        }

        List<String> orderedAccepted = new ArrayList<>(acceptedSet);
        List<String> selected;
        List<String> deferred;
        if (orderedAccepted.size() > effectiveBatchCap) {
            selected = List.copyOf(orderedAccepted.subList(0, effectiveBatchCap));
            deferred = List.copyOf(orderedAccepted.subList(effectiveBatchCap, orderedAccepted.size()));
        } else {
            selected = List.copyOf(orderedAccepted);
            deferred = List.of();
        }

        return new BatchRoutingDecision(
                selected,
                deferred,
                List.copyOf(rejected),
                safeReason,
                false,
                "");
    }

    private static BatchRoutingDecision fallback(List<String> fallbackAll,
                                                 List<String> rejected,
                                                 String fallbackReason) {
        return new BatchRoutingDecision(
                fallbackAll,
                List.of(),
                List.copyOf(rejected),
                "",
                true,
                fallbackReason);
    }

    private static String redact(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(text);
    }

    /**
     * 提取结束于回复末尾（忽略尾部空白与 markdown 代码围栏）的最后一个平衡 JSON 对象。
     */
    private static String extractTrailingJsonObject(String raw) {
        String trimmed = raw.trim();
        if (trimmed.endsWith("```")) {
            int lastFence = trimmed.lastIndexOf("```");
            trimmed = trimmed.substring(0, lastFence).trim();
        }
        if (!trimmed.endsWith("}")) {
            return null;
        }
        int depth = 0;
        boolean inString = false;
        int startIndex = -1;
        for (int i = trimmed.length() - 1; i >= 0; i--) {
            char ch = trimmed.charAt(i);
            if (inString) {
                if (ch == '"') {
                    // Check how many preceding backslashes exist
                    int backslashes = 0;
                    for (int b = i - 1; b >= 0 && trimmed.charAt(b) == '\\'; b--) {
                        backslashes++;
                    }
                    if ((backslashes & 1) == 0) {
                        inString = false;
                    }
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '}') {
                depth++;
            } else if (ch == '{') {
                depth--;
                if (depth == 0) {
                    startIndex = i;
                    break;
                }
            }
        }
        if (startIndex < 0) {
            return null;
        }
        return trimmed.substring(startIndex);
    }
}
