package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * §16.1 的 {@code NarrativeFormatterFieldVerificationTest}：兼容格式化只写叙事字段、
 * 只调用一次，并按<b>字段值</b>逐个做事实校验（绝不校验序列化后的 JSON 信封）。
 */
class NarrativeFormatterFieldVerificationTest {

    private static final String DELIVERY = "学员甲 科目一 平均分 66 分，建议优先关注。";

    private static final String LEGAL_JSON = """
            {
              "summary": "当前范围有3条记录，建议优先关注",
              "priorities": [
                {"displayName": "学员甲", "priority": "HIGH", "evidence": ["科目一 66"],
                 "recommendation": "建议优先关注学员甲"}
              ],
              "recommendations": [
                {"priority": "HIGH", "text": "建议优先关注学员甲"}
              ],
              "actions": ["建议优先关注学员甲"],
              "situation": {
                "status": "ATTENTION",
                "headline": "当前范围需要关注",
                "detail": "学员甲 科目一 66",
                "signals": ["科目一 66"],
                "nextActions": ["建议优先关注学员甲"]
              },
              "warnings": ["仅覆盖近期可读取的理论记录"]
            }
            """;

    /** 同一份叙事字段，外加模型伪造的服务端字段：facts/coverage/sources/steps/学生统计/delivery。 */
    private static final String HOSTILE_JSON = """
            {
              "summary": "当前范围有3条记录，建议优先关注",
              "priorities": [
                {"displayName": "学员甲", "priority": "HIGH", "evidence": ["科目一 66"],
                 "recommendation": "建议优先关注学员甲"}
              ],
              "recommendations": [
                {"priority": "HIGH", "text": "建议优先关注学员甲"}
              ],
              "actions": ["建议优先关注学员甲"],
              "situation": {
                "status": "ATTENTION",
                "headline": "当前范围需要关注",
                "detail": "学员甲 科目一 66",
                "signals": ["科目一 66"],
                "nextActions": ["建议优先关注学员甲"]
              },
              "warnings": ["仅覆盖近期可读取的理论记录"],
              "delivery": "伪造的交付物",
              "facts": {"studentRisks": [{"displayName": "伪造学员"}]},
              "coverage": {"studentRiskRows": 99},
              "sources": [{"id": "forged"}],
              "steps": [{"tool": "FORGED", "status": "SUCCEEDED"}],
              "studentStats": {"examCount": 99}
            }
            """;

    private final RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();

    @Test
    void formatsOnceAndReceivesOnlyTheDeclaredInputBoundary() {
        AtomicInteger calls = new AtomicInteger();
        List<String> prompts = new ArrayList<>();
        AgentCompatibilityFormatter formatter = new AgentCompatibilityFormatter(prompt -> {
            calls.incrementAndGet();
            prompts.add(prompt);
            return LEGAL_JSON;
        });

        AgentCompatibilityFormatter.Narrative narrative = formatter.format(input());

        assertThat(calls).as("formatter 只允许一次模型调用").hasValue(1);
        assertThat(narrative.failed()).isFalse();
        assertThat(narrative.degradedFields()).isEmpty();
        assertThat(prompts.get(0))
                .contains(DELIVERY)
                .contains("COACH")
                .contains("TEACHING_PLAN")
                .contains("route>expert>author>finalize");
        // Task 1 的**元素形状契约**此前没有任何回归断言：删掉 ELEMENT_SHAPE_CONTRACT 全部测试照样绿，
        // 而它正是 D1 产出侧根因的修复（只列字段名 → 模型写成字符串数组 → 解析端读成 N 个空壳，
        // 线上 run 422 实测）。这里逐字钉住提示词必须说清"元素是对象"以及两个空值禁令。
        assertThat(prompts.get(0))
                .as("提示词必须保留元素形状契约，否则模型会退回字符串数组")
                .contains("priorities 是对象数组")
                .contains("recommendations 是对象数组")
                .contains("displayName 与 recommendation 不得为空")
                .contains("text 不得为空")
                .contains("无法确定具体优先项时不要输出 priorities 字段");

        assertThat(Arrays.stream(AgentCompatibilityFormatter.FormatterInput.class.getRecordComponents())
                .map(RecordComponent::getName))
                .as("格式化输入边界是结构性的：只有清洗后的 delivery、服务端事实/覆盖/来源、轨迹摘要、角色与分析类型")
                .containsExactly("graphId", "roleCode", "analysisType", "delivery",
                        "facts", "coverage", "sources", "trajectorySummary");
    }

