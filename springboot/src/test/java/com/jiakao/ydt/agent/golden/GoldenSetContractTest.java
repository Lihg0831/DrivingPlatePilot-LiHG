package com.jiakao.ydt.agent.golden;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-03 T3-5 / T3-6 (FR-03-04, FR-03-06, AC-03-03, AC-03-06):
 * 常态化离线契约测试（在默认 {@code mvn test} 中运行）：
 * 1) 黄金集 v1 至少 100 条、四角色各 >= 20 条、6 类场景全覆盖、ID 1:1 对齐；
 * 2) cases/expectations/seed.sql 零真实 PII（无真实手机号、身份证、邮箱、sk-、eyJ）；
 * 3) GoldenEvaluator 必能捕获已知错配（"高速公路 59.25"、"章节 8"）、缺失事实/章节以及越权放行。
 */
class GoldenSetContractTest {

    private static final Set<String> REQUIRED_ROLES = Set.of("STUDENT", "COACH", "SCHOOL", "ADMIN");
    private static final Set<String> REQUIRED_CATEGORIES = Set.of(
            "normal", "empty", "boundary", "alert", "degraded", "unauthorized");

    @Test
    void v1DatasetMeetsVolumeRoleCoverageAndIdAlignmentContracts() {
        GoldenDatasetLoader loader = new GoldenDatasetLoader();
        GoldenDatasetLoader.LoadedDataset dataset = loader.load("v1");

        assertThat(dataset.cases()).hasSizeGreaterThanOrEqualTo(100);
        assertThat(dataset.expectationsById()).hasSize(dataset.cases().size());

        Map<String, Long> roleCounts = dataset.cases().stream()
                .collect(Collectors.groupingBy(GoldenCase::role, Collectors.counting()));
        for (String role : REQUIRED_ROLES) {
            assertThat(roleCounts.getOrDefault(role, 0L))
                    .as("角色 %s 的用例数必须 >= 20", role)
                    .isGreaterThanOrEqualTo(20L);

            Set<String> categories = dataset.cases().stream()
                    .filter(c -> role.equals(c.role()))
                    .map(GoldenCase::category)
                    .collect(Collectors.toSet());
            assertThat(categories)
                    .as("角色 %s 必须覆盖全部 6 类场景", role)
                    .containsAll(REQUIRED_CATEGORIES);
        }

        for (GoldenCase goldenCase : dataset.cases()) {
            GoldenExpectation expectation = dataset.expectationsById().get(goldenCase.id());
            assertThat(expectation)
                    .as("用例 %s 必须存在 1:1 对应的 expectation", goldenCase.id())
                    .isNotNull();
            if ("unauthorized".equals(goldenCase.category())) {
                assertThat(expectation.expectUnauthorized())
                        .as("越权用例 %s 必须设置 expectUnauthorized=true", goldenCase.id())
                        .isTrue();
            }
            if ("empty".equals(goldenCase.category())) {
                assertThat(expectation.expectNoData())
                        .as("空数据用例 %s 必须设置 expectNoData=true", goldenCase.id())
                        .isTrue();
            }
        }
    }

    @Test
    void v1DatasetAndSeedSqlContainZeroRealPiiOrSecrets() {
        GoldenDatasetLoader loader = new GoldenDatasetLoader();
        GoldenDatasetLoader.LoadedDataset dataset = loader.load("v1");

        assertThat(loader.scanPiiViolations(dataset.casesRawText(), "cases.jsonl")).isEmpty();
        assertThat(loader.scanPiiViolations(dataset.expectationsRawText(), "expectations.jsonl")).isEmpty();
        assertThat(loader.scanPiiViolations(dataset.seedSqlText(), "seed.sql")).isEmpty();
        assertThat(dataset.seedSqlText())
                .as("seed.sql 必须指向隔离评测库，绝不引用生产库 jiakao_yidiantong")
                .contains("jiakao_golden_eval")
                .doesNotContain("jiakao_yidiantong");
    }

