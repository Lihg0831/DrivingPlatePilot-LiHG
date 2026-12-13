package com.jiakao.ydt.agent.graph.prompt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * SPEC-04 FR-04-03 / §10.1：专家上下文隔离投影器。
 *
 * <p>为单个专家构造严格裁剪后的输入：只包含该专家声明需要的事实键、已完成的显式前置依赖摘要、
 * 用户目标/分析周期、数据截止点、范围/权限说明及允许的工具列表；明确屏蔽全量原始对话历史、
 * 并行分支未完成（{@link DigestStatus#IN_FLIGHT}）或失败输出，以及无关事实键。</p>
 */
public final class ExpertInputProjector {

    public enum DigestStatus {
        COMPLETED,
        IN_FLIGHT,
        FAILED,
        SKIPPED
    }

    public record UpstreamDigest(
            String expertName,
            String outputKey,
            DigestStatus status,
            String summary) {

        public UpstreamDigest {
            Objects.requireNonNull(expertName, "expertName");
            Objects.requireNonNull(status, "status");
        }
    }

    public record ProjectionRequest(
            String expertName,
            String systemPrompt,
            List<String> allowedFactKeys,
            List<String> dependsOn,
            Map<String, Object> allFacts,
            List<UpstreamDigest> upstreamDigests,
            String userGoal,
            String periodDescription,
            String dataCutoff,
            String scopeNote,
            String failureOrDegradeNote,
            List<String> allowedTools) {

        public ProjectionRequest {
            Objects.requireNonNull(expertName, "expertName");
            Objects.requireNonNull(systemPrompt, "systemPrompt");
            allowedFactKeys = allowedFactKeys == null ? List.of() : List.copyOf(allowedFactKeys);
            dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
            allFacts = allFacts == null ? Map.of() : allFacts;
            upstreamDigests = upstreamDigests == null ? List.of() : List.copyOf(upstreamDigests);
            allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        }
    }

    public record ProjectedExpertInput(
            String expertName,
            String systemPrompt,
            Map<String, Object> scopedFacts,
            List<UpstreamDigest> includedUpstreamDigests,
            List<String> filteredOutDigests,
            String userGoal,
            String periodDescription,
            String dataCutoff,
            String scopeNote,
            String failureOrDegradeNote,
            List<String> allowedTools,
            String renderedUserPrompt) {
    }

    public ProjectedExpertInput project(ProjectionRequest request) {
        Objects.requireNonNull(request, "request");

        Map<String, Object> scopedFacts = projectFacts(request.allowedFactKeys(), request.allFacts());
        Set<String> allowedUpstreamNames = new LinkedHashSet<>(request.dependsOn());
        List<UpstreamDigest> included = new ArrayList<>();
        List<String> filteredOut = new ArrayList<>();

        for (UpstreamDigest digest : request.upstreamDigests()) {
            if (digest == null) {
                continue;
            }
            boolean isDeclaredDep = allowedUpstreamNames.contains(digest.expertName());
            boolean isCompleted = digest.status() == DigestStatus.COMPLETED
                    && digest.summary() != null && !digest.summary().isBlank();
            if (isDeclaredDep && isCompleted) {
                included.add(digest);
            } else {
                filteredOut.add(digest.expertName());
            }
        }

        String rendered = renderUserPrompt(
                request,
                scopedFacts,
                included);

        return new ProjectedExpertInput(
                request.expertName(),
                request.systemPrompt(),
                Collections.unmodifiableMap(scopedFacts),
                List.copyOf(included),
                List.copyOf(filteredOut),
                request.userGoal(),
                request.periodDescription(),
                request.dataCutoff(),
                request.scopeNote(),
                request.failureOrDegradeNote(),
                request.allowedTools(),
                rendered);
    }

    private static Map<String, Object> projectFacts(List<String> allowedKeys, Map<String, Object> allFacts) {
        if (allowedKeys.isEmpty() || allFacts.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> scoped = new LinkedHashMap<>();
        for (String key : allowedKeys) {
            if (key != null && allFacts.containsKey(key)) {
                scoped.put(key, allFacts.get(key));
            }
        }
        return scoped;
    }

    private static String renderUserPrompt(ProjectionRequest request,
                                           Map<String, Object> scopedFacts,
                                           List<UpstreamDigest> includedDigests) {
        StringBuilder sb = new StringBuilder();
        appendSection(sb, "用户目标", request.userGoal());
        appendSection(sb, "分析范围", request.periodDescription());
        appendSection(sb, "数据截止时间", request.dataCutoff());
        appendSection(sb, "权限与范围说明", request.scopeNote());

        if (!scopedFacts.isEmpty()) {
            sb.append("### 本次事实输入（逐字只读）\n");
            for (Map.Entry<String, Object> entry : scopedFacts.entrySet()) {
                sb.append("- ").append(entry.getKey()).append(": ")
                        .append(entry.getValue() == null ? "暂无记录" : String.valueOf(entry.getValue()))
                        .append('\n');
            }
            sb.append('\n');
        }

        if (!includedDigests.isEmpty()) {
            sb.append("### 前序已完成摘要\n");
            for (UpstreamDigest digest : includedDigests) {
                sb.append("- [").append(digest.expertName());
                if (digest.outputKey() != null && !digest.outputKey().isBlank()) {
                    sb.append('/').append(digest.outputKey());
                }
                sb.append("] ").append(digest.summary().trim()).append('\n');
            }
            sb.append('\n');
        }

        if (!request.allowedTools().isEmpty()) {
            sb.append("### 允许调用的工具\n")
                    .append(String.join(", ", request.allowedTools()))
                    .append("\n\n");
        }

        appendSection(sb, "失败或降级说明", request.failureOrDegradeNote());
        return sb.toString().trim();
    }

    private static void appendSection(StringBuilder sb, String title, String value) {
        if (value != null && !value.isBlank()) {
            sb.append("### ").append(title).append('\n')
                    .append(value.trim()).append("\n\n");
        }
    }
}
