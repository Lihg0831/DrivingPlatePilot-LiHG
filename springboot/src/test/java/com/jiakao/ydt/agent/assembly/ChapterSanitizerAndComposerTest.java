package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 FR-06-02 / T6-3:
 * 章节清洗（{@link ChapterSanitizer}）、重试策略（{@link FinalAuthorRetryPolicy}）、
 * 角色展示配置（{@link RolePresentationProfile}）与交付组合器（{@link DeliveryComposer}）单元测试。
 */
class ChapterSanitizerAndComposerTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 13, 10, 0);

    @Test
    void chapterSanitizerNormalizesHeadingsRedactsIdentifiersAndChecksCompleteness() {
        String raw = "## ✅ 每日题量\r\n共有 5 次记录，来自 `exam_stats_digest` 与 biz_wrong_book。"
                + "## 下一步行动\n请核对错题记录并继续巩固。";
        String cleaned = ChapterSanitizer.cleanDelivery(raw);

        assertThat(cleaned).doesNotContain("\r", "✅", "exam_stats_digest", "biz_wrong_book");
        assertThat(cleaned).contains("## 每日题量");
        assertThat(cleaned).contains("## 下一步行动");
        assertThat(ChapterSanitizer.isFencedBareList("```markdown\n王建国 张伟\n```")).isTrue();
        assertThat(ChapterSanitizer.isMetaRequest("请提供具体的服务端事实内容，否则无法判断。")).isTrue();
    }

    @Test
    void rolePresentationProfileCoversAllFourRoles() {
        RolePresentationProfile student = RolePresentationProfile.forGraphId("student_driving_graph");
        assertThat(student.completenessEnforced()).isTrue();
        assertThat(student.finalSectionTitle()).isEqualTo("## 下一步行动");

        RolePresentationProfile admin = RolePresentationProfile.forAgentType(RoleAgentType.ADMIN_GOVERNANCE);
        assertThat(admin.adminAggregateOnly()).isTrue();
        assertThat(admin.completenessEnforced()).isFalse();
        assertThat(admin.domainLabel()).isEqualTo("平台治理");
    }

    @Test
    void deliveryComposerRetriesOnceAndDegradesExplicitlyWhenStillInvalid() {
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 5L, AS_OF)),
                List.of(), AS_OF);

        AgentOrchestration orch = new AgentOrchestration(
                "admin_governance_graph", "ADMIN", 1, 2, 10, 10, 20, "governance_author", "", false, "");
        AgentGraphResult run = new AgentGraphResult(
                "admin_governance_graph", AgentGraphResult.STATUS_COMPLETED, "平台共有99家驾校。", orch, List.of());
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("admin_governance_graph", "ADMIN");

        DeliveryComposer composer = new DeliveryComposer(
                new RoleAgentNarrativeVerifier(), null, new RoleAgentNarrativeTemplates());

        int[] retryCount = {0};
        AgentGraphResultAssembler.Assembly assembly = composer.compose(
                new AgentGraphResultAssembler.AssemblyRequest(
                        run, recorder, "PLATFORM_PULSE", facts,
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                        List.of(), "",
                        (feedback, prev, digest) -> {
                            retryCount[0]++;
                            return "平台共有88家驾校。";
                        },
                        30));

        assertThat(retryCount[0]).isEqualTo(1);
        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.deliveryDegraded()).isTrue();
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().delivery()).contains(AgentGraphResult.DEGRADE_LABEL);
    }
}
