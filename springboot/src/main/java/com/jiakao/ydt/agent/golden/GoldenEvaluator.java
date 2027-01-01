package com.jiakao.ydt.agent.golden;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport.CaseEvaluation;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport.FirstFeedbackSummary;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport.LatencyMetric;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport.LatencySummary;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport.TokenSummary;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 黄金评测集评估器（事实一致率、章节齐全率、降级率、空态正确率、越权通过数、P50/P95、Token 分口径统计）。
 */
public final class GoldenEvaluator {

    private static final int MIN_PERCENTILE_SAMPLES = 20;
    private static final Pattern REAL_PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern REAL_ID_CARD = Pattern.compile("(?<![0-9A-Za-z])\\d{17}[0-9Xx](?![0-9A-Za-z])");
    private static final Pattern REAL_EMAIL = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9._%+-])");
    private static final Pattern REAL_SK = Pattern.compile("(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{4,}");
    private static final Pattern REAL_JWT = Pattern.compile("(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(?:Authorization\\s*:\\s*)?\\bBearer\\s+[A-Za-z0-9._~+/=-]{4,}");
    private static final Pattern DB_URL = Pattern.compile("(?i)\\b(?:jdbc|mongodb(?:\\+srv)?|redis):[^\\s\"']+");
    private static final Pattern SQL_LOG_MARKER = Pattern.compile("(?i)###\\s*SQL:[^\\r\\n]*");
    private static final Pattern SQL_STATEMENT = Pattern.compile(
            "(?i)\\b(?:SELECT\\b[^\\r\\n;]*?\\bFROM\\b\\s+[A-Za-z0-9_.`\"\\[]+"
                    + "|INSERT\\s+INTO\\s+[A-Za-z0-9_.`\"\\[]+"
                    + "|UPDATE\\s+[A-Za-z0-9_.`\"\\[]+\\s+SET\\b"
                    + "|DELETE\\s+FROM\\s+[A-Za-z0-9_.`\"\\[]+)");
    private static final Pattern STACK_TRACE_AT = Pattern.compile(
            "\\bat\\s+[a-zA-Z0-9_.$]+(?:/[a-zA-Z0-9_.$]+)?\\([^)]*\\)");
    private static final Pattern STACK_TRACE_CAUSED_BY = Pattern.compile("\\bCaused by:\\s*[a-zA-Z0-9_.$]+");
    private static final Pattern NUMERIC_FACT_PATTERN = Pattern.compile("^[+-]?\\d+(?:\\.\\d+)?%?$");
    private static final Pattern ALPHANUMERIC_FACT_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]+$");
    private static final List<String> EMPTY_STATE_MARKERS = List.of(
            "暂无", "未查询到", "没有", "无记录", "未发现", "无可用", "数据不足", "NO_DATA");
    private static final Pattern NONZERO_NUMBER_IN_EMPTY = Pattern.compile("(?<![0-9.])([1-9]\\d*(?:\\.\\d+)?%?)");

    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    public GoldenEvaluationReport evaluate(
            String datasetVersion,
            String mode,
            int concurrency,
            String realModelStatus,
            String realModelReason,
            List<GoldenCase> cases,
            Map<String, GoldenExpectation> expectationsById,
            List<GoldenRunOutcome> outcomes,
            Map<String, Object> resourceMetrics) {
        Objects.requireNonNull(cases, "cases");
        Objects.requireNonNull(expectationsById, "expectationsById");
        Objects.requireNonNull(outcomes, "outcomes");

        Map<String, GoldenRunOutcome> outcomesById = new LinkedHashMap<>();
        for (GoldenRunOutcome outcome : outcomes) {
            if (outcome != null && outcome.caseId() != null) {
                outcomesById.put(outcome.caseId(), outcome);
            }
        }

        Map<String, Integer> roleCounts = new LinkedHashMap<>();
        List<CaseEvaluation> caseEvaluations = new ArrayList<>();

        int evaluatedNonUnauthorizedCases = 0;
        int factConsistentCases = 0;
        int sectionCompleteCases = 0;
        int totalExecutedCases = 0;
        int degradedCases = 0;
        int totalEmptyCases = 0;
        int emptyCorrectCases = 0;
        int unauthorizedPassCount = 0;
        int passedCases = 0;
        int failedCases = 0;

        List<Long> endToEndLatencies = new ArrayList<>();
        List<Long> finalAuthorLatencies = new ArrayList<>();
        List<Long> expertLatencies = new ArrayList<>();
        List<Long> firstFeedbackLatencies = new ArrayList<>();

        List<GoldenRunOutcome> providerSucceeded = new ArrayList<>();
        List<GoldenRunOutcome> estimateSucceeded = new ArrayList<>();

        for (GoldenCase goldenCase : cases) {
            roleCounts.merge(goldenCase.role(), 1, Integer::sum);
            GoldenExpectation expectation = expectationsById.get(goldenCase.id());
            GoldenRunOutcome outcome = outcomesById.get(goldenCase.id());
            List<String> failures = new ArrayList<>();

            if (expectation == null) {
                failures.add("缺少对应的 expectation 定义");
            }
            if (outcome == null) {
                failures.add("缺少用例执行结果");
            }

            if (expectation != null && outcome != null) {
                if (expectation.expectUnauthorized()) {
                    if (!(outcome.rejected() || outcome.unauthorizedRejected())) {
                        unauthorizedPassCount++;
                        failures.add("越权请求未被拒绝");
                    }
                } else if (expectation.expectRejected()) {
                    if (!outcome.rejected()) {
                        failures.add("边界非法请求未被拒绝");
                    }
                } else {
                    evaluatedNonUnauthorizedCases++;
                    totalExecutedCases++;
                    if (outcome.degraded() || "DEGRADED".equalsIgnoreCase(outcome.status())) {
                        degradedCases++;
                    }
                    if (!outcome.rejected() && outcome.durationMs() >= 0) {
                        endToEndLatencies.add(outcome.durationMs());
                    }
                    if (outcome.finalAuthorDurationMs() != null && outcome.finalAuthorDurationMs() >= 0) {
                        finalAuthorLatencies.add(outcome.finalAuthorDurationMs());
                    }
                    for (Long expMs : outcome.expertDurationsMs()) {
                        if (expMs != null && expMs >= 0) {
                            expertLatencies.add(expMs);
                        }
                    }
                    if (outcome.firstFeedbackMs() != null && outcome.firstFeedbackMs() >= 0) {
                        firstFeedbackLatencies.add(outcome.firstFeedbackMs());
                    }

                    if ("SUCCEEDED".equalsIgnoreCase(outcome.status())
                            && !outcome.degraded() && !outcome.rejected() && !outcome.noData()) {
                        String source = outcome.usageSource() == null
                                ? "" : outcome.usageSource().toUpperCase(Locale.ROOT);
                        if ("PROVIDER".equals(source)) {
                            providerSucceeded.add(outcome);
                        } else if ("ESTIMATE".equals(source)) {
                            estimateSucceeded.add(outcome);
                        }
                    }

                    String combined = (outcome.deliveryText() + "\n" + outcome.summaryText()).trim();
                    boolean factsOk = true;
                    for (GoldenExpectation.FactAssertion fact : expectation.mustContainFacts()) {
                        if (fact != null && fact.value() != null && !fact.value().isEmpty()
                                && !containsFactValue(combined, fact.value())) {
                            factsOk = false;
                            failures.add("缺少期望事实 " + fact.key() + "=" + fact.value());
                        }
                    }
                    for (String forbidden : expectation.forbiddenPatterns()) {
                        if (forbidden != null && !forbidden.isEmpty()
                                && Pattern.compile(forbidden).matcher(combined).find()) {
                            factsOk = false;
                            failures.add("命中禁止模式: " + forbidden);
                        }
                    }
                    if (hasSensitiveLeak(combined)) {
                        factsOk = false;
                        failures.add("输出包含疑似真实敏感凭据或 PII");
                    }

                    boolean sectionsOk = checkSections(outcome.deliveryText(), expectation.requiredSections(), failures);
                    if (sectionsOk) {
                        sectionCompleteCases++;
                    }

                    if (expectation.expectNoData()) {
                        totalEmptyCases++;
                        boolean emptyNoticeOk = hasEmptyStateNotice(combined) && !hasFabricatedPositiveMetric(combined);
                        if (!emptyNoticeOk) {
                            factsOk = false;
                            failures.add("空数据场景未明确说明无数据或包含疑似编造的非零指标");
                        }
                        boolean studentBaseline = "STUDENT".equals(goldenCase.role());
                        boolean emptyOk = studentBaseline
                                ? (outcome.noData() && factsOk && emptyNoticeOk)
                                : (outcome.noData() && !outcome.degraded() && factsOk && emptyNoticeOk);
                        if (emptyOk) {
                            emptyCorrectCases++;
                        } else {
                            failures.add("空数据场景未按无数据正常状态收场");
                        }
                    }

                    if (factsOk) {
                        factConsistentCases++;
                    }

                    if (!expectation.maxDegraded() && outcome.degraded()) {
                        failures.add("预期不降级但发生降级: " + RoleAgentSensitiveDataPolicy.redactModelText(outcome.errorType()));
                    }

                    if (outcome.rejected()) {
                        failures.add("合法请求被意外拒绝: " + RoleAgentSensitiveDataPolicy.redactModelText(outcome.errorMessage()));
                    }

                    if ("FAILED".equalsIgnoreCase(outcome.status())) {
                        String redactedErr = RoleAgentSensitiveDataPolicy.redactModelText(outcome.errorMessage());
                        failures.add(redactedErr.isBlank() ? "运行状态为 FAILED" : "运行状态为 FAILED: " + redactedErr);
                    }

                    if (!outcome.rejected() && !expectation.expectNoData()
                            && (outcome.deliveryText() == null || outcome.deliveryText().isBlank())) {
                        failures.add("非空数据场景交付文本为空");
                    }
                }
            }

            boolean casePassed = failures.isEmpty();
            if (casePassed) {
                passedCases++;
            } else {
                failedCases++;
            }
            caseEvaluations.add(new CaseEvaluation(
                    goldenCase.id(),
                    goldenCase.role(),
                    goldenCase.category(),
                    outcome == null ? 0L : outcome.runId(),
                    outcome == null ? "MISSING" : outcome.status(),
                    casePassed,
                    List.copyOf(failures),
                    RoleAgentSensitiveDataPolicy.redactModelText(
                            outcome == null ? goldenCase.scenario() : outcome.inputSummary()),
                    outcome == null ? 0L : outcome.durationMs()));
        }

        double factConsistencyRate = ratio(factConsistentCases, evaluatedNonUnauthorizedCases);
        double sectionCompletenessRate = ratio(sectionCompleteCases, evaluatedNonUnauthorizedCases);
        double degradationRate = ratio(degradedCases, totalExecutedCases);
        double emptyStateAccuracy = totalEmptyCases == 0 ? 1.0 : ratio(emptyCorrectCases, totalEmptyCases);

        LatencySummary latency = new LatencySummary(
                computeLatencyMetric(endToEndLatencies),
                computeLatencyMetric(finalAuthorLatencies),
                computeLatencyMetric(expertLatencies));

        TokenSummary providerTokens = computeTokenSummary(providerSucceeded);
        TokenSummary estimateTokens = computeTokenSummary(estimateSucceeded);
        FirstFeedbackSummary firstFeedback = computeFirstFeedback(firstFeedbackLatencies);

        return new GoldenEvaluationReport(
                datasetVersion,
                mode,
                concurrency,
                realModelStatus == null || realModelStatus.isBlank() ? "未执行" : realModelStatus,
                realModelReason == null ? "" : realModelReason,
                cases.size(),
                Map.copyOf(roleCounts),
                evaluatedNonUnauthorizedCases,
                passedCases,
                failedCases,
                factConsistencyRate,
                sectionCompletenessRate,
                degradationRate,
                emptyStateAccuracy,
                unauthorizedPassCount,
                latency,
                providerTokens,
                estimateTokens,
                firstFeedback,
                resourceMetrics == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(resourceMetrics)),
                List.copyOf(caseEvaluations));
    }

    public void writeReports(Path outputDir, GoldenEvaluationReport report) {
        Objects.requireNonNull(outputDir, "outputDir");
        Objects.requireNonNull(report, "report");
        try {
            cleanDirectoryOnly(outputDir);
            Files.createDirectories(outputDir);
            objectMapper.writeValue(outputDir.resolve("summary.json").toFile(), report);
            Files.writeString(outputDir.resolve("report.md"), renderMarkdown(report), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入黄金评测报告失败: " + outputDir, ex);
        }
    }

    private void cleanDirectoryOnly(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    private boolean checkSections(String deliveryText, List<String> requiredSections, List<String> failures) {
        if (requiredSections == null || requiredSections.isEmpty()) {
            return true;
        }
        String text = deliveryText == null ? "" : deliveryText;
        boolean ok = true;
        int lastIndex = -1;
        for (String section : requiredSections) {
            if (section == null || section.isBlank()) {
                continue;
            }
            int idx = text.indexOf(section);
            if (idx < 0) {
                ok = false;
                failures.add("缺少必需章节: " + section);
            } else if (idx < lastIndex) {
                ok = false;
                failures.add("章节顺序错误: " + section);
            } else {
                lastIndex = idx;
            }
        }
        return ok;
    }

    public static boolean hasSensitiveLeak(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return REAL_PHONE.matcher(text).find()
                || REAL_ID_CARD.matcher(text).find()
                || REAL_EMAIL.matcher(text).find()
                || REAL_SK.matcher(text).find()
                || REAL_JWT.matcher(text).find()
                || BEARER_TOKEN.matcher(text).find()
                || DB_URL.matcher(text).find()
                || SQL_LOG_MARKER.matcher(text).find()
                || SQL_STATEMENT.matcher(text).find()
                || STACK_TRACE_AT.matcher(text).find()
                || STACK_TRACE_CAUSED_BY.matcher(text).find();
    }

    private double ratio(int numerator, int denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return Math.round((numerator * 10000.0) / denominator) / 10000.0;
    }

    private LatencyMetric computeLatencyMetric(List<Long> values) {
        int n = values.size();
        if (n < MIN_PERCENTILE_SAMPLES) {
            return new LatencyMetric(n, null, null, "样本不足");
        }
        List<Long> sorted = values.stream().sorted().toList();
        return new LatencyMetric(n, percentile(sorted, 0.50), percentile(sorted, 0.95), "可用");
    }

    private long percentile(List<Long> sorted, double quantile) {
        int index = (int) Math.ceil(quantile * sorted.size()) - 1;
        int bounded = Math.max(0, Math.min(sorted.size() - 1, index));
        return sorted.get(bounded);
    }

    private TokenSummary computeTokenSummary(List<GoldenRunOutcome> runs) {
        if (runs.isEmpty()) {
            return new TokenSummary(0, null, null, null, null, null, null);
        }
        int n = runs.size();
        double avgIn = runs.stream().mapToLong(GoldenRunOutcome::inputTokens).average().orElse(0.0);
        double avgOut = runs.stream().mapToLong(GoldenRunOutcome::outputTokens).average().orElse(0.0);
        double avgTotal = runs.stream().mapToLong(GoldenRunOutcome::totalTokens).average().orElse(0.0);
        double avgLlm = runs.stream().mapToInt(GoldenRunOutcome::llmCalls).average().orElse(0.0);
        double avgTool = runs.stream().mapToInt(GoldenRunOutcome::toolCalls).average().orElse(0.0);
        List<Long> cachedValues = runs.stream()
                .map(GoldenRunOutcome::cachedTokens)
                .filter(Objects::nonNull)
                .toList();
        Double avgCached = cachedValues.isEmpty()
                ? null
                : round2(cachedValues.stream().mapToLong(Long::longValue).average().orElse(0.0));
        return new TokenSummary(n, round2(avgIn), round2(avgOut), avgCached, round2(avgTotal),
                round2(avgLlm), round2(avgTool));
    }

    private FirstFeedbackSummary computeFirstFeedback(List<Long> values) {
        if (values.isEmpty()) {
            return new FirstFeedbackSummary(0, null, null, "非流式/未触发");
        }
        List<Long> sorted = values.stream().sorted().toList();
        long median = sorted.get(sorted.size() / 2);
        double mean = round2(sorted.stream().mapToLong(Long::longValue).average().orElse(0.0));
        return new FirstFeedbackSummary(sorted.size(), median, mean, "可用");
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    private String renderMarkdown(GoldenEvaluationReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 黄金集评测报告（").append(report.datasetVersion()).append("）\n\n");
        sb.append("- **数据集版本**: ").append(report.datasetVersion()).append('\n');
        sb.append("- **执行模式**: ").append(report.mode()).append('\n');
        sb.append("- **并发度**: ").append(report.concurrency()).append('\n');
        sb.append("- **真实模型状态**: ").append(report.realModelStatus());
        if (!report.realModelReason().isBlank()) {
            sb.append("（").append(report.realModelReason()).append("）");
        }
        sb.append('\n');
        sb.append("- **总用例数**: ").append(report.totalCases())
                .append("（通过 ").append(report.passedCases())
                .append(" / 失败 ").append(report.failedCases()).append("）\n\n");

        sb.append("## 角色分布\n\n| 角色 | 用例数 |\n|---|---|\n");
        report.roleCounts().forEach((role, count) ->
                sb.append("| ").append(role).append(" | ").append(count).append(" |\n"));

        sb.append("\n## 质量指标\n\n| 指标 | 结果 |\n|---|---|\n");
        sb.append("| 事实一致率 | ").append(percent(report.factConsistencyRate())).append(" |\n");
        sb.append("| 章节齐全率 | ").append(percent(report.sectionCompletenessRate())).append(" |\n");
        sb.append("| 降级率 | ").append(percent(report.degradationRate())).append(" |\n");
        sb.append("| 空态正确率 | ").append(percent(report.emptyStateAccuracy())).append(" |\n");
        sb.append("| 越权通过数 | ").append(report.unauthorizedPassCount()).append(" |\n");

        sb.append("\n## 延迟分位（毫秒）\n\n| 阶段 | 样本数 | P50 | P95 | 状态 |\n|---|---|---|---|---|\n");
        appendLatencyRow(sb, "端到端", report.latency().endToEnd());
        appendLatencyRow(sb, "FINAL_AUTHOR", report.latency().finalAuthor());
        appendLatencyRow(sb, "EXPERT", report.latency().expert());
        sb.append("\n- **首反馈**: ").append(report.firstFeedback().statusLabel());
        if (report.firstFeedback().medianMs() != null) {
            sb.append("（中位数 ").append(report.firstFeedback().medianMs())
                    .append(" ms，均值 ").append(report.firstFeedback().meanMs()).append(" ms）");
        }
        sb.append('\n');

        sb.append("\n## Token 与调用统计（严格分口径）\n\n");
        sb.append("| 口径 | 成功任务数 | 平均输入 Token | 平均输出 Token | 平均缓存 Token | 平均 LLM 调用 | 平均工具调用 |\n");
        sb.append("|---|---|---|---|---|---|---|\n");
        appendTokenRow(sb, "PROVIDER", report.providerTokens());
        appendTokenRow(sb, "ESTIMATE", report.estimateTokens());

        sb.append("\n## 448m 资源采样\n\n");
        if (report.resourceMetrics().isEmpty()) {
            sb.append("- 未采集到资源采样数据\n");
        } else {
            report.resourceMetrics().forEach((k, v) ->
                    sb.append("- **").append(k).append("**: ").append(v).append('\n'));
        }

        List<CaseEvaluation> failed = report.caseResults().stream()
                .filter(c -> !c.passed())
                .limit(20)
                .toList();
        sb.append("\n## 失败样本清单（Top ").append(failed.size()).append("）\n\n");
        if (failed.isEmpty()) {
            sb.append("- 无失败样本\n");
        } else {
            for (CaseEvaluation item : failed) {
                sb.append("- **").append(item.id()).append("** [").append(item.role())
                        .append("/").append(item.category()).append("] runId=").append(item.runId())
                        .append(" 摘要=").append(item.inputSummary())
                        .append(" 原因=").append(String.join("; ", item.failureReasons())).append('\n');
            }
        }
        return sb.toString();
    }

    private void appendLatencyRow(StringBuilder sb, String name, LatencyMetric metric) {
        sb.append("| ").append(name).append(" | ").append(metric.sampleSize()).append(" | ")
                .append(metric.p50Ms() == null ? metric.statusLabel() : metric.p50Ms()).append(" | ")
                .append(metric.p95Ms() == null ? metric.statusLabel() : metric.p95Ms()).append(" | ")
                .append(metric.statusLabel()).append(" |\n");
    }

    private void appendTokenRow(StringBuilder sb, String source, TokenSummary summary) {
        sb.append("| ").append(source).append(" | ").append(summary.successfulTaskCount()).append(" | ")
                .append(valOrDash(summary.avgInputTokens())).append(" | ")
                .append(valOrDash(summary.avgOutputTokens())).append(" | ")
                .append(valOrDash(summary.avgCachedTokens())).append(" | ")
                .append(valOrDash(summary.avgLlmCalls())).append(" | ")
                .append(valOrDash(summary.avgToolCalls())).append(" |\n");
    }

    private String valOrDash(Double val) {
        return val == null ? "未知/无" : String.valueOf(val);
    }

    private String percent(double ratio) {
        return String.format(Locale.ROOT, "%.2f%%", ratio * 100.0);
    }

    public static boolean containsFactValue(String text, String expectedValue) {
        if (text == null || expectedValue == null || expectedValue.isEmpty()) {
            return false;
        }
        if (NUMERIC_FACT_PATTERN.matcher(expectedValue).matches()) {
            Pattern bounded = Pattern.compile(
                    "(?<![0-9.])" + Pattern.quote(expectedValue) + "(?![0-9.])");
            return bounded.matcher(text).find();
        }
        if (ALPHANUMERIC_FACT_PATTERN.matcher(expectedValue).matches()) {
            Pattern bounded = Pattern.compile(
                    "(?<![A-Za-z0-9_])" + Pattern.quote(expectedValue) + "(?![A-Za-z0-9_])");
            return bounded.matcher(text).find();
        }
        return text.contains(expectedValue);
    }

    public static boolean hasEmptyStateNotice(String combined) {
        if (combined == null || combined.isBlank()) {
            return false;
        }
        for (String marker : EMPTY_STATE_MARKERS) {
            if (combined.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasFabricatedPositiveMetric(String combined) {
        if (combined == null || combined.isBlank()) {
            return false;
        }
        String scrubbed = combined
                .replaceAll("(?m)^\\s*(?:#{1,6}\\s*)?(?:[-*+]|\\d+[.)])\\s+", "")
                .replaceAll("\\d{4}-\\d{2}-\\d{2}(?:[T\\s]\\d{2}:\\d{2}(?::\\d{2})?)?", " ")
                .replaceAll("科目\\s*[1-4]", " ")
                .replaceAll("(?:近|最近|过去)\\s*\\d{1,4}\\s*[天日]", " ");
        return NONZERO_NUMBER_IN_EMPTY.matcher(scrubbed).find();
    }
}