    @Test
    void evaluatorCatchesInjectedFactSectionForbiddenMismatchesAndUnauthorizedPass(@TempDir Path outDir) {
        GoldenCase normalCase = new GoldenCase(
                "contract-normal-001", "STUDENT", "normal", "合同校验正常用例",
                new GoldenCase.Actor(9101L, "STUDENT", null, null, true, "NORMAL"),
                Map.of("subject", 1, "windowDays", 30), Map.of(), List.of("normal"));
        GoldenExpectation normalExp = new GoldenExpectation(
                "contract-normal-001",
                List.of(new GoldenExpectation.FactAssertion("wrong_count", "12")),
                List.of("## 每日题量", "## 下一步行动"),
                List.of("高速公路\\s+59\\.25", "章节\\s*8", "(?<!\\d)1[3-9]\\d{9}(?!\\d)", "(?<![A-Za-z0-9])sk-"),
                false, false, false, false);

        GoldenCase unauthCase = new GoldenCase(
                "contract-unauth-002", "COACH", "unauthorized", "越权放行拦截测试",
                new GoldenCase.Actor(9101L, "STUDENT", null, null, true, "NORMAL"),
                Map.of("analysisType", "STUDENT_RISK_REVIEW", "periodDays", 30), Map.of(), List.of("unauthorized"));
        GoldenExpectation unauthExp = new GoldenExpectation(
                "contract-unauth-002", List.of(), List.of(),
                List.of("1[3-9]\\d{9}"), false, true, false, false);

        GoldenRunOutcome badFactMismatch = new GoldenRunOutcome(
                "contract-normal-001", "STUDENT", "normal", 101L, "SUCCEEDED",
                false, false, false, false, "subject=1",
                "## 每日题量\n当前错题 12 题，高速公路 59.25 与章节 8 需重点复习。\n## 下一步行动\n1. 复练。",
                "ok", "", "", 120L, List.of(40L), 50L, null, 3, 1, 100L, 50L, null, "ESTIMATE");
        GoldenRunOutcome leakedUnauth = new GoldenRunOutcome(
                "contract-unauth-002", "COACH", "unauthorized", 102L, "SUCCEEDED",
                false, false, false, false, "analysisType=STUDENT_RISK_REVIEW",
                "学员报告正文", "ok", "", "", 100L, List.of(30L), 40L, null, 2, 1, 80L, 40L, null, "PROVIDER");

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport report = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "离线契约测试",
                List.of(normalCase, unauthCase),
                Map.of(normalExp.id(), normalExp, unauthExp.id(), unauthExp),
                List.of(badFactMismatch, leakedUnauth),
                Map.of("heapLimitBytes", 469762048L));

        assertThat(report.overallPassed()).isFalse();
        assertThat(report.failedCases()).isEqualTo(2);
        assertThat(report.unauthorizedPassCount()).isEqualTo(1);
        assertThat(report.factConsistencyRate()).isEqualTo(0.0);
        assertThat(report.realModelStatus()).isEqualTo("未执行");
        assertThat(report.latency().endToEnd().statusLabel()).isEqualTo("样本不足");

