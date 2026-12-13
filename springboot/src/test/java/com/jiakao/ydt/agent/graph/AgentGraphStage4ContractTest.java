package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-04 T4-3 / §7 / §12: Shared writing contract expansion & DAG schema validation tests.
 */
class AgentGraphStage4ContractTest {

    @Test
    void productionYamlDefinesSharedWritingContractAndValidDagAcrossAllFourGraphs() {
        AgentGraphConfigurationLoader loader = new AgentGraphConfigurationLoader(
                new ClassPathResource(AgentGraphConfigurationLoader.DEFAULT_RESOURCE_PATH));
        AgentGraphConfigurationLoader.LoadedGraphRegistry registry = loader.loadRegistry();

        assertThat(registry.contractVersion()).isEqualTo("v1");
        assertThat(registry.sharedContracts()).containsKey("writing");
        assertThat(registry.sharedContracts().get("writing")).isNotEmpty();

        List<AgentGraphDefinition> graphs = registry.graphs();
        validator().validate(graphs);

        assertThat(graphs).hasSize(4);
        for (AgentGraphDefinition graph : graphs) {
            AgentGraphDefinition.Expert author = graph.experts().stream()
                    .filter(AgentGraphDefinition.Expert::finalAuthor)
                    .findFirst()
                    .orElseThrow();

            assertThat(author.effectiveExecutionGroup()).isEqualTo(AgentGraphDefinition.Expert.GROUP_SYNTHESIS);
            assertThat(author.effectiveDependsOn()).isNotEmpty();
            assertThat(author.systemPrompt())
                    .as("Expanded prompt for %s must not keep unresolved contract placeholders", author.name())
                    .doesNotContain("${contract:")
                    .contains("不得把数据库表名写进正文")
                    .contains("严禁**自己算**任何数字")
                    .contains("严禁用示例/占位数据充数");

            List<AgentGraphDefinition.Expert> nonAuthors = graph.experts().stream()
                    .filter(e -> !e.finalAuthor())
                    .toList();
            assertThat(nonAuthors).allSatisfy(expert -> {
                assertThat(expert.effectiveExecutionGroup())
                        .isIn(AgentGraphDefinition.Expert.GROUP_FACTS, AgentGraphDefinition.Expert.GROUP_ENRICHMENT);
                assertThat(expert.effectiveDependsOn()).doesNotContain(author.name());
            });
        }

        // Snapshot check: every graph retains its role-specific headings after shared contract expansion
        Map<String, String> authorsByGraph = graphs.stream()
                .collect(Collectors.toMap(
                        AgentGraphDefinition::graphId,
                        g -> g.experts().stream()
                                .filter(AgentGraphDefinition.Expert::finalAuthor)
                                .findFirst()
                                .orElseThrow()
                                .systemPrompt()));
        assertThat(authorsByGraph.get("student_driving_graph"))
                .contains("## 每日题量", "## 复习频次", "## 错题类型分布", "## 薄弱章节分布",
                        "## 针对性练习动作", "## 每日练习建议", "## 下一步行动");
        assertThat(authorsByGraph.get("coach_teaching_graph"))
                .contains("## 本期教学重点", "## 按优先级排序的学员分组建议", "## 每个重点对应的训练动作", "## 复习节奏");
        assertThat(authorsByGraph.get("school_operation_graph"))
                .contains("## 运营结论", "## 优先级问题清单", "## 数据覆盖范围");
        assertThat(authorsByGraph.get("admin_governance_graph"))
                .contains("## 治理结论", "## 风险分级", "## 证据来源", "## 建议处置", "## 数据覆盖范围",
                        "## AI 治理检查中与本次编排自身相关的观察");
    }

