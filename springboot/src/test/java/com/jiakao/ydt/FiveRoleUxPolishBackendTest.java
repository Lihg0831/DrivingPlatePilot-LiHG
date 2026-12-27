package com.jiakao.ydt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalogBuilders;
import com.jiakao.ydt.agent.graph.l2.grounded.FactEntry;
import com.jiakao.ydt.agent.graph.l2.grounded.InsightSafetyGate;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.reviewinsight.service.ReviewLexiconAnalyzer;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FiveRoleUxPolishBackendTest {

    @Test
    void uxP001_questionExamVoSerializesCamelCaseQType() throws Exception {
        QuestionExamVO vo = new QuestionExamVO();
        vo.setId(901L);
        vo.setSubject(4);
        vo.setQType(3);
        vo.setTitle("多选题测试");

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(vo);
        assertThat(json).contains("\"qType\":3");
        assertThat(json).doesNotContain("\"qtype\":");

        QuestionExamVO deserialized = mapper.readValue("{\"id\":902,\"qtype\":3}", QuestionExamVO.class);
        assertThat(deserialized.getQType()).isEqualTo(3);
    }

    @Test
    void uxP113_adminMonitorDoesNotFlagNormalAiDegradedAndUsesNaturalUnitsWithoutDuplicateRate() {
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("school_count", "ALL", 6L, null),
                        new RoleAgentFactRows.AggregateRow("ai_degraded", "NORMAL", 42L, null),
                        new RoleAgentFactRows.AggregateRow("ai_degraded", "DEGRADED", 2L, null),
                        new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "13.33%", 0L, null)
                ),
                List.of(),
                LocalDateTime.now());

        AdminGovernanceMonitorEngine engine = new AdminGovernanceMonitorEngine();
        AdminGovernanceReport report = engine.evaluate(RoleAgentAnalysisType.PLATFORM_PULSE, bundle, 90);

        assertThat(AdminGovernanceMonitorEngine.classifySeverity("ai_degraded", "NORMAL", 42L))
                .isEqualTo(BusinessDashboardView.HIGHLIGHT_LOW);
        assertThat(AdminGovernanceMonitorEngine.classifySeverity("ai_degraded", "DEGRADED", 2L))
                .isEqualTo(BusinessDashboardView.HIGHLIGHT_MEDIUM);
        assertThat(AggregateLabelCatalog.unitForCategory("school_count")).isEqualTo("家");
        assertThat(AggregateLabelCatalog.unitForCategory("ai_degraded")).isEqualTo("次");

        FactCatalog catalog = FactCatalogBuilders.forAdmin(RoleAgentAnalysisType.PLATFORM_PULSE, bundle, report, "");
        assertThat(catalog.entries().stream().map(FactEntry::citationText))
                .anyMatch(t -> t.contains("6 家"))
                .noneMatch(t -> t.contains("13.33% 13.33%"));
    }

    @Test
    void uxP111_insightSafetyGateStripsLeakedInternalFactIdsFromProse() {
        FactCatalog catalog = FactCatalog.of(
                "SCHOOL", "运营健康盘点", 30, LocalDateTime.now(),
                List.of(new FactEntry("F1", "教练质量", "王建国", "预警教练", "在训 10 人", "MEDIUM", "")),
                Set.of("王建国"),
                Set.of("10"));

        InsightSafetyGate gate = new InsightSafetyGate();
        String raw = """
                {
                  "headline": "本校运营整体平稳（依据 F1-F3）",
                  "focusAnswer": "重点关注 F1 与 F4、F5 对应的教练评价波动",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "教练排班建议（F1）",
                      "analysis": "结合 F1 与 F2-F5 表现，需要均衡排班。",
                      "action": "针对 F1 教练进行复盘。"
                    }
                  ],
                  "plainActions": ["复核（F1）教练本周排班"]
                }
                """;

        InsightSafetyGate.SanitizedInsights result = gate.parseAndSanitize(raw, catalog);
        assertThat(result.parsedOk()).isTrue();
        assertThat(result.headline()).doesNotContain("F1").doesNotContain("F3");
        assertThat(result.focusAnswer()).doesNotContain("F1").doesNotContain("F4").doesNotContain("F5");
        assertThat(result.insights()).hasSize(1);
        assertThat(result.insights().get(0).title()).doesNotContain("F1");
        assertThat(result.insights().get(0).analysis()).doesNotContain("F1").doesNotContain("F2").doesNotContain("F5");
        assertThat(result.insights().get(0).citedFacts()).extracting(FactEntry::factId).containsExactly("F1");
        assertThat(result.plainActions().get(0)).doesNotContain("F1");
    }

    @Test
    void uxP301_reviewLexiconCapturesRescheduleAndLowSimulationNegativeFeedback() {
        ReviewLexiconAnalyzer analyzer = new ReviewLexiconAnalyzer();
        BizReview r = new BizReview();
        r.setId(77L);
        r.setSchoolStars(2);
        r.setCoachStars(2);
        r.setContent("预约时间临时调整两次，模拟练习偏少，希望改进");

        ReviewLexiconAnalyzer.AnalysisResult res = analyzer.analyze("COACH", 10L, List.of(r));
        assertThat(res.cons()).extracting(t -> t.label()).contains("排期不够稳定", "模拟练习偏少");
        assertThat(res.dimensions().stream()
                .filter(d -> ReviewLexiconAnalyzer.DIM_BOOKING.equals(d.key()))
                .findFirst())
                .isPresent()
                .get()
                .satisfies(dim -> {
                    assertThat(dim.mentionCount()).isGreaterThan(0);
                    assertThat(dim.score()).isNotNull();
                });
    }
}