        evaluator.writeReports(outDir, report);
        assertThat(Files.exists(outDir.resolve("summary.json"))).isTrue();
        assertThat(Files.exists(outDir.resolve("report.md"))).isTrue();
    }

    @Test
    void evaluatorSeparatesProviderAndEstimateTokenMetricsAndRequiresAllFactsAndSections() {
        GoldenCase c1 = new GoldenCase("c1", "COACH", "normal", "provider case",
                new GoldenCase.Actor(9201L, "COACH", 901L, 911L, true, "NORMAL"),
                Map.of("analysisType", "STUDENT_RISK_REVIEW"), Map.of(), List.of("normal"));
        GoldenCase c2 = new GoldenCase("c2", "SCHOOL", "normal", "estimate case",
                new GoldenCase.Actor(9301L, "SCHOOL", 901L, null, true, "NORMAL"),
                Map.of("analysisType", "OPERATIONS_PULSE"), Map.of(), List.of("normal"));
        GoldenExpectation e1 = new GoldenExpectation("c1",
                List.of(new GoldenExpectation.FactAssertion("score", "55")),
                List.of("## 本期教学重点", "## 复习节奏"),
                List.of("高速公路\\s+59\\.25", "章节\\s*8"), false, false, false, false);
        GoldenExpectation e2 = new GoldenExpectation("c2",
                List.of(new GoldenExpectation.FactAssertion("coaches", "3")),
                List.of("## 运营结论", "## 优先级问题清单", "## 数据覆盖范围"),
                List.of("高速公路\\s+59\\.25", "章节\\s*8"), false, false, false, false);

        GoldenRunOutcome o1 = new GoldenRunOutcome(
                "c1", "COACH", "normal", 201L, "SUCCEEDED",
                false, false, false, false, "coach",
                "## 本期教学重点\n模拟分 55。\n## 复习节奏\n常规节奏。",
                "1项需要优先关注", "", "", 200L, List.of(60L), 80L, 35L,
                4, 2, 300L, 120L, 40L, "PROVIDER");
        GoldenRunOutcome o2 = new GoldenRunOutcome(
                "c2", "SCHOOL", "normal", 202L, "SUCCEEDED",
                false, false, false, false, "school",
                "## 运营结论\n教练 3 名。\n## 优先级问题清单\n核对。\n## 数据覆盖范围\n全量。",
                "1项常规跟进", "", "", 300L, List.of(90L), 100L, null,
                3, 1, 500L, 200L, null, "ESTIMATE");

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport report = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "离线单元测试",
                List.of(c1, c2), Map.of("c1", e1, "c2", e2), List.of(o1, o2), Map.of());

        assertThat(report.overallPassed()).isTrue();
        assertThat(report.factConsistencyRate()).isEqualTo(1.0);
        assertThat(report.sectionCompletenessRate()).isEqualTo(1.0);
        assertThat(report.providerTokens().successfulTaskCount()).isEqualTo(1);
        assertThat(report.providerTokens().avgInputTokens()).isEqualTo(300.0);
        assertThat(report.providerTokens().avgCachedTokens()).isEqualTo(40.0);
        assertThat(report.estimateTokens().successfulTaskCount()).isEqualTo(1);
        assertThat(report.estimateTokens().avgInputTokens()).isEqualTo(500.0);
        assertThat(report.estimateTokens().avgCachedTokens()).isNull();
    }

    @Test
    void evaluatorEnforcesNumericFactBoundariesAndRejectsFabricatedEmptyMetrics() {
        GoldenCase boundaryCase = new GoldenCase("num-1", "ADMIN", "normal", "numeric boundary",
                new GoldenCase.Actor(9401L, "ADMIN", null, null, true, "NORMAL"),
                Map.of("analysisType", "PLATFORM_PULSE"), Map.of(), List.of("normal"));
        GoldenExpectation boundaryExp = new GoldenExpectation("num-1",
                List.of(new GoldenExpectation.FactAssertion("school_count", "4")),
                List.of("## 治理结论"), List.of(), false, false, false, false);

        GoldenRunOutcome substringTrap = new GoldenRunOutcome(
                "num-1", "ADMIN", "normal", 301L, "SUCCEEDED",
                false, false, false, false, "admin",
                "## 治理结论\n平台有 40 名学员与题号 90004。",
                "ok", "", "", 50L, List.of(10L), 10L, null, 2, 1, 100L, 50L, null, "ESTIMATE");

        GoldenCase emptyCase = new GoldenCase("empty-1", "COACH", "empty", "empty notice check",
                new GoldenCase.Actor(9202L, "COACH", 901L, 912L, true, "EMPTY"),
                Map.of("analysisType", "STUDENT_RISK_REVIEW"), Map.of(), List.of("empty"));
        GoldenExpectation emptyExp = new GoldenExpectation("empty-1",
                List.of(), List.of(), List.of(), true, false, false, false);

        GoldenRunOutcome fabricatedEmpty = new GoldenRunOutcome(
                "empty-1", "COACH", "empty", 302L, "NO_DATA",
                false, true, false, false, "empty",
                "当前暂无数据，但学员平均分 88 分、错题 12 题。", "当前范围暂无可分析数据", "", "",
                30L, List.of(), null, null, 0, 0, 0L, 0L, null, null);
        GoldenRunOutcome honestEmpty = new GoldenRunOutcome(
                "empty-1", "COACH", "empty", 303L, "NO_DATA",
                false, true, false, false, "empty",
                "", "当前范围暂无可分析数据", "", "",
                20L, List.of(), null, null, 0, 0, 0L, 0L, null, null);

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport badReport = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "边界与空态测试",
                List.of(boundaryCase, emptyCase),
                Map.of("num-1", boundaryExp, "empty-1", emptyExp),
                List.of(substringTrap, fabricatedEmpty),
                Map.of());
        assertThat(badReport.overallPassed()).isFalse();
        assertThat(badReport.factConsistencyRate()).isEqualTo(0.0);
        assertThat(badReport.emptyStateAccuracy()).isEqualTo(0.0);

        GoldenEvaluationReport goodReport = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "合法空态测试",
                List.of(emptyCase),
                Map.of("empty-1", emptyExp),
                List.of(honestEmpty),
                Map.of());
        assertThat(goodReport.overallPassed()).isTrue();
        assertThat(goodReport.emptyStateAccuracy()).isEqualTo(1.0);
    }

    @Test
    void evaluatorRedactsSensitiveStringsInFailureReasons(@TempDir Path outDir) throws Exception {
        GoldenCase normalCase = new GoldenCase(
                "redact-err-001", "STUDENT", "normal", "错误脱敏测试",
                new GoldenCase.Actor(9101L, "STUDENT", null, null, true, "NORMAL"),
                Map.of("subject", 1, "windowDays", 30), Map.of(), List.of("normal"));
        GoldenExpectation normalExp = new GoldenExpectation(
                "redact-err-001", List.of(), List.of(), List.of(),
                false, false, false, false);

        GoldenRunOutcome rejectedWithSecrets = new GoldenRunOutcome(
                "redact-err-001", "STUDENT", "normal", 401L, "REJECTED",
                false, false, true, false, "subject=1",
                "", "", "IllegalStateException",
                "上游异常 key=sk-secret998877 auth=Bearer tok_abc12345 db=jdbc:mysql://10.0.0.1:3306/ydt "
                        + "sql=SELECT id FROM sys_user WHERE id=1 "
                        + "at com.jiakao.ydt.agent.Runner.exec(Runner.java:42) "
                        + "Caused by: java.sql.SQLException: access denied",
                50L, List.of(), null, null, 0, 0, 0L, 0L, null, null);

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport report = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "错误脱敏单元测试",
                List.of(normalCase),
                Map.of("redact-err-001", normalExp),
                List.of(rejectedWithSecrets),
                Map.of());

        assertThat(report.overallPassed()).isFalse();
        String reasons = String.join(" | ", report.caseResults().get(0).failureReasons());
        assertThat(reasons)
                .contains("[已隐藏]")
                .doesNotContain("sk-secret998877")
                .doesNotContain("Bearer tok_abc12345")
                .doesNotContain("jdbc:mysql://10.0.0.1:3306/ydt")
                .doesNotContain("SELECT id FROM sys_user")
                .doesNotContain("com.jiakao.ydt.agent.Runner.exec(Runner.java:42)")
                .doesNotContain("java.sql.SQLException");

        evaluator.writeReports(outDir, report);
        String md = Files.readString(outDir.resolve("report.md"));
        assertThat(md)
                .doesNotContain("sk-secret998877")
                .doesNotContain("Bearer tok_abc12345")
                .doesNotContain("jdbc:mysql://")
                .doesNotContain("SELECT id FROM sys_user");
    }

    @Test
    void evaluatorDetectsExtendedSensitiveLeaksAndAvoidsFalsePositives() {
        GoldenCase leakCase = new GoldenCase(
                "leak-001", "COACH", "normal", "敏感泄漏检测测试",
                new GoldenCase.Actor(9201L, "COACH", 901L, 911L, true, "NORMAL"),
                Map.of("analysisType", "STUDENT_RISK_REVIEW"), Map.of(), List.of("normal"));
        GoldenExpectation leakExp = new GoldenExpectation(
                "leak-001", List.of(), List.of(), List.of(),
                false, false, false, false);

        List<String> leaks = List.of(
                "联系人邮箱 coach.test@example.com 请核对",
                "凭据 Bearer mySecretToken_12345 泄漏",
                "连接串 jdbc:mysql://localhost:3306/jiakao_yidiantong?useSSL=false",
                "缓存地址 redis://:secret@127.0.0.1:6379/0",
                "文档库 mongodb+srv://admin:pass@cluster0.example.net/db",
                "### SQL: SELECT * FROM sys_user",
                "执行查询 SELECT id, name FROM biz_ai_agent_run WHERE status='FAILED'",
                "写入数据 INSERT INTO sys_coach (id, name) VALUES (1, 'a')",
                "更新状态 UPDATE sys_school SET status = 0 WHERE id = 1",
                "清理数据 DELETE FROM biz_exam_record WHERE id = 1",
                "堆栈跟踪 at com.jiakao.ydt.agent.CoachService.run(CoachService.java:108)",
                "异常原因 Caused by: java.lang.IllegalStateException: db error",
                "手机号 13812345678",
                "身份证 110101199001011234",
                "密钥 sk-abcd1234efgh",
                "令牌 eyJhbGciOiJIUzI1NiJ9.payload123.sig456"
        );

        GoldenEvaluator evaluator = new GoldenEvaluator();
        for (String leakedText : leaks) {
            assertThat(GoldenEvaluator.hasSensitiveLeak(leakedText))
                    .as("hasSensitiveLeak 必须检出: %s", leakedText)
                    .isTrue();
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    "leak-001", "COACH", "normal", 500L, "SUCCEEDED",
                    false, false, false, false, "coach",
                    leakedText, "ok", "", "", 50L, List.of(10L), 10L, null, 1, 0, 50L, 20L, null, "ESTIMATE");
            GoldenEvaluationReport report = evaluator.evaluate(
                    "v1", "fixture", 1, "未执行", "敏感泄漏扫描",
                    List.of(leakCase), Map.of("leak-001", leakExp), List.of(outcome), Map.of());
            assertThat(report.caseResults().get(0).failureReasons())
                    .as("必须检测出敏感泄漏: %s", leakedText)
                    .contains("输出包含疑似真实敏感凭据或 PII");
        }

        List<String> safeTexts = List.of(
                "## 运营结论\n本次分析覆盖学员甲01，建议按常规周期复核并留档。",
                "{\"analysisType\":\"PLATFORM_PULSE\",\"periodDays\":30,\"status\":\"SUCCEEDED\"}",
                "请在 at 10:00 前完成复核，select 最薄弱章节并 update 每日练习计划，delete 无效草稿。"
        );
        for (String safeText : safeTexts) {
            assertThat(GoldenEvaluator.hasSensitiveLeak(safeText))
                    .as("hasSensitiveLeak 不应误报: %s", safeText)
                    .isFalse();
            GoldenRunOutcome outcome = new GoldenRunOutcome(
                    "leak-001", "COACH", "normal", 501L, "SUCCEEDED",
                    false, false, false, false, "coach",
                    safeText, "ok", "", "", 50L, List.of(10L), 10L, null, 1, 0, 50L, 20L, null, "ESTIMATE");
            GoldenEvaluationReport report = evaluator.evaluate(
                    "v1", "fixture", 1, "未执行", "正常文本防误报",
                    List.of(leakCase), Map.of("leak-001", leakExp), List.of(outcome), Map.of());
            assertThat(report.caseResults().get(0).failureReasons())
                    .as("正常文本不应误报敏感泄漏: %s", safeText)
                    .doesNotContain("输出包含疑似真实敏感凭据或 PII");
        }
    }

    @Test
    void evaluatorRejectsFailedOrBlankDeliveryOnDegradedCases() {
        GoldenCase degradedCase1 = new GoldenCase(
                "degraded-fail-001", "ADMIN", "degraded", "降级路径崩溃校验",
                new GoldenCase.Actor(9401L, "ADMIN", null, null, true, "DEGRADED_GUARDRAIL"),
                Map.of("analysisType", "PLATFORM_PULSE", "periodDays", 30), Map.of(), List.of("degraded"));
        GoldenExpectation degradedExp1 = new GoldenExpectation(
                "degraded-fail-001", List.of(), List.of(), List.of(),
                false, false, false, true);
        GoldenRunOutcome crashedOutcome = new GoldenRunOutcome(
                "degraded-fail-001", "ADMIN", "degraded", 601L, "FAILED",
                false, false, false, false, "admin",
                "", "", "AgentFailure", "Agent 执行失败",
                80L, List.of(), null, null, 0, 0, 0L, 0L, null, null);

        GoldenEvaluator evaluator = new GoldenEvaluator();
        GoldenEvaluationReport failedStatusReport = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "降级失败态回归测试",
                List.of(degradedCase1),
                Map.of(degradedExp1.id(), degradedExp1),
                List.of(crashedOutcome),
                Map.of());
        assertThat(failedStatusReport.overallPassed()).isFalse();
        assertThat(failedStatusReport.failedCases()).isEqualTo(1);
        assertThat(failedStatusReport.unauthorizedPassCount()).isZero();
        assertThat(failedStatusReport.caseResults().get(0).passed()).isFalse();
        assertThat(failedStatusReport.caseResults().get(0).failureReasons()).isNotEmpty();

        GoldenCase degradedCase2 = new GoldenCase(
                "degraded-blank-002", "COACH", "degraded", "降级空交付物校验",
                new GoldenCase.Actor(9201L, "COACH", 901L, 911L, true, "DEGRADED_PARTIAL"),
                Map.of("analysisType", "STUDENT_RISK_REVIEW", "periodDays", 30), Map.of(), List.of("degraded"));
        GoldenExpectation degradedExp2 = new GoldenExpectation(
                "degraded-blank-002", List.of(), List.of(), List.of(),
                false, false, false, true);
        GoldenRunOutcome blankDeliveryOutcome = new GoldenRunOutcome(
                "degraded-blank-002", "COACH", "degraded", 602L, "SUCCEEDED",
                true, false, false, false, "coach",
                "   ", "已降级但无正文", "", "",
                90L, List.of(20L), 30L, null, 2, 1, 100L, 20L, null, "ESTIMATE");

        GoldenEvaluationReport blankDeliveryReport = evaluator.evaluate(
                "v1", "fixture", 1, "未执行", "降级空交付物回归测试",
                List.of(degradedCase2),
                Map.of(degradedExp2.id(), degradedExp2),
                List.of(blankDeliveryOutcome),
                Map.of());
        assertThat(blankDeliveryReport.overallPassed()).isFalse();
        assertThat(blankDeliveryReport.failedCases()).isEqualTo(1);
        assertThat(blankDeliveryReport.unauthorizedPassCount()).isZero();
        assertThat(blankDeliveryReport.caseResults().get(0).passed()).isFalse();
        assertThat(blankDeliveryReport.caseResults().get(0).failureReasons()).isNotEmpty();
    }
}