    @Test
    void loaderExpandsSharedContractsInBothSupervisorAndExpertPrompts() {
        String yaml = """
                contract_version: "v1"
                shared_contracts:
                  routing_guard:
                    - "只做路由决策，不编造数据。"
                  writing:
                    - "严禁自己计算任何数字。"
                    - "不得把数据库表名写进正文。"
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: |
                        你是调度者。
                        ${contract:routing_guard}
                      instruction: 决定下一步。
                      allowed_targets: [fact_expert, author_expert, FINISH]
                    experts:
                      - name: fact_expert
                        description: 取证
                        system_prompt: 只读 COACH_FACTS，可从对话历史读上下文。
                        output_key: fact_digest
                        tools: [COACH_FACTS]
                        is_final_author: false
                        execution_group: facts
                        depends_on: []
                      - name: author_expert
                        description: 作者
                        system_prompt: |
                          最终报告。
                          ${contract:writing}
                        output_key: final_report
                        tools: []
                        is_final_author: true
                        execution_group: synthesis
                        depends_on: [fact_expert]
                    guardrails:
                      maxRounds: 10
                      maxLlmCalls: 24
                      maxTotalTokens: 60000
                """;

        List<AgentGraphDefinition> loaded = loadYaml(yaml);
        validator().validate(loaded);

        AgentGraphDefinition graph = loaded.get(0);
        assertThat(graph.supervisor().systemPrompt())
                .contains("只做路由决策，不编造数据。")
                .doesNotContain("${contract:");
        assertThat(graph.experts().get(1).systemPrompt())
                .contains("严禁自己计算任何数字。\n不得把数据库表名写进正文。")
                .doesNotContain("${contract:");
    }

    @Test
    void validatorRejectsUnresolvedContractPlaceholder() {
        String yaml = """
                contract_version: "v1"
                shared_contracts:
                  writing:
                    - "严禁编造数字。"
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: 你是调度者。
                      instruction: 决定下一步。
                      allowed_targets: [fact_expert, author_expert, FINISH]
                    experts:
                      - name: fact_expert
                        description: 取证
                        system_prompt: 只读 COACH_FACTS。
                        output_key: fact_digest
                        tools: [COACH_FACTS]
                        is_final_author: false
                      - name: author_expert
                        description: 作者
                        system_prompt: |
                          最终报告。
                          ${contract:missing_contract}
                        output_key: final_report
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: 10
                      maxLlmCalls: 24
                      maxTotalTokens: 60000
                """;

        List<AgentGraphDefinition> loaded = loadYaml(yaml);
        assertThatThrownBy(() -> validator().validate(loaded))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("coach_teaching_graph")
                .hasMessageContaining("${contract:missing_contract}");
    }

    @Test
    void loaderRejectsUnknownTopLevelYamlKey() {
        String yaml = """
                contract_version: "v1"
                unexpected_root_key: true
                graphs: []
                """;

        assertThatThrownBy(() -> loadYaml(yaml))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected_root_key");
    }

    @Test
    void legacyYamlWithoutExecutionGroupOrDependsOnRemainsValidWithDefaults() {
        List<AgentGraphDefinition> legacy = new AgentGraphConfigurationLoader(
                new ClassPathResource("agent-graphs-test.yml")).load();
        validator().validate(legacy);

        AgentGraphDefinition graph = legacy.get(0);
        AgentGraphDefinition.Expert fact = graph.experts().get(0);
        AgentGraphDefinition.Expert author = graph.experts().get(1);

        assertThat(fact.executionGroup()).isNull();
        assertThat(fact.effectiveExecutionGroup()).isEqualTo(AgentGraphDefinition.Expert.GROUP_FACTS);
        assertThat(fact.effectiveDependsOn()).isEmpty();

        assertThat(author.executionGroup()).isNull();
        assertThat(author.effectiveExecutionGroup()).isEqualTo(AgentGraphDefinition.Expert.GROUP_SYNTHESIS);
        assertThat(author.effectiveDependsOn()).isEmpty();
    }

