package com.jiakao.ydt.agent.graph.prompt;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-04 FR-04-03 / §10.1 / §10.2: Context isolation & stable prefix cache tests.
 */
class ExpertInputAndPrefixCacheTest {

    @Test
    void expertInputProjectorIsolatesFactsAndFiltersOutInFlightOrUnrequestedOutputs() {
        ExpertInputProjector projector = new ExpertInputProjector();

        Map<String, Object> allFacts = new LinkedHashMap<>();
        allFacts.put("wrong_total", 19);
        allFacts.put("weak_chapter", "高速公路");
        allFacts.put("unrelated_secret_fact", "SHOULD_NOT_APPEAR_9999");

        List<ExpertInputProjector.UpstreamDigest> digests = List.of(
                new ExpertInputProjector.UpstreamDigest(
                        "wrongbook_expert", "wrongbook_digest",
                        ExpertInputProjector.DigestStatus.COMPLETED, "薄弱章节：高速公路(19题)"),
                new ExpertInputProjector.UpstreamDigest(
                        "exam_stats_expert", "exam_stats_digest",
                        ExpertInputProjector.DigestStatus.IN_FLIGHT, "未完成的半截输出_IN_FLIGHT"),
                new ExpertInputProjector.UpstreamDigest(
                        "student_profile_expert", "student_profile_digest",
                        ExpertInputProjector.DigestStatus.COMPLETED, "未声明依赖的并行输出_UNREQUESTED"),
                new ExpertInputProjector.UpstreamDigest(
                        "failed_expert", "failed_digest",
                        ExpertInputProjector.DigestStatus.FAILED, "失败输出_FAILED")
        );

        ExpertInputProjector.ProjectionRequest request = new ExpertInputProjector.ProjectionRequest(
                "knowledge_expert",
                "你是题库知识检索专家。",
                List.of("wrong_total", "weak_chapter"),
                List.of("wrongbook_expert", "exam_stats_expert"),
                allFacts,
                digests,
                "优先补强科目一高速公路错题",
                "本次分析范围内",
                "2026-12-13 10:00:00",
                "仅限当前登录学员本人只读数据",
                null,
                List.of("KNOWLEDGE_SEARCH")
        );

        ExpertInputProjector.ProjectedExpertInput projected = projector.project(request);

        assertThat(projected.scopedFacts())
                .containsEntry("wrong_total", 19)
                .containsEntry("weak_chapter", "高速公路")
                .doesNotContainKey("unrelated_secret_fact");

        assertThat(projected.includedUpstreamDigests())
                .extracting(ExpertInputProjector.UpstreamDigest::expertName)
                .containsExactly("wrongbook_expert");
        assertThat(projected.filteredOutDigests())
                .contains("exam_stats_expert", "student_profile_expert", "failed_expert");

        String userPrompt = projected.renderedUserPrompt();
        assertThat(userPrompt)
                .contains("19")
                .contains("高速公路")
                .contains("薄弱章节：高速公路(19题)")
                .contains("2026-12-13 10:00:00")
                .contains("仅限当前登录学员本人只读数据")
                .contains("优先补强科目一高速公路错题")
                .doesNotContain("SHOULD_NOT_APPEAR_9999")
                .doesNotContain("未完成的半截输出_IN_FLIGHT")
                .doesNotContain("未声明依赖的并行输出_UNREQUESTED")
                .doesNotContain("失败输出_FAILED");
    }

    @Test
    void stablePrefixPromptBuilderKeepsStaticPrefixIdenticalAcrossDifferentRequests() {
        StablePrefixPromptBuilder builder = new StablePrefixPromptBuilder();

        List<String> sharedContract = List.of(
                "严禁自己计算任何数字。",
                "严禁用示例/占位数据充数。",
                "不得把数据库表名写进正文。"
        );
        String roleDef = "你是学员理论练习计划的最终作者，负责产出结构化学习建议。";
        String jsonSchema = "{\"sections\":[{\"key\":\"daily_volume\",\"title\":\"每日题量\",\"markdown\":\"...\"}]}";

        StablePrefixPromptBuilder.StablePrefixPrompt req1 = builder.build(
                new StablePrefixPromptBuilder.BuildRequest(
                        "v1",
                        roleDef,
                        sharedContract,
                        jsonSchema,
                        "备考科目一",
                        "本次分析范围内",
                        "2026-12-10 08:00:00",
                        "仅限当前学员本人",
                        Map.of("mock_exam_count", 5, "avg_score", 84),
                        "高速公路限速规则：最高车速不得超过120公里/小时",
                        null
                ));

        StablePrefixPromptBuilder.StablePrefixPrompt req2 = builder.build(
                new StablePrefixPromptBuilder.BuildRequest(
                        "v1",
                        roleDef,
                        sharedContract,
                        jsonSchema,
                        "冲刺科目四",
                        "本次分析范围内",
                        "2026-12-13 19:30:00",
                        "仅限当前学员本人",
                        Map.of("mock_exam_count", 18, "avg_score", 96),
                        null,
                        "知识检索未命中，已基于错题与模考事实生成"
                ));

        // Static prefix MUST be byte-for-byte identical and free of dynamic numbers/timestamps
        assertThat(req1.staticSystemPrefix()).isEqualTo(req2.staticSystemPrefix());
        assertThat(req1.prefixHash()).isEqualTo(req2.prefixHash()).hasSize(64);
        assertThat(req1.staticSystemPrefix())
                .contains(roleDef)
                .contains("严禁自己计算任何数字。")
                .contains(jsonSchema)
                .doesNotContain("2026-12-10")
                .doesNotContain("2026-12-13")
                .doesNotContain("84")
                .doesNotContain("96")
                .doesNotContain("备考科目一")
                .doesNotContain("冲刺科目四");

        // Dynamic user suffixes differ and carry each run's facts/evidence
        assertThat(req1.dynamicUserSuffix())
                .contains("备考科目一", "84", "高速公路限速规则", "2026-12-10 08:00:00")
                .doesNotContain("冲刺科目四");
        assertThat(req2.dynamicUserSuffix())
                .contains("冲刺科目四", "96", "知识检索未命中", "2026-12-13 19:30:00")
                .doesNotContain("备考科目一");

        Prompt springPrompt = req1.toSpringPrompt();
        assertThat(springPrompt.getInstructions()).hasSize(2);
    }
}
