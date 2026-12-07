package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 生产 YAML 角色卡合同的绑定、语义与 fail-fast 契约。
 *
 * <p>绑定层（未知键 / 缺失必填键 / supervisor 越权键）通过
 * {@link GraphTestContext#runWithYaml} 真实触发上下文启动失败；
 * 语义层（闭集目标、final author、output_key、prompt、工具归属、开关映射）由
 * {@link AgentGraphConfigurationValidator} 以逐个构造的非法定义驱动。</p>
 */
class RoleCardConfigTest {

    private static final String PRODUCTION_YAML = "agent-graphs.yml";

    /**
     * 最小合法图，用作每个非法用例的基线；工具名与角色归属都取自服务端注册表。
     */
    private static final String MINIMAL_YAML = """
            graphs:
              - graphId: coach_teaching_graph
                roleCode: COACH
                agentType: COACH_TEACHING
                supervisor:
                  name: coach_supervisor
                  system_prompt: |
                    你是教练教学 Agent 的调度者，只做路由决策。
                  instruction: 决定下一步调用哪个专家，或返回 FINISH。
                  allowed_targets: [first_expert, author, FINISH]
                experts:
                  - name: first_expert
                    description: 读取教练名下事实
                    system_prompt: |
                      只允许调用 COACH_FACTS，输出事实、覆盖范围与缺失项。
                    output_key: first_digest
                    tools: [COACH_FACTS]
                    is_final_author: false
                  - name: author
                    description: 产出本图最终交付物
                    system_prompt: |
                      只能引用已确认事实，写明数据覆盖范围与缺失项。
                    output_key: coach_teaching_report
                    tools: []
                    is_final_author: true
                guardrails:
                  maxRounds: 10
                  maxLlmCalls: 24
                  maxTotalTokens: 60000
                  finalAuthorReserveMillis: 15000
            """;

    // ------------------------------------------------------------------
    // 生产 YAML：严格绑定 + 4 图 / 19 卡 / 4 final author
    // ------------------------------------------------------------------

    @Test
    void productionYamlStartsGraphTestContextWithFourGraphsNineteenCardsAndFourFinalAuthors() {
        new GraphTestContext().runWithYaml(productionYaml(), context -> {
            assertStarted(context);
            List<AgentGraphDefinition> definitions = definitionsFrom(context);
            validator().validate(definitions);
            assertProductionRegistryContract(definitions);
        });
    }

    @Test
    void productionRoleCardsCarryTheSharedHistoryHintAndTheFinalAuthorCoverageRequirements() {
        List<AgentGraphDefinition> definitions = loadValidatedProductionDefinitions();
        List<AgentGraphDefinition.Expert> experts = allExperts(definitions);

        assertThat(experts)
                .filteredOn(expert -> !expert.finalAuthor())
                .allSatisfy(expert -> assertThat(expert.systemPrompt())
                        .as("非 final author 卡 %s 必须包含对话历史读取语义", expert.name())
                        .contains("对话历史"));

        // 2026-09-20（Task 5；复审 R28 轮的 Minor 1）："覆盖范围"在四张作者卡里已经有两种含义——
        // 驾校/管理员是**章节**（`## 数据覆盖范围`），学员/教练是"不要新增此类章节"的**禁令**。
        // 旧断言用一句 `contains("覆盖范围")` 盖住四种含义，对学员/教练只能靠禁令句里的字面量偶然成立，
        // 断言语义与它声称的"必须保留覆盖范围要求"不再一致，因此这里按含义分开断言。
        Map<String, String> authors = finalAuthorPromptsByName();
        assertThat(authors).hasSize(4);
        assertThat(authors.get("operations_author"))
                .as("驾校作者保留数据覆盖范围章节")
                .contains("## 数据覆盖范围");
        assertThat(authors.get("governance_author"))
                .as("管理员作者保留数据覆盖范围章节")
                .contains("## 数据覆盖范围");
        assertThat(authors.get("study_plan_author"))
                .as("学员骨架已移出覆盖范围章节，只剩「不要新增此类章节」的禁令")
                .doesNotContain("## 数据覆盖范围")
                .contains("不要新增其它章节");
        assertThat(authors.get("teaching_plan_author"))
                .as("教练骨架同上")
                .doesNotContain("## 数据覆盖范围")
                .contains("不要新增其它章节");
    }

    /**
     * <strong>用户 2026-09-20 决定：交付物改为只用已有事实正面作答，不再写数据缺口。</strong>
     *
     * <p>这是一次<strong>产品决策变更</strong>，不是削弱测试：旧断言要求 final author 卡
     * <em>保底</em>出现「缺失项」与「因缺少 X」，而那正是线上交付物里
     * 「因缺少 X，无法给出 Y」「数据覆盖范围与缺失项」的字面来源（设计 §3-D3）。
     * 现在四张图的作者必须<em>禁止</em>这类措辞，因此断言整体反转。</p>
     *
     * <p>判据作用在去掉<strong>逐字禁令句</strong>之后的提示词上：那两句禁令本身就是任务书要求
     * 逐字写入的（它们必须点名这些字面量，才能告诉模型不要写）。{@link #stripGapNarrativeProhibition}
     * 的注释写明了为什么必须这样摘除、为什么它不会把这条判据变成空转，以及 R25 的两条加固
     * （摘除行数必须精确 = 2；负控制见
     * {@link #theGapNarrativeSubtractionIsNarrowEnoughToKeepCatchingPositiveInstructions}）。</p>
     */
    @Test
    void finalAuthorCardsNeverInstructGapNarrative() {
        List<AgentGraphDefinition.Expert> authors = allExperts(loadValidatedProductionDefinitions()).stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .toList();

        assertThat(authors).hasSize(4);
        assertThat(authors).allSatisfy(author -> {
            StrippedPrompt stripped = stripGapNarrativeProhibition(author.systemPrompt());
            assertThat(stripped.removedLines())
                    .as("final author 卡 %s 必须恰好摘掉 2 行逐字禁令（减法不许变宽，R25）", author.name())
                    .isEqualTo(GAP_NARRATIVE_PROHIBITION_LINES.size());
            assertThat(firstGapNarrativeLiteral(stripped.body()))
                    .as("final author 卡 %s 摘掉禁令后不得再出现任何缺口叙述字面量", author.name())
                    .isEmpty();
            assertThat(stripped.body())
                    .as("final author 卡 %s 不得再要求写出缺失项", author.name())
                    .doesNotContain("缺失项");
            assertThat(stripped.body())
                    .as("final author 卡 %s 不得再要求写明「因缺少 X」", author.name())
                    .doesNotContain("因缺少");
            assertThat(stripped.body())
                    .as("final author 卡 %s 不得再要求写出「无法给出」", author.name())
                    .doesNotContain("无法给出");
            assertThat(stripped.body())
                    .as("final author 卡 %s 不得再要求写出「数据不足」", author.name())
                    .doesNotContain("数据不足");
        });
    }

    /**
     * <strong>R25 负控制（复审 2026-09-20）</strong>：那条"先摘禁令句再检查"的减法只允许吃掉
     * <em>逐字禁令那两行</em>。减法一旦太宽（吃掉整段、或按前缀模糊匹配），它会把真正的正向缺口
     * 指令一起吃掉，判据就永远通过——这条用例专门防这件事。
     *
     * <p>构造一张同时含"逐字禁令两行"与"旧合同的正向缺口指令"的角色卡：减法必须只摘 2 行，
     * 剩下的正向指令必须原样在位，因此 {@link #firstGapNarrativeLiteral} 照旧非空。</p>
     */
    @Test
    void theGapNarrativeSubtractionIsNarrowEnoughToKeepCatchingPositiveInstructions() {
        String legacyCard = """
                你是某图的最终作者，负责产出本图唯一最终交付物。
                输出必须包含：运营结论、优先级问题清单、证据来源、建议动作、数据覆盖范围与缺失项。
                证据不足处必须写明"因缺少 X 无法给出 Y"，也不得写"数据不足"这类结论。
                """ + String.join("\n", GAP_NARRATIVE_PROHIBITION_LINES) + "\n";

        StrippedPrompt stripped = stripGapNarrativeProhibition(legacyCard);

        assertThat(stripped.removedLines())
                .as("减法只许摘掉逐字禁令那两行")
                .isEqualTo(GAP_NARRATIVE_PROHIBITION_LINES.size());
        assertThat(stripped.body())
                .as("被摘除的两行之外的正向缺口指令必须原样留下，否则减法就是在吃证据")
                .contains("输出必须包含：运营结论、优先级问题清单、证据来源、建议动作、数据覆盖范围与缺失项。")
                .contains("证据不足处必须写明\"因缺少 X 无法给出 Y\"")
                .contains("缺失项", "因缺少", "无法给出", "数据不足");
        assertThat(firstGapNarrativeLiteral(stripped.body()))
                .as("负控制：旧合同的正向指令必须照旧被这条判据抓到")
                .isNotEmpty();
    }

    /**
     * 四张图<strong>生产配置</strong>的 supervisor 与全部专家/作者提示词里都不得再出现缺口叙述。
     *
     * <p>范围说明：{@code :73}/{@code :80}/{@code :566}/{@code :569} 那几处「缺失项」是
     * {@link AgentGraphConfigurationValidator} 的<em>夹具文本</em>（{@code MINIMAL_YAML} 与
     * {@code validCoachGraph()}），与生产 yml 无关，因此这条断言只打在
     * {@link #productionYaml()} 载入的定义上，夹具原样保留。</p>
     */
    @Test
    void noProductionPromptInstructsGapNarrative() {
        List<AgentGraphDefinition> definitions = loadValidatedProductionDefinitions();
        Map<String, String> prompts = promptsByName(definitions);
        Set<String> authorNames = finalAuthorNames(definitions);

        // R28 轮的 Minor 3：期望条数从**解析出来的配置**推导（每张图 1 个 supervisor + N 张角色卡），
        // 不再写死 23——加一张卡不该让这条"覆盖完整性"断言变红。
        // 它仍然是一条有意义的断言：名字若与 supervisor 冲突而被 map 折叠，条数会小于推导值。
        int expectedPrompts = definitions.stream()
                .mapToInt(definition -> 1 + definition.experts().size())
                .sum();
        assertThat(prompts)
                .as("每张图的 supervisor 与每一张角色卡都要被覆盖")
                .hasSize(expectedPrompts);
        assertThat(prompts).allSatisfy((name, prompt) -> {
            StrippedPrompt stripped = stripGapNarrativeProhibition(prompt);
            assertThat(stripped.removedLines())
                    .as("R25：%s 摘掉的禁令行数必须精确（作者 2 行，其余 0 行）", name)
                    .isEqualTo(authorNames.contains(name) ? GAP_NARRATIVE_PROHIBITION_LINES.size() : 0);
            assertThat(firstGapNarrativeLiteral(stripped.body()))
                    .as("%s 的提示词不得出现因缺少/无法给出/数据不足/缺失项", name)
                    .isEmpty();
        });
    }

    /**
     * 与 {@link #noProductionPromptInstructsGapNarrative} 配对：那句逐字禁令必须<strong>真的在</strong>
     * 每张作者卡里。没有这一条，把禁令整句删掉反而能让上一条断言通过——判据会从"没写缺口指令"
     * 退化成"什么都没写"。
     *
     * <p>这里断言的是<strong>整块 8 行统一约束块逐字在场</strong>（禁令两行是它的子集），
     * 因此比"只查禁令两行"更强：块里任何一行被改写或删掉都会变红。R26 又把"缺事实时写最相关内容"
     * 那句的例子改成角色中立措辞，同样由这条用例覆盖。</p>
     */
    @Test
    void everyFinalAuthorCardCarriesTheVerbatimGapNarrativeProhibition() {
        List<AgentGraphDefinition.Expert> authors = allExperts(loadValidatedProductionDefinitions()).stream()
                .filter(AgentGraphDefinition.Expert::finalAuthor)
                .toList();

        assertThat(authors).hasSize(4);
        assertThat(authors).allSatisfy(author -> assertThat(author.systemPrompt())
                .as("final author 卡 %s 必须逐字带上统一约束块（含缺口禁令）", author.name())
                .contains(UNIFIED_CONSTRAINT_BLOCK));
    }

    /**
     * <strong>R26（复审 2026-09-20）</strong>：统一约束块里"某节缺少对应事实时"那句的例子必须是
     * <em>角色中立</em>的。旧措辞「例如教练报告在拿不到专家摘要时，按学员名册的学习阶段逐人陈述」
     * 被逐字要求出现在四张卡里，等于让学员/驾校/管理员卡去读教练的例子。
     */
    @Test
    void theConstraintBlocksMissingFactExampleIsRoleNeutralInEveryCard() {
        Map<String, String> authors = finalAuthorPromptsByName();

        assertThat(authors).hasSize(4);
        assertThat(authors.values()).allSatisfy(prompt -> assertThat(prompt)
                .as("四张卡都必须逐字带上角色中立的例子")
                .contains(ROLE_NEUTRAL_MISSING_FACT_EXAMPLE)
                .as("不得再出现只属于教练卡的例子")
                .doesNotContain("教练报告在拿不到专家摘要时"));
    }

    /**
     * <strong>R24（复审 2026-09-20）</strong>：专家摘要会被喂给作者，专家在摘要里说「证据不足」
     * 就是把缺口叙述递给作者照抄。因此检索/判定两张专家卡也改成中性事实口径。
     *
     * <p><strong>R28</strong>：这两行的中性事实兜底<em>必须</em>由条件句「某项确实没有记录时」把关
     * （与 {@code yml:47-48} 的模型句、四张作者卡里的同一句一致）。无条件地叫模型写
     * 「暂无检索命中」/「该学员暂无考试记录」会诱导它<strong>在记录确实存在时也断言没有</strong>——
     * 假阴性不带数字，事实门禁抓不住。因此断言里连条件句一起钉住。</p>
     *
     * <p>反面同样锁住：{@code school_review_expert} 的「样本过少，不足以判断趋势」是
     * <strong>统计诚实性</strong>护栏（别拿小样本下结论），不是数据缺口拒绝，必须留下。</p>
     */
    @Test
    void expertCardsNeverNarrateTheirOwnEvidenceGapButKeepTheSmallSampleGuard() {
        Map<String, String> prompts = productionPromptsByName();

        assertThat(prompts.get("knowledge_expert"))
                .as("知识检索专家不得再叫模型直说证据不足")
                .doesNotContain("明确说不足")
                .as("R28：中性事实兜底必须带条件句，不能无条件触发")
                .contains("某项确实没有记录时，用一句中性事实说明（例如\"暂无检索命中\"），不要解释为什么没有这项记录。");
        assertThat(prompts.get("readiness_expert"))
                .as("准备度专家不得再叫模型直写依据不足")
                .doesNotContain("明确写依据不足")
                .as("R28：同上")
                .contains("某项确实没有记录时，用一句中性事实说明（例如\"该学员暂无考试记录\"），不要解释为什么没有这项记录。");
        assertThat(prompts.get("school_review_expert"))
                .as("R24 的反面：样本量护栏是统计诚实性约束，不是数据缺口拒绝，必须保留")
                .contains("样本过少，不足以判断趋势");
    }

    /**
     * 章节骨架是"填空式"的：每张作者卡都必须列出自己的<strong>固定章节标题</strong>，并要求每一节
     * 都有内容。教练那份尤其重要——生产基线 COACH 交付物只有 533 码点，而
     * {@code AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200}：删掉缺口章节后
     * 只剩空壳就会被判成"作者没产出"。因此四节必须逐人用可用事实填满。
     */
    @Test
    void finalAuthorCardsListFixedSectionsAndRequireEverySectionToBeFilled() {
        Map<String, String> authors = finalAuthorPromptsByName();

        assertThat(stripGapNarrativeProhibition(authors.get("study_plan_author")).body())
                .contains("## 每日题量", "## 复习频次", "## 错题类型分布",
                        "## 薄弱章节分布", "## 针对性练习动作", "## 每日练习建议",
                        "## 下一步行动")
                .as("学员交付物不再有「数据覆盖范围与缺失项」章节")
                .doesNotContain("数据覆盖范围与缺失项");
        assertThat(stripGapNarrativeProhibition(authors.get("teaching_plan_author")).body())
                .contains("## 本期教学重点", "## 按优先级排序的学员分组建议",
                        "## 每个重点对应的训练动作", "## 复习节奏")
                .as("删掉缺口叙述后教练报告只有 4 节，必须逐人填满才够 200 码点门槛")
                .contains("每一节都要用每位学员的可用事实");
        assertThat(stripGapNarrativeProhibition(authors.get("operations_author")).body())
                .contains("## 运营结论", "## 优先级问题清单", "## 数据覆盖范围")
                .as("驾校作者去掉了「缺失项」小节")
                .doesNotContain("数据覆盖范围与缺失项");
        assertThat(stripGapNarrativeProhibition(authors.get("governance_author")).body())
                .contains("## 治理结论", "## 风险分级", "## 证据来源", "## 建议处置", "## 数据覆盖范围",
                        "## AI 治理检查中与本次编排自身相关的观察")
                .doesNotContain("数据覆盖范围与缺失项");

        assertThat(authors.values()).allSatisfy(prompt -> assertThat(prompt)
                .as("每张作者卡都必须是填空式骨架且每节必填")
                .contains("填空式骨架")
                .contains("每个章节都必须有内容"));
    }

    /**
     * emoji 授权只给学员作者（设计 §5-W4）：其它三个角色的作者不得获得 emoji 授权。
     *
     * <p>授权本身只是一句话，但它必须同时满足"门禁安全"——见
     * {@code FinalAuthorTrustedDataVerifierTest#aStudentDeliveryWithDecorationEmojiStillPassesTheFactGate}。</p>
     */
    @Test
    void onlyTheStudentAuthorPromptAuthorizesDecorationEmoji() {
        Map<String, String> prompts = productionPromptsByName();

        assertThat(prompts.entrySet().stream()
                .filter(entry -> entry.getValue().contains("emoji"))
                .map(Map.Entry::getKey)
                .toList())
                .as("emoji 授权只允许出现在学员作者的提示词里")
                .containsExactly("study_plan_author");
    }

    /**
     * <strong>2026-09-20（学员角色的概率性降级）</strong>：线上 runs 286/288/312/326 都以
     * {@code 第N行的数字 1115 不在服务端事实中} 降级——模型把「题1115」「如题号1115」这类
     * <em>题目编号</em>写进了报告；runs 289/342 则写了自己算出来的 {@code 23}（19+3+1）与
     * {@code 76%}（19/25）。这些都不是门禁能修的：门禁已经把它们全部拒掉，被拒的是模型的
     * 概率性行为。
     *
     * <p>产品裁决把学员交付物收窄到<strong>类型级 + 章节级</strong>：服务端本来就把两个分布
     * 交给了模型（错题本题型计数 单选14/判断8/多选2、章节计数 安全法19/记分3/交通信号1/高速公路1，
     * 见 {@code AgentGraphExecutionService#wrongBookAggregates}），因此报告只需要写
     * "哪些题型、哪些章节错得多"，不需要题目编号，也不需要任何推导。</p>
     *
     * <p>这条断言打在<em>生产 YAML</em> 的角色卡上（不是断言常量副本）：三个输出要件与两条禁令
     * 必须逐字在 {@code study_plan_author} 的 {@code system_prompt} 里，否则提示词再漂移一次
     * 也不会被抓住。</p>
     */
    @Test
    void studentStudyPlanAuthorDemandsTypeAndChapterWeakAreasAndForbidsQuestionIdsAndDerivations() {
        AgentGraphDefinition.Expert author = allExperts(loadValidatedProductionDefinitions()).stream()
                .filter(expert -> expert.name().equals("study_plan_author"))
                .findFirst()
                .orElseThrow();

        assertThat(author.systemPrompt())
                .as("交付物必须要求「错题类型分布」（带服务端给出的题数）")
                .contains("错题类型分布")
                .as("交付物必须要求「薄弱章节分布」（带服务端给出的题数）")
                .contains("薄弱章节分布")
                .as("两个分布之后必须给出按类型/章节的针对性练习动作")
                .contains("针对性练习")
                .as("必须禁止写出任何题目编号（runs 286/288/312/326 的 题1115）")
                .contains("题目编号")
                .as("必须禁止对服务端给出的数做任何推导（run 289 的 19+3+1=23、run 342 的 19/25=76%）")
                .contains("推导")
                .as("旧合同里「按证据排序的重点章节」这一项必须被新合同取代")
                .doesNotContain("按证据排序的重点章节");
    }

    /**
     * <strong>用户 2026-09-20：三节太单薄、正文一长条、末尾戛然而止。</strong>
     *
     * <p>这三条症状都源自提示词颗粒度，而且都必须<strong>在事实门禁之内</strong>修：门禁只拦阿拉伯数字，
     * 所以"写厚"只能靠分阶段 / 分步骤 / 检查清单，不能靠引入新数字。这条断言把四条规则钉在生产 YAML 上
     * （逐字），避免提示词再漂移一次时无人察觉。</p>
     */
    @Test
    void studentStudyPlanAuthorDemandsPunchySectionsAndForbidsOneLineReports() {
        AgentGraphDefinition.Expert author = allExperts(loadValidatedProductionDefinitions()).stream()
                .filter(expert -> expert.name().equals("study_plan_author"))
                .findFirst()
                .orElseThrow();

        assertThat(author.systemPrompt())
                .as("一长条的直接对策：标题必须独占一行、章节之间空一行")
                .contains("每个以「##」开头的章节标题都必须独占一行")
                .as("针对性练习动作必须是三段式")
                .contains("动作 / 目标 / 完成标准")
                .as("新增的每日练习建议走阶段式，而不是一句话")
                .contains("## 每日练习建议", "阶段式", "时长档位（短·常规·加长）")
                .as("下一步行动必须是编号步骤，每步带依据与只读动词")
                .contains("编号步骤", "只读动词")
                .as("戛然而止的直接对策：报告必须以完整句子收尾")
                .contains("报告最后一句必须是一句完整的话")
                .as("Important 4：完成标准是自然带数字的槽位，必须显式禁阿拉伯数字（run 454 写了『3个以上』）")
                .contains("完成标准里不要写阿拉伯数字")
                .as("禁数字的同时必须给安全写法，否则模型仍会照写")
                .contains("连续两次")
                .as("Important 3：门禁按整行匹配末节标题，因此标题行里不得同时放正文")
                .contains("标题行里只写标题");
    }

    /**
     * <strong>2026-09-20（学员角色的复习节奏降级）</strong>：线上 runs 372/375 都因为
     * {@code 第N行的数字 7 不在服务端事实中} 降级——被拒的是模型自己编出来的<em>天数</em>：
     * run 372 写「暂按常规7日周期执行」，run 375 的重试写「连续7天为一轮」。
     *
     * <p>根因在合同里：旧卡把「复习频率」列为<strong>必须包含</strong>的输出项，而"频率"在中文里
     * 最自然的落笔就是"每 N 天/一轮 N 天"，服务端事实里根本没有这个天数，于是模型每写一次就降级一次。
     * 学员交付物只需要"多久练一次"的<em>档位</em>（高/中/低、按常规节奏复练），
     * 不需要也不可能给出服务端没有的天数。</p>
     *
     * <p>这条断言打在<em>生产 YAML</em> 的角色卡上：旧措辞必须被文字档位取代，
     * 并且必须逐字写明"不得写成天数"，否则提示词再漂移一次也不会被抓住。</p>
     */
    @Test
    void studentStudyPlanAuthorDemandsAFrequencyTierInsteadOfADayCount() {
        AgentGraphDefinition.Expert author = allExperts(loadValidatedProductionDefinitions()).stream()
                .filter(expert -> expert.name().equals("study_plan_author"))
                .findFirst()
                .orElseThrow();

        assertThat(author.systemPrompt())
                .as("复习安排必须改成文字档位「复习频次」")
                .contains("复习频次")
                .as("必须逐字禁止把复习频次写成天数（runs 372/375 的「7日周期」「7天为一轮」）")
                .contains("天数")
                .as("旧合同里要求「复习频率」的措辞必须被取代，否则模型照旧编造天数")
                .doesNotContain("复习频率");
    }

    @Test
    void studyPlanStaysAnInternalStudentGoalAndNeverBecomesAPublicCatalogEntry() {
        assertThat(RoleAgentAnalysisType.values())
                .noneMatch(type -> type.name().contains("STUDY_PLAN"));

        List<AgentGraphDefinition.Expert> experts = allExperts(loadValidatedProductionDefinitions());
        assertThat(experts).flatExtracting(AgentGraphDefinition.Expert::tools).doesNotContain("STUDY_PLAN");
        assertThat(experts).extracting(AgentGraphDefinition.Expert::outputKey).doesNotContain("STUDY_PLAN");
    }

    @Test
    void toolRegistriesExposeImmutableRegisteredNames() {
        DrivingAgentToolRegistry drivingRegistry = drivingToolRegistry();
        RoleAgentToolRegistry roleRegistry = roleToolRegistry();

        assertThat(drivingRegistry.names()).containsExactlyInAnyOrder(
                StudentProfileTool.NAME, WrongBookTool.NAME, MockExamStatsTool.NAME, DrivingKnowledgeTool.NAME);
        assertThat(roleRegistry.names()).hasSize(14).contains("COACH_FACTS", "ADMIN_AI_GOVERNANCE");
        assertThat(registeredToolNames()).hasSize(18);

        assertThatThrownBy(() -> drivingRegistry.names().add("INVENTED"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> roleRegistry.names().add("INVENTED"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void featureFlagsComeFromTheExistingAiAgentSwitchesOnly() {
        AiAgentProperties properties = new AiAgentProperties();

        assertThat(AgentGraphConfigurationValidator.featureFlags(properties)).containsOnlyKeys(
                "STUDENT_DRIVING", "COACH_TEACHING", "SCHOOL_OPERATION", "ADMIN_GOVERNANCE");
        assertThat(AgentGraphConfigurationValidator.featureFlags(properties).values()).containsOnly(false);

        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);

        assertThat(AgentGraphConfigurationValidator.featureFlags(properties))
                .containsEntry("STUDENT_DRIVING", true)
                .containsEntry("COACH_TEACHING", true)
                .containsEntry("SCHOOL_OPERATION", false)
                .containsEntry("ADMIN_GOVERNANCE", false);
    }

    // ------------------------------------------------------------------
    // 绑定层：camelCase / 缺失键 / supervisor 越权键必须让上下文启动失败
    // ------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("camelCaseYamlCases")
    void camelCaseKeysFailContextStartupInsteadOfSilentlyBindingToDefaults(String name, String yamlText, String fragment) {
        assertStartupFailsWith(asResource(yamlText), fragment);
    }

    static Stream<Arguments> camelCaseYamlCases() {
        return Stream.of(
                Arguments.of("isFinalAuthor", MINIMAL_YAML.replace("is_final_author: true", "isFinalAuthor: true"),
                        "isFinalAuthor"),
                Arguments.of("outputKey", MINIMAL_YAML.replace("output_key: first_digest", "outputKey: first_digest"),
                        "outputKey"));
    }

    @Test
    void missingRequiredSnakeCaseKeyFailsContextStartup() {
        String yamlText = MINIMAL_YAML.replace("        is_final_author: true\n", "");
        assertStartupFailsWith(asResource(yamlText), "is_final_author");
    }

    @ParameterizedTest(name = "supervisor {0}")
    @MethodSource("supervisorOverreachCases")
    void supervisorBlockRejectsToolsAndOutputKeys(String name, String yamlText, String fragment) {
        assertStartupFailsWith(asResource(yamlText), fragment);
    }

    static Stream<Arguments> supervisorOverreachCases() {
        return Stream.of(
                Arguments.of("tools", MINIMAL_YAML.replace(
                        "      instruction: 决定下一步调用哪个专家，或返回 FINISH。\n",
                        "      instruction: 决定下一步调用哪个专家，或返回 FINISH。\n"
                                + "      tools: [COACH_FACTS]\n"), "tools"),
                Arguments.of("output_key", MINIMAL_YAML.replace(
                        "      instruction: 决定下一步调用哪个专家，或返回 FINISH。\n",
                        "      instruction: 决定下一步调用哪个专家，或返回 FINISH。\n"
                                + "      output_key: coach_teaching_report\n"), "output_key"));
    }

    // ------------------------------------------------------------------
    // 语义层：逐个构造并拒绝非法定义
    // ------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDefinitionCases")
    void validatorRejectsInvalidDefinitions(String name, UnaryOperator<AgentGraphDefinition> mutation,
                                            String fieldPath, String detail) {
        AgentGraphDefinition invalid = mutation.apply(validCoachGraph());

        assertThatThrownBy(() -> validator().validate(invalid))
                .as(name)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(invalid.graphId())
                .hasMessageContaining(fieldPath)
                .hasMessageContaining(detail);
    }

    static Stream<Arguments> invalidDefinitionCases() {
        return Stream.of(
                Arguments.of("roleCode 与 agentType 不匹配",
                        (UnaryOperator<AgentGraphDefinition>) base -> withIdentity(base, "COACH", "SCHOOL_OPERATION"),
                        "graphs[].agentType", "不匹配"),
                Arguments.of("roleCode 不受支持",
                        (UnaryOperator<AgentGraphDefinition>) base -> withIdentity(base, "TEACHER", "TEACHER_DRIVING"),
                        "graphs[].roleCode", "不是受支持的角色"),
                Arguments.of("supervisor 目标缺少 FINISH",
                        (UnaryOperator<AgentGraphDefinition>) base -> withTargets(base, "first_expert", "author"),
                        "graphs[].supervisor.allowed_targets", "FINISH"),
                Arguments.of("supervisor 目标引用未知专家",
                        (UnaryOperator<AgentGraphDefinition>) base -> withTargets(base,
                                "first_expert", "ghost_expert", "author", "FINISH"),
                        "graphs[].supervisor.allowed_targets", "不存在的专家"),
                Arguments.of("supervisor 目标重复",
                        (UnaryOperator<AgentGraphDefinition>) base -> withTargets(base,
                                "first_expert", "first_expert", "author", "FINISH"),
                        "graphs[].supervisor.allowed_targets", "重复"),
                Arguments.of("专家名重复",
                        (UnaryOperator<AgentGraphDefinition>) base -> withExperts(base,
                                expert(base, 0), withFinalAuthor(withName(expert(base, 0), "first_expert"), true)),
                        "graphs[].experts[1].name", "重复"),
                Arguments.of("未知工具",
                        (UnaryOperator<AgentGraphDefinition>) base -> withFirstExpert(base,
                                withTools(expert(base, 0), "COACH_GHOST_STATS")),
                        "graphs[].experts[0].tools", "未注册工具"),
                Arguments.of("工具归属冲突",
                        (UnaryOperator<AgentGraphDefinition>) base -> withFirstExpert(base,
                                withTools(expert(base, 0), "ADMIN_FACTS")),
                        "graphs[].experts[0].tools", "冲突"),
                Arguments.of("final author 为零",
                        (UnaryOperator<AgentGraphDefinition>) base -> withExperts(base,
                                expert(base, 0), withFinalAuthor(expert(base, 1), false)),
                        "graphs[].experts[].is_final_author", "恰好一个"),
                Arguments.of("final author 为两个",
                        (UnaryOperator<AgentGraphDefinition>) base -> withExperts(base,
                                withFinalAuthor(expert(base, 0), true), expert(base, 1)),
                        "graphs[].experts[].is_final_author", "恰好一个"),
                Arguments.of("output_key 重复",
                        (UnaryOperator<AgentGraphDefinition>) base -> withExperts(base,
                                expert(base, 0), withOutputKey(expert(base, 1), "first_digest")),
                        "graphs[].experts[1].output_key", "重复"),
                Arguments.of("output_key 为空",
                        (UnaryOperator<AgentGraphDefinition>) base -> withFirstExpert(base,
                                withOutputKey(expert(base, 0), "  ")),
                        "graphs[].experts[0].output_key", "不能为空"),
                Arguments.of("专家 prompt 含占位符",
                        (UnaryOperator<AgentGraphDefinition>) base -> withFirstExpert(base,
                                withSystemPrompt(expert(base, 0), "读取 {student_id} 的事实。")),
                        "graphs[].experts[0].system_prompt", "占位符"),
                Arguments.of("supervisor prompt 含占位符",
                        (UnaryOperator<AgentGraphDefinition>) base -> withSupervisor(base,
                                new AgentGraphDefinition.Supervisor(base.supervisor().name(), "路由到 {target}",
                                        base.supervisor().instruction(), base.supervisor().allowedTargets())),
                        "graphs[].supervisor.system_prompt", "占位符"),
                Arguments.of("supervisor instruction 为空",
                        (UnaryOperator<AgentGraphDefinition>) base -> withSupervisor(base,
                                new AgentGraphDefinition.Supervisor(base.supervisor().name(),
                                        base.supervisor().systemPrompt(), "   ",
                                        base.supervisor().allowedTargets())),
                        "graphs[].supervisor.instruction", "不能为空"));
    }

    @Test
    void validatorRejectsGraphWithoutFeatureFlagMapping() {
        AgentGraphConfigurationValidator unmapped = new AgentGraphConfigurationValidator(
                drivingToolRegistry().names(), roleToolRegistry().names(), Map.of());

        assertThatThrownBy(() -> unmapped.validate(validCoachGraph()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("coach_teaching_graph")
                .hasMessageContaining("featureFlags")
                .hasMessageContaining("COACH_TEACHING");
    }

    @Test
    void validatorRejectsToolThatIsAbsentFromBothRegistries() {
        AgentGraphConfigurationValidator noTools = new AgentGraphConfigurationValidator(
                Set.of(), Set.of(), AgentGraphConfigurationValidator.featureFlags(new AiAgentProperties()));

        assertThatThrownBy(() -> noTools.validate(validCoachGraph()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("graphs[].experts[0].tools")
                .hasMessageContaining("未注册工具")
                .hasMessageContaining("COACH_FACTS");
    }

    // ------------------------------------------------------------------
    // fixtures / helpers
    // ------------------------------------------------------------------

    private static void assertProductionRegistryContract(List<AgentGraphDefinition> definitions) {
        assertThat(definitions).hasSize(4);
        assertThat(definitions).extracting(AgentGraphDefinition::graphId).containsExactly(
                "student_driving_graph", "coach_teaching_graph", "school_operation_graph", "admin_governance_graph");
        assertThat(definitions).extracting(AgentGraphDefinition::roleCode)
                .containsExactly("STUDENT", "COACH", "SCHOOL", "ADMIN");
        assertThat(definitions).extracting(AgentGraphDefinition::agentType)
                .containsExactly("STUDENT_DRIVING", "COACH_TEACHING", "SCHOOL_OPERATION", "ADMIN_GOVERNANCE");
        assertThat(definitions).extracting(definition -> definition.experts().size()).containsExactly(5, 5, 5, 4);
        assertThat(definitions).extracting(definition -> definition.supervisor().name())
                .containsExactly("student_supervisor", "coach_supervisor", "school_supervisor", "admin_supervisor");
        // 护栏四元组逐图逐一钉死（含 final author 专属预留）：设计 §6.5 / §12.1 与 README 的
        // "三条护栏在哪配"给的就是 16/45/60000 + 15s 预留，"isPositive" 之类的弱断言会让
        // 1/1/1 这样的改写静默通过。
        //
        // 2026-09-18 为什么从 10 / 24 上调：§12.1 的预算表按"每次派发=1 次调用"算出全量扇出
        // 11 次，把 ReAct 多轮寄托在 24 的"约 2 倍余量"里；真实轨迹（biz_ai_agent_run
        // .trajectory_json）显示四个专家一个就吃 3~6 次，24 次在 D≈10 就被吃光，图在最后一个
        // 专家处停住、final author 一次都没跑，交付物只剩兜底文案。见 §12.1 的实测补注。
        //
        // 为什么还要 15s 预留：同一次修复之后，作者虽能拿到额度，却只剩 8~14 秒，连续两次都没
        // 产出交付物（作者调用天然最重）。预留从建上下文起预扣，专家算不出它。
        //
        // admin_governance_graph 的 maxRounds 是 24（比其他图宽）：它只有 3 个专家 + 1 名作者，
        // 轮次上限留给更多复核往返；此处按当前生产 YAML 钉死。
        assertThat(definitions).extracting(definition -> definition.guardrails())
                .containsExactly(
                        new AgentGraphDefinition.Guardrails(16, 45, 60_000L, null, 0.30, 5_000L, 30_000L, 5),
                        new AgentGraphDefinition.Guardrails(16, 45, 60_000L, null, 0.30, 5_000L, 30_000L, 5),
                        new AgentGraphDefinition.Guardrails(16, 45, 60_000L, null, 0.30, 5_000L, 30_000L, 5),
                        new AgentGraphDefinition.Guardrails(24, 45, 60_000L, null, 0.30, 5_000L, 30_000L, 5));

        List<AgentGraphDefinition.Expert> experts = allExperts(definitions);
        assertThat(experts).hasSize(19);
        assertThat(experts).extracting(AgentGraphDefinition.Expert::name).doesNotHaveDuplicates();
        assertThat(experts).allSatisfy(expert -> assertThat(expert.outputKey())
                .as("卡 %s 的 output_key 不得为空", expert.name()).isNotBlank());
        assertThat(experts).extracting(AgentGraphDefinition.Expert::outputKey).doesNotHaveDuplicates();
        assertThat(experts).extracting(AgentGraphDefinition.Expert::systemPrompt)
                .allSatisfy(prompt -> assertThat(prompt).isNotBlank().doesNotContain("{"));

        assertThat(experts).filteredOn(AgentGraphDefinition.Expert::finalAuthor)
                .extracting(AgentGraphDefinition.Expert::name)
                .containsExactlyInAnyOrder("study_plan_author", "teaching_plan_author",
                        "operations_author", "governance_author");
        assertThat(experts).filteredOn(AgentGraphDefinition.Expert::finalAuthor)
                .extracting(AgentGraphDefinition.Expert::outputKey)
                .containsExactlyInAnyOrder("student_study_plan", "coach_teaching_report",
                        "school_operation_report", "admin_governance_report");
    }

    /**
     * 任务书要求<strong>逐字</strong>写进每张作者卡的两句缺口禁令（统一约束块的第 5、6 行）。
     *
     * <p>它们自己<em>必须</em>包含「缺失项」「无法给出」「数据不足」「因缺少」这些字面量——
     * 禁令要能指名道姓，模型才知道不能写它们。因此"提示词不得出现缺口叙述"这条判据
     * 只能作用在<strong>摘掉这两行之后</strong>的正文上（见 {@link #stripGapNarrativeProhibition}）。</p>
     */
    private static final List<String> GAP_NARRATIVE_PROHIBITION_LINES = List.of(
            "严禁出现「因缺少 X 无法给出 Y」「数据不足」「缺失项」「数据覆盖范围与缺失项」这类表述；",
            "可以陈述中性事实（例如「该学员暂无模拟考试记录」），但不得解释为何无法给出某内容；");

    /**
     * 缺口叙述字面量（设计 §4.1 / 任务书要求 1、2）：提示词正文里出现其中之一，就说明它仍在
     * 指示模型写数据缺口。<strong>顺序即报告顺序</strong>（{@link #firstGapNarrativeLiteral}）。
     */
    private static final List<String> GAP_NARRATIVE_LITERALS =
            List.of("因缺少", "无法给出", "数据不足", "缺失项");

    /**
     * 任务书要求逐字写入四张作者卡的 8 行统一约束块（R26 之后"缺事实时"那句的例子是角色中立的）。
     */
    private static final String UNIFIED_CONSTRAINT_BLOCK = """
            只使用对话历史与服务端事实中出现过的姓名、数字、状态、章节名；
            数字逐字照抄单项数值，不做任何相加、相除或换算；
            每个章节都必须有内容，用已有事实正面作答；
            某节缺少对应事实时，写现有事实中最相关的内容（例如拿不到专家摘要时，按名册里已有的字段逐人陈述），不要写缺口叙述，也不要编造数字；
            严禁出现「因缺少 X 无法给出 Y」「数据不足」「缺失项」「数据覆盖范围与缺失项」这类表述；
            可以陈述中性事实（例如「该学员暂无模拟考试记录」），但不得解释为何无法给出某内容；
            不得提出任何写入类业务动作（提交、审批、预约、分配、通知、发送等）。
            不要输出 JSON，直接用 Markdown 输出。
            """;

    /** R26：统一约束块里"缺事实时写最相关内容"那句的角色中立例子（逐字）。 */
    private static final String ROLE_NEUTRAL_MISSING_FACT_EXAMPLE =
            "某节缺少对应事实时，写现有事实中最相关的内容（例如拿不到专家摘要时，按名册里已有的字段逐人陈述），不要写缺口叙述，也不要编造数字；";

    /** 摘除禁令句的结果：正文 + 实际摘掉的行数（R25 要求行数精确可断言）。 */
    private record StrippedPrompt(String body, int removedLines) {
    }

    /**
     * 摘掉逐字禁令句之后的提示词正文（并报告摘了几行）。
     *
     * <p>为什么必须摘：这两行是<em>反向</em>约束，它们出现这些字面量恰恰说明提示词在禁止它们；
     * 直接 {@code doesNotContain} 会与任务书的"逐字写入"要求互相矛盾。</p>
     *
     * <p><strong>实现口径（复审 R28 轮的 Minor 2：文档与代码必须一致）</strong>：摘除是
     * <em>完整句子</em>的 {@code String.replace}（整串子串替换，不是正则、不是前缀/模糊匹配，
     * 也不是逐行解析）。这两个串各自是一整句且以句末标点收尾，所以"句子级替换"在实践中就等于
     * "整行摘除"；但真正的安全保证不来自匹配方式，而来自<strong>摘除行数必须精确等于预期</strong>
     * 这条断言（见下面的第 2 条）与负控制（第 3 条）——匹配一旦变宽，行数或负控制立刻变红。</p>
     *
     * <p>为什么它不会把判据变成空转（三条各自独立的证据）：</p>
     * <ol>
     *   <li>{@link #everyFinalAuthorCardCarriesTheVerbatimGapNarrativeProhibition} 要求整块
     *       （含这两行）必须<em>真的在</em>作者卡里——删掉禁令不能让判据通过；</li>
     *   <li>{@link #finalAuthorCardsNeverInstructGapNarrative} 与
     *       {@link #noProductionPromptInstructsGapNarrative} 断言摘除行数<strong>精确等于 2</strong>
     *       （非作者卡为 0）——减法将来变宽会立刻变红；</li>
     *   <li>{@link #theGapNarrativeSubtractionIsNarrowEnoughToKeepCatchingPositiveInstructions}
     *       是负控制：把旧合同的正向指令和禁令两行放在同一张卡上，正向指令必须被照旧抓到。</li>
     * </ol>
     */
    private static StrippedPrompt stripGapNarrativeProhibition(String systemPrompt) {
        String body = systemPrompt;
        int removed = 0;
        for (String line : GAP_NARRATIVE_PROHIBITION_LINES) {
            removed += countOccurrences(body, line);
            body = body.replace(line, "");
        }
        return new StrippedPrompt(body, removed);
    }

    /** 摘除后的正文里第一个仍然出现的缺口叙述字面量；没有则返回空串。 */
    private static String firstGapNarrativeLiteral(String strippedBody) {
        for (String literal : GAP_NARRATIVE_LITERALS) {
            if (strippedBody.contains(literal)) {
                return literal;
            }
        }
        return "";
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    /** 四张图生产配置里的 supervisor 与每张角色卡提示词（按卡名索引）。 */
    private static Map<String, String> productionPromptsByName() {
        return promptsByName(loadValidatedProductionDefinitions());
    }

    /** 与 {@link #productionPromptsByName()} 同形，但复用调用方已经解析好的定义（避免重复载入）。 */
    private static Map<String, String> promptsByName(List<AgentGraphDefinition> definitions) {
        Map<String, String> prompts = new LinkedHashMap<>();
        for (AgentGraphDefinition definition : definitions) {
            prompts.put(definition.supervisor().name(), definition.supervisor().systemPrompt());
            for (AgentGraphDefinition.Expert expert : definition.experts()) {
                prompts.put(expert.name(), expert.systemPrompt());
            }
        }
        return prompts;
    }

    /** 四张图生产配置里的 final author 提示词（按卡名索引）。 */
    private static Map<String, String> finalAuthorPromptsByName() {
        Map<String, String> prompts = new LinkedHashMap<>();
        for (AgentGraphDefinition definition : loadValidatedProductionDefinitions()) {
            for (AgentGraphDefinition.Expert expert : definition.experts()) {
                if (expert.finalAuthor()) {
                    prompts.put(expert.name(), expert.systemPrompt());
                }
            }
        }
        return prompts;
    }

    /** 四张图生产配置里的 final author 卡名。 */
    private static Set<String> finalAuthorNames(List<AgentGraphDefinition> definitions) {
        Set<String> names = new LinkedHashSet<>();
        for (AgentGraphDefinition definition : definitions) {
            for (AgentGraphDefinition.Expert expert : definition.experts()) {
                if (expert.finalAuthor()) {
                    names.add(expert.name());
                }
            }
        }
        return names;
    }

    private static List<AgentGraphDefinition> definitionsFrom(ApplicationContext context) {
        List<?> raw = context.getBean(GraphTestContext.GRAPH_DEFINITIONS_BEAN, List.class);
        return raw.stream().map(AgentGraphDefinition.class::cast).toList();
    }

    private static List<AgentGraphDefinition> loadValidatedProductionDefinitions() {
        List<AgentGraphDefinition> definitions = new AgentGraphConfigurationLoader(productionYaml()).load();
        validator().validate(definitions);
        return definitions;
    }

    private static List<AgentGraphDefinition.Expert> allExperts(List<AgentGraphDefinition> definitions) {
        return definitions.stream().flatMap(definition -> definition.experts().stream()).toList();
    }

    private static void assertStarted(ApplicationContext context) {
        assertThat(context).isInstanceOf(AssertableApplicationContext.class);
        assertThat(startupFailure(context)).isNull();
    }

    private static void assertStartupFailsWith(Resource yamlResource, String fragment) {
        new GraphTestContext().runWithYaml(yamlResource, context -> {
            assertThat(context).isInstanceOf(AssertableApplicationContext.class);
            Throwable failure = startupFailure(context);
            assertThat(failure).isNotNull();
            assertThat(causeChainMessages(failure)).anySatisfy(message -> assertThat(message).contains(fragment));
        });
    }

    private static Throwable startupFailure(ApplicationContext context) {
        return ((AssertableApplicationContext) context).getStartupFailure();
    }

    private static List<String> causeChainMessages(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            messages.add(String.valueOf(current.getMessage()));
        }
        return messages;
    }

    private static Resource productionYaml() {
        return new ClassPathResource(PRODUCTION_YAML);
    }

    private static Resource asResource(String text) {
        return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8));
    }

    private static AgentGraphConfigurationValidator validator() {
        return new AgentGraphConfigurationValidator(drivingToolRegistry().names(), roleToolRegistry().names(),
                AgentGraphConfigurationValidator.featureFlags(new AiAgentProperties()));
    }

    private static Set<String> registeredToolNames() {
        Set<String> names = new LinkedHashSet<>(drivingToolRegistry().names());
        names.addAll(roleToolRegistry().names());
        return names;
    }

    /** 学生工具名取自生产常量，不在测试里复制字符串。 */
    private static DrivingAgentToolRegistry drivingToolRegistry() {
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME),
                drivingTool(WrongBookTool.NAME),
                drivingTool(MockExamStatsTool.NAME),
                drivingTool(DrivingKnowledgeTool.NAME)));
    }

    private static DrivingAgentTool drivingTool(String name) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                throw new UnsupportedOperationException("角色卡测试不执行工具");
            }
        };
    }

    /** 角色工具名与归属取自 {@link RoleAgentAnalysisType}，不在测试里复制字符串。 */
    private static RoleAgentToolRegistry roleToolRegistry() {
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        List<RoleAgentTool> tools = owners.entrySet().stream()
                .map(entry -> roleTool(entry.getKey(), entry.getValue()))
                .toList();
        return new RoleAgentToolRegistry(tools);
    }

    private static RoleAgentTool roleTool(String name, RoleAgentType owner) {
        return new RoleAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public RoleAgentType owner() {
                return owner;
            }

            @Override
            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                throw new UnsupportedOperationException("角色卡测试不执行工具");
            }
        };
    }

    private static AgentGraphDefinition validCoachGraph() {
        return new AgentGraphDefinition(
                "coach_teaching_graph", "COACH", "COACH_TEACHING",
                new AgentGraphDefinition.Supervisor("coach_supervisor",
                        "你是教练教学 Agent 的调度者，只做路由决策。",
                        "决定下一步调用哪个专家，或返回 FINISH。",
                        List.of("first_expert", "author", "FINISH")),
                List.of(
                        new AgentGraphDefinition.Expert("first_expert", "读取教练名下事实",
                                "只允许调用 COACH_FACTS，输出事实、覆盖范围与缺失项。", "first_digest",
                                List.of("COACH_FACTS"), false),
                        new AgentGraphDefinition.Expert("author", "产出本图最终交付物",
                                "只能引用已确认事实，写明数据覆盖范围与缺失项。", "coach_teaching_report",
                                List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 24, 60_000L));
    }

    private static AgentGraphDefinition withIdentity(AgentGraphDefinition base, String roleCode, String agentType) {
        return new AgentGraphDefinition(base.graphId(), roleCode, agentType, base.supervisor(),
                base.experts(), base.guardrails());
    }

    private static AgentGraphDefinition withSupervisor(AgentGraphDefinition base,
                                                       AgentGraphDefinition.Supervisor supervisor) {
        return new AgentGraphDefinition(base.graphId(), base.roleCode(), base.agentType(), supervisor,
                base.experts(), base.guardrails());
    }

    private static AgentGraphDefinition withTargets(AgentGraphDefinition base, String... targets) {
        AgentGraphDefinition.Supervisor supervisor = base.supervisor();
        return withSupervisor(base, new AgentGraphDefinition.Supervisor(supervisor.name(),
                supervisor.systemPrompt(), supervisor.instruction(), List.of(targets)));
    }

    private static AgentGraphDefinition withExperts(AgentGraphDefinition base, AgentGraphDefinition.Expert... experts) {
        return new AgentGraphDefinition(base.graphId(), base.roleCode(), base.agentType(), base.supervisor(),
                List.of(experts), base.guardrails());
    }

    private static AgentGraphDefinition withFirstExpert(AgentGraphDefinition base, AgentGraphDefinition.Expert first) {
        return withExperts(base, first, expert(base, 1));
    }

    private static AgentGraphDefinition.Expert expert(AgentGraphDefinition base, int index) {
        return base.experts().get(index);
    }

    private static AgentGraphDefinition.Expert withName(AgentGraphDefinition.Expert expert, String name) {
        return new AgentGraphDefinition.Expert(name, expert.description(), expert.systemPrompt(),
                expert.outputKey(), expert.tools(), expert.finalAuthor());
    }

    private static AgentGraphDefinition.Expert withFinalAuthor(AgentGraphDefinition.Expert expert, boolean finalAuthor) {
        return new AgentGraphDefinition.Expert(expert.name(), expert.description(), expert.systemPrompt(),
                expert.outputKey(), expert.tools(), finalAuthor);
    }

    private static AgentGraphDefinition.Expert withOutputKey(AgentGraphDefinition.Expert expert, String outputKey) {
        return new AgentGraphDefinition.Expert(expert.name(), expert.description(), expert.systemPrompt(),
                outputKey, expert.tools(), expert.finalAuthor());
    }

    private static AgentGraphDefinition.Expert withTools(AgentGraphDefinition.Expert expert, String... tools) {
        return new AgentGraphDefinition.Expert(expert.name(), expert.description(), expert.systemPrompt(),
                expert.outputKey(), List.of(tools), expert.finalAuthor());
    }

    private static AgentGraphDefinition.Expert withSystemPrompt(AgentGraphDefinition.Expert expert, String systemPrompt) {
        return new AgentGraphDefinition.Expert(expert.name(), expert.description(), systemPrompt,
                expert.outputKey(), expert.tools(), expert.finalAuthor());
    }
}