    @Test
    void validatorRejectsSelfDependencyUnknownDependencyCycleAndDependencyOnFinalAuthor() {
        // 1. Self-dependency
        AgentGraphDefinition selfDep = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "facts", List.of("e1")),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of("e1")));
        assertThatThrownBy(() -> validator().validate(selfDep))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("depends_on")
                .hasMessageContaining("自身");

        // 2. Unknown / cross-graph dependency
        AgentGraphDefinition unknownDep = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "facts", List.of("student_profile_expert")),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of("e1")));
        assertThatThrownBy(() -> validator().validate(unknownDep))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("depends_on")
                .hasMessageContaining("student_profile_expert");

        // 3. Cycle (e1 -> e2 -> e1)
        AgentGraphDefinition cyclic = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "facts", List.of("e2")),
                new AgentGraphDefinition.Expert("e2", "d2", "prompt", "o2",
                        List.of("COACH_READINESS"), false, "facts", List.of("e1")),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of("e1", "e2")));
        assertThatThrownBy(() -> validator().validate(cyclic))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("depends_on")
                .hasMessageContaining("循环依赖");

        // 4. Final author depended on by another expert (must be at last stage)
        AgentGraphDefinition dependsOnAuthor = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "facts", List.of("author")),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of()));
        assertThatThrownBy(() -> validator().validate(dependsOnAuthor))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("depends_on")
                .hasMessageContaining("author");

        // 5. Duplicate dependency & blank execution_group
        AgentGraphDefinition dupDep = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "facts", List.of()),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of("e1", "e1")));
        assertThatThrownBy(() -> validator().validate(dupDep))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重复依赖");

        AgentGraphDefinition blankGroup = graphWithExperts(
                new AgentGraphDefinition.Expert("e1", "d1", "prompt", "o1",
                        List.of("COACH_FACTS"), false, "   ", List.of()),
                new AgentGraphDefinition.Expert("author", "da", "prompt", "oa",
                        List.of(), true, "synthesis", List.of("e1")));
        assertThatThrownBy(() -> validator().validate(blankGroup))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("execution_group");
    }

    @Test
    void loaderRejectsCamelCaseDagKeysOnExpertCard() {
        String yaml = """
                graphs:
                  - graphId: coach_teaching_graph
                    roleCode: COACH
                    agentType: COACH_TEACHING
                    supervisor:
                      name: coach_supervisor
                      system_prompt: 调度者
                      instruction: 决策
                      allowed_targets: [e1, author, FINISH]
                    experts:
                      - name: e1
                        description: d1
                        system_prompt: p1
                        output_key: o1
                        tools: [COACH_FACTS]
                        is_final_author: false
                        executionGroup: facts
                      - name: author
                        description: da
                        system_prompt: pa
                        output_key: oa
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: 10
                      maxLlmCalls: 24
                      maxTotalTokens: 60000
                """;
        assertThatThrownBy(() -> loadYaml(yaml))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("executionGroup");
    }

    private static List<AgentGraphDefinition> loadYaml(String text) {
        return new AgentGraphConfigurationLoader(
                new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8))).load();
    }

    private static AgentGraphDefinition graphWithExperts(AgentGraphDefinition.Expert... experts) {
        List<AgentGraphDefinition.Expert> expertList = List.of(experts);
        List<String> targets = new java.util.ArrayList<>(
                expertList.stream().map(AgentGraphDefinition.Expert::name).toList());
        targets.add("FINISH");
        return new AgentGraphDefinition(
                "coach_teaching_graph",
                "COACH",
                "COACH_TEACHING",
                new AgentGraphDefinition.Supervisor("coach_supervisor", "调度者", "决策", targets),
                expertList,
                new AgentGraphDefinition.Guardrails(10, 24, 60_000L));
    }

    private static AgentGraphConfigurationValidator validator() {
        Set<String> drivingTools = Set.of(
                StudentProfileTool.NAME, WrongBookTool.NAME, MockExamStatsTool.NAME, DrivingKnowledgeTool.NAME);
        Set<String> roleTools = new LinkedHashSet<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            roleTools.add(type.factToolName());
            roleTools.addAll(type.fixedToolNames());
        }
        AiAgentProperties properties = new AiAgentProperties();
        return new AgentGraphConfigurationValidator(
                drivingTools, roleTools, AgentGraphConfigurationValidator.featureFlags(properties));
    }
}
