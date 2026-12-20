package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SPEC-04 FR-04-06 / §13 / T4-4：结构化 JSON 作者输出解析、键值成对断言校验与唯一权威 Markdown 渲染器。
 *
 * <p>校验顺序：</p>
 * <ol>
 *   <li>解析 JSON（支持清理可选的 ```json 围栏）；非对象或缺 {@code sections} 数组直接拒绝；</li>
 *   <li>校验章节闭集：拒绝任何未知/自创 {@code key}、重复 {@code key}、缺失必需 {@code key} 或空白 {@code markdown}；</li>
 *   <li>按 {@link StructuredAuthorContract} 唯一权威顺序与规范标题渲染 Markdown，不改写任何事实数值；</li>
 *   <li>执行完整 {@link RoleAgentNarrativeVerifier#deliveryViolation}（含 {@code FactPair} 成对断言）、
 *       {@link AgentGraphResultAssembler#isFencedBareList} 与学员图 {@link AgentGraphResultAssembler#isCompleteReport}；</li>
 *   <li>对可选的 {@code headline} 与 {@code plainActions} 同步过事实门禁与禁用词过滤，杜绝未授权数字或写操作指令进入看板。</li>
 * </ol>
 */
@Component
public class StructuredAuthorRenderer {

    private static final Pattern FENCED_JSON = Pattern.compile(
            "(?s)^```(?:json)?\\s*(\\{.*\\})\\s*```$");

    private static final List<String> FORBIDDEN_DASHBOARD_PHRASES = List.of(
            "数据不足", "缺失项", "数据覆盖范围与缺失项", "张三", "李四", "王五", "20240510", "biz_", "sys_");

    private final ObjectMapper objectMapper;
    private final RoleAgentNarrativeVerifier verifier;

    @Autowired
    public StructuredAuthorRenderer(ObjectMapper objectMapper, RoleAgentNarrativeVerifier verifier) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
    }

    public StructuredAuthorRenderer() {
        this(new ObjectMapper(), new RoleAgentNarrativeVerifier());
    }

    public record RenderResult(
            boolean valid,
            String markdown,
            String headline,
            List<String> plainActions,
            String violationReason) {

        public RenderResult {
            markdown = markdown == null ? "" : markdown;
            headline = headline == null ? "" : headline;
            plainActions = plainActions == null ? List.of() : List.copyOf(plainActions);
            violationReason = violationReason == null ? "" : violationReason;
        }

        public static RenderResult failed(String reason) {
            return new RenderResult(false, "", "", List.of(), reason);
        }

        public static RenderResult ok(String markdown, String headline, List<String> plainActions) {
            return new RenderResult(true, markdown, headline, plainActions, "");
        }
    }

    public RenderResult renderAndVerify(
            String graphId,
            String rawOutput,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return renderAndVerify(graphId, StructuredAuthorContract.CONTRACT_V1, rawOutput,
                trustedFacts, knowledgeEvidence, analysisPeriodDays, Set.of(), Set.of());
    }

    public RenderResult renderAndVerify(
            String graphId,
            String contractVersion,
            String rawOutput,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        String effectiveVersion = (contractVersion == null || contractVersion.isBlank())
                ? StructuredAuthorContract.CONTRACT_V1
                : contractVersion.trim();
        List<StructuredAuthorContract.SectionSpec> contract =
                StructuredAuthorContract.sectionsFor(graphId, effectiveVersion);
        if (contract.isEmpty()) {
            return RenderResult.failed("不支持的图结构化输出契约: " + graphId);
        }
        if (rawOutput == null || rawOutput.isBlank()) {
            return RenderResult.failed("结构化输出为空");
        }

        String candidateJson = unwrapJsonEnvelope(rawOutput);
        JsonNode root;
        try {
            root = objectMapper.readTree(candidateJson);
        } catch (JsonProcessingException ex) {
            return RenderResult.failed("结构化输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return RenderResult.failed("结构化输出顶层必须是 JSON 对象");
        }

        JsonNode sectionsNode = root.get("sections");
        if (sectionsNode == null || !sectionsNode.isArray() || sectionsNode.isEmpty()) {
            return RenderResult.failed("结构化输出缺少非空 sections 数组");
        }

        Map<String, StructuredAuthorContract.SectionSpec> allowedByKey = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : contract) {
            allowedByKey.put(spec.key(), spec);
        }

        Map<String, String> bodyByKey = new LinkedHashMap<>();
        for (int i = 0; i < sectionsNode.size(); i++) {
            JsonNode item = sectionsNode.get(i);
            if (item == null || !item.isObject()) {
                return RenderResult.failed("结构化输出 sections[" + i + "] 必须是 JSON 对象");
            }
            String key = textField(item, "key").trim();
            if (key.isEmpty()) {
                return RenderResult.failed("结构化输出 sections[" + i + "] 缺少章节 key");
            }
            if (!allowedByKey.containsKey(key)) {
                return RenderResult.failed("结构化输出包含不允许的自创章节 key: " + key);
            }
            if (bodyByKey.containsKey(key)) {
                return RenderResult.failed("结构化输出包含重复章节 key: " + key);
            }
            String body = cleanSectionMarkdown(textField(item, "markdown"));
            if (body.isBlank()) {
                return RenderResult.failed("结构化输出章节内容为空: " + key);
            }
            bodyByKey.put(key, body);
        }

        List<String> missingKeys = new ArrayList<>();
        for (StructuredAuthorContract.SectionSpec spec : contract) {
            if (!bodyByKey.containsKey(spec.key())) {
                missingKeys.add(spec.key());
            }
        }
        if (!missingKeys.isEmpty()) {
            return RenderResult.failed("结构化输出缺少必需章节: " + String.join(", ", missingKeys));
        }

        // Render authoritative Markdown in exact contract section order with canonical headings
        StringBuilder rendered = new StringBuilder();
        for (int i = 0; i < contract.size(); i++) {
            StructuredAuthorContract.SectionSpec spec = contract.get(i);
            if (i > 0) {
                rendered.append("\n\n");
            }
            rendered.append("## ").append(spec.title()).append("\n\n");
            rendered.append(bodyByKey.get(spec.key()));
        }

        String normalizedMarkdown = AgentGraphResultAssembler.normalizeDeliveryStructure(
                RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(rendered.toString())));

        RoleAgentNarrativeVerifier.KnowledgeEvidence effectiveKnowledge =
                knowledgeEvidence == null ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY : knowledgeEvidence;

        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        Set<String> safeTimingNumbers = diagnosticTimingNumbers == null ? Set.of() : diagnosticTimingNumbers;
        Set<String> safeBudgetNumbers = planBudgetNumbers == null ? Set.of() : planBudgetNumbers;

        if (studentV2) {
            // Section-scoped dual-domain verification: each section only receives its authorized budget whitelist
            for (StructuredAuthorContract.SectionSpec spec : contract) {
                String sectionMarkdown = AgentGraphResultAssembler.normalizeDeliveryStructure(
                        RoleAgentSensitiveDataPolicy.readableTableNames(
                                RoleAgentSensitiveDataPolicy.redactModelText(
                                        "## " + spec.title() + "\n\n" + bodyByKey.get(spec.key()))));
                Set<String> sectionBudget = allowedBudgetForStudentV2Section(
                        spec.key(), safeTimingNumbers, safeBudgetNumbers);
                String sectionViolation = verifier.deliveryViolation(
                        sectionMarkdown, trustedFacts, effectiveKnowledge, analysisPeriodDays, sectionBudget);
                if (!sectionViolation.isEmpty()) {
                    return RenderResult.failed("[" + spec.key() + "] " + sectionViolation);
                }
            }
        } else {
            // Full fact gate (v1 / non-student roles, includes FactPair paired key-value verification!)
            String deliveryViolation = verifier.deliveryViolation(
                    normalizedMarkdown, trustedFacts, effectiveKnowledge, analysisPeriodDays);
            if (!deliveryViolation.isEmpty()) {
                return RenderResult.failed(deliveryViolation);
            }
        }

        // Explicit secondary FactPair check across rendered lines for strict defense-in-depth
        List<RoleAgentNarrativeVerifier.FactPair> pairs = RoleAgentNarrativeVerifier.extractFactPairs(trustedFacts);
        if (!pairs.isEmpty()) {
            String[] lines = normalizedMarkdown.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String pairViolation = verifier.factPairViolation(lines[i], pairs, i + 1);
                if (!pairViolation.isEmpty()) {
                    return RenderResult.failed(pairViolation);
                }
            }
        }

        if (AgentGraphResultAssembler.isFencedBareList(normalizedMarkdown)) {
            return RenderResult.failed("渲染后的交付物不构成完整报告");
        }
        if (StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && !AgentGraphResultAssembler.isCompleteReport(normalizedMarkdown)) {
            return RenderResult.failed("学员交付物未满足完整性门禁（篇幅不足或末节未完整收尾）");
        }

        // Verify optional headline & plainActions (strip any ungrounded/forbidden items safely)
        Set<String> dashboardAllowedNumbers = studentV2 ? safeBudgetNumbers : Set.of();
        String safeHeadline = verifyDashboardText(
                textField(root, "headline"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);
        List<String> safePlainActions = verifyPlainActions(
                root.get("plainActions"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);

        return RenderResult.ok(normalizedMarkdown, safeHeadline, safePlainActions);
    }

    static Set<String> allowedBudgetForStudentV2Section(
            String sectionKey,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        if ("weakness_breakdown".equals(sectionKey)) {
            return Set.of();
        }
        if ("diagnosis_overview".equals(sectionKey)) {
            return diagnosticTimingNumbers == null ? Set.of() : diagnosticTimingNumbers;
        }
        if ("personalized_response".equals(sectionKey)
                || "schedule_plan".equals(sectionKey)
                || "targeted_drills".equals(sectionKey)
                || "next_actions".equals(sectionKey)) {
            return planBudgetNumbers == null ? Set.of() : planBudgetNumbers;
        }
        return Set.of();
    }

    private String verifyDashboardText(
            String rawText,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge,
            Integer periodDays,
            Set<String> allowedBudgetNumbers) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(rawText)
                .replaceAll("[\\r\\n\\t\\s]+", " ")
                .trim();
        if (redacted.isEmpty() || containsForbiddenPhrase(redacted)) {
            return "";
        }
        String violation = verifier.deliveryViolation(
                redacted, trustedFacts, knowledge, periodDays, allowedBudgetNumbers);
        return violation.isEmpty() ? redacted : "";
    }

    private List<String> verifyPlainActions(
            JsonNode arrayNode,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge,
            Integer periodDays,
            Set<String> allowedBudgetNumbers) {
        if (arrayNode == null || !arrayNode.isArray() || arrayNode.isEmpty()) {
            return List.of();
        }
        Set<String> verified = new LinkedHashSet<>();
        for (JsonNode item : arrayNode) {
            if (item == null || !item.isTextual()) {
                continue;
            }
            String clean = verifyDashboardText(
                    item.asText(), trustedFacts, knowledge, periodDays, allowedBudgetNumbers);
            if (!clean.isEmpty()) {
                verified.add(clean);
                if (verified.size() >= BusinessDashboardView.MAX_PLAIN_ACTIONS) {
                    break;
                }
            }
        }
        return List.copyOf(verified);
    }

    private static boolean containsForbiddenPhrase(String text) {
        for (String phrase : FORBIDDEN_DASHBOARD_PHRASES) {
            if (text.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    private static String cleanSectionMarkdown(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        // Strip accidental duplicate leading "## <title>" line if model echoed it inside markdown
        String[] lines = trimmed.split("\n", -1);
        if (lines.length > 1 && lines[0].strip().startsWith("## ")) {
            StringBuilder rest = new StringBuilder();
            for (int i = 1; i < lines.length; i++) {
                if (rest.length() > 0) {
                    rest.append('\n');
                }
                rest.append(lines[i]);
            }
            return rest.toString().trim();
        }
        return trimmed;
    }

    static String unwrapJsonEnvelope(String raw) {
        String trimmed = raw.strip();
        Matcher fenced = FENCED_JSON.matcher(trimmed);
        if (fenced.matches()) {
            return fenced.group(1).strip();
        }
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return trimmed.substring(firstNewline + 1, lastFence).strip();
            }
        }
        return trimmed;
    }

    private static String textField(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.get(fieldName);
        return child != null && child.isTextual() ? child.asText() : "";
    }
}