    @Test
    void neverValidatesTheSerializedEnvelopeAsOneCandidate() {
        Set<String> allowed = verifier.deliveryAllowedTokens(FinalAuthorTrustedDataVerifierTest.facts());

        assertThat(verifier.isSafe(LEGAL_JSON, allowed, null))
                .as("把整份 JSON 信封喂进事实校验，字段名本身会被判为不安全")
                .isFalse();

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(LEGAL_JSON).format(input());

        assertThat(narrative.failed()).isFalse();
        assertThat(narrative.degradedFields()).isEmpty();
        assertThat(narrative.summary()).isEqualTo("当前范围有3条记录，建议优先关注");
        assertThat(narrative.priorities()).hasSize(1);
        assertThat(narrative.recommendations()).hasSize(1);
        assertThat(narrative.actions()).containsExactly("建议优先关注学员甲");
        assertThat(narrative.situation()).isNotNull();
        assertThat(narrative.warnings()).containsExactly("仅覆盖近期可读取的理论记录");
    }

    @Test
    void degradesOnlyTheNarrativeFieldThatFailsTheFactConstraint() {
        String json = LEGAL_JSON.replace(
                "\"summary\": \"当前范围有3条记录，建议优先关注\"",
                "\"summary\": \"当前范围有99条记录，建议优先关注\"");

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.degradedFields()).containsExactly("summary");
        assertThat(narrative.summary()).isEmpty();
        assertThat(narrative.recommendations()).hasSize(1);
        assertThat(narrative.actions()).containsExactly("建议优先关注学员甲");
        assertThat(narrative.warnings()).containsExactly("仅覆盖近期可读取的理论记录");
        assertThat(narrative.situation()).isNotNull();
        assertThat(narrative.failed()).as("单字段失败不是整次格式化失败").isFalse();
    }

    @Test
    void degradesAFieldThatBindsANumberOfAnotherFactRow() {
        String json = LEGAL_JSON.replace("\"evidence\": [\"科目一 66\"]",
                "\"evidence\": [\"科目一 75\"]");

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.degradedFields()).containsExactly("priorities");
        assertThat(narrative.priorities()).isEmpty();
        assertThat(narrative.summary()).isEqualTo("当前范围有3条记录，建议优先关注");
    }

    @Test
    void keepsServerFactsCoverageSourcesAndStepsWhenTheModelTriesToOverrideThem() {
        RoleAgentAnalysisResponse serverBase = serverBase();

        AgentGraphResultAssembler assembler =
                new AgentGraphResultAssembler(verifier, formatterReturning(HOSTILE_JSON));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);

        assertThat(response.delivery()).as("delivery 的唯一权威来源是已清洗的作者文本").isEqualTo(DELIVERY);
        assertThat(response.facts()).isEqualTo(serverBase.facts());
        assertThat(response.coverage()).isEqualTo(serverBase.coverage());
        assertThat(response.sources()).isEqualTo(serverBase.sources());
        assertThat(response.steps()).isEqualTo(serverBase.steps());
        assertThat(response.facts().studentRisks().get(0).displayName()).isEqualTo("学员甲");
        assertThat(response.delivery()).doesNotContain("伪造");
    }

    @Test
    void keepsTheDeliveryAndServerFactsAndMarksTheRunDegradedWhenTheFormatterFails() {
        RoleAgentAnalysisResponse serverBase = serverBase();

        AgentCompatibilityFormatter failing = new AgentCompatibilityFormatter(prompt -> {
            throw new IllegalStateException("provider down");
        });
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(verifier, failing);
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        assertThat(assembly.narrative().failed()).isTrue();
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.FORMATTER_FAILURE);
        assertThat(assembly.run().delivery())
                .startsWith(AgentGraphResult.DEGRADE_LABEL)
                .contains(DELIVERY);

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);
        assertThat(response.delivery()).contains(DELIVERY);
        assertThat(response.facts()).isEqualTo(serverBase.facts());
        assertThat(response.degraded()).isTrue();
    }

    @Test
    void projectsTheFormatterSummaryOntoStudentAdviceAndLeavesTheStructuredFieldsAlone() {
        AgentGraphResultAssembler assembler =
                new AgentGraphResultAssembler(verifier, formatterReturning(LEGAL_JSON));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("student_driving_graph", "STUDENT"), null));

        DrivingAgentResponse serverFacts = new DrivingAgentResponse(
                1, "旧建议", false, false, null, null, List.of(), List.of(), 0, "NOT_EXECUTED");
        DrivingAgentResponse projected = assembler.attachDelivery(serverFacts, assembly);

        assertThat(projected.getDelivery()).as("delivery 是唯一权威来源").isEqualTo(DELIVERY);
        assertThat(projected.getAdvice())
                .as("学生 advice 是 formatter 短摘要的投影")
                .isEqualTo(assembly.narrative().summary());
        assertThat(projected.getExamCount()).isZero();
        assertThat(projected.isDegraded()).isFalse();
    }

    @Test
    void degradesTheRunWhenTheFormatterFailsAfterASuccessfulRetry() {
        RoleAgentAnalysisResponse serverBase = serverBase();
        AgentCompatibilityFormatter failing = new AgentCompatibilityFormatter(prompt -> {
            throw new IllegalStateException("provider down");
        });
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(verifier, failing);
        AtomicInteger retries = new AtomicInteger();

        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request("学员甲 科目一 平均分 99 分",
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"),
                        (constraint, previousDelivery, factDigest) -> {
                            retries.incrementAndGet();
                            return DELIVERY;
                        }));

        assertThat(retries).hasValue(1);
        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.narrative().failed()).isTrue();
        assertThat(assembly.run().status())
                .as("重试成功后的格式化失败必须与直接路径同构地降级（Important 1）")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().degraded()).isTrue();
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.FORMATTER_FAILURE);

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);
        assertThat(response.delivery()).contains(DELIVERY);
        assertThat(response.degraded()).isTrue();
    }

    /**
     * <strong>2026-09-18 用户要求</strong>：交付物里不得出现真实的数据库字段名与代码字段名。
     *
     * <p>实测（runs 215/217/218/219/221/222）四个角色的报告都会写"来自 {@code exam_stats_digest}"
     * 这类<em>内部 output key</em>，个别运行还带出过程编号（{@code 20240510}）。这类标识符有两个害处：
     * 一是用户看不懂的专业词汇，二是给不法用户提供了探测表名/字段名的线索。</p>
     *
     * <p>清洗必须发生在<strong>交付物落库与返回之前</strong>的唯一点（{@code cleanDelivery}），
     * 因此这里断言的是装配结果本身。</p>
     */
    @Test
    void replacesInternalKeysAndTableNamesWithReadableWordsInTheDelivery() {
        String noisy = "依据 exam_stats_digest 与 school_load_digest 的记录，"
                + "从 biz_mock_exam 与 sys_student 取数：学员甲 科目一 平均分 66 分，"
                + "编号 20240510 已核对。";
        AgentGraphResult noisyRun = new AgentGraphResult(
                "coach_teaching_graph",
                AgentGraphResult.STATUS_COMPLETED,
                noisy,
                new AgentOrchestration(
                        "coach_teaching_graph", "COACH", 4, 6, 1200, 400, 1600,
                        "teaching_plan_author", "", false, ""),
                List.of());

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(new AgentGraphResultAssembler.AssemblyRequest(
                        noisyRun,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"),
                        "TEACHING_PLAN",
                        FinalAuthorTrustedDataVerifierTest.facts(),
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                        List.of(),
                        "route>expert>author>finalize",
                        null));

        String delivery = assembly.run().delivery();
        // 注意：这段文本含事实外的编号，因此装配出口是"带标注的降级 + 原文"，
        // 断言必须落在 delivery 上（而不是先断言 status），否则原文根本没被读到。
        assertThat(delivery)
                .as("delivery=%s", delivery)
                .doesNotContain("exam_stats_digest")
                .doesNotContain("school_load_digest")
                .doesNotContain("_digest")
                .doesNotContain("biz_mock_exam")
                .doesNotContain("sys_student")
                .doesNotContain("biz_")
                .doesNotContain("sys_")
                .doesNotContain("20240510")
                .as("真实事实必须逐字保留（清洗只替换内部标识符，不改数据）")
                .contains("平均分 66 分");
    }

    @Test
    void keepsTheInformativeRedactedReasonWhenTheFormatterModelFails() {
        AgentCompatibilityFormatter failing = new AgentCompatibilityFormatter(prompt -> {
            throw new IllegalStateException("provider down");
        });

        AgentCompatibilityFormatter.Narrative narrative = failing.format(input());

        assertThat(narrative.failed()).isTrue();
        assertThat(narrative.failureReason())
                .as("Minor 5：降级原因必须能说清是哪一类失败")
                .contains("IllegalStateException")
                .contains("provider down")
                .doesNotContain("13800138000");
    }

    @Test
    void doesNotRunTheFormatterOnAnAlreadyDegradedRun() {
        AtomicInteger calls = new AtomicInteger();
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(
                verifier, new AgentCompatibilityFormatter(prompt -> {
                    calls.incrementAndGet();
                    return LEGAL_JSON;
                }));
        AgentGraphResult degradedRun = new AgentGraphResult(
                "coach_teaching_graph",
                AgentGraphResult.STATUS_DEGRADED,
                "[降级]本次运行提前结束（maxLlmCalls）：预算耗尽；以下为降级输出。",
                new AgentOrchestration(
                        "coach_teaching_graph", "COACH", 4, 24, 1200, 400, 1600,
                        "teaching_plan_author", "maxLlmCalls", true, "预算耗尽"),
                List.of());

        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                new AgentGraphResultAssembler.AssemblyRequest(
                        degradedRun,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"),
                        "TEACHING_PLAN",
                        FinalAuthorTrustedDataVerifierTest.facts(),
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                        List.of(),
                        "route>expert>author>finalize",
                        null));

        assertThat(calls).as("Minor 1：兼容格式化只在成功交付物之后运行").hasValue(0);
        assertThat(assembly.narrative().failed()).isFalse();
        // C1：降级结果不再原样透传（交付物必须先过 §10.1.1③ 的脱敏），因此这里断言的是
        // "除 delivery 的脱敏副本之外逐字段等价"，而不是同一个实例；非敏感的降级文本逐字不变。
        assertThat(assembly.run()).isNotSameAs(degradedRun);
        assertThat(assembly.run().graphId()).isEqualTo(degradedRun.graphId());
        assertThat(assembly.run().status()).isEqualTo(degradedRun.status());
        assertThat(assembly.run().delivery())
                .as("非敏感降级文本脱敏后逐字不变")
                .isEqualTo(degradedRun.delivery());
        assertThat(assembly.run().orchestration()).isEqualTo(degradedRun.orchestration());
        assertThat(assembly.run().trajectory()).isEqualTo(degradedRun.trajectory());
        assertThat(assembly.run().orchestration().guardrailTripped()).isEqualTo("maxLlmCalls");
    }

    /**
     * <strong>2026-09-18 线上缺陷回归</strong>：{@code incomplete}（作者没产出交付物）的运行必须让
     * <em>角色响应</em>标成降级。
     *
     * <p>为什么这条必须单独测：{@code AgentGraphResult.degraded()} 只认 {@code DEGRADED}，
     * 而装配层过去用它当"这次运行算不算失败"的判据，于是 {@code incomplete} 一路通过
     * {@code AgentGraphExecutionService} 落库成 {@code status=SUCCEEDED / degraded=0}——
     * 线上 runs 89/94/95 就是这样让用户拿到"成功"却是空报告的。</p>
     */
    @Test
    void anIncompleteRunMarksTheRoleResponseDegradedInsteadOfSuccessful() {
        AgentGraphResult incompleteRun = new AgentGraphResult(
                "school_operation_graph",
                AgentGraphResult.STATUS_INCOMPLETE,
                "[降级]本次运行未产出交付物：final author operations_author 在运行预算内没有产出内容；以下为降级输出。",
                new AgentOrchestration(
                        "school_operation_graph", "SCHOOL", 8, 20, 11000, 537, 11947,
                        "operations_author", "", false, ""),
                List.of());
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler.Assembly(
                incompleteRun, AgentCompatibilityFormatter.Narrative.empty(), false, "");

        RoleAgentAnalysisResponse serverFacts = new RoleAgentAnalysisResponse(
                94L, "SCHOOL_OPERATION", "OPERATIONS_PULSE", "ANALYZED", false,
                "本驾校运营数据", java.time.LocalDateTime.now(), "服务端基线的摘要",
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null,
                com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts.empty(),
                RoleAgentCoverage.empty(), List.of());

        RoleAgentAnalysisResponse response = new AgentGraphResultAssembler()
                .attachDelivery(serverFacts, assembly);

        assertThat(incompleteRun.degraded())
                .as("它本身不是显式降级（轨迹导出里的降级率不该被它拉高）")
                .isFalse();
        assertThat(response.degraded())
                .as("但响应必须标降级，否则会被落库成 SUCCEEDED/degraded=0")
                .isTrue();
        assertThat(response.resultState())
                .as("已有结论的运行降级后是 PARTIAL，而不是仍然 ANALYZED")
                .isEqualTo("PARTIAL");
        assertThat(response.priorities())
                .as("作者没产出时没有任何结构化优先项——这正是页面只显示空数组的原因")
                .isEmpty();
    }

    /**
     * <strong>2026-09-18 线上 runs 150/154</strong>：作者偶发只吐出一段"围栏包裹的裸清单"
     * （40 字符的教练姓名列表）而不是报告，两次都以 {@code SUCCEEDED / degraded=false} 落库，
     * 页面一片空白——事实门禁放行它，因为清单里每个名字都真实存在。
     *
     * <p>判据刻意取窄：只认"整段被代码围栏包住、内部没有散文句、且体量很小"，
     * 因此不会碰合法的短报告（前两轮的"长度闸/结构闸"每次都误杀 13 处短交付物）。</p>
     */
    @Test
    void aFencedBareListIsNotAReport() {
        assertThat(AgentGraphResultAssembler.isFencedBareList(
                "```markdown\n王建国  \n李志强  \n张伟  \n刘洋  \n陈明\n```"))
                .as("run 150/154 的实测形状必须被识别")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isFencedBareList("```\nEXAM_STATS\nWRONG_BOOK\n```"))
                .as("其它裸清单同样识别")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isFencedBareList(
                "```markdown\n| 序号 | 姓名 | 状态 |\n|------|------|------|\n"
                        + "| 1    | 金萱 | 已确认 |\n| 2    | 元飞 | 已确认 |\n```"))
                .as("线上 run 161 的形状：围栏里的姓名表也是裸清单")
                .isTrue();
        // 合法交付物一律放行
        assertThat(AgentGraphResultAssembler.isFencedBareList(DELIVERY))
                .as("正常报告不在围栏里")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isFencedBareList("学员甲：最近模拟成绩 55，平均分 58。"))
                .as("短但成句的小结不受影响")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isFencedBareList("教练甲的交付物")).isFalse();
        assertThat(AgentGraphResultAssembler.isFencedBareList(""))
                .as("空串由'未产出'出口处理")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isFencedBareList(null)).isFalse();
        assertThat(AgentGraphResultAssembler.isFencedBareList(
                "```markdown\n# 报告\n\n## 结论\n本次无异常。\n```"))
                .as("围栏内有散文句 → 不是裸清单")
                .isFalse();
    }

    /**
     * <strong>2026-09-18 线上 runs 152/153</strong>：重试拿到的可能是模型在向我们<em>索要数据</em>的
     * 元对话，而不是交付物。实测原句："请提供具体的服务端事实内容（例如：姓名列表、有效数字范围、
     * 合法状态值等）以及原始交付物…，否则无法准确识别…"。
     * 这类文本此前会被当成交付物再校验一次（当然不合格），既掩盖"重试没产出"，又白烧一次调用。
     */
    @Test
    void aHelpRequestFromTheModelIsNotADelivery() {
        String realMetaRequest = "请提供具体的服务端事实内容（例如：姓名列表、有效数字范围、合法状态值等）"
                + "以及原始交付物（特别是第13行上下文），否则无法准确识别哪些姓名、数字与状态属于服务端事实，"
                + "也无法判断“0”为何未被接受。";
        assertThat(AgentGraphResultAssembler.isMetaRequest(realMetaRequest))
                .as("实测的求助文本必须被识别")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isMetaRequest("请给出服务端事实清单，否则无法校验。"))
                .isTrue();
        assertThat(AgentGraphResultAssembler.isMetaRequest(""))
                .as("空串不是元对话，是'没有产出'")
                .isFalse();
        // 正常报告里出现"无法判断"是允许的（例如"因缺少 X 无法判断 Y"），只要它有足够体量。
        String report = "# 驾校运营报告\n\n## 运营结论\n" + "因缺少学员入学时间，无法判断负载差异是否合理。".repeat(20);
        assertThat(AgentGraphResultAssembler.isMetaRequest(report))
                .as("正常报告不会因为一句'无法判断'被误判成求助")
                .isFalse();
    }

    @Test
    void alignsNarrativeFieldNumbersWithTheDeliveryGate() {
        String json = LEGAL_JSON.replace("科目一 66", "科目一 66.0");

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.degradedFields())
                .as("Minor 3：事实里的 66 与字段里写出的 66.0 是同一个数")
                .isEmpty();
        assertThat(narrative.priorities()).hasSize(1);
        assertThat(narrative.situation()).isNotNull();
    }

    @Test
    void recordsTypeMismatchedAndUnknownEnvelopeFieldsInsteadOfIgnoringThem() {
        String json = """
                {
                  "summary": ["不是字符串"],
                  "facts": {"studentRisks": []},
                  "coverage": {"studentRiskRows": 1},
                  "unknownKey": "x",
                  "warnings": ["仅覆盖近期可读取的理论记录"]
                }
                """;

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.degradedFields())
                .as("Minor 4：§10.1 的结构校验必须留下痕迹，而不是静默丢弃")
                .contains("summary", "facts", "coverage", "unknownKey");
        assertThat(narrative.summary()).isEmpty();
        assertThat(narrative.warnings()).containsExactly("仅覆盖近期可读取的理论记录");
    }

    @Test
    void treatsExplicitNullNarrativeValuesAsAbsent() {
        String json = """
                {
                  "summary": null,
                  "situation": null,
                  "actions": null,
                  "facts": null,
                  "warnings": ["仅覆盖近期可读取的理论记录"]
                }
                """;

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.degradedFields())
                .as("Minor 2：显式 null 与没有给这个字段是同一件事，不该产生多余告警")
                .isEmpty();
        assertThat(narrative.failed()).isFalse();
        assertThat(narrative.summary()).isEmpty();
        assertThat(narrative.warnings()).containsExactly("仅覆盖近期可读取的理论记录");
    }

    /**
     * <strong>用户 2026-09-20：数据告警里的英文字段名一律口语化。</strong>
     *
     * <p>实测：{@code mergeWarnings} 把降级字段名原样拼进「兼容格式化字段未通过事实校验：…」，
     * 用户读到的是 {@code summary、priorities、recommendations、actions、situation、warnings}
     * 这串英文。Task 1 让 {@code priorities}/{@code recommendations} 也走回落之后这条告警触发得更频繁，
     * 因此它必须汉化（R7：告警本身保留，只换字段名）。</p>
     *
     * <p>字典<strong>未命中</strong>的字段名不允许直出：必须继续走既有的
     * {@code readableIdentifiers} 兜底（内部 output key / 真实表名 / 示例编号 → 中文说法），
     * 否则模型自取的任意键名就能把英文标识符重新带回告警里。</p>
     */
    @Test
    void warningFieldNamesBecomeChineseAndUnknownKeysStillFallBackToReadableText() {
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(verifier, formatterReturning("""
                {"summary": 1, "priorities": "x", "recommendations": "x", "actions": "x",
                 "situation": "x", "warnings": "x", "exam_stats_digest": 1}
                """));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        String warnings = String.join(" | ", assembler.attachDelivery(serverBase(), assembly).warnings());
        assertThat(warnings)
                .as("warnings=%s", warnings)
                .contains("兼容格式化字段未通过事实校验")
                .contains("结论摘要")
                .contains("优先事项")
                .contains("建议")
                .contains("下一步行动")
                .contains("当前状态")
                .contains("提示")
                .doesNotContain("summary")
                .doesNotContain("priorities")
                .doesNotContain("recommendations")
                .doesNotContain("actions")
                .doesNotContain("situation")
                .doesNotContain("warnings")
                // 字典未命中 → 复用既有 readableIdentifiers：exam_stats_digest → 「模拟考试数据」。
                .contains("模拟考试数据")
                .doesNotContain("exam_stats_digest")
                .doesNotContain("_digest");
    }

    @Test
    void redactsAndBoundsModelSuppliedKeyNamesInTheUserVisibleWarning() {
        String hostileKey = "13800138000" + "x".repeat(500);
        String json = "{\"" + hostileKey + "\": \"x\"}";
        AgentGraphResultAssembler assembler =
                new AgentGraphResultAssembler(verifier, formatterReturning(json));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        assertThat(assembly.narrative().degradedFields()).contains(hostileKey);

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase(), assembly);

        String warnings = String.join(" | ", response.warnings());
        assertThat(warnings)
                .as("Minor 1：模型自取的键名必须先脱敏、再限长才允许进入用户可见字段")
                .contains("兼容格式化字段未通过事实校验")
                .doesNotContain("13800138000");
        assertThat(response.warnings())
                .allSatisfy(warning -> assertThat(warning.codePointCount(0, warning.length()))
                        .isLessThanOrEqualTo(256));
    }

    /**
     * <strong>2026-09-20 线上缺陷 D1（runs 421/422/423）</strong>：模型把 {@code priorities} 写成
     * <em>字符串数组</em>（run 422 轨迹 {@code seq=4} 原文 {@code "priorities": ["补全学员风险行…", …]}）。
     *
     * <p>旧实现按对象读 {@code displayName}/{@code priority}/{@code recommendation}/{@code evidence}，
     * 在 {@code TextNode} 上全部取空 ⇒ {@code concat(...)} 是空串 ⇒ {@code acceptedElement("")} 放行
     * ⇒ 产出 N 个全空的 {@link com.jiakao.ydt.agent.role.model.RoleAgentPriority}。而"非空"又让
     * {@code AgentGraphResultAssembler:885-886} 的服务端优质回落被跳过，页面因此显示空优先项。</p>
     *
     * <p>元素不是对象就是"形状不对"，必须整字段 fail-closed：返回空列表 + 降级标记。</p>
     */
    @Test
    void prioritiesAsStringArrayYieldsNoNarrativePriorities() {
        AgentCompatibilityFormatter.Narrative narrative = formatterReturning("""
                {"priorities": ["补全学员风险行", "接入细粒度刷题日志"]}
                """).format(input());

        assertThat(narrative.priorities())
                .as("字符串元素不是优先级对象，绝不允许被解析成空壳优先项")
                .isEmpty();
        assertThat(narrative.degradedFields())
                .as("形状不符必须留下降级痕迹，而不是静默产出空列表")
                .contains("priorities");
    }

    /** 形状对但内容全空的元素同样不得通过：这是"空壳对象"这条路。 */
    @Test
    void allBlankPriorityObjectYieldsNoNarrativePriorities() {
        AgentCompatibilityFormatter.Narrative narrative = formatterReturning("""
                {"priorities": [{"displayName": "", "priority": "", "evidence": [], "recommendation": ""}]}
                """).format(input());

        assertThat(narrative.priorities()).isEmpty();
        assertThat(narrative.degradedFields()).contains("priorities");
    }

    /**
     * 回归保护：改过头会把合法的对象数组也一起拒掉。这里同时钉住"合法元素照旧逐字通过"
     * 与"没有被顺带记成降级"。
     */
    @Test
    void wellFormedPrioritiesSurvive() {
        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(LEGAL_JSON).format(input());

        assertThat(narrative.failed()).isFalse();
        assertThat(narrative.priorities()).hasSize(1);
        assertThat(narrative.priorities().get(0).displayName()).isEqualTo("学员甲");
        assertThat(narrative.priorities().get(0).priority()).isEqualTo("HIGH");
        assertThat(narrative.priorities().get(0).recommendation()).isEqualTo("建议优先关注学员甲");
        assertThat(narrative.recommendations()).hasSize(1);
        assertThat(narrative.degradedFields()).isEmpty();
    }

    /** {@code recommendations} 与 {@code priorities} 同构：空壳对象 ⇒ 空列表 + 降级标记。 */
    @Test
    void recommendationsAsBlankObjectsYieldNothing() {
        // 只清空 recommendations 那一个元素的两个值：替换锚点带着缩进与整行形状，
        // 因此不会误伤 priorities 元素里同名的 "priority": "HIGH"（LEGAL_JSON 里出现两次）。
        // 后面那条 priorities hasSize(1) 的断言正是钉住这一点。
        String json = LEGAL_JSON.replace(
                "    {\"priority\": \"HIGH\", \"text\": \"建议优先关注学员甲\"}",
                "    {\"priority\": \"\", \"text\": \"\"}");
        assertThat(json)
                .as("锚点必须恰好命中 recommendations 元素一次")
                .contains("\"recommendations\": [\n    {\"priority\": \"\", \"text\": \"\"}\n  ]");
        assertThat(json)
                .as("priorities 元素必须原样保留（否则这条用例会在错误的输入上通过）")
                .contains("\"displayName\": \"学员甲\", \"priority\": \"HIGH\"");

        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(json).format(input());

        assertThat(narrative.recommendations()).isEmpty();
        assertThat(narrative.degradedFields()).contains("recommendations");
        assertThat(narrative.priorities())
                .as("recommendations 的降级不得牵连已经通过的 priorities")
                .hasSize(1);
    }

    /**
     * D1 的端到端断言：整条链路上，格式化器返回空列表之后，
     * {@code AgentGraphResultAssembler:885-886} 的<em>既有</em>回落逻辑必须接手，
     * 把它换回服务端算出的优先项 —— 而且拿到的就是那份服务端基线本身。
     *
     * <p>这一条刻意不改装配器（不新增分支）：它证明"格式化器 fail-closed 就够了"。</p>
     */
    @Test
    void stringArrayPrioritiesFallBackToServerFacts() {
        String json = """
                {"priorities": ["补全学员风险行", "接入细粒度刷题日志"],
                 "recommendations": ["优先补全学员风险行"]}
                """;
        RoleAgentAnalysisResponse serverBase = serverBase();
        assertThat(serverBase.priorities())
                .as("用例前提：服务端基线必须真的有优先项可回落，否则这条断言会假通过")
                .isNotEmpty();
        assertThat(serverBase.recommendations()).isNotEmpty();

        AgentGraphResultAssembler assembler =
                new AgentGraphResultAssembler(verifier, formatterReturning(json));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));
        assertThat(assembly.narrative().degradedFields())
                .as("字符串数组必须被判为降级，回落才有依据")
                .contains("priorities", "recommendations");

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);

        assertThat(response.priorities())
                .as("页面拿到的必须是服务端优先项，而不是 N 个全空壳")
                .isEqualTo(serverBase.priorities());
        assertThat(response.recommendations()).isEqualTo(serverBase.recommendations());
        assertThat(response.priorities())
                .allSatisfy(priority -> assertThat(priority.displayName()).isNotBlank());
    }

    /**
     * Finding 1（review round 1，与 D1 同一条口径）：{@code situation} 有<em>同一个</em>空壳漏洞。
     *
     * <p>{@code situation()} 只挡 {@code !isObject || isEmpty}，而 {@code acceptedElement} 对全空白
     * 列表直接放行（{@code joined.length() == 0}），于是 {@code {"situation":{"status":"ATTENTION"}}
     * 会变成 {@code RoleAgentSituation("ATTENTION","","",[],[])}。装配器
     * {@code AgentGraphResultAssembler:892-893} 的回落判据是 <strong>null</strong>，空壳会被留下并顶掉
     * 服务端算好的 situation —— 与 priorities 的"空壳屏蔽回落"完全同形。</p>
     */
    @Test
    void situationWithOnlyAStatusFallsBackToTheServerBaseline() {
        RoleAgentAnalysisResponse serverBase = serverBase();
        assertThat(serverBase.situation())
                .as("用例前提：服务端基线必须真的有 situation 可回落，否则这条断言会假通过")
                .isNotNull();
        assertThat(serverBase.situation().headline())
                .as("回落目标必须有真实内容，不能是另一个空壳")
                .isNotBlank();

        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(
                verifier, formatterReturning("{\"situation\":{\"status\":\"ATTENTION\"}}"));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        assertThat(assembly.narrative().situation())
                .as("只剩 status 的 situation 没有可展示叙事，必须整体拒绝而不是留下空壳")
                .isNull();
        assertThat(assembly.narrative().degradedFields()).contains("situation");

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);

        assertThat(response.situation())
                .as("装配器是 null 判据，空壳一旦留下就会屏蔽服务端基线；这里必须拿到基线本身")
                .isEqualTo(serverBase.situation());
        assertThat(response.situation().headline()).isNotBlank();
        assertThat(response.situation().detail()).isNotBlank();
    }

    /** 配对回归：有真实叙事的 situation 照旧通过（防止 Finding 1 的守卫改过头）。 */
    @Test
    void aWellFormedSituationStillSurvives() {
        AgentCompatibilityFormatter.Narrative narrative = formatterReturning(LEGAL_JSON).format(input());

        assertThat(narrative.situation()).isNotNull();
        assertThat(narrative.situation().status()).isEqualTo("ATTENTION");
        assertThat(narrative.situation().headline()).isEqualTo("当前范围需要关注");
        assertThat(narrative.situation().detail()).isEqualTo("学员甲 科目一 66");
        assertThat(narrative.situation().signals()).containsExactly("科目一 66");
        assertThat(narrative.situation().nextActions()).containsExactly("建议优先关注学员甲");
        assertThat(narrative.degradedFields()).doesNotContain("situation");
    }

    /**
     * Finding 1 第 4 点：{@code strings()}（{@code actions}/{@code warnings}）<strong>没有</strong>同一个
     * 空壳漏洞，因此刻意<em>不改</em>它（review 要求"只修确实会屏蔽服务端数据的字段"）。
     *
     * <p>不成立的机理：{@code stringValues()} 会把空白字符串过滤掉，所以 {@code ["",""]} 折叠成
     * <strong>空列表</strong>（而不是 {@code priorities} 那种"非空列表里装着 N 个空壳"——
     * 那种非空列表才会顶掉装配器的 {@code isEmpty()} 回落）。空列表在装配器里恰好等于"什么都没给"：
     * {@code actions} 走 {@code isEmpty() -> null}，随后由 {@link RoleAgentAnalysisResponse} 的
     * 紧凑构造器 {@code normalizeActions} <strong>从已校验的叙事重新派生</strong>；
     * {@code warnings} 走 {@code mergeWarnings(...)} —— 它是<strong>合并</strong>而不是替换，
     * 服务端告警照旧保留。</p>
     *
     * <p>这条用例把上述判断钉成事实：模型给全空字符串数组时，叙事侧两个字段都是空列表，
     * 而最终响应里服务端的告警与一份非空的动作清单都还在——没有任何服务端数据被空壳顶掉。</p>
     */
    @Test
    void allBlankStringArraysNeverMaskServerActionsOrWarnings() {
        RoleAgentAnalysisResponse serverBase = serverBase();
        assertThat(serverBase.actions())
                .as("用例前提：服务端基线的 actions 是由它自己的推荐项/情况派生出来的真实清单")
                .isNotEmpty();
        assertThat(serverBase.warnings())
                .as("用例前提：服务端基线必须真的带告警，才能证明它没有被空数组顶掉")
                .containsExactly("仅覆盖近期可读取的理论记录");

        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(
                verifier, formatterReturning("{\"actions\": [\"\", \"\"], \"warnings\": [\"\", \"\"]}"));
        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                FinalAuthorTrustedDataVerifierTest.request(DELIVERY,
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), null));

        assertThat(assembly.narrative().actions())
                .as("stringValues() 过滤空白 ⇒ 空列表，而不是非空的空壳列表（这就是它不屏蔽回落的原因）")
                .isEmpty();
        assertThat(assembly.narrative().warnings()).isEmpty();

        RoleAgentAnalysisResponse response = assembler.attachDelivery(serverBase, assembly);

        assertThat(response.warnings())
                .as("warnings 是合并而非替换：服务端告警必须原样保留")
                .contains("仅覆盖近期可读取的理论记录");
        assertThat(response.actions())
                .as("actions 空列表在装配器里等价于\"什么都没给\"：由已校验叙事重新派生，而不是被空壳清空")
                .isNotEmpty()
                .allSatisfy(action -> assertThat(action).isNotBlank());
    }

    private RoleAgentAnalysisResponse serverBase() {
        RoleAgentResultAssembler serverAssembler = new RoleAgentResultAssembler();
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L,
                "本人名下且同校的报名学员");
        return serverAssembler.assemble(
                7L, scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                FinalAuthorTrustedDataVerifierTest.facts(),
                List.of(new AiAgentToolTrace("COACH_FACTS", "SUCCEEDED", null)));
    }

    private AgentCompatibilityFormatter formatterReturning(String reply) {
        return new AgentCompatibilityFormatter(prompt -> reply);
    }

    private AgentCompatibilityFormatter.FormatterInput input() {
        return new AgentCompatibilityFormatter.FormatterInput(
                "coach_teaching_graph",
                "COACH",
                "TEACHING_PLAN",
                DELIVERY,
                FinalAuthorTrustedDataVerifierTest.facts(),
                RoleAgentCoverage.empty(),
                List.of(new AiSource("question:9", 9L, 1, "交通标志", 0.91f)),
                "route>expert>author>finalize");
    }
}
