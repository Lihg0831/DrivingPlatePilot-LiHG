package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.assembly.ChapterSanitizer;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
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

    /**
     * 章节级定点校验结果（ZD-07）：将通过与未通过章节拆分，支撑单节精准重写与定点修补。
     */
    public record PerSectionRenderResult(
            boolean structuralOk,
            String structuralError,
            Map<String, String> validSections,
            Map<String, String> failedViolations,
            String headline,
            List<String> plainActions) {

        public PerSectionRenderResult {
            structuralError = structuralError == null ? "" : structuralError;
            validSections = Collections.unmodifiableMap(new LinkedHashMap<>(
                    validSections == null ? Map.of() : validSections));
            failedViolations = Collections.unmodifiableMap(new LinkedHashMap<>(
                    failedViolations == null ? Map.of() : failedViolations));
            headline = headline == null ? "" : headline;
            plainActions = plainActions == null ? List.of() : List.copyOf(plainActions);
        }

        public boolean allValid() {
            return structuralOk && failedViolations.isEmpty() && !validSections.isEmpty();
        }

        public static PerSectionRenderResult structuralFailed(String error) {
            return new PerSectionRenderResult(false, error, Map.of(), Map.of(), "", List.of());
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

        String normalizedMarkdown = repairStudentTrailingPunctuation(graphId,
                AgentGraphResultAssembler.normalizeDeliveryStructure(
                        RoleAgentSensitiveDataPolicy.readableTableNames(
                                RoleAgentSensitiveDataPolicy.redactModelText(rendered.toString()))));

        RoleAgentNarrativeVerifier.KnowledgeEvidence effectiveKnowledge =
                knowledgeEvidence == null ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY : knowledgeEvidence;

        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        boolean roleV2 = !studentV2 && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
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
            // Full fact gate (v1 / role v2, includes FactPair paired key-value verification!)
            String deliveryViolation = verifier.deliveryViolation(
                    normalizedMarkdown, trustedFacts, effectiveKnowledge, analysisPeriodDays,
                    roleV2 ? safeBudgetNumbers : Set.of());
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
                && !ChapterSanitizer.isCompleteStructuredReport(normalizedMarkdown)) {
            return RenderResult.failed("学员交付物未满足完整性门禁（篇幅不足或末节未完整收尾）");
        }

        // Verify optional headline & plainActions (strip any ungrounded/forbidden items safely)
        Set<String> dashboardAllowedNumbers = (studentV2 || roleV2) ? safeBudgetNumbers : Set.of();
        String safeHeadline = verifyDashboardText(
                textField(root, "headline"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);
        List<String> safePlainActions = verifyPlainActions(
                root.get("plainActions"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);

        return RenderResult.ok(normalizedMarkdown, safeHeadline, safePlainActions);
    }

    /**
     * 章节级解析与逐节校验（ZD-07）：逐节拆分通过/失败集合，允许调用方仅重写或定点修补失败章节。
     */
    public PerSectionRenderResult renderAndVerifyPerSection(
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
            return PerSectionRenderResult.structuralFailed("不支持的图结构化输出契约: " + graphId);
        }
        if (rawOutput == null || rawOutput.isBlank()) {
            return PerSectionRenderResult.structuralFailed("结构化输出为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(unwrapJsonEnvelope(rawOutput));
        } catch (JsonProcessingException ex) {
            return PerSectionRenderResult.structuralFailed("结构化输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return PerSectionRenderResult.structuralFailed("结构化输出顶层必须是 JSON 对象");
        }
        JsonNode sectionsNode = root.get("sections");
        if (sectionsNode == null || !sectionsNode.isArray() || sectionsNode.isEmpty()) {
            return PerSectionRenderResult.structuralFailed("结构化输出缺少非空 sections 数组");
        }

        Map<String, StructuredAuthorContract.SectionSpec> allowedByKey = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : contract) {
            allowedByKey.put(spec.key(), spec);
        }

        Map<String, String> parsedBodies = new LinkedHashMap<>();
        for (int i = 0; i < sectionsNode.size(); i++) {
            JsonNode item = sectionsNode.get(i);
            if (item == null || !item.isObject()) {
                continue;
            }
            String key = textField(item, "key").trim();
            if (key.isEmpty() || !allowedByKey.containsKey(key) || parsedBodies.containsKey(key)) {
                continue;
            }
            String body = cleanSectionMarkdown(textField(item, "markdown"));
            if (!body.isBlank()) {
                parsedBodies.put(key, body);
            }
        }
        if (parsedBodies.isEmpty()) {
            return PerSectionRenderResult.structuralFailed("结构化输出未包含任何有效契约章节");
        }

        RoleAgentNarrativeVerifier.KnowledgeEvidence effectiveKnowledge =
                knowledgeEvidence == null ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY : knowledgeEvidence;
        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        boolean roleV2 = !studentV2 && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        Set<String> safeTimingNumbers = diagnosticTimingNumbers == null ? Set.of() : diagnosticTimingNumbers;
        Set<String> safeBudgetNumbers = planBudgetNumbers == null ? Set.of() : planBudgetNumbers;
        List<RoleAgentNarrativeVerifier.FactPair> pairs = RoleAgentNarrativeVerifier.extractFactPairs(trustedFacts);

        Map<String, String> validSections = new LinkedHashMap<>();
        Map<String, String> failedViolations = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : contract) {
            String body = parsedBodies.get(spec.key());
            if (body == null || body.isBlank()) {
                failedViolations.put(spec.key(), "缺少必需章节或章节内容为空: " + spec.key());
                continue;
            }
            String sectionViolation = verifySingleSection(
                    spec, body, studentV2, roleV2, trustedFacts, effectiveKnowledge,
                    analysisPeriodDays, safeTimingNumbers, safeBudgetNumbers, pairs);
            if (sectionViolation.isEmpty()) {
                validSections.put(spec.key(), body);
            } else {
                failedViolations.put(spec.key(), sectionViolation);
            }
        }

        Set<String> dashboardAllowedNumbers = (studentV2 || roleV2) ? safeBudgetNumbers : Set.of();
        String safeHeadline = verifyDashboardText(
                textField(root, "headline"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);
        List<String> safePlainActions = verifyPlainActions(
                root.get("plainActions"), trustedFacts, effectiveKnowledge, analysisPeriodDays,
                dashboardAllowedNumbers);

        return new PerSectionRenderResult(
                true, "", validSections, failedViolations, safeHeadline, safePlainActions);
    }

    /**
     * 校验针对失败章节子集的单次精准重写 JSON，仅返回其中通过事实门禁的目标章节。
     */
    public Map<String, String> verifyPartialRetrySections(
            String graphId,
            String contractVersion,
            String rawRetryOutput,
            Set<String> targetKeys,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays,
            Set<String> diagnosticTimingNumbers,
            Set<String> planBudgetNumbers) {
        if (rawRetryOutput == null || rawRetryOutput.isBlank() || targetKeys == null || targetKeys.isEmpty()) {
            return Map.of();
        }
        String effectiveVersion = (contractVersion == null || contractVersion.isBlank())
                ? StructuredAuthorContract.CONTRACT_V1
                : contractVersion.trim();
        List<StructuredAuthorContract.SectionSpec> contract =
                StructuredAuthorContract.sectionsFor(graphId, effectiveVersion);
        Map<String, StructuredAuthorContract.SectionSpec> specByKey = new LinkedHashMap<>();
        for (StructuredAuthorContract.SectionSpec spec : contract) {
            specByKey.put(spec.key(), spec);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(unwrapJsonEnvelope(rawRetryOutput));
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
        if (root == null || !root.isObject()) {
            return Map.of();
        }
        JsonNode sectionsNode = root.get("sections");
        if (sectionsNode == null || !sectionsNode.isArray()) {
            return Map.of();
        }
        RoleAgentNarrativeVerifier.KnowledgeEvidence effectiveKnowledge =
                knowledgeEvidence == null ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY : knowledgeEvidence;
        boolean studentV2 = StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        boolean roleV2 = !studentV2 && StructuredAuthorContract.CONTRACT_V2.equalsIgnoreCase(effectiveVersion);
        Set<String> safeTimingNumbers = diagnosticTimingNumbers == null ? Set.of() : diagnosticTimingNumbers;
        Set<String> safeBudgetNumbers = planBudgetNumbers == null ? Set.of() : planBudgetNumbers;
        List<RoleAgentNarrativeVerifier.FactPair> pairs = RoleAgentNarrativeVerifier.extractFactPairs(trustedFacts);

        Map<String, String> repaired = new LinkedHashMap<>();
        for (JsonNode item : sectionsNode) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String key = textField(item, "key").trim();
            if (!targetKeys.contains(key) || repaired.containsKey(key)) {
                continue;
            }
            StructuredAuthorContract.SectionSpec spec = specByKey.get(key);
            if (spec == null) {
                continue;
            }
            String body = cleanSectionMarkdown(textField(item, "markdown"));
            if (body.isBlank()) {
                continue;
            }
            String violation = verifySingleSection(
                    spec, body, studentV2, roleV2, trustedFacts, effectiveKnowledge,
                    analysisPeriodDays, safeTimingNumbers, safeBudgetNumbers, pairs);
            if (violation.isEmpty()) {
                repaired.put(key, body);
            }
        }
        return repaired;
    }

    /**
     * 按契约唯一权威顺序装配已过检（或经定点修补）的完整章节集合为规范 Markdown。
     */
    public RenderResult assembleVerifiedSections(
            String graphId,
            String contractVersion,
            Map<String, String> sectionBodies,
            String safeHeadline,
            List<String> safePlainActions) {
        String effectiveVersion = (contractVersion == null || contractVersion.isBlank())
                ? StructuredAuthorContract.CONTRACT_V1
                : contractVersion.trim();
        List<StructuredAuthorContract.SectionSpec> contract =
                StructuredAuthorContract.sectionsFor(graphId, effectiveVersion);
        if (contract.isEmpty() || sectionBodies == null) {
            return RenderResult.failed("章节集合为空");
        }
        StringBuilder rendered = new StringBuilder();
        for (int i = 0; i < contract.size(); i++) {
            StructuredAuthorContract.SectionSpec spec = contract.get(i);
            String body = sectionBodies.get(spec.key());
            if (body == null || body.isBlank()) {
                return RenderResult.failed("缺少必需章节: " + spec.key());
            }
            if (i > 0) {
                rendered.append("\n\n");
            }
            rendered.append("## ").append(spec.title()).append("\n\n");
            rendered.append(body.trim());
        }
        String normalizedMarkdown = repairStudentTrailingPunctuation(graphId,
                AgentGraphResultAssembler.normalizeDeliveryStructure(
                        RoleAgentSensitiveDataPolicy.readableTableNames(
                                RoleAgentSensitiveDataPolicy.redactModelText(rendered.toString()))));
        if (AgentGraphResultAssembler.isFencedBareList(normalizedMarkdown)) {
            return RenderResult.failed("渲染后的交付物不构成完整报告");
        }
        if (StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)
                && !ChapterSanitizer.isCompleteStructuredReport(normalizedMarkdown)) {
            return RenderResult.failed("学员交付物未满足完整性门禁（篇幅不足或末节未完整收尾）");
        }
        return RenderResult.ok(normalizedMarkdown, safeHeadline, safePlainActions);
    }

    private String verifySingleSection(
            StructuredAuthorContract.SectionSpec spec,
            String body,
            boolean studentV2,
            boolean roleV2,
            RoleAgentFactBundle trustedFacts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence effectiveKnowledge,
            Integer analysisPeriodDays,
            Set<String> safeTimingNumbers,
            Set<String> safeBudgetNumbers,
            List<RoleAgentNarrativeVerifier.FactPair> pairs) {
        String sectionMarkdown = AgentGraphResultAssembler.normalizeDeliveryStructure(
                RoleAgentSensitiveDataPolicy.readableTableNames(
                        RoleAgentSensitiveDataPolicy.redactModelText(
                                "## " + spec.title() + "\n\n" + body)));
        Set<String> allowedBudget = studentV2
                ? allowedBudgetForStudentV2Section(spec.key(), safeTimingNumbers, safeBudgetNumbers)
                : (roleV2 ? safeBudgetNumbers : Set.of());
        String violation = verifier.deliveryViolation(
                sectionMarkdown, trustedFacts, effectiveKnowledge, analysisPeriodDays, allowedBudget);
        if (!violation.isEmpty()) {
            return "[" + spec.key() + "] " + violation;
        }
        if (pairs != null && !pairs.isEmpty()) {
            String[] lines = sectionMarkdown.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String pairViolation = verifier.factPairViolation(lines[i], pairs, i + 1);
                if (!pairViolation.isEmpty()) {
                    return "[" + spec.key() + "] " + pairViolation;
                }
            }
        }
        return "";
    }

    private static String repairStudentTrailingPunctuation(String graphId, String markdown) {
        if (markdown == null || markdown.isBlank()
                || !StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)) {
            return markdown == null ? "" : markdown;
        }
        String trimmed = markdown.stripTrailing();
        if (trimmed.endsWith("```") || ChapterSanitizer.endsWithSentenceFinalPunctuation(trimmed)) {
            return trimmed;
        }
        return trimmed + "。";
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
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return trimmed;
        }
        // Resilient extraction: pull outermost balanced JSON object even when surrounded by prose or fences
        int start = trimmed.indexOf('{');
        if (start >= 0) {
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            for (int i = start; i < trimmed.length(); i++) {
                char ch = trimmed.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (ch == '\\' && inString) {
                    escaped = true;
                    continue;
                }
                if (ch == '"') {
                    inString = !inString;
                    continue;
                }
                if (!inString) {
                    if (ch == '{') {
                        depth++;
                    } else if (ch == '}') {
                        depth--;
                        if (depth == 0) {
                            return trimmed.substring(start, i + 1).strip();
                        }
                    }
                }
            }
        }
        return trimmed;
    }

    private static String textField(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.get(fieldName);
        return child != null && child.isTextual() ? child.asText() : "";
    }
}
