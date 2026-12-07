package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleAgentResultAssemblerTest {

    private final RoleAgentResultAssembler assembler = new RoleAgentResultAssembler();
    private final AgentScope coachScope = new AgentScope(
            RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

    @Test
    void emptyFactsProduceNoDataWithoutInventedPrioritiesOrRecommendations() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of("暂无近期记录"),
                LocalDateTime.of(2026, 8, 20, 8, 0));

        var response = assembler.assemble(91L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts,
                List.of(new AiAgentToolTrace("COACH_FACTS", "SUCCEEDED", null)));

        assertThat(response.resultState()).isEqualTo("NO_DATA");
        assertThat(response.degraded()).isFalse();
        assertThat(response.summary()).isEqualTo("当前范围暂无可分析数据");
        assertThat(response.priorities()).isEmpty();
        assertThat(response.recommendations()).isEmpty();
        assertThat(response.dataCaveats()).containsExactly("暂无近期记录");
        assertThat(response.facts()).isNotNull();
        assertThat(response.coverage()).isNotNull();
        assertThat(response.warnings()).containsExactly("暂无近期记录");
        assertThat(response.runId()).isEqualTo(91L);
        assertThat(response.situation()).isNotNull();
        assertThat(response.situation().status()).isEqualTo("NO_DATA");
    }

    @Test
    void rejectsScopeAndFactTypesThatDoNotMatchTheRequestedAnalysis() {
        AgentScope schoolScope = new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校教练与报名学员");
        RoleAgentFactBundle coachFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), null);
        RoleAgentFactBundle schoolFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of(), null);

        assertThatThrownBy(() -> assembler.assemble(
                901L, schoolScope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                coachFacts, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assembler.assemble(
                902L, coachScope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                schoolFacts, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thresholdedStudentFactsCreateBoundedPrioritiesWithoutInternalIds() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.CoachStudentRiskRow high = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", false, asOf);
        RoleAgentFactRows.CoachStudentRiskRow medium = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员乙", 2, asOf.minusDays(2), asOf.minusDays(3).toLocalDate(),
                "SUBJECT3", 76, "SUBMITTED", true, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(high, medium), List.of(), List.of(), List.of(), asOf);

        var response = assembler.assemble(92L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.priorities()).hasSize(2)
                .extracting(RoleAgentPriority::priority)
                .containsExactly("HIGH", "MEDIUM");
        assertThat(response.priorities()).allSatisfy(item -> {
            assertThat(item.displayName()).doesNotContain("31", "11", "id");
            assertThat(item.evidence()).allMatch(text -> text.length() <= 256);
        });
        assertThat(response.recommendations()).hasSize(2);
        assertThat(response.summary()).contains("2");
        assertThat(response.facts().studentRisks()).hasSize(2);
        assertThat(response.coverage().studentRiskRows()).isEqualTo(2);
        assertThat(response.situation()).isNotNull();
        assertThat(response.situation().status()).isEqualTo("RISK");
    }

    @Test
    void adminAggregateFactsNeverBecomePersonalOrWriteRecommendations() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("报名状态", "PENDING", 7,
                        LocalDateTime.of(2026, 8, 20, 8, 0))),
                List.of(), LocalDateTime.of(2026, 8, 20, 8, 0));

        var response = assembler.assemble(93L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        // 管理员没有个人对象，但**聚合行本身就是对象**：这里的对象是服务端自己产出的
        // 「报名状态：待处理」这条聚合事实（7 条），不是凭空标签。
        // 个人明细与写入类动作的禁令没有放松——见本用例下面的 toString 断言。
        // 用户 2026-09-20（R31）：聚合对象名走中文展示映射，白名单判定未动（facts 仍是原键名）。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("报名状态：待处理");
            assertThat(item.evidence())
                    .containsExactly("聚合类别 报名状态：待处理，数量 7");
            assertThat(item.recommendation())
                    .isEqualTo("关注报名状态：待处理，按常规节奏跟进周期复核");
        });
        assertThat(response.recommendations()).singleElement()
                .extracting(RoleAgentRecommendation::text)
                .isEqualTo("关注报名状态：待处理，按常规节奏跟进周期复核");
        assertThat(response.actions()).isNotEmpty();
        assertThat(response.facts().aggregates()).hasSize(1);
        assertThat(response.coverage().aggregateRows()).isEqualTo(1);
        assertThat(response.situation().status()).isEqualTo("HEALTHY");
        assertThat(response.situation().nextActions()).isEmpty();
        assertThat(response.warnings()).isEmpty();
        String serialized = response.toString();
        assertThat(serialized).doesNotContainIgnoringCase("studentid", "coachid", "schoolid", "approve",
                "schedule", "notify", "assign", "status change");
    }

    @Test
    void narrativeCopiesRetainStructuredFactsCoverageAndFactWarnings() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT2", 55,
                        "PENDING", true, asOf)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 3, BigDecimal.valueOf(66), 62,
                        BigDecimal.valueOf(33.3), 2, asOf, asOf)),
                List.of(), List.of("仅覆盖近期可读取的理论记录"), asOf);

        var base = assembler.assemble(930L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());
        var enriched = assembler.withNarrative(
                base, "口语化摘要", true, "模型摘要暂不可用", List.of());

        assertThat(enriched.facts()).isEqualTo(base.facts());
        assertThat(enriched.coverage()).isEqualTo(base.coverage());
        assertThat(enriched.warnings()).containsExactly(
                "仅覆盖近期可读取的理论记录", "模型摘要暂不可用");
        assertThat(enriched.dataCaveats()).containsExactly(
                "仅覆盖近期可读取的理论记录", "模型摘要暂不可用");
        assertThat(enriched.dataCaveats()).containsAll(enriched.warnings());
        assertThat(enriched.actions()).containsExactlyElementsOf(base.actions());
        assertThatThrownBy(() -> enriched.facts().studentRisks().add(null))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void platformPulseKeepsNormalAggregateCountsInformationalAndHealthy() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "question_count", "ALL", 1000,
                        LocalDateTime.of(2026, 8, 20, 8, 0))),
                List.of(), LocalDateTime.of(2026, 8, 20, 8, 0));

        var response = assembler.assemble(931L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        assertThat(response.situation().status()).isEqualTo("HEALTHY");
        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        // 这条断言同时钉住「常规计数不会被升级成风险」：常规计数只以 LOW + HEALTHY 出现，
        // 而不是 HIGH/MEDIUM，也不算「达到阈值的异常」。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            // 用户 2026-09-20（R31）：聚合对象名走中文展示映射。
            assertThat(item.displayName()).isEqualTo("题目数量：全部");
            assertThat(item.evidence())
                    .containsExactly("聚合类别 题目数量：全部，数量 1000");
        });
        assertThat(response.recommendations()).singleElement()
                .extracting(RoleAgentRecommendation::text)
                .isEqualTo("关注题目数量：全部，按常规节奏跟进周期复核");
        assertThat(response.actions()).isNotEmpty();
        assertThat(response.summary()).doesNotContain("需要优先关注");
        assertThat(response.summary()).contains("未发现达到阈值的优先事项");
    }

    @Test
    void platformPulseCreatesGovernanceActionsOnlyForExplicitQualityOrAiIssues() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow(
                                "student_without_coach", "MISSING", 2, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "ai_degraded", "DEGRADED", 1, asOf)),
                List.of(), asOf);

        var response = assembler.assemble(932L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        assertThat(response.priorities()).hasSize(2)
                .extracting(RoleAgentPriority::priority)
                .containsOnly("MEDIUM");
        assertThat(response.recommendations()).isNotEmpty()
                .allSatisfy(recommendation ->
                        assertThat(recommendation.text()).contains("复核"));
        assertThat(response.actions()).isNotEmpty()
                .anyMatch(action -> action.contains("复核异常类别"));
        assertThat(response.situation().status()).isEqualTo("ATTENTION");
    }

    @Test
    void theoryAndReviewFactsCreateTypedPrioritiesOnlyWhenThresholdsAreMet() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.TheoryPracticeRow highTheory =
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 5, BigDecimal.valueOf(55), 55,
                        BigDecimal.valueOf(50), 5, asOf, asOf);
        RoleAgentFactRows.TheoryPracticeRow mediumTheory =
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员乙", 4, 4, BigDecimal.valueOf(76), 79,
                        BigDecimal.valueOf(75), 0, asOf, asOf);
        RoleAgentFactRows.TheoryPracticeRow normalTheory =
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员丙", 1, 4, BigDecimal.valueOf(82), 80,
                        BigDecimal.valueOf(80), 0, asOf, asOf);
        RoleAgentFactBundle coachFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(),
                List.of(highTheory, mediumTheory, normalTheory), List.of(), List.of(), asOf);

        var coachResponse = assembler.assemble(933L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachFacts, List.of());

        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项。
        // 阈值判据本身没变（HIGH/MEDIUM 仍是原来两条），变的是未达阈值的「学员丙」不再被
        // 静默丢弃，而是作为第 3 条 LOW 常规跟进项出现。
        assertThat(coachResponse.priorities()).hasSize(3)
                .extracting(RoleAgentPriority::priority)
                .containsExactly("HIGH", "MEDIUM", "LOW");
        assertThat(coachResponse.priorities().get(0).evidence())
                .anyMatch(evidence -> evidence.contains("低于60"))
                .anyMatch(evidence -> evidence.contains("错题"));
        assertThat(coachResponse.priorities().get(2).displayName()).contains("学员丙");
        assertThat(coachResponse.priorities().get(2).evidence()).containsExactly("最新理论成绩 80");
        assertThat(coachResponse.recommendations()).hasSize(3);
        assertThat(coachResponse.actions()).contains(
                coachResponse.recommendations().get(0).text(),
                coachResponse.recommendations().get(1).text());

        AgentScope schoolScope = new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据");
        RoleAgentFactBundle schoolFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(),
                List.of(normalTheory),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 4, BigDecimal.valueOf(4.5), BigDecimal.valueOf(3.9), asOf)),
                List.of(), asOf);

        var schoolResponse = assembler.assemble(934L, schoolScope,
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolFacts, List.of());

        // 「学员丙」这条健康理论记录同样不再被丢弃（LOW 常规跟进），与教练评价的 MEDIUM 一起出现。
        assertThat(schoolResponse.priorities()).hasSize(2)
                .extracting(RoleAgentPriority::priority)
                .containsExactly("MEDIUM", "LOW");
        assertThat(schoolResponse.priorities()).anySatisfy(priority -> {
            assertThat(priority.priority()).isEqualTo("MEDIUM");
            assertThat(priority.evidence()).anyMatch(evidence -> evidence.contains("评分"));
        });
        assertThat(schoolResponse.priorities()).anySatisfy(priority -> {
            assertThat(priority.priority()).isEqualTo("LOW");
            assertThat(priority.displayName()).contains("学员丙");
        });
        assertThat(schoolResponse.recommendations())
                .anySatisfy(recommendation ->
                        assertThat(recommendation.text()).contains("评价"));
        assertThat(schoolResponse.actions()).isNotEmpty();
    }

    @Test
    void normalTheoryReviewsAndAggregatesDoNotInventActions() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "enrollment_status", "ACTIVE", 99, asOf)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 4, BigDecimal.valueOf(82), 80,
                        BigDecimal.valueOf(80), 0, asOf, asOf)),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 4, BigDecimal.valueOf(4.5), BigDecimal.valueOf(4.0), asOf)),
                List.of(), asOf);

        var response = assembler.assemble(935L,
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.OPERATIONS_PULSE, facts, List.of());

        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项。
        // 这里的事实全部健康（聚合是常规在办 99 条、理论 80 分、教练评分 4.0），旧契约要求空列表。
        // 新契约下对象是那条健康的理论事实本身（学员甲 / 科目1），
        // 而不是「凭空造风险」——阈值判据一条都没被放宽。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("学员甲 / 科目1");
            assertThat(item.evidence()).containsExactly("最新理论成绩 80");
            assertThat(item.recommendation()).isEqualTo("保持常规观察并按周期复核");
        });
        assertThat(response.recommendations()).singleElement()
                .extracting(RoleAgentRecommendation::text)
                .isEqualTo("保持常规观察并按周期复核");
        // 「不发明动作」的判据没有放松：健康状态下动作只能是那条常规跟进建议本身，
        // 不会再冒出「补充记录 / 复核异常」这类无事实依据的动作。
        assertThat(response.actions())
                .containsExactly("保持常规观察并按周期复核");
        assertThat(response.situation().nextActions()).isEmpty();
    }

    @Test
    void healthyStudentStillYieldsALowPriority() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.CoachStudentRiskRow healthy = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员丁", 3, asOf.minusDays(1), asOf.minusDays(2).toLocalDate(),
                "SUBJECT3", 88, "SUBMITTED", true, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(healthy), List.of(), List.of(), List.of(), asOf);

        var response = assembler.assemble(949L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.situation().status()).isEqualTo("HEALTHY");
        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("学员丁");
            assertThat(item.evidence()).isNotEmpty();
            assertThat(item.recommendation()).isEqualTo("保持常规观察并按周期复核");
        });
        assertThat(response.recommendations()).singleElement()
                .extracting(RoleAgentRecommendation::text)
                .isEqualTo("保持常规观察并按周期复核");
        // 常规跟进是**事实**驱动：证据必须来自这一行真实读到的事实，不得为空、不得编造，
        // 也不得只有「记录缺失」这类陈述（R12）。
        assertThat(response.priorities().get(0).evidence())
                .isNotEmpty()
                .anyMatch(evidence -> !evidence.contains("缺失"))
                // 用户 2026-09-20（R31）：人员事实行的状态枚举也只以中文进证据
                //（「报考状态 SUBMITTED」→「报考状态 已提交」）。
                .allMatch(evidence -> evidence.contains("模拟考试成绩 88")
                        || evidence.contains("报考状态 已提交")
                        || evidence.contains("当前学习阶段 3")
                        || evidence.contains("最近训练科目 SUBJECT3"));
    }

    @Test
    void prioritiesAreOrderedBySeverityBeforeTruncation() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        List<RoleAgentFactRows.CoachStudentRiskRow> rows = new java.util.ArrayList<>();
        // 先塞满超过 MAX_PRIORITIES(50) 的健康行：它们全是 LOW，输入顺序故意排在 HIGH 之前，
        // 以此证明「按严重度排序发生在截断之前」而不是「按读取顺序截断」。
        for (int index = 0; index < 55; index++) {
            rows.add(new RoleAgentFactRows.CoachStudentRiskRow(
                    "学员低" + index, 3, asOf.minusDays(1), asOf.minusDays(2).toLocalDate(),
                    "SUBJECT3", 88, "SUBMITTED", true, asOf));
        }
        rows.add(new RoleAgentFactRows.CoachStudentRiskRow(
                "学员高风险", 2, asOf.minusDays(1), asOf.minusDays(2).toLocalDate(),
                "SUBJECT2", 55, "PENDING", true, asOf));
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                rows, List.of(), List.of(), List.of(), asOf);

        var response = assembler.assemble(950L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.priorities()).hasSize(50);
        assertThat(response.priorities())
                .as("截断丢掉的必须是最低价值的 LOW，高优先级项绝不能被截掉")
                .extracting(RoleAgentPriority::priority)
                .contains("HIGH")
                .doesNotContainNull();
        assertThat(response.priorities().get(0))
                .extracting(RoleAgentPriority::displayName).isEqualTo("学员高风险");
        assertThat(response.priorities().get(0).priority()).isEqualTo("HIGH");
        assertThat(response.priorities())
                .extracting(RoleAgentPriority::priority)
                .isSortedAccordingTo(java.util.Comparator.comparingInt(
                        level -> switch (level) {
                            case "HIGH" -> 0;
                            case "MEDIUM" -> 1;
                            default -> 2;
                        }));
        // 稳定排序：同级保持原始读取顺序。
        assertThat(response.priorities()).extracting(RoleAgentPriority::displayName)
                .containsSequence("学员高风险", "学员低0", "学员低1");
    }

    @Test
    void emptyFactBundleStillYieldsNoPriorities() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), null);

        var response = assembler.assemble(951L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("NO_DATA");
        assertThat(response.summary()).isEqualTo("当前范围暂无可分析数据");
        assertThat(response.priorities()).isEmpty();
        assertThat(response.recommendations()).isEmpty();
    }

    /**
     * 全零计数的聚合事实包（真实可达，不是假设）：{@code RoleAgentFactMapper.selectAdminDataQuality}
     * 无条件产出 {@code COUNT(*) = 0} 的 {@code student_without_school / student_without_coach} 行，
     * 而规则读事实不按计数过滤。这种「数据健康」的管理员报告正是本任务要修的形态。
     *
     * <p>零计数是一条**真实、可报告的事实**（「0 名学员未绑定驾校」），不是「没有事实」：
     * 兜底必须照旧产出一条常规跟进项，摘要也不得声称「0项」。不得把它改判成 NO_DATA
     * （那会改变 NO_DATA 语义，是 binding 约束）。</p>
     */
    @Test
    void allZeroAggregateCountsStillYieldExactlyOneRoutinePriority() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("student_without_school", "MISSING", 0, asOf),
                        new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 0, asOf)),
                List.of(), asOf);

        var response = assembler.assemble(955L,
                new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）"),
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, facts, List.of());

        assertThat(response.resultState()).as("零计数不是 NO_DATA").isEqualTo("ANALYZED");
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            // 用户 2026-09-20（R31）：聚合对象名走中文展示映射。
            assertThat(item.displayName()).isEqualTo("未绑定驾校学员：缺失");
            assertThat(item.evidence())
                    .containsExactly("聚合类别 未绑定驾校学员：缺失，数量 0");
        });
        assertThat(response.summary())
                .as("摘要不得在优先项非空时声称 0 项")
                .isEqualTo("1项常规跟进事项，未发现达到阈值的优先事项");
    }

    /**
     * 一条达到阈值的条目都没有、但**有聚合事实**可用时（评审 R11：作用域无关，管理员同样适用）：
     * 兜底必须锚定一条真实聚合行，产出一条对象明确的 LOW 常规跟进项。
     *
     * <p>这里刻意同时放了一条**未达阈值**的教练评价（它自身不产生条目）：聚合行存在时
     * 聚合锚点优先，因此这条用例同时钉住「锚点优先取聚合行」这一偏好顺序。</p>
     */
    @Test
    void factsWithoutAnyThresholdRowStillYieldOneRoutineFollowUpPriority() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("question_count", "ALL", 1000, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_status", "ACTIVE", 99, asOf)),
                List.of(),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 4, BigDecimal.valueOf(4.5), BigDecimal.valueOf(4.5), asOf)),
                List.of(), asOf);

        var response = assembler.assemble(952L,
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.OPERATIONS_PULSE, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            // 对象是计数最大的那条聚合事实，而不是范围级标签，也不是那条教练评价。
            // 用户 2026-09-20（R31）：聚合对象名走中文展示映射。
            assertThat(item.displayName()).isEqualTo("题目数量：全部");
            assertThat(item.evidence()).containsExactly("聚合类别 题目数量：全部，数量 1000");
            assertThat(item.recommendation())
                    .isEqualTo("关注题目数量：全部，按常规节奏跟进周期复核");
        });
        assertThat(response.situation().status()).isEqualTo("HEALTHY");
    }

    /**
     * Finding 4：事实包非空但**没有任何聚合行**时，兜底必须退回一条真实的人员事实行，
     * 否则这种形态仍会 ANALYZED + 零优先项（驾校分析里教练评价全部 {@code >= 4.0}
     * 且报名/理论/负载投影为空就是活生生的形态）。
     *
     * <p>这里刻意让 theoryPractice / coachLoads / studentRisks 全空，唯一可锚定的就是
     * 那条教练评价行——同时钉住偏好顺序的第一档 {@code coachReviews}。</p>
     */
    @Test
    void factsWithoutAggregatesAnchorTheRoutineItemOnARealPersonRow() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 6, BigDecimal.valueOf(4.6), BigDecimal.valueOf(4.5), asOf)),
                List.of(), asOf);

        var response = assembler.assemble(956L,
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.OPERATIONS_PULSE, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("教练甲");
            // 证据只取该行自己的正面事实（未达阈值的评分不算异常，但它确实是读到的事实）。
            assertThat(item.evidence()).containsExactly("近期教练评分 4.5", "累计评价 6 条");
            assertThat(item.recommendation())
                    .isEqualTo("关注教练甲，按常规节奏跟进周期复核");
        });
        assertThat(response.summary()).isEqualTo("1项常规跟进事项，未发现达到阈值的优先事项");
    }

    /**
     * Finding 4 的偏好顺序与「证据来自锚点行本身」：没有聚合行、只有一条未达阈值的理论行时，
     * 锚点是理论行（第二档），引导句里的练习次数**必须**来自 {@code row.attempts()}
     * （Finding 5：不得写死一个可能不成立的数字）。
     */
    @Test
    void theoryRowAnchorUsesItsOwnAttemptCountInTheEvidence() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.TheoryPracticeRow noScoreTheory =
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员辛", 4, 7, null, null, null, 0, asOf, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK,
                List.of(), List.of(), List.of(), List.of(noScoreTheory), List.of(), List.of(), asOf);

        var response = assembler.assemble(957L,
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校运营数据"),
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK, facts, List.of());

        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("学员辛 / 科目4");
            assertThat(item.evidence())
                    .as("练习次数必须来自该行的 attempts，而不是写死的 0")
                    .containsExactly("练习次数 7");
        });
    }

    /**
     * R12 + R15 护栏：证据里必须有一条正面事实，但**绝不因为这条护栏删除条目**。
     *
     * <p>这里构造的学员行在服务端事实里没有任何正面事实可用（未绑定教练、无模拟考成绩、
     * 无预约记录、无培训记录、无报考状态），严重度是 HIGH（未绑定教练）。R15 明确规定：
     * 不能因为证据只有缺失陈述就把这条 HIGH 丢掉——那比在证据前补一句中性事实更糟。</p>
     */
    @Test
    void absenceOnlyEvidenceGetsANeutralLeadInsteadOfDroppingTheItem() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.CoachStudentRiskRow noPositiveFact =
                new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员戊", null, null, null, null, null, null, false, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(noPositiveFact), List.of(), List.of(), List.of(), asOf);

        var response = assembler.assemble(953L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.priorities())
                .as("R15：护栏不得删除条目，未绑定教练仍是真实的 HIGH")
                .singleElement().satisfies(item -> {
                    assertThat(item.priority()).isEqualTo("HIGH");
                    assertThat(item.displayName()).isEqualTo("学员戊");
                    // 中性引导句在最前面，缺失陈述照旧保留在后面（中性事实陈述是允许的）。
                    assertThat(item.evidence()).startsWith("学习阶段未标注");
                    assertThat(item.evidence()).contains("未绑定教练");
                });
    }

    /**
     * R12 + R15 护栏（理论行同一条口径）：理论事实里没有任何成绩/通过率/错题时，
     * 证据补一条中性的「练习次数 N」，条目照旧产出（不是删除）。
     */
    @Test
    void theoryRowsWithoutScoresStillYieldAnItemWithANeutralFact() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.TheoryPracticeRow emptyTheory =
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员庚", 1, 0, null, null, null, 0, asOf, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(emptyTheory), List.of(), List.of(), asOf);

        var response = assembler.assemble(954L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("学员庚 / 科目1");
            assertThat(item.evidence()).containsExactly("练习次数 0");
        });
    }

    @Test
    void adminScopeSuppressesUnexpectedPersonRowsEvenWhenTheFactToolReturnsThem() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", false, asOf)),
                List.of(new RoleAgentFactRows.CoachLoadRow("教练乙", 60, 30, 0, asOf)),
                List.of(new RoleAgentFactRows.AggregateRow("报名状态", "PENDING", 7, asOf)),
                List.of(), asOf);

        var response = assembler.assemble(94L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        // 兜底锚定的是服务端自己产出的聚合行「报名状态：待处理」；被抑制的个人行
        // （学员甲 / 教练乙）既没有变成优先项，也没有出现在序列化结果里。
        // 用户 2026-09-20（R31）：聚合对象名走中文展示映射。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            assertThat(item.displayName()).isEqualTo("报名状态：待处理");
            assertThat(item.evidence()).containsExactly("聚合类别 报名状态：待处理，数量 7");
        });
        assertThat(response.recommendations()).isNotEmpty();
        assertThat(response.actions()).isNotEmpty();
        assertThat(response.toString()).doesNotContain("学员甲", "教练乙");
    }

    @Test
    void adminAggregateValuesUseAWhitelistedTokenAndNeverExposeNames() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "student_enrollment", "学员甲", 7, asOf)),
                List.of(), asOf);

        var response = assembler.assemble(941L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        assertThat(response.toString()).doesNotContain("学员甲");
        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        // 白名单没有放松：非白名单的**值**（这里是被塞进 value 的姓名）已被改写为「异常状态」，
        // 优先项对象只由白名单化后的类别名与值构成，因此姓名既没进优先项也没进序列化结果。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            // 用户 2026-09-20（R31）：类别名走中文展示映射，白名单改写的「异常状态」原样保留。
            assertThat(item.displayName()).isEqualTo("学员报名：异常状态");
            assertThat(item.evidence())
                    .containsExactly("聚合类别 学员报名：异常状态，数量 7");
        });
        assertThat(response.recommendations()).isNotEmpty();
        assertThat(response.actions()).isNotEmpty();
    }

    @Test
    void directAdminAssemblyFiltersPersonCaveatsAndKeepsAggregateLimitCaveat() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        List<RoleAgentFactRows.AggregateRow> rawAggregates =
                java.util.stream.IntStream.range(0, 51)
                        .mapToObj(index -> new RoleAgentFactRows.AggregateRow(
                                "question_count", "V" + index, index + 1, asOf))
                        .toList();
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), rawAggregates,
                List.of("学员甲的报名明细：手机号 13800138000"), asOf);

        var response = assembler.assemble(945L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        assertThat(response.dataCaveats()).noneMatch(caveat ->
                caveat.contains("学员甲") || caveat.contains("13800138000"));
        assertThat(response.dataCaveats()).anySatisfy(c ->
                assertThat(c).startsWith("聚合事实超过安全上限，已截取，仅保留前50条"));
    }

    @Test
    void adminMergeFiltersPersonDetailCaveatsButKeepsAggregateSafetyHints() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), List.of(),
                List.of("学员甲的报名明细：手机号 13800138000", "聚合数据：学员甲的报名明细",
                        "聚合事实超过安全上限，仅保留前50条。"),
                asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(facts));

        assertThat(merged.caveats()).noneMatch(caveat ->
                caveat.contains("学员甲") || caveat.contains("13800138000"));
        assertThat(merged.caveats()).contains("聚合事实超过安全上限，仅保留前50条。");
    }

    @Test
    void adminMergeNormalizesAggregateRowsBeforeRetainingFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow(
                                "student_enrollment", "学员甲", 7, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "姓名", "13800138000", 3, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "报名状态", "PENDING", 2, asOf)),
                List.of(), asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(facts));

        assertThat(merged.aggregates())
                .extracting(RoleAgentFactRows.AggregateRow::category,
                        RoleAgentFactRows.AggregateRow::value)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("student_enrollment", "异常状态"),
                        org.assertj.core.groups.Tuple.tuple("聚合事项", "异常状态"),
                        org.assertj.core.groups.Tuple.tuple("报名状态", "PENDING"));
    }

    @Test
    void adminMergePreservesStudentOnboardingAggregateCategory() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "student_onboarding", "ACTIVE", 8, asOf)),
                List.of(), asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(facts));

        assertThat(merged.aggregates())
                .extracting(RoleAgentFactRows.AggregateRow::category,
                        RoleAgentFactRows.AggregateRow::value)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("student_onboarding", "ACTIVE"));
    }

    @Test
    void adminNarrativeFiltersPersonalCaveatsAndKeepsAggregateLimitCaveatAsOneItem() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("question_count", "ALL", 7, asOf)),
                List.of("聚合事实超过安全上限，仅保留前50条。"), asOf);
        var base = assembler.assemble(946L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        var response = assembler.withNarrative(
                base, "固定管理员摘要", true, "学员甲的报名明细；手机号 13800138000");

        assertThat(response.dataCaveats()).containsExactly(
                "聚合事实超过安全上限，仅保留前50条。",
                "管理员结果仅保留平台聚合事实，不含个人明细。");
        assertThat(response.dataCaveats()).allSatisfy(caveat ->
                assertThat(caveat).doesNotContain("学员甲", "13800138000"));
    }

    @Test
    void mergeKeepsGeneratedLimitCaveatsDistinct() {
        List<RoleAgentFactRows.CoachLoadRow> firstRows =
                java.util.stream.IntStream.range(0, 60)
                        .mapToObj(index -> new RoleAgentFactRows.CoachLoadRow(
                                "教练甲" + index, 1, 0, 1, null))
                        .toList();
        List<RoleAgentFactRows.CoachLoadRow> secondRows =
                java.util.stream.IntStream.range(60, 120)
                        .mapToObj(index -> new RoleAgentFactRows.CoachLoadRow(
                                "教练甲" + index, 1, 0, 1, null))
                        .toList();
        String limitCaveat = RoleAgentFactBundle.PERSON_ROW_LIMIT_CAVEAT;
        RoleAgentFactBundle first = new RoleAgentFactBundle(
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                List.of(), firstRows, List.of(), List.of(limitCaveat), null);
        RoleAgentFactBundle second = new RoleAgentFactBundle(
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                List.of(), secondRows, List.of(), List.of(), null);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.COACH_LOAD_REVIEW, List.of(first, second));

        assertThat(merged.caveats()).containsExactly(limitCaveat);
    }

    @Test
    void platformPulseDoesNotTurnOrdinaryCountsIntoPrioritySummary() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 7, null)),
                List.of(), null);

        var response = assembler.assemble(942L, adminScope,
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

        // 「常规计数不得变成优先事项」的实质口径由**摘要与等级**来钉：
        // 常规计数只能以 LOW 出现，摘要也不得说「需要优先关注」。
        assertThat(response.summary()).doesNotContain("需要优先关注");
        assertThat(response.summary()).isEqualTo("1项常规跟进事项，未发现达到阈值的优先事项");
        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        assertThat(response.priorities()).singleElement().satisfies(item -> {
            assertThat(item.priority()).isEqualTo("LOW");
            // 用户 2026-09-20（R31）：聚合对象名走中文展示映射。
            assertThat(item.displayName()).isEqualTo("驾校数量：全部");
            assertThat(item.evidence()).containsExactly("聚合类别 驾校数量：全部，数量 7");
        });
        assertThat(response.recommendations()).isNotEmpty();
        assertThat(response.actions()).isNotEmpty();
    }

    @Test
    void preservesNarrativeCaveatAsOneDistinctBoundedItem() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT2", 55,
                        "PENDING", true, null)),
                List.of(), List.of(), List.of(), null);
        var base = assembler.assemble(943L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        var response = assembler.withNarrative(
                base, "固定摘要", true, "模型摘要未通过安全校验；驾考知识证据暂无");

        assertThat(response.dataCaveats()).containsExactly(
                "模型摘要未通过安全校验；驾考知识证据暂无");
    }

    @Test
    void acceptsASpringInjectedSituationAssembler() throws Exception {
        RoleAgentSituationAssembler delegate = org.mockito.Mockito.mock(
                RoleAgentSituationAssembler.class);
        RoleAgentResultAssembler injected = RoleAgentResultAssembler.class
                .getConstructor(RoleAgentSituationAssembler.class)
                .newInstance(delegate);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), null);
        var scope = coachScope;
        var situation = new com.jiakao.ydt.agent.role.model.RoleAgentSituation(
                "NO_DATA", "暂无", "暂无", List.of(), List.of());
        org.mockito.Mockito.when(delegate.assemble(
                        scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of()))
                .thenReturn(situation);

        var response = injected.assemble(944L, scope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        org.mockito.Mockito.verify(delegate).assemble(
                scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());
        assertThat(response.situation()).isSameAs(situation);
    }

    @Test
    void redactsUnexpectedContactOrCredentialTextBeforeItReachesThePublicResult() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "13800138000", 2, null, null, "SUBJECT2", 55,
                        "password=secret", false, asOf)),
                List.of(), List.of(), List.of("apiKey=sk-test"), asOf);

        var response = assembler.assemble(95L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        String serialized = response.toString();
        assertThat(serialized).doesNotContain("13800138000", "secret", "sk-test");
        assertThat(response.priorities().get(0).displayName()).isEqualTo("[已隐藏]");
        // 姓名与凭证文本在**事实行构造**时就被改写为 [已隐藏]，因此优先项证据里不可能出现原文。
        assertThat(response.priorities().get(0).evidence())
                .noneMatch(evidence -> evidence.contains("secret") || evidence.contains("13800138000"));
        // 证据列表有 6 条上限，行内的正面事实会把「报考状态」挤出列表尾部；
        // 这里**直接**对未截断的证据断言「凭证文本进证据前已被脱敏」，
        // 用一条除了报考状态以外没有任何正面事实的行（因此行内不会再加正面事实）。
        assertThat(assembler.studentEvidence(new RoleAgentFactRows.CoachStudentRiskRow(
                "学员己", null, null, null, null, null, "password=secret", true, asOf)))
                .containsExactlyInAnyOrder("报考状态 [已隐藏]",
                        "最近预约记录缺失", "最近培训记录缺失");
        assertThat(response.dataCaveats()).containsExactly("[已隐藏]");
    }

    @Test
    void analyzedCoachResponseSummarizesMissingRecentRecordsAsAttention() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.CoachStudentRiskRow student = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT2", 76, "PENDING", true, asOf);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(student), List.of(), List.of(), List.of(), asOf);

        var response = assembler.assemble(96L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, facts, List.of());

        assertThat(response.resultState()).isEqualTo("ANALYZED");
        assertThat(response.situation().status()).isEqualTo("ATTENTION");
        assertThat(response.situation().signals())
                .anyMatch(signal -> signal.contains("预约记录"))
                .anyMatch(signal -> signal.contains("培训记录"));
    }

    @Test
    void adminSituationContainsOnlyAggregateSignals() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "student_without_coach", "MISSING", 2, asOf)),
                List.of(), asOf);

        var response = assembler.assemble(97L, adminScope,
                RoleAgentAnalysisType.DATA_QUALITY_REVIEW, facts, List.of());

        assertThat(response.situation().status()).isEqualTo("ATTENTION");
        assertThat(response.situation().signals()).allSatisfy(signal ->
                assertThat(signal).doesNotContain("学员甲", "教练乙", "学校甲", "11", "31"));
    }

    @Test
    void mergeDeduplicatesRetryTheoryRowsAndKeepsTheNewestSnapshot() {
        LocalDateTime older = LocalDateTime.of(2026, 9, 7, 10, 0);
        LocalDateTime newer = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.TheoryPracticeRow oldTheory = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 1, 2, new BigDecimal("55.0"), 55,
                new BigDecimal("50.0"), 5, older, older);
        RoleAgentFactRows.TheoryPracticeRow newTheory = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 1, 5, new BigDecimal("65.0"), 65,
                new BigDecimal("66.0"), 2, newer, newer);
        RoleAgentFactRows.TheoryPracticeRow subjectFour = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 4, 3, new BigDecimal("76.0"), 76,
                new BigDecimal("66.7"), 1, newer, newer);
        RoleAgentFactRows.CoachReviewRow review = new RoleAgentFactRows.CoachReviewRow(
                "教练甲", 4, new BigDecimal("4.3"), new BigDecimal("4.5"), newer);
        RoleAgentFactBundle first = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(oldTheory), List.of(review),
                List.of("理论事实范围仅覆盖科目一和科目四", "重复说明"), older);
        RoleAgentFactBundle retry = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(newTheory, subjectFour), List.of(review),
                List.of("重复说明", "重试后仍需人工核对"), newer);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                java.util.Arrays.asList(first, null, retry));

        assertThat(merged.theoryPractice()).hasSize(2);
        assertThat(merged.theoryPractice()).extracting(
                        RoleAgentFactRows.TheoryPracticeRow::displayName,
                        RoleAgentFactRows.TheoryPracticeRow::subject)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("学员甲", 1),
                        org.assertj.core.groups.Tuple.tuple("学员甲", 4));
        assertThat(merged.theoryPractice().get(0).latestScore()).isEqualTo(65);
        assertThat(merged.coachReviews()).containsExactly(review);
        assertThat(merged.caveats()).containsExactly(
                "理论事实范围仅覆盖科目一和科目四", "重复说明", "重试后仍需人工核对");
        assertThat(merged.dataAsOf()).isEqualTo(newer);
    }

    @Test
    void mergeKeepsSameNamedCoachReviewsFromDifferentSnapshotsButDeduplicatesTheSameKey() {
        LocalDateTime older = LocalDateTime.of(2026, 9, 7, 10, 0);
        LocalDateTime newer = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.CoachReviewRow olderReview = new RoleAgentFactRows.CoachReviewRow(
                "教练甲", 3, new BigDecimal("4.1"), new BigDecimal("4.0"), older);
        RoleAgentFactRows.CoachReviewRow duplicateOlderReview = new RoleAgentFactRows.CoachReviewRow(
                "教练甲", 99, new BigDecimal("1.0"), new BigDecimal("1.0"), older);
        RoleAgentFactRows.CoachReviewRow newerReview = new RoleAgentFactRows.CoachReviewRow(
                "教练甲", 4, new BigDecimal("4.3"), new BigDecimal("4.5"), newer);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(
                        new RoleAgentFactBundle(
                                RoleAgentAnalysisType.OPERATIONS_PULSE,
                                List.of(), List.of(), List.of(), List.of(),
                                List.of(olderReview, duplicateOlderReview), List.of(), older),
                        new RoleAgentFactBundle(
                                RoleAgentAnalysisType.OPERATIONS_PULSE,
                                List.of(), List.of(), List.of(), List.of(),
                                List.of(newerReview), List.of(), newer)));

        assertThat(merged.coachReviews()).containsExactly(olderReview, newerReview);
    }

    @Test
    void mergeKeepsSameNamedStudentsDistinctWhenTheirStableIdsDiffer() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.TheoryPracticeRow first = new RoleAgentFactRows.TheoryPracticeRow(
                501L, "同名学员", 1, 2, new BigDecimal("55"), 55,
                new BigDecimal("50"), 2, asOf, asOf);
        RoleAgentFactRows.TheoryPracticeRow second = new RoleAgentFactRows.TheoryPracticeRow(
                502L, "同名学员", 1, 4, new BigDecimal("85"), 85,
                new BigDecimal("100"), 0, asOf, asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(
                        new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                                List.of(), List.of(), List.of(), List.of(first), List.of(), List.of(), asOf),
                        new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                                List.of(), List.of(), List.of(), List.of(second), List.of(), List.of(), asOf)));

        assertThat(merged.theoryPractice()).containsExactly(first, second);
        var response = assembler.assemble(947L, coachScope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, merged, List.of());
        assertThat(response.toString()).doesNotContain("studentId", "501", "502");
    }

    @Test
    void mergeKeepsSameNamedCoachesDistinctWhenTheirStableIdsDiffer() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.CoachReviewRow first = new RoleAgentFactRows.CoachReviewRow(
                601L, "同名教练", 2, new BigDecimal("3.5"), new BigDecimal("3.5"), asOf);
        RoleAgentFactRows.CoachReviewRow second = new RoleAgentFactRows.CoachReviewRow(
                602L, "同名教练", 4, new BigDecimal("4.5"), new BigDecimal("4.5"), asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE,
                        List.of(), List.of(), List.of(), List.of(), List.of(first, second), List.of(), asOf)));

        assertThat(merged.coachReviews()).containsExactly(first, second);
        var response = assembler.assemble(948L,
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null, "本驾校教练与报名学员"),
                RoleAgentAnalysisType.OPERATIONS_PULSE, merged, List.of());
        assertThat(response.toString()).doesNotContain("coachId", "601", "602");
    }

    @Test
    void mergeUsesStableIdsForRiskAndLoadRowsInsteadOfDisplayNames() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.CoachStudentRiskRow studentOne = new RoleAgentFactRows.CoachStudentRiskRow(
                701L, "同名学员", 2, null, null, "SUBJECT2", 55, "PENDING", true, asOf);
        RoleAgentFactRows.CoachStudentRiskRow studentTwo = new RoleAgentFactRows.CoachStudentRiskRow(
                702L, "同名学员", 2, null, null, "SUBJECT2", 85, "SUBMITTED", true, asOf);
        RoleAgentFactRows.CoachLoadRow coachOne = new RoleAgentFactRows.CoachLoadRow(
                801L, "同名教练", 1, 0, 1, asOf);
        RoleAgentFactRows.CoachLoadRow coachTwo = new RoleAgentFactRows.CoachLoadRow(
                802L, "同名教练", 2, 0, 2, asOf);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(studentOne, studentTwo), List.of(coachOne, coachTwo), List.of(),
                        List.of(), List.of(), List.of(), asOf)));

        assertThat(merged.studentRisks()).containsExactly(studentOne, studentTwo);
        assertThat(merged.coachLoads()).containsExactly(coachOne, coachTwo);
    }

    @Test
    void deterministicNarrativeCountsSameNamedPeopleByStableId() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentFactRows.TheoryPracticeRow studentOne = new RoleAgentFactRows.TheoryPracticeRow(
                901L, "同名学员", 1, 1, new BigDecimal("82"), 82,
                new BigDecimal("100"), 0, asOf, asOf);
        RoleAgentFactRows.TheoryPracticeRow studentTwo = new RoleAgentFactRows.TheoryPracticeRow(
                902L, "同名学员", 1, 1, new BigDecimal("83"), 83,
                new BigDecimal("100"), 0, asOf, asOf);
        RoleAgentFactBundle studentFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, List.of(), List.of(), List.of(),
                List.of(studentOne, studentTwo), List.of(), List.of(), asOf);
        assertThat(new RoleAgentNarrativeTemplates().summary(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, studentFacts))
                .contains("科目一有2名学员");

        RoleAgentFactRows.CoachReviewRow coachOne = new RoleAgentFactRows.CoachReviewRow(
                903L, "同名教练", 1, new BigDecimal("4.5"), new BigDecimal("4.5"), asOf);
        RoleAgentFactRows.CoachReviewRow coachTwo = new RoleAgentFactRows.CoachReviewRow(
                904L, "同名教练", 1, new BigDecimal("4.6"), new BigDecimal("4.6"), asOf);
        RoleAgentFactBundle coachFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), List.of(), List.of(),
                List.of(coachOne, coachTwo), List.of(), asOf);
        assertThat(new RoleAgentNarrativeTemplates().summary(
                RoleAgentAnalysisType.OPERATIONS_PULSE, coachFacts))
                .contains("教练评价覆盖2名教练");
    }

    @Test
    void mergeRejectsNullAndMismatchedAnalysisTypes() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), LocalDateTime.now());

        assertThatThrownBy(() -> assembler.merge(null, List.of(facts)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assembler.merge(
                RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(facts)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mergeKeepsAdminFactsAggregateOnlyAndRetainsSafetyLimits() {
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentFactRows.CoachStudentRiskRow person = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", true, null);
        RoleAgentFactRows.TheoryPracticeRow firstTheory = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 1, 1, new BigDecimal("55.0"), 55,
                new BigDecimal("50.0"), 1, null, null);
        RoleAgentFactBundle unsafe = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(person), List.of(), List.of(), List.of(firstTheory), List.of(), List.of(), null);

        RoleAgentFactBundle merged = assembler.merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(unsafe));
        var response = assembler.assemble(
                98L, adminScope, RoleAgentAnalysisType.PLATFORM_PULSE, merged, List.of());

        assertThat(merged.studentRisks()).isEmpty();
        assertThat(merged.theoryPractice()).isEmpty();
        assertThat(response.toString()).doesNotContain("学员甲");
    }

    /**
     * <strong>用户 2026-09-20（R31 的强制项）：中文化之后仍然过得了事实门禁，并且不引入降级。</strong>
     *
     * <p>做法是把服务端<em>自己印出来</em>的那几行文本（优先项名 / 证据 / 建议）当作一行交付物
     * 送进 {@link RoleAgentNarrativeVerifier#deliveryViolation}，逐值验证无违规。这一层保证的是
     * "服务端印的字与门禁认的字是同一套" ——例如 {@code REJECTED} 在报名侧必须读作「已拒绝」
     * （考试侧才是「未通过」），{@code ACTIVE} 必须读作「正常」而不是门禁不认的第三种说法。</p>
     *
     * <p>覆盖率字面量刻意保留不翻译：它是数字事实本身，换成中文会让最终作者再也引不得。</p>
     *
     * <p>本用例<strong>没有</strong>改门禁：门禁一个字符都没动，中文化后仍然全绿
     * （R31 要求"不得为了换标签而放宽门禁"）。</p>
     */
    @Test
    void localisedAggregateTextStillPassesTheDeliveryFactGateWithoutDegrading() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        // 矩阵必须覆盖门禁**真正核验**的那组中文状态词
        // （STATUS_WORDS：待处理/已提交/已批准/已完成/正常/异常/未通过/失败），
        // 再加几个门禁不核验、因而只要求"自然中文"的值（缺失/停用/已降级/全部/科目/比率字面量）。
        List<RoleAgentFactRows.AggregateRow> matrix = List.of(
                new RoleAgentFactRows.AggregateRow("student_enrollment", "ACTIVE", 7, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 3, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "SUBMITTED", 4, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 5, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 2, asOf),
                new RoleAgentFactRows.AggregateRow("exam_status", "REJECTED", 1, asOf),
                new RoleAgentFactRows.AggregateRow("ai_request_status", "COMPLETED", 8, asOf),
                new RoleAgentFactRows.AggregateRow("ai_request_status", "FAILED", 6, asOf),
                new RoleAgentFactRows.AggregateRow("ai_request_status", "ERROR", 2, asOf),
                new RoleAgentFactRows.AggregateRow("ai_degraded", "失败", 3, asOf),
                new RoleAgentFactRows.AggregateRow("student_without_school", "MISSING", 0, asOf),
                new RoleAgentFactRows.AggregateRow("school_onboarding", "INACTIVE", 1, asOf),
                new RoleAgentFactRows.AggregateRow("ai_degraded", "DEGRADED", 4, asOf),
                new RoleAgentFactRows.AggregateRow("question_count", "ALL", 1000, asOf),
                new RoleAgentFactRows.AggregateRow("training_subject", "SUBJECT2", 9, asOf),
                new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "4.68%", 12, asOf),
                // I2（最终整支评审）：此前前端字典缺失的那 13 个白名单类别（派生指标族）也必须逐条过门禁 ——
                // 它们的类别名与值都出自同一对标签表，任何一个说法门禁不认都会在这里变红。
                // 取值逐字来自 {@code RoleAgentFactMapper} 的派生聚合 SQL
                // （'ALL' / '失败' / 'DEGRADED' / CONCAT(ROUND(…,2),'%')）。
                // 三条不在本矩阵里的是 {@code ai_failure_rate} / {@code enrollment_non_approved_rate} /
                // {@code enrollment_non_approved_total}：它们是**既有**的门禁/类别名错配（类别名里带状态词，
                // value 却是比率字面量或 {@code 'ALL'}），由
                // {@link #rateLiteralRowsWhoseCategoryNameCarriesAGateStatusWordAreTheOnlyOnesTheGateStillRejects()} 逐字钉住。
                new RoleAgentFactRows.AggregateRow("coach_count", "ALL", 12, asOf),
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "ALL", 4, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, asOf),
                new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 40, asOf),
                new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 5, asOf),
                new RoleAgentFactRows.AggregateRow("ai_degraded_total", "DEGRADED", 3, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_approval_rate", "43.75%", 80, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_pending_rate", "37.5%", 80, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_rejected_rate", "18.75%", 80, asOf));

        for (RoleAgentFactRows.AggregateRow row : matrix) {
            RoleAgentFactBundle facts = new RoleAgentFactBundle(
                    RoleAgentAnalysisType.PLATFORM_PULSE,
                    List.of(), List.of(), List.of(row), List.of(), asOf);
            var response = assembler.assemble(960L, adminScope,
                    RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());

            assertThat(response.resultState()).as("%s：仍然有结果", row.category()).isEqualTo("ANALYZED");
            assertThat(response.degraded())
                    .as("%s：中文化不得引入降级", row.category())
                    .isFalse();
            assertThat(response.priorities()).as("%s：常规跟进项仍在", row.category()).isNotEmpty();
            RoleAgentPriority item = response.priorities().get(0);
            String where = row.category() + "：" + row.value();
            assertThat(item.displayName())
                    .as("%s：对象名不得再出现内部键名", where)
                    .doesNotContain("_");
            // 交付物门禁逐行核验：状态词/数字都必须被这条事实支持。
            assertThat(verifier.deliveryViolation(item.displayName(), facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("%s：对象名 %s 必须过门禁", where, item.displayName())
                    .isEmpty();
            assertThat(verifier.deliveryViolation(String.join("\n", item.evidence()), facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("%s：证据 %s 必须过门禁", where, item.evidence())
                    .isEmpty();
            if (item.recommendation().startsWith("关注")) {
                // 聚合锚定的建议（「关注<中文对象名>，按常规节奏跟进周期复核」）就是本次中文化的文本本身，
                // 必须逐行过门禁。
                assertThat(verifier.deliveryViolation(item.recommendation(), facts,
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                        .as("%s：聚合锚定建议 %s 必须过门禁", where, item.recommendation())
                        .isEmpty();
            } else {
                // 阈值路径的**通用**管理员建议是既有文案，含状态词「异常」，而「失败」这类中文值只授权
                // 「失败」：它在 (ai_degraded：失败) 这种组合上过不了门禁。这**不是**本次中文化引入的
                // 错配，也不是交付物文本（不会造成降级），因此这里逐字钉住它 —— 见报告 §9 的 finding，
                // 任何"新的不过门禁文案"都会因为这条相等断言立刻变红。
                assertThat(item.recommendation())
                        .as("%s：唯一的非锚定建议", where)
                        .isEqualTo("人工复核异常类别及数据来源");
            }
        }
    }

    /**
     * <strong>中文化后仍过不了门禁的聚合行（既有错配，本次不改，逐字钉住）。</strong>
     *
     * <p>恰好两行的<b>类别名</b>里含门禁核验的状态词，而它们的 {@code value} 是<b>比率字面量</b>
     * （不是那个状态桶）：{@code ai_failure_rate}（「AI 失败率」含「失败」）与
     * {@code enrollment_non_approved_rate}（「报名未通过率」含「未通过」），门禁因此判
     * 「状态词 … 未被服务端事实支持」。同族的 {@code ai_failure_total}（value 逐字为 {@code '失败'}）
     * 与 {@code enrollment_non_approved_total}（value {@code 'ALL'}）都不带状态词，过得去 ——
     * 见上面矩阵里的那两行。</p>
     *
     * <p>这与 R34（通用管理员建议里的「异常」）是同一类东西：<b>既有</b>文案与门禁闭集的口径差，
     * 不是本次中文化引入的，也不是交付物文本。本用例不改门禁、不改这两条既有类别名，
     * 只把结论逐字固定下来 —— 一旦有人改了措辞或门禁，这里立刻变红，而不是悄悄扩大。</p>
     */
    @Test
    void rateLiteralRowsWhoseCategoryNameCarriesAGateStatusWordAreTheOnlyOnesTheGateStillRejects() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        AgentScope adminScope = new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        List<RoleAgentFactRows.AggregateRow> rateRows = List.of(
                new RoleAgentFactRows.AggregateRow("ai_failure_rate", "43.75%", 40, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_non_approved_rate", "56.25%", 40, asOf),
                new RoleAgentFactRows.AggregateRow("enrollment_non_approved_total", "ALL", 40, asOf));
        java.util.Map<String, String> expectedViolations = java.util.Map.of(
                "ai_failure_rate：43.75%", "第1行的状态词 失败 未被服务端事实支持",
                "enrollment_non_approved_rate：56.25%", "第1行的状态词 未通过 未被服务端事实支持",
                "enrollment_non_approved_total：ALL", "第1行的状态词 未通过 未被服务端事实支持");

        for (RoleAgentFactRows.AggregateRow row : rateRows) {
            RoleAgentFactBundle facts = new RoleAgentFactBundle(
                    RoleAgentAnalysisType.PLATFORM_PULSE,
                    List.of(), List.of(), List.of(row), List.of(), asOf);
            var response = assembler.assemble(962L, adminScope,
                    RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());
            RoleAgentPriority item = response.priorities().get(0);
            String where = row.category() + "：" + row.value();
            String expected = expectedViolations.get(where);
            assertThat(expected).as("本用例必须为 %s 钉住一个结论", where).isNotNull();
            assertThat(verifier.deliveryViolation(item.displayName(), facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("%s：对象名 %s", where, item.displayName())
                    .isEqualTo(expected);
            assertThat(verifier.deliveryViolation(String.join("\n", item.evidence()), facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("%s：证据 %s", where, item.evidence())
                    .isEqualTo(expected);
        }
    }

    /** 值映射的"带类别"判据：同一个 {@code REJECTED} 在报名侧与考试侧读法不同。 */
    @Test
    void rejectedAggregateValueIsReadByCategoryAndRateLiteralsStayNumerical() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);

        assertThat(aggregateAnchorName(new RoleAgentFactRows.AggregateRow(
                "enrollment_status", "REJECTED", 2, asOf)))
                .as("报名被驳回是「已拒绝」")
                .isEqualTo("报名状态：已拒绝");
        assertThat(aggregateAnchorName(new RoleAgentFactRows.AggregateRow(
                "exam_status", "REJECTED", 1, asOf)))
                .as("考试被驳回才是「未通过」")
                .isEqualTo("考试状态：未通过");
        assertThat(aggregateAnchorName(new RoleAgentFactRows.AggregateRow(
                "ai_failure_rate", "43.75%", 7, asOf)))
                .as("比率字面量是数字事实本身，原样保留")
                .isEqualTo("AI 失败率：43.75%");
    }

    /** 单行事实包的常规跟进锚点对象名（走生产 {@code assemble} 路径，不直接调私有方法）。 */
    private String aggregateAnchorName(RoleAgentFactRows.AggregateRow row) {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), List.of(row), List.of(), row.dataAsOf());
        var response = assembler.assemble(961L, new AgentScope(
                        RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）"),
                RoleAgentAnalysisType.PLATFORM_PULSE, facts, List.of());
        assertThat(response.priorities()).isNotEmpty();
        return response.priorities().get(0).displayName();
    }

    // ------------------------------------------------------------------
    // I2（最终整支评审）：聚合类别 / 值词表的跨语言漂移守卫。
    //
    // 闭集**从代码取**（反射读服务端白名单与两张标签表），前端那一半**从磁盘取**
    // （{@code vue/src/utils/labelMaps.js} —— 与 {@code GuardrailTest:244-254} 读同一份前端字典文件的约定一致）。
    // 于是"服务端新增一个白名单类别却没有前端标签"必然变红：那正是线上让
    // {@code formatAggregate} 返回 {@code null}、调用方把整行过滤掉的形状
    // （13 个派生类别曾经就这样从事实列表里消失，而常规跟进项会锚定计数最大的聚合行）。
    // ------------------------------------------------------------------

    /**
     * <strong>每个白名单类别都必须在前端字典里有条目，且中文说法与服务端逐字一致。</strong>
     *
     * <p>只断言"有标签"不够：R32 就是这个缺口 —— 同一个 {@code APPROVED} 服务端叙述写「已批准」、
     * 前端列表写「已通过」，覆盖断言全绿而用户读到的仍是两套说法。因此这里连<b>值</b>一起比。</p>
     */
    @Test
    @SuppressWarnings("unchecked")
    void everyWhitelistedAggregateCategoryKeepsTheSameChineseLabelInTheFrontend() throws Exception {
        String frontend = frontendLabelMaps();
        java.util.Set<String> whitelist = serverConstant("SAFE_AGGREGATE_CATEGORIES", java.util.Set.class);
        java.util.Map<String, String> serverLabels =
                serverConstant("AGGREGATE_CATEGORY_LABELS", java.util.Map.class);

        for (String category : whitelist) {
            // 白名单成员未必在标签表里（「报名状态」这类中文类别值原样透出）——与服务端
            // displayAggregateCategory 的 getOrDefault(category, category) 同一口径。
            String label = serverLabels.getOrDefault(category, category);
            assertThat(frontend)
                    .as("前端聚合类别字典必须覆盖白名单类别 %s，说法与服务端一致（%s）", category, label)
                    .contains(category + ": '" + label + "'");
        }
    }

    /**
     * <strong>聚合值字典同样必须逐字对应</strong>（服务端 {@code AGGREGATE_VALUE_LABELS} → 前端同名表）。
     *
     * <p>{@code REJECTED} 两端都不进值表：它<b>带类别</b>（考试侧「未通过」、其余「已拒绝」），
     * 由各自按类别判定的分支处理。因此这里同时钉住"它不在值表里"与"前端保留了考试类别键"。</p>
     */
    @Test
    @SuppressWarnings("unchecked")
    void everyServerAggregateValueLabelIsMirroredInTheFrontend() throws Exception {
        String frontend = frontendLabelMaps();
        java.util.Map<String, String> valueLabels =
                serverConstant("AGGREGATE_VALUE_LABELS", java.util.Map.class);

        assertThat(valueLabels).as("REJECTED 必须按类别判定，不得落进值表").doesNotContainKey("REJECTED");
        for (java.util.Map.Entry<String, String> entry : valueLabels.entrySet()) {
            assertThat(frontend)
                    .as("前端聚合值字典必须与服务端逐字一致：%s", entry.getKey())
                    .contains(entry.getKey() + ": '" + entry.getValue() + "'");
        }
        assertThat(frontend)
                .as("前端必须保留考试类别的类别键集合（服务端 EXAM_STATUS_CATEGORY_KEYS 的另一半）")
                .contains("EXAM_STATUS_AGGREGATE_CATEGORIES")
                .contains("'latestexamstatus'");
    }

    /** 反射读服务端的私有闭集常量：守卫必须从**代码**取闭集，不能照抄清单。 */
    @SuppressWarnings("unchecked")
    private static <T> T serverConstant(String name, Class<T> type) throws Exception {
        java.lang.reflect.Field field = RoleAgentResultAssembler.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(null);
    }

    /** 前端字典文件（位于仓库的 {@code vue/}，不是 {@code springboot} 的测试资源）。 */
    private static String frontendLabelMaps() throws java.io.IOException {
        java.nio.file.Path direct = java.nio.file.Path.of(
                "..", "vue", "src", "utils", "labelMaps.js");
        java.nio.file.Path fromRoot = java.nio.file.Path.of("vue", "src", "utils", "labelMaps.js");
        java.nio.file.Path resolved =
                java.nio.file.Files.exists(direct) ? direct : fromRoot;
        assertThat(java.nio.file.Files.exists(resolved))
                .as("前端字典必须存在: %s", resolved.toAbsolutePath())
                .isTrue();
        return java.nio.file.Files.readString(resolved, java.nio.charset.StandardCharsets.UTF_8);
    }
}
