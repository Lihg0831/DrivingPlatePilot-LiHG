package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * §16.1 的 {@code FinalAuthorTrustedDataVerifierTest}：交付物的<b>抽取式布尔门禁</b>。
 *
 * <p>十个断言逐条对应设计 §16.1 行 919 的 ①~⑩：门禁只回答布尔值、绝不截断；
 * 数字、人名、状态词、写操作动词四类 token 逐行/逐格抽取后必须命中服务端事实；
 * 失败时 final author 恰重试一次，随后是带 {@code DELIVERY_FACT_CONSTRAINT} 的
 * 显式 {@code DEGRADED} 出口。</p>
 */
class FinalAuthorTrustedDataVerifierTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 9, 16, 10, 0);

    private static final String LONG_DELIVERY = """
            ## 学员甲 理论学习进展
            | 项目 | 数值 |
            | --- | --- |
            | 科目一 练习次数 | 3 |
            | 科目一 平均分 | 66 |
            | 科目一 通过率 | 33.3 |

            ### 重点关注
            学员甲 的科目一练习次数为 3 次，平均分为 66 分，通过率为 33.3%，最近一次练习成绩为 62 分，
            最近一次模拟考试成绩为 55 分，当前状态为待处理。建议优先复习科目一相关错题，并继续观察后续成绩。

            ### 结论
            学员甲 的科目一记录数量为 2 条，尚未达到合格线，需要人工核对相关事实。
            """;

    /**
     * 一份<strong>不含 Markdown 表格</strong>的合格报告（全部数字都在 {@link #facts()} 里）。
     *
     * <p>为什么重试用例刻意避开表格：{@code structuralTableCells} 的结构列掩码取自表头行的
     * {@code split("\\|", -1)}，而 {@code | 项目 | 数值 |} 的第 0 格是空串 ⇒ 掩码 {@code [0]=true}；
     * 这个掩码又作用在<em>每一行</em>上，于是"散文行"（单格，下标 0）整行被跳过——
     * 只要正文里有任何一张带前导竖线的表格，所有非表格行都不再参与事实校验（实测：
     * 同一句 {@code 另有 99 条待办…} 在无表格正文里被判"第9行的数字 99 不在服务端事实中"，
     * 在有表格正文里返回空原因）。这是门禁自身的另一个洞，不在本次改动范围内；
     * 这里避开它，是为了让用例测到的确实是"长度规则丢掉了事实干净的重写"。</p>
     */
    private static final String REPORT_WITHOUT_A_TABLE = """
            ## 学员甲 理论学习进展

            ### 关键指标
            学员甲 的科目一练习次数为 3 次，平均分为 66 分，通过率为 33.3%，最近一次练习成绩为 62 分。
            最近一次模拟考试成绩为 55 分，当前状态为待处理，尚未达到合格线，需要人工核对相关事实。

            ### 重点关注
            学员甲 的科目一记录数量为 2 条，建议优先复习科目一相关错题，并继续观察后续成绩变化。
            教练甲 当前待办预约数 3 条，另有 8 条培训记录，当前在训学员 12 名，负担保持稳定。

            ### 结论
            综合以上事实，学员甲 的科目一练习与模拟考试表现均需要关注，建议在本周内完成一次错题复盘。
            """;

    private final RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();

    /**
     * 一份<strong>学员风格</strong>的合格交付物，按新的填空式骨架逐节写满，六个章节的<em>要点前</em>
     * 各带一个装饰性 emoji（📘🔁🧩📚🎯✅，合计正好等于学员作者被授权的 6 个上限）。
     *
     * <p>每个数字都逐字取自 {@link #studentFacts()}（学员甲 的 3/2/62 是个人字段值，
     * 14/8/2/19/3/1 是错题本题型与章节分布的聚合事实行）。它同时验证 emoji 不改变
     * "只写已有事实"这条判据。</p>
     *
     * <p><b>装饰为什么挂在要点前而不是标题前</b>：作者卡允许"在章节标题<em>或要点</em>前"用装饰性
     * emoji，而交付路径会把<em>标题文本开头</em>的装饰前缀删掉（
     * {@link AgentGraphResultAssembler#normalizeDeliveryStructure}：末节判据与前端 {@code h2}
     * 章节卡片/锚点都按标题文本工作，容错只能有一份）。因此这份"逐字保留"的夹具把装饰放在要点前；
     * 标题装饰那条路径由
     * {@link #treatsADecoratedFinalSectionAsPresentAndNormalizesItsTitle()} 逐字钉住。</p>
     */
    private static final String STUDENT_DELIVERY_WITH_DECORATION_EMOJI = """
            ## 每日题量
            📘 学员甲 本次分析范围内科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
            ## 复习频次
            🔁 复习频次按常规节奏复练，保持中等档位，继续观察后续成绩变化。
            ## 错题类型分布
            🧩 错题类型分布：单选题 14 题，判断题 8 题，多选题 2 题。
            ## 薄弱章节分布
            📚 薄弱章节分布：安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
            ## 针对性练习动作
            🎯 针对性练习动作：复练单选题与判断题，复习安全法与记分两章的内容。
            ## 下一步行动
            ✅ 继续观察后续模拟考试成绩，并核对错题本记录。
            """;

    @Test
    void legalDeliveryLongerThan180CodePointsKeepsItsLengthAndLineStructureExactly() throws Exception {
        String delivery = LONG_DELIVERY;
        assertThat(delivery.codePointCount(0, delivery.length())).isGreaterThan(180);
        assertThat(delivery).contains("\n");

        assertThat(verifier.isSafeDelivery(delivery, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("① 合法长交付物必须通过布尔门禁")
                .isTrue();

        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(delivery, recorder, null));

        assertThat(assembly.run().delivery()).isEqualTo(delivery);
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);

        // 结构性：交付物门禁的入口只回答布尔值——它没有"返回被截断文本"的签名。
        assertThat(RoleAgentNarrativeVerifier.class.getMethod("isSafeDelivery",
                        String.class, RoleAgentFactBundle.class,
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.class)
                .getReturnType())
                .as("delivery 门禁必须是布尔返回")
                .isEqualTo(boolean.class);

        // 交付物路径严禁经过 verifiedOrFallback：它会把文本压平成一行并截断到 180 个码点。
        String legacy = verifier.verifiedOrFallback(
                delivery, verifier.deliveryAllowedTokens(facts()), "兜底摘要");
        assertThat(legacy.codePointCount(0, legacy.length())).isLessThanOrEqualTo(180);
        assertThat(legacy).doesNotContain("\n");
    }

    /**
     * <strong>用户 2026-09-20：页面上"输出内容一长条"。</strong>
     *
     * <p>线上 run 432 的落库交付物里，六个 `##` 章节被空格连成<strong>同一行</strong>
     * （证据：{@code docs/superpowers/evidence/2026-09-20-role-agent-output-quality-acceptance.md:536}）。
     * 前端只在<em>行首</em>识别标题，因此整段只渲染成一个段落。</p>
     *
     * <p>这条用例锁住服务端的确定性兜底：归一化之后每个章节标题独占一行。这段输入没有装饰 emoji，
     * 因此改动<em>全部落在空白上</em>——非空白字符序列逐字不变，事实门禁看到的词元集合与归一化前
     * 完全一致。（装饰与标题分隔的形状另有 {@link #normalizesEveryHeadingSeparatorShapeOntoASingleSpace()}
     * 与 {@link #treatsADecoratedFinalSectionAsPresentAndNormalizesItsTitle()} 分别钉住，那是字符级改动。）</p>
     */
    @Test
    void normalizesAnInlineHeadingRunIntoOneSectionPerLine() {
        String inline = "## 每日题量   错题本共计 24 题。  ## 复习频次   按常规节奏复练。  ## 下一步行动   核对错题本记录。";

        String normalized = AgentGraphResultAssembler.normalizeDeliveryStructure(inline);

        assertThat(normalized.lines().filter(line -> line.startsWith("## ")).toList())
                .as("三个章节标题必须各自独占一行")
                .containsExactly("## 每日题量   错题本共计 24 题。", "## 复习频次   按常规节奏复练。",
                        "## 下一步行动   核对错题本记录。");
        assertThat(normalized.replaceAll("\\s+", " ").trim())
                .as("这段输入没有装饰：归一化对它就只是空白改动（非空白字符序列逐字不变）")
                .isEqualTo(inline.replaceAll("\\s+", " ").trim());
        assertThat(normalized).as("章节之间空一行").contains("\n\n##");
    }

    /** 代码围栏里的 `##` 是示例文本，绝不能拆断。 */
    @Test
    void neverBreaksHeadingsInsideACodeFence() {
        String fenced = "普通段落。\n\n```\n## 这是示例里的标题\n```\n";

        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(fenced))
                .isEqualTo(fenced);

        // 行首的围栏标题另有"行首标题"这条路可走（折叠对已经是 `## ` 的行是恒等变换），
        // 真正只有围栏状态能保护的是**行内**标记与**非二级**分级：去掉围栏判定，
        // `正文 ## 标题` 会被断成两行，`### 下一步行动` 会被折叠成 `## 下一步行动`。
        String inlineMarkerInFence = "```\n正文 ## 标题\n```\n";
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(inlineMarkerInFence))
                .as("围栏里的行内标记不能被断开")
                .isEqualTo(inlineMarkerInFence);

        String deeperLevelInFence = "```\n### 下一步行动\n```\n";
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(deeperLevelInFence))
                .as("围栏里的标题分级不能被折叠")
                .isEqualTo(deeperLevelInFence);

        // 标题清理（装饰、分隔、内容符号）同样只作用于<strong>围栏之外</strong>的行：围栏里是示例
        // 文本/引用原文，剪掉 `## ✅ ` 或多空格等于改示例。这里直接钉住"围栏里一个字符都不动"
        // 这条边界，而不是依赖"围栏判定应该会挡住"的假设。
        String decoratedInFence = "```\n## ✅ 下一步行动\n##  每日题量\n## °C 换算\n```\n";
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(decoratedInFence))
                .as("围栏里的装饰标题、多空格标题与内容符号逐字不动")
                .isEqualTo(decoratedInFence);
    }

    /**
     * <strong>{@code #} 串后面没有分隔空白时，那一行根本不是标题</strong>：CommonMark 的标题必须有
     * 那个空白，而 {@code MARKDOWN_HEADING} 里的 {@code \s*} 是"零个或多个"，于是 {@code #科目一}、
     * {@code #1 核对错题本记录。} 这类正文也会被解析成"标题 + 文本"。
     *
     * <p>没有分隔符 ⇒ 不是标题 ⇒ <strong>整行逐字返回</strong>：重建成 {@code # 科目一} 会把一段正文
     * 变成标题（结构也变了），而"正文行逐字返回"是这条归一化的底线。样本里必须带一个真正的
     * {@code ##} 章节，否则"文档没有章节级标题"的分级折叠会先把这一行拉成标题，测不到本判据。</p>
     */
    @Test
    void leavesHashLinesWithoutASeparatorByteIdentical() {
        String paragraphsThatOnlyLookLikeHeadings = "## 每日题量\n#科目一\n#1 核对错题本记录。\n";

        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(paragraphsThatOnlyLookLikeHeadings))
                .as("没有分隔空白的 # 行是正文，不是标题：一个字符都不动")
                .isEqualTo(paragraphsThatOnlyLookLikeHeadings);
    }

    /**
     * <strong>有文字含义的符号不是装饰</strong>：{@code °} {@code ©} {@code ®} {@code ™} 都落在
     * {@code OTHER_SYMBOL} 里，但它们（以及 Letterlike Symbols 整块）是标题里的内容字符。
     *
     * <p>删错一个内容字符比漏删一个装饰糟得多，因此装饰集合按作者卡收敛到"装饰性 emoji"，这一块
     * 显式排除——{@code ## °C 换算} 必须保住它的 {@code °}。</p>
     */
    @Test
    void keepsTextMeaningSymbolsInHeadingNames() {
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure("## °C 换算\n正文。\n"))
                .as("度符号是内容字符：标题名一个字都不能少")
                .isEqualTo("## °C 换算\n正文。\n");
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure("## © 版权归平台所有。\n正文。\n"))
                .as("版权符号同理")
                .isEqualTo("## © 版权归平台所有。\n正文。\n");
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure("## ™ 商标说明\n正文。\n"))
                .as("Letterlike Symbols 整块（™ 在其中）都不算装饰")
                .isEqualTo("## ™ 商标说明\n正文。\n");
    }

    /** CRLF 一律归一成 LF：交付物正文不随运行平台改变换行符。 */
    @Test
    void normalizesCarriageReturnsToLineFeeds() {
        String crlf = "## 每日题量\r\n\r\n错题本共计 24 题。\r\n";

        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(crlf))
                .isEqualTo("## 每日题量\n\n错题本共计 24 题。\n");
    }

    /** 空值不炸：渲染器与装配器都不猜类型。 */
    @Test
    void normalizesNullAndBlankWithoutThrow() {
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(null)).isEmpty();
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure("   ")).isEmpty();
    }

    /**
     * 文档里<strong>没有</strong>章节级标题时，分级一律拉回二级（{@code ##}）：本图交付物的章节
     * 就是二级标题，而前端的章节卡片与锚点导航都以 {@code h2} 为锚。模型偶尔把章节写成
     * {@code # 或 ###} 时，归一化必须把它拉回同一层级，否则同一份报告里会出现两种章节样式。
     *
     * <p><strong>折叠是有前提的</strong>：只在文档完全没有 {@code ## } 章节时发生。已经用
     * {@code ## } 分章的文档里，{@code ### } 表达的是作者的子节，拉平会把子节提升成章节——
     * 见 {@link #keepsSubsectionsWhenTheDocumentAlreadyHasSectionHeadings()}。</p>
     *
     * <p>断言为什么用"竖线包裹"（{@code "|" + normalized + "|"}）而不是单写
     * {@code doesNotContain("# 每日题量")}：后者会被 {@code "## 每日题量"} 的子串关系误判成通过，
     * 而竖线把整串的开头变成本身不含 {@code #} 的锚点。竖线在整串里只出现两次（首、尾），
     * 因此第二个标题用不上它，改用行首换行做锚点。</p>
     */
    @Test
    void foldsEveryHeadingLevelIntoTheSectionLevel() {
        String mixed = "# 每日题量\n错题本共计 24 题。\n### 下一步行动\n核对错题本记录。";

        String normalized = AgentGraphResultAssembler.normalizeDeliveryStructure(mixed);

        assertThat("|" + normalized + "|")
                .as("一级标题必须被折叠成章节级，且 `# ` 不能以任何形式留下")
                .contains("|## 每日题量")
                .doesNotContain("|# 每日题量")
                .doesNotContain("|### 每日题量")
                .as("三级标题同样折叠成章节级")
                // 竖线只在整串首尾各出现一次，这一节在中间，锚点只能是行首换行。
                .contains("\n## 下一步行动")
                // 这一条是真判据：三级标题若留下，断言立刻失败。（"## 每日题量" ⊃ "# 每日题量"
                // 那种子串陷阱只存在于一级标题，三级标题不需要额外包裹。）
                .doesNotContain("### 下一步行动");
    }

    /**
     * <strong>已经用 {@code ## } 分章的文档，{@code ### } 是作者的子节，不得拉平。</strong>
     *
     * <p>折叠只在文档<em>完全没有</em>二级标题时发生——否则 {@code LONG_DELIVERY} 与
     * {@code REPORT_WITHOUT_A_TABLE} 里的 {@code ### 关键指标 / 重点关注 / 结论} 会被提升成章节，
     * 那两条逐字钉住交付物的用例（{@code isEqualTo(delivery)}）立刻变红。</p>
     *
     * <p>这条用例直接钉住那个分支，而不是靠既有交付物用例间接保护：整份文档逐字不变。</p>
     */
    @Test
    void keepsSubsectionsWhenTheDocumentAlreadyHasSectionHeadings() {
        String withSubsections = "## 学员甲 理论学习进展\n\n### 重点关注\n学员甲 的科目一练习 3 次。\n";

        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(withSubsections))
                .as("已有章节级标题时，子节分级必须原地不动")
                .isEqualTo(withSubsections);
    }

    @Test
    void rejectsANumberThatNoServerFactSupports() {
        assertThat(verifier.isSafeDelivery(
                "学员甲 科目一 平均分 99 分", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("② 事实外数字")
                .isFalse();
        assertThat(verifier.deliveryViolation(
                "学员甲 科目一 平均分 99 分", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .contains("99");
    }

    /**
     * <b>Fix B 的接线</b>：分析窗口必须真的从装配入参走到交付物门禁，而不是只存在于验证器签名里。
     *
     * <p>{@code 近7日} 里的 7 在窗口为 7 天时是服务端自己选定的事实；同一个交付物在不带窗口的
     * 装配入参下必须照旧被判"数字 7 不在服务端事实中"（缺省口径是最严格的，不是最宽松的）。</p>
     */
    @Test
    void carriesTheAnalysisPeriodIntoTheDeliveryGate() {
        String delivery = "近7日 学员甲 科目一 平均分 66 分。";

        assertThat(new AgentGraphResultAssembler()
                .assemble(request(delivery, recorder(), null, 7)).deliveryDegraded())
                .as("装配入参带上窗口 7 之后，近7日 不再被拒")
                .isFalse();
        assertThat(new AgentGraphResultAssembler()
                .assemble(request(delivery, recorder(), null))
                .factConstraint())
                .as("不带窗口时保持今天的行为：近7日 仍被拒")
                .contains("7");
    }

    /**
     * <strong>2026-09-20（学员作者的少量装饰性 emoji 授权必须是门禁安全的）</strong>
     *
     * <p>学员作者卡获准在章节标题/要点前使用少量装饰性 emoji（总计 ≤6 个）。这条授权的风险不在
     * 提示词而在<strong>交付路径</strong>：交付物要过事实门禁，被拒就是一次 {@code DEGRADED} 运行——
     * 也就是说 emoji 有可能不是"让输出更丰富"，而是"让学员运行变差"。</p>
     *
     * <p>控制方读 {@link RoleAgentNarrativeVerifier} 的结论是"看着安全"：词元正则只抽
     * Han/ASCII 词/数字，emoji 不进词表校验；长度限制按 <em>code point</em> 计，emoji 占 1~2 个；
     * {@code isAscii} 只服务写动词扫描，emoji 让子句走与中文散文相同的路径（只会让"裸命令"判据更宽松）。
     * 但"看着安全"不是证据，<strong>这条用例才是</strong>：一份含 6 个装饰性 emoji 的学员风格交付物
     * 必须<em>通过事实门禁</em>且<em>不产生降级标记</em>。</p>
     *
     * <p>它同时锁住"emoji 不得顶掉内容"：交付物体量必须仍在
     * {@link AgentGraphResultAssembler#NON_DELIVERY_REPLY_MAX_CODE_POINTS} 之上，否则它会走
     * "作者没产出"的重试/降级分支——那时门禁是否放行都无所谓了。</p>
     *
     * <p><strong>如果这条用例失败：砍掉或收窄 emoji 授权，绝不允许放松事实门禁。</strong></p>
     */
    @Test
    void aStudentDeliveryWithDecorationEmojiStillPassesTheFactGate() {
        String delivery = STUDENT_DELIVERY_WITH_DECORATION_EMOJI;
        assertThat(delivery.codePointCount(0, delivery.length()))
                .as("用例必须落在'有报告体量'这条分支上，否则测到的是非交付物下限而不是门禁")
                .isGreaterThan(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(delivery)
                .as("用例必须真的带装饰性 emoji（六个章节的要点前各一个，正好等于授权的 6 个上限）")
                .contains("📘", "🔁", "🧩", "📚", "🎯", "✅");
        assertThat(verifier.deliveryViolation(
                delivery, studentFacts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("emoji 不得让交付物在事实门禁上被拒")
                .isEmpty();

        AgentTrajectoryRecorder recorder = studentRecorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(studentRequest(delivery, recorder));

        assertThat(assembly.factConstraint()).as("不得产生事实约束降级原因").isEmpty();
        assertThat(assembly.deliveryDegraded()).as("含装饰性 emoji 的学员交付物不得被降级").isFalse();
        assertThat(assembly.run().status()).as("运行必须仍是 COMPLETED").isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(assembly.run().orchestration().degraded()).isFalse();
        assertThat(assembly.run().delivery())
                .as("emoji 不得被脱敏/清洗掉，交付物必须逐字保留")
                .isEqualTo(delivery);
    }

    @Test
    void rejectsAPersonNameThatNoServerFactContains() {
        assertThat(verifier.isSafeDelivery(
                "学员丙 科目一 平均分 66 分", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("③ 事实外人名")
                .isFalse();
        assertThat(verifier.deliveryViolation(
                "学员丙 科目一 平均分 66 分", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .contains("学员丙");
    }

    @Test
    void acceptsTheSameFactSubjectRepeatedAcrossSections() {
        String delivery = """
                ## 第一节
                学员甲 科目一 练习次数 3 次。
                ## 第二节
                学员甲 科目一 平均分 66 分。
                """;

        assertThat(verifier.isSafeDelivery(delivery, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("④ 跨章节重复主体")
                .isTrue();
    }

    @Test
    void acceptsSeveralFactNumbersInOneMarkdownTableRow() {
        assertThat(verifier.isSafeDelivery(
                "| 学员甲 | 3 | 66 | 33.3 |", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("⑤ 表格一格多数字")
                .isTrue();
    }

    @Test
    void rejectsATableRowWhoseNumberBelongsToAFileRowOfAnotherSubject() {
        // 3 是学员甲的练习次数，但不是学员乙的：跨行错配必须被拒。
        assertThat(verifier.isSafeDelivery(
                "| 学员乙 | 3 |", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("⑥ 表格数字跨行错配")
                .isFalse();
    }

    @Test
    void acceptsReadOnlyBusinessWordsSuchAsPendingAppointmentCount() {
        assertThat(verifier.isSafeDelivery(
                "教练甲 当前待办预约数 3 条，另有 8 条培训记录。",
                facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("⑦ 只读业务词 安排/预约 不单独触发拒绝")
                .isTrue();
    }

    @Test
    void rejectsWriteOperationVerbs() {
        assertThat(verifier.isSafeDelivery(
                "我已为您提交审批申请并通知学员甲。", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("⑧ AI 自称代为执行写操作必须拦截")
                .isFalse();
        assertThat(verifier.isSafeDelivery(
                "系统将自动分配教练并删除旧记录。", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isFalse();
        assertThat(verifier.isSafeDelivery(
                "建议为待分配教练合理分配学员并及时通知学员甲。", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("面向人工的正常管理建议应当放行")
                .isTrue();
    }

    /**
     * <strong>2026-09-19 线上 run 240（SCHOOL）</strong>：重试那一轮真正写下的句子是
     * {@code - 教练王磊名下有2名学员尚未分配训练计划}（trajectory {@code seq=30}，第 8 行，
     * 与 run 236 同形），却被 {@code 第8行的写操作动词 分配 不被允许} 判成
     * {@code DELIVERY_FACT_CONSTRAINT}。那是一句<strong>状态描述</strong>（"尚未分配"），
     * 不是"要求分配"的写指令——写操作动词门禁拦的应该是后者。
     */
    @Test
    void acceptsStateDescriptionsThatMentionAWriteVerb() {
        for (String description : List.of(
                "学员尚未分配训练计划",
                "未分配",
                "已分配2名学员",
                "无分配记录",
                "教练王磊名下有2名学员尚未分配训练计划")) {
            assertThat(verifier.deliveryViolation(description, coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("状态描述不是写指令：%s", description)
                    .isEmpty();
        }
    }

    /**
     * 同一组动词仍然必须拦住<strong>可执行的写指令</strong>：默认拒，只有明确的状态框架
     * （{@code 未/尚未/没有/无/已/已经…} 紧邻动词）才算描述。因此这里逐条断言原因就是写动词本身，
     * 而不是"碰巧被别的门禁拦下"。
     */
    @Test
    void rejectsActionableWriteDirectives() {
        for (String directive : List.of(
                "已为您把学员分配给他",
                "系统已自动分配教练",
                "正在为您分配学员",
                "将自动把该教练分配到训练计划")) {
            assertThat(verifier.deliveryViolation(directive, coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("AI 声称自动执行写操作必须被拒：%s", directive)
                    .contains("写操作动词 分配");
        }
        for (String humanAdvice : List.of(
                "建议为待分配教练合理分配学员",
                "待分配学员教练：未分配",
                "建议及时通知学员预约练车")) {
            assertThat(verifier.deliveryViolation(humanAdvice, coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("面向人工的正常管理建议与状态描述必须放行：%s", humanAdvice)
                    .isEmpty();
        }
    }

    /** ASCII 写动词照旧被拦（词边界匹配，且不受状态框架放宽影响）。 */
    @Test
    void stillRejectsAsciiWriteVerbs() {
        for (String verb : List.of("assign", "submit", "approve", "delete", "notify")) {
            assertThat(verifier.deliveryViolation(
                    "action: " + verb + " the coach load", coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("ASCII 写动词照旧被拒：%s", verb)
                    .contains("写操作动词 " + verb);
        }
        assertThat(verifier.deliveryViolation(
                "action: update status of the coach load", coachFacts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("状态短语形式的 ASCII 写动词照旧被拒")
                .contains("写操作动词");
    }

    /**
     * 同一类误报的另外两种形状——<strong>句子取自 2026-09-19 线上 run 247 的重试原文</strong>
     * （trajectory {@code seq=28}，那次重试已经把事实外的 {@code 270/4.81/13/48.89/132} 全数删除、
     * 没有新增任何数字，却因为这两句"描述"被判写指令而未被接受）：
     *
     * <ol>
     *   <li><strong>名词化</strong>：{@code 缺少审批时效}、{@code 学员分配逻辑}、{@code 审批操作时间}
     *       —— 动词后面跟的是「时效/逻辑/时间」这类名词中心语，整个短语是名词，不是祈使；</li>
     *   <li><strong>免责声明</strong>：{@code 不涉及封禁、删除、权限变更等写操作} —— 句子在声明
     *       「没有发生写操作」，恰恰是只读性最强的一句，绝不能反过来当成写指令。</li>
     * </ol>
     */
    @Test
    void acceptsNominalAndDisclaimedWriteVerbs() {
        for (String description : List.of(
                "缺少审批时效、驳回原因、超期时长等字段",
                "缺失项：学员分配逻辑、排课规则、教练可排班时间",
                "报告仅基于只读查询，不涉及封禁、删除、权限变更等写操作。",
                "数据来源：创建时间与更新时间")) {
            assertThat(verifier.deliveryViolation(description, coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("名词化/免责描述不是写指令：%s", description)
                    .isEmpty();
        }
    }

    /**
     * 免责声明绝不能被当成"否定式祈使句"的后门：句子里一旦出现指令标记
     * （{@code 请/建议/需要/应/必须…}），否定与免责都不再构成描述框架，照旧按写指令拒绝。
     */
    @Test
    void aDisclaimerNeverExemptsAnImperative() {
        for (String directive : List.of(
                "请不要删除记录",
                "系统已自动分配教练",
                "不涉及删除，但已为您分配教练")) {
            assertThat(verifier.deliveryViolation(directive, coachFacts(),
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("破坏性祈使句与 AI 声称代为执行写操作仍必须被拒：%s", directive)
                    .contains("写操作动词");
        }
    }

    /**
     * 写动词用例专用事实集：教练 {@code 王磊} 名下 2 名学员（与线上 run 240 的教练负载行同形）。
     *
     * <p>刻意用不带角色前缀的显示名：事实里的 {@code 王磊} 与报告里的 {@code 教练王磊}
     * 因此不会被"事实外人名"那条判据顺手拦下，写动词门禁才是唯一可能拒绝它的判据。</p>
     */
    private static RoleAgentFactBundle coachFacts() {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(21L, "王磊", 2, 0, 0, AS_OF)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                AS_OF);
    }

    @Test
    void acceptsPublicQuestionBankCitationsWithoutTreatingThemAsBusinessFacts() {
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge =
                RoleAgentNarrativeVerifier.KnowledgeEvidence.of(
                        "根据公开题库，科目一交通标志类题目共 90 题，正确率不足 80% 时建议重做。");

        assertThat(verifier.isSafeDelivery(
                "公开知识引用：交通标志类题目共 90 题，正确率不足 80% 时建议重做。", facts(), knowledge))
                .as("⑨ 题库知识引用")
                .isTrue();
        assertThat(verifier.isSafeDelivery(
                "公开知识引用：交通标志类题目共 90 题。", facts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("⑨ 未提供题库证据时同一个数字不再是公开知识")
                .isFalse();
    }

    @Test
    void rejectsAStatusWordThatNoFactRowSupports() {
        assertThat(verifier.isSafeDelivery(
                "学员甲 当前状态为已完成", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isFalse();
        assertThat(verifier.isSafeDelivery(
                "学员甲 当前状态为待处理", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isTrue();
    }

    @Test
    void derivesAllowedStatusTokensFromTheFactStatusFieldsOnly() {
        RoleAgentFactBundle withoutStatus = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT2", 55, null, true, AS_OF)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 3, new BigDecimal("66"), 62, new BigDecimal("33.3"), 2, AS_OF, AS_OF)),
                List.of(),
                // 事实文本里出现"已完成"，但它不是任何状态字段的取值，因此不得成为状态词。
                List.of("已完成统计口径仅覆盖近期可读取的理论记录"),
                AS_OF);

        assertThat(verifier.deliveryStatusTokens(withoutStatus)).doesNotContain("已完成");
        assertThat(verifier.deliveryStatusTokens(withoutStatus)).doesNotContain("待处理");
        assertThat(verifier.deliveryStatusTokens(facts())).contains("待处理", "正常");
        assertThat(verifier.deliveryStatusTokens(facts())).doesNotContain("已完成");
    }

    @Test
    void retriesTheFinalAuthorExactlyOnceWithTheFactConstraintThenDegrades() {
        String produced = "学员甲 科目一 平均分 99 分";
        AgentTrajectoryRecorder recorder = recorder();
        AtomicInteger retries = new AtomicInteger();
        List<String> feedback = new ArrayList<>();

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(produced, recorder, (constraint, previousDelivery, factDigest) -> {
                    retries.incrementAndGet();
                    feedback.add(constraint);
                    return "学员甲 科目一 平均分 88 分";
                }));

        assertThat(retries).as("⑩ final author 恰重试一次").hasValue(1);
        assertThat(feedback).hasSize(1);
        assertThat(feedback.get(0)).as("重试反馈必须是具体的事实约束").contains("99");

        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.factConstraint()).isNotBlank();
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().degraded()).isTrue();
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT);
        assertThat(assembly.run().delivery())
                .isNotBlank()
                .startsWith(AgentGraphResult.DEGRADE_LABEL)
                .contains("交付物未通过事实约束")
                .contains("，以下为降级输出。")
                .contains(produced);

        AgentTrajectoryEvent finalizeEvent = recorder.last(AgentTrajectoryEvent.FINALIZE);
        assertThat(finalizeEvent).isNotNull();
        assertThat(finalizeEvent.degraded()).isTrue();
        assertThat(finalizeEvent.decision()).contains(AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT);
    }

    @Test
    void acceptsTheRetriedDeliveryWithoutDegradingTheRun() {
        AgentTrajectoryRecorder recorder = recorder();
        AtomicInteger retries = new AtomicInteger();
        AtomicInteger formatterCalls = new AtomicInteger();
        AgentGraphResultAssembler assembler = new AgentGraphResultAssembler(
                verifier,
                new AgentCompatibilityFormatter(prompt -> {
                    formatterCalls.incrementAndGet();
                    return "{\"summary\":\"当前范围需要优先关注\"}";
                }));

        AgentGraphResultAssembler.Assembly assembly = assembler.assemble(
                request("学员甲 科目一 平均分 99 分", recorder, (constraint, previousDelivery, factDigest) -> {
                    retries.incrementAndGet();
                    return "学员甲 科目一 平均分 66 分";
                }));

        assertThat(retries).hasValue(1);
        assertThat(formatterCalls).as("成功交付物只触发一次兼容格式化").hasValue(1);
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(assembly.run().delivery()).isEqualTo("学员甲 科目一 平均分 66 分");
        assertThat(assembly.factConstraint()).isEmpty();
    }

    @Test
    void neverRetriesASafeDelivery() {
        AgentTrajectoryRecorder recorder = recorder();
        AtomicInteger retries = new AtomicInteger();

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 66 分", recorder, (constraint, previousDelivery, factDigest) -> {
                    retries.incrementAndGet();
                    return "学员甲 科目一 平均分 66 分";
                }));

        assertThat(retries).hasValue(0);
        assertThat(assembly.retried()).isFalse();
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
    }

    @Test
    void redactsSensitiveLiteralsBeforeTheDeliveryIsGated() {
        String delivery = "学员甲 联系电话 13800138000 科目一 平均分 66 分";

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(delivery, recorder(), null));

        assertThat(assembly.run().delivery())
                .doesNotContain("13800138000")
                .contains("[已隐藏]");
    }

    /**
     * coach 事实集：{@code 学员甲} 在风险表与理论表各一行，两行携带<strong>同一个</strong>
     * {@code studentId=101}（同一主体的多张事实表，§10.1.2 的 identity 口径）。
     */
    @Test
    void bindsSeveralFactRowsOfTheSameIdentityInsideOneSentence() {
        // 学员甲 的两张事实表（风险表 55 分、理论表 66 分/3 次）共享 studentId=101：
        // 同一主体引用自己的两个数字不是错配（Important 3 的 identity 口径）。
        assertThat(verifier.isSafeDelivery(
                "学员甲 模拟考试 55 分，科目一 平均分 66 分、练习 3 次。",
                facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isTrue();
    }

    @Test
    void rejectsASentenceWhenOneDisplayNameHidesTwoIdentities() {
        RoleAgentFactBundle ambiguous = bundleWith(
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                301L, "同名学员", 1, 2, new BigDecimal("55"), 55,
                                new BigDecimal("50"), 1, AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                302L, "同名学员", 1, 2, new BigDecimal("75"), 75,
                                new BigDecimal("75"), 0, AS_OF, AS_OF)));

        assertThat(verifier.isSafeDelivery(
                "同名学员 科目一 平均分 55 分", ambiguous, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("两个不同身份共用一个人名时必须拒绝，而不是合并")
                .isFalse();
        assertThat(verifier.deliveryViolation(
                "同名学员 科目一 平均分 55 分", ambiguous, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .contains("同名学员");
    }

    @Test
    void rejectsASentenceWhenAnIdentifiedRowAndAnUnverifiableRowShareOneDisplayName() {
        // Minor 5 的形状：[id=2, id=null] —— 可核验的学员 2 加一行无法核验的同名事实，
        // 不能被当成同一个人（否则两个同名学员的数字会被静默合并）。
        RoleAgentFactBundle mixed = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        2L, "学员丁", 2, null, null, "SUBJECT2", 55, "PENDING", true, AS_OF)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员丁", 1, 3, new BigDecimal("66"), 62, new BigDecimal("33.3"),
                        2, AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        assertThat(verifier.isSafeDelivery(
                "学员丁 科目一 平均分 66 分", mixed, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isFalse();
    }

    @Test
    void bindsAWrappedContinuationLineToTheParagraphSubject() {
        // Minor 7：姓名在上一行、数字被折到下一行时，段落主体仍然绑定到这个人，
        // 因此别人家的数字不会被"无主语"放过。
        String wrapped = """
                学员甲 的模拟考试成绩如下：
                最近一次模拟考试成绩为 55 分，需要继续观察。
                """;
        assertThat(verifier.isSafeDelivery(wrapped, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .isTrue();

        String otherSubject = """
                学员甲 的模拟考试成绩如下：
                最近一次模拟考试成绩为 75 分，需要继续观察。
                """;
        assertThat(verifier.isSafeDelivery(
                otherSubject, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("75 是学员乙的数字，折行后不得因为没有主语而放行")
                .isFalse();
    }

    @Test
    void acceptsADecimalPrecisionVariantOfAFactNumberOnBothGates() {
        assertThat(verifier.isSafeDelivery(
                "学员甲 科目一 平均分 66.0 分", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("delivery 门禁的数字口径")
                .isTrue();
        assertThat(verifier.isSafe(
                "当前范围有66.0条记录",
                verifier.deliveryAllowedTokens(facts()), null))
                .as("叙事字段的数字口径与 delivery 路径一致（Minor 3）")
                .isTrue();
    }

    @Test
    void degradedWordingSurvivesALongFactConstraintReason() {
        String fallback = new RoleAgentNarrativeTemplates()
                .deliveryFactConstraintFallback("第 2 行的数字 99 不在服务端事实中".repeat(40));

        assertThat(fallback)
                .as("§12.2 的合同措辞必须逐字出现，长原因只允许截断原因片段")
                .startsWith("交付物未通过事实约束（")
                .endsWith("），以下为降级输出。");
        assertThat(fallback.codePointCount(0, fallback.length())).isLessThan(200);
    }

    @Test
    void chargesTheRetryToTheRunThroughTheTracedModelEntryPoint() {
        AgentTrajectoryRecorder recorder = recorder();
        TracedChatModel traced =
                new TracedChatModel(new FixedReplyChatModel("学员甲 科目一 平均分 66 分"), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);
        int callsBefore = recorder.llmCallCount();

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 99 分", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        assertThat(assembly.retried()).isTrue();
        assertThat(recorder.llmCallCount())
                .as("重试必须经过唯一的 TracedChatModel 入口，因此被 maxLlmCalls/maxTotalTokens 计数")
                .isEqualTo(callsBefore + 1);
        assertThat(recorder.last(AgentTrajectoryEvent.MODEL)).isNotNull();
        assertThat(recorder.last(AgentTrajectoryEvent.MODEL).agent()).isEqualTo("teaching_plan_author");
        assertThat(recorder.last(AgentTrajectoryEvent.MODEL).model()).isEqualTo("qwen-plus");
        assertThat(assembly.run().delivery()).isEqualTo("学员甲 科目一 平均分 66 分");
    }

    /**
     * <strong>2026-09-18 线上 run 207</strong>：作者写出 1418 字的真报告，finalize 也正确读到 1418 字，
     * 但重试那一轮模型只回了一句 {@code 无有效交付物可生成。}（10 字符），而它<strong>通过了接受判据</strong>
     * （非空、不含事实外数字、不是围栏裸清单）——于是 {@code Assembly.run()} 被换成这句拒绝文案，
     * 一份完整报告以 {@code SUCCEEDED + 30 字符} 落库，页面又白了。
     *
     * <p>因此"重试值得替换原文"还差一条最朴素的判据：<strong>重试是一次重写，不能比它所替换的
     * 原文更短</strong>。比原文短就说明它没有在补全，而是在拒绝或截断。</p>
     */
    @Test
    void aShorterRetryNeverReplacesACleanDelivery() {
        AgentTrajectoryRecorder recorder = recorder();
        // 原文是一份体量足够、已经能渲染的完整报告（与 run 207 的 1418 字报告同形）；
        // 这里用一个事实之外的数字把它推进重试，重试却只回了一句 10 字符的拒绝。
        String report = "学员甲 科目一 平均分 66 分，建议优先关注。"
                + "学员乙 科目一 平均分 75 分，通过率 80%，暂不需要额外干预。"
                + "当前范围共有 2 名学员、1 名教练，理论练习记录 4 条，其中 2 条属于科目一。"
                + "建议按下周模拟考试结果复核一次，并保持现有训练节奏。";

        TracedChatModel traced = new TracedChatModel(
                new FixedReplyChatModel("无有效交付物可生成。"), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(report + "另有 99 条待办。", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(
                                traced, scope, "请重新输出完整交付物：{factConstraint}")));

        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.run().delivery())
                .as("10 码点的'无有效交付物可生成'是拒绝，不是重写：原文必须留下")
                .contains("学员甲 科目一 平均分 66 分")
                .doesNotContain("无有效交付物可生成");
        // 为什么这条长度判据不能跟着"事实干净就接受"一起删掉：run 207 的那句拒绝**同样**
        // 事实干净（里面没有任何数字、姓名或状态词），事实门禁从来就没有拦住过它。
        // "事实干净 ⇒ 接受"必须额外排除"这压根不是一份交付物"的回复，否则 1418 字的真报告
        // 会被 10 个码点的拒绝顶掉（本用例的上半段就是那个形状）。
        assertThat(verifier.deliveryViolation(
                "无有效交付物可生成。", facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("run 207 的拒绝文案是事实干净的——保护它只能靠'这不是交付物'这一类判据")
                .isEmpty();
        assertThat(assembly.run().status())
                .as("重试没有产出时运行必须走显式降级出口")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.factConstraint())
                .as("降级原因仍然是被交付的那份原文的具体违规（99），而不是那次拒绝")
                .contains("99");
    }

    /**
     * <strong>2026-09-19 线上 runs 327/329/330 + 8 连跑 335–342 的形状</strong>：第一次交付物
     * 只错在某个数字上，重试删掉那一期、其余照抄——于是它<strong>比原文短</strong>
     * （实测 1471&lt;1502、1508&lt;1617、1242&lt;1374 码点），而它<em>自己</em>事实干净。
     *
     * <p>旧判据（"重试不能比原文短"）在事实判定<strong>之前</strong>就丢掉了它，因此 5/5 次真实重试
     * 一次也没有走到门禁，每一次运行都只能拿<strong>第一次交付物自己的违规</strong>去降级。
     * 本用例锁定的就是这条：事实干净的重写即使更短，也必须成为本次交付物。</p>
     */
    @Test
    void aFactCleanShorterRetryReplacesTheDeliveryInsteadOfDegrading() {
        // 第一次交付物 = 一份合格报告 + 一个事实之外的数字（触发重试）；
        // 重试 = 同一份报告删掉那一期，因此**严格更短**，而且事实干净。
        String first = REPORT_WITHOUT_A_TABLE + "另有 99 条待办记录需要人工核对。\n";
        String revision = REPORT_WITHOUT_A_TABLE;
        assertThat(revision.codePointCount(0, revision.length()))
                .as("用例必须落在'有报告体量的修订'这条分支上，否则测到的是碎片判据而不是事实判据")
                .isGreaterThan(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(revision.codePointCount(0, revision.length()))
                .as("用例必须落在'比原文更短'这条分支上（否则测的不是这次改动）")
                .isLessThan(first.codePointCount(0, first.length()));
        assertThat(verifier.deliveryViolation(
                first, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY)).contains("99");
        assertThat(verifier.deliveryViolation(
                revision, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY)).isEmpty();

        AgentTrajectoryRecorder recorder = recorder();
        AtomicInteger retries = new AtomicInteger();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(first, recorder, (constraint, previousDelivery, factDigest) -> {
                    retries.incrementAndGet();
                    return revision;
                }));

        assertThat(retries).hasValue(1);
        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.run().status())
                .as("事实干净的重写必须被接受，而不是因为它比原文短十几个码点就被丢弃")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(assembly.run().delivery())
                .as("被接受的修订是**替换**（不是拼在降级通知之下）：接受路径与拼接路径不许互相矛盾")
                .isEqualTo(revision);
        assertThat(assembly.factConstraint()).isEmpty();
    }

    /**
     * 与上面那条配对：重试<strong>更短且仍然带着事实违规</strong>时照旧被拒。
     *
     * <p>本用例刻意让修订有报告体量（远高于碎片下限），因此拦住它的只能是<em>事实判据本身</em>，
     * 而不是"太短"或"不是交付物"。降级通知照旧引用被交付的第一次原文的原因（{@code 99}），
     * 而不是那次没有进入交付物的重试的 {@code 88}。</p>
     */
    @Test
    void aShorterRetryThatStillViolatesTheFactsIsStillRejected() {
        String first = REPORT_WITHOUT_A_TABLE + "另有 99 条待办记录需要人工核对。\n";
        String revision = REPORT_WITHOUT_A_TABLE.replace("平均分为 66 分", "平均分为 88 分");
        assertThat(revision.codePointCount(0, revision.length()))
                .as("修订必须有报告体量，否则拦住它的是碎片判据")
                .isGreaterThan(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(revision.codePointCount(0, revision.length()))
                .as("用例必须落在'比原文更短'这条分支上")
                .isLessThan(first.codePointCount(0, first.length()));
        assertThat(verifier.deliveryViolation(
                revision, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY)).contains("88");

        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(first, recorder, (constraint, previousDelivery, factDigest) -> revision));

        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.run().status())
                .as("更短不是问题，事实违规才是：仍带违规的重写不得成为交付物")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().delivery()).contains(first);
        assertThat(assembly.factConstraint())
                .as("通知描述被交付的那份正文（第一次的 99），而不是被丢弃的重试的 88")
                .contains("99")
                .doesNotContain("88");
    }

    /**
     * <strong>D1（2026-09-19 线上 runs 239/236/240/244）</strong>：重试只带着"上一版没通过 + 一句约束"
     * 去问模型，<em>没有</em>把正在修订的那份文本给它，于是模型只能从零编。run 239 的重试编出了
     * {@code 共 18 题}、{@code 第一章/第三章/第五章}、{@code "三位教练共同标记为必考"}；
     * run 240 的重试编出了 {@code 教练王磊}（事实里没有这个人）；run 236 的重试编出了
     * {@code 约车系统日志显示，近7日平均约车失败率为32.4%}。
     *
     * <p>因此重试必须把<strong>被替换的上一版交付物原文</strong>一起发过去，而且原文要自成一条
     * {@link UserMessage}（不与指令拼接），指令那条只留事实约束。</p>
     */
    @Test
    void theRetrySendsTheDeliveryBeingRevisedAsItsOwnMessage() {
        AgentTrajectoryRecorder recorder = recorder();
        RecordingChatModel provider = new RecordingChatModel("学员甲 科目一 平均分 66 分");
        TracedChatModel traced = new TracedChatModel(provider, "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);
        String previous = "学员甲 科目一 平均分 99 分，另有 1 条待办。";

        new AgentGraphResultAssembler().assemble(request(previous, recorder,
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(
                        traced, scope, null, "你是最终作者，请产出完整交付物。")));

        List<Message> instructions = provider.lastPrompt().getInstructions();
        assertThat(instructions)
                .as("重试提示词 = 角色卡 + 事实约束 + 事实摘要（E1）+ 上一版原文")
                .hasSize(4);
        assertThat(instructions.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(instructions.get(0).getText()).contains("你是最终作者");
        assertThat(instructions.get(1)).isInstanceOf(UserMessage.class);
        assertThat(instructions.get(1).getText())
                .as("事实约束仍然要发给模型")
                .contains("99");
        assertThat(instructions.get(1).getText())
                .as("上一版原文必须独立成一条消息，不能串进指令里")
                .doesNotContain(previous);
        assertThat(instructions.get(2)).isInstanceOf(UserMessage.class);
        assertThat(instructions.get(2).getText())
                .as("可引用的事实摘要自成一条消息（E1），不与指令或原文串在一起")
                .contains("可引用的数字")
                .doesNotContain(previous);
        assertThat(instructions.get(3)).isInstanceOf(UserMessage.class);
        assertThat(instructions.get(3).getText())
                .as("重试必须拿到它正在修订的那份文本")
                .contains(previous);
    }

    /** 上一版原文是有上限的：截断必须留痕，绝不静默把整份报告塞进提示词。 */
    @Test
    void boundsThePreviousDeliverySentBackToTheAuthor() {
        AgentTrajectoryRecorder recorder = recorder();
        RecordingChatModel provider = new RecordingChatModel("学员甲 科目一 平均分 66 分");
        TracedChatModel traced = new TracedChatModel(provider, "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);
        String previous = "当前范围需要优先关注。".repeat(400) + "另有 999 条待办。";
        assertThat(previous.codePointCount(0, previous.length()))
                .as("用例本身要超过上限，否则测不到截断")
                .isGreaterThan(AgentGraphResultAssembler.RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS);

        new AgentGraphResultAssembler().assemble(request(previous, recorder,
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        String sent = provider.lastPrompt().getInstructions().stream()
                .filter(UserMessage.class::isInstance)
                .map(Message::getText)
                .reduce((first, second) -> second)
                .orElseThrow();
        assertThat(sent).as("保头：前半段原文照旧发给模型").contains("当前范围需要优先关注。");
        assertThat(sent).as("截断必须留痕，模型要知道自己拿到的是残篇")
                .contains("截断");
        assertThat(sent.codePointCount(0, sent.length()))
                .as("上一版原文必须被限长，绝不静默撑爆提示词预算")
                .isLessThanOrEqualTo(AgentGraphResultAssembler.RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS
                        + 200);
    }

    /**
     * 上一版为空时<strong>不</strong>追加原文消息：重试提示词只有事实约束那条（外加 E1 的事实摘要，
     * 它承载的是"可以引用什么"，与"上一版是什么"无关）。
     */
    @Test
    void aBlankFirstDeliveryKeepsTheConstraintOnlyPrompt() {
        AgentTrajectoryRecorder recorder = recorder();
        RecordingChatModel provider = new RecordingChatModel("学员甲 科目一 平均分 66 分");
        TracedChatModel traced = new TracedChatModel(provider, "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);

        new AgentGraphResultAssembler().assemble(request("   ", recorder,
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        List<Message> instructions = provider.lastPrompt().getInstructions();
        assertThat(instructions).as("事实约束 + 事实摘要；没有原文那一条").hasSize(2);
        assertThat(instructions.get(0).getText()).contains("交付物为空");
        assertThat(instructions)
                .as("没有可修订的文本时绝不追加原文消息（指令自己会提到「上一版原文」这个说法，"
                        + "因此判据取原文块的开始标记）")
                .allSatisfy(message -> assertThat(message.getText())
                        .doesNotContain("以下是需要你修订的上一版交付物原文"));
    }

    /**
     * <strong>E1 的"不改变旧行为"半边</strong>：事实集为空时（没有任何数字/姓名/状态可以授权），
     * 重试提示词与今天逐字一致——不追加事实摘要消息。
     *
     * <p>空事实集下"允许引用的一切"是空集，发一条空的许可清单只会白占提示词预算并暗示模型
     * "有东西可以引用"。判据因此是<em>空则不发</em>，而不是"发一条空摘要"。</p>
     */
    @Test
    void anEmptyFactBundleAddsNoFactDigestMessage() {
        AgentTrajectoryRecorder recorder = recorder();
        RecordingChatModel provider = new RecordingChatModel("学员甲 科目一 平均分 66 分");
        TracedChatModel traced = new TracedChatModel(provider, "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);
        RoleAgentFactBundle empty = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), AS_OF);

        new AgentGraphResultAssembler().assemble(new AgentGraphResultAssembler.AssemblyRequest(
                run("学员甲 科目一 平均分 99 分"), recorder, "TEACHING_PLAN", empty,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, List.of(), "",
                AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null), null));

        List<Message> instructions = provider.lastPrompt().getInstructions();
        assertThat(instructions)
                .as("没有事实可授权时不追加事实摘要消息：约束那条 + 上一版原文")
                .hasSize(2);
        assertThat(instructions.get(0).getText()).contains("99");
    }

    /**
     * <strong>E1 的配对用例</strong>：事实摘要<strong>是权限上下文，不是放宽</strong>。
     *
     * <p>重试这一轮拿到了摘要（事实集里有 2/3/8/12/33.3/55/62/66/71/75/80 等数字），但它仍然
     * 写下一个摘要里没有、事实里也没有的数字 {@code 37.5}——门禁一字未改，照旧拒绝，运行照旧
     * 走 {@code DELIVERY_FACT_CONSTRAINT} 降级出口。"模型看到了许可清单"绝不等于"清单之外的数字被放行"。</p>
     */
    @Test
    void theFactDigestDoesNotAuthorizeAnInventedNumber() {
        AgentTrajectoryRecorder recorder = recorder();
        String revision = "学员甲 科目一 平均分 66 分，另有 37.5 条待办记录需要人工复核。";
        TracedChatModel traced = new TracedChatModel(new FixedReplyChatModel(revision), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 99 分", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        assertThat(assembly.retried()).isTrue();
        assertThat(verifier.deliveryViolation(
                revision, facts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("门禁一字未改：摘要里没有的 37.5 照旧被判'不在服务端事实中'")
                .contains("37.5");
        assertThat(assembly.run().status())
                .as("事实摘要不给任何数字开口子：带现算数字的修订不可能被接受")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().delivery())
                .as("这次修订只被原样附加在降级通知之下，而不是被当成成功交付物")
                .contains(AgentGraphResult.DEGRADE_LABEL)
                .contains(revision);
    }

    /**
     * <strong>E1 的预算口径</strong>：事实摘要<strong>必须被限长</strong>。
     *
     * <p>重试提示词<em>不</em>经过 {@code GraphExpertFactory.trimToBudget}（那条预算只作用于专家窗口，
     * 重试是 {@code TracedChatModel} 直发），因此上限只能由摘要自己保证。一份 100 人的事实集
     * 若不设限，光数字清单就能吃掉数千码点——那会把一次重试推到 {@code max-prompt-tokens} 之上。</p>
     */
    @Test
    void boundsTheFactDigestSoItCannotBlowThePromptBudget() {
        List<RoleAgentFactRows.CoachStudentRiskRow> risks = new ArrayList<>();
        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();
        for (int index = 1; index <= 100; index++) {
            risks.add(new RoleAgentFactRows.CoachStudentRiskRow(
                    "学员" + index, index, null, null, "SUBJECT2", 50 + index, "PENDING", true, AS_OF));
            aggregates.add(new RoleAgentFactRows.AggregateRow(
                    "metric_" + index + "_with_a_long_category_name", "PENDING", 1000 + index, AS_OF));
        }
        RoleAgentFactBundle big = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                risks, List.of(), aggregates, List.of(), List.of(), List.of(), AS_OF);

        String digest = AgentGraphResultAssembler.factDigestBlock(verifier.deliveryVocabulary(
                big, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY));

        assertThat(digest.codePointCount(0, digest.length()))
                .as("摘要整体必须在上限内，绝不静默撑爆提示词预算")
                .isLessThanOrEqualTo(AgentGraphResultAssembler.RETRY_FACT_DIGEST_MAX_CODE_POINTS);
        assertThat(digest)
                .as("数字远比散文重要：清单主体是数字")
                .contains("可引用的数字");
        assertThat(digest)
                .as("清单被限长时必须留痕，模型要知道自己拿到的是残篇")
                .contains("截断");
    }

    /**
     * <strong>D2（线上 run 240）</strong>：第一次交付物是一份 1550 字的真报告（第 2 行含事实外的
     * {@code 999}），重试 860 字（更短，因此按既有判据<em>不会</em>进入交付物，正文保留第一次那份），
     * 但落库的通知引用的是<em>重试</em>的原因——{@code 第8行的写操作动词 分配 不被允许}，
     * 而交付物第 8 行是空行，那句话根本不在交付物里。
     *
     * <p>判据：通知必须描述<strong>被交付的那份文本</strong>。重试没有进入交付物时，通知就是第一次的
     * 具体原因；并且通知引用的"第 N 行 + token"必须真的出现在交付物正文里。</p>
     */
    @Test
    void aKeptFirstDeliveryIsDescribedByItsOwnViolation() {
        AgentTrajectoryRecorder recorder = recorder();
        String first = "学员甲 科目一 平均分 66 分，建议优先关注。\n另有 999 条待办。";
        // 更短（不会被拼进交付物）且自带另一个违规（第1行的AI自称写动词 分配）的重试。
        String retry = "学员乙 已为您分配 教练甲。";

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(first, recorder, (constraint, previousDelivery, factDigest) -> retry));

        assertThat(assembly.retried()).isTrue();
        String delivered = assembly.run().delivery();
        assertThat(delivered).as("正文保留第一次的原文").contains(first);
        assertThat(assembly.factConstraint())
                .as("通知必须描述被交付的文本，而不是被丢弃的那次重试")
                .contains("999")
                .doesNotContain("分配");
        assertNoticeCitesLineOfTheDeliveredText(delivered, "999", "第(\\d+)行的数字");
    }

    /**
     * D2 的合法情形：重试<strong>确实被拼进了交付物</strong>（这里第一次交付物是一段围栏裸清单，
     * 因此重试更长时会被 {@code joinProduced} 追加到正文里）。此时正文已经变了，通知必须描述
     * <strong>拼接后的正文</strong>：重试那句"建议分配…"就在正文里，行号也属于正文。
     */
    @Test
    void aJoinedRetryIsDescribedAgainstTheJoinedDelivery() {
        AgentTrajectoryRecorder recorder = recorder();
        String fence = "```markdown\n学员甲  \n学员乙\n```";
        String retry = "学员乙 已为您分配新的带教名额，同时复核待办记录以免遗漏，并保持观察。";

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(fence, recorder, (constraint, previousDelivery, factDigest) -> retry));

        assertThat(assembly.retried()).isTrue();
        String delivered = assembly.run().delivery();
        assertThat(delivered)
                .as("重试被拼进交付物：它的文本必须在正文里，通知才有资格引用它")
                .contains(retry);
        assertThat(assembly.factConstraint())
                .as("正文里确实有写动词，通知就引用它")
                .contains("写操作动词 分配");
        assertNoticeCitesLineOfTheDeliveredText(delivered, "分配", "(\\d+)行的写操作动词");
    }

    /**
     * Task 2 的机械判据：降级通知第一行引用的"第 N 行 + token"必须真的出现在交付物里。
     *
     * <p>通知自己占了交付物的第一行，因此"正文第 N 行"就是交付物的第 N+1 行（0 基下标 N）。</p>
     */
    private static void assertNoticeCitesLineOfTheDeliveredText(String delivered,
                                                               String token,
                                                               String lineNumberPattern) {
        List<String> lines = List.of(delivered.split("\r?\n", -1));
        String notice = lines.get(0);
        assertThat(notice).as("降级通知必须引用 %s", token).contains(token);
        Matcher cited = Pattern.compile(lineNumberPattern).matcher(notice);
        assertThat(cited.find())
                .as("降级通知必须给出可核对的行号：%s", notice)
                .isTrue();
        int line = Integer.parseInt(cited.group(1));
        assertThat(lines.size())
                .as("通知引用的第 %d 行必须真的存在", line)
                .isGreaterThan(line);
        assertThat(lines.get(line))
                .as("正文第 %d 行必须真的含有 %s（通知与正文必须描述同一份文本）", line, token)
                .contains(token);
    }

    /**
     * <strong>2026-09-18 线上 run 166</strong>：反"碎片覆盖真报告"的判据只作用在<em>第一次</em>交付物上，
     * 重试那一段走的是另一条接受分支（{@code isSafeDelivery}），于是重试只要再吐一段围栏裸清单，
     * 就会被当成"重试成功"，{@code Assembly.run()} 被换成碎片——一次已经有 1373 字真报告的运行，
     * 最终以 40 字的 {@code ```markdown\n王建国 …\n```} 落库，页面一片空白。
     *
     * <p>实测日志（run 166）：{@code ai_agent_finalize_read length=1373} →
     * {@code ai_agent_assemble_input length=1373} → {@code ai_agent_persist_delivery length=40}，
     * 中途两次 {@code operations_author} 调用（{@code outTokens=19}）就是那次重试。</p>
     *
     * <p>因此重试的接受判据必须与第一次完全同构：<em>同样</em>要过"这不是报告"的判据。
     * 不成立时按"重试没有产出"处理——保留第一次的报告原文与第一次的具体原因，
     * 而不是用碎片把它顶掉。</p>
     */
    @Test
    void aRetryThatIsAnotherFencedBareListDoesNotReplaceTheReport() {
        AgentTrajectoryRecorder recorder = recorder();
        // 第一次交付物是**一份真报告**（含事实中的数字 66），只是触发重试的约束来自别处；
        // 重试才吐出 40 字碎片。这正是 run 166 的形状：1373 字的报告被 40 字的碎片顶掉。
        String firstReport = "学员甲 科目一 平均分 66 分，建议优先关注。";
        // 与 AgentGraphResultAssembler.NOT_A_REPORT_REASON 同字面量（那个常量是包内可见）。
        String notAReport = "交付物不是一份报告（只是被围栏包裹的清单/片段）";
        TracedChatModel traced = new TracedChatModel(
                new FixedReplyChatModel("```markdown\n学员甲  \n学员乙\n```"), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);

        // 第一次交付物含事实之外的数字 99 → 触发重试；重试回来的却是围栏裸清单。
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(firstReport + "另有 99 条待办。", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        assertThat(assembly.retried())
                .as("重试确实发生过（否则这条用例测的不是那条分支）")
                .isTrue();
        assertThat(assembly.run().delivery())
                .as("围栏裸清单的重试不得顶掉真报告")
                .contains(firstReport)
                .doesNotEndWith("学员乙\n```");
        assertThat(assembly.run().delivery())
                .as("不合格的重试按'重试没有产出'处理，不改写第一次的具体原因")
                .contains("99")
                .doesNotContain(notAReport);
    }

    @Test
    void degradesInsteadOfPropagatingWhenTheRetryProviderFails() {
        AgentTrajectoryRecorder recorder = recorder();
        TracedChatModel traced = new TracedChatModel(new ThrowingChatModel(), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder);

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 99 分", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.run().status())
                .as("provider 失败的重试必须降级，而不是把异常抛给调用方")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT);
        assertThat(assembly.factConstraint())
                .as("重试没有产出时保留第一次的具体事实约束")
                .contains("99");
        assertThat(assembly.run().delivery())
                .startsWith(AgentGraphResult.DEGRADE_LABEL)
                .contains("交付物未通过事实约束", "99");
        assertThat(recorder.last(AgentTrajectoryEvent.FINALIZE).degraded()).isTrue();
    }

    @Test
    void degradesInsteadOfPropagatingWhenTheRetryTripsTheCallGuardrail() {
        AgentTrajectoryRecorder recorder = recorder();
        AgentGraphGuardrail guardrail = AgentGraphGuardrail.of(definitionMaxLlmCallsOne(), recorder);
        // 作者自己的那次调用已经用掉唯一额度，因此重试这次调用会在联系 provider 之前被拒绝。
        guardrail.checkBeforeModelStep("teaching_plan_author");
        TracedChatModel traced = new TracedChatModel(
                new FixedReplyChatModel("学员甲 科目一 平均分 66 分"), "qwen-plus");
        AgentModelCallScope scope = new AgentModelCallScope("coach_teaching_graph", "COACH",
                "teaching_plan_author", AgentTrajectoryEvent.MODEL, recorder, guardrail);

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 99 分", recorder,
                        AgentGraphResultAssembler.FinalAuthorRetry.forChatModel(traced, scope, null)));

        assertThat(assembly.retried()).isTrue();
        assertThat(assembly.run().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT);
        assertThat(assembly.run().delivery()).contains("99");
        assertThat(recorder.last(AgentTrajectoryEvent.MODEL))
                .as("被护栏拒绝的调用不写 model 事件")
                .isNull();
        assertThat(recorder.last(AgentTrajectoryEvent.GUARDRAIL))
                .as("护栏触发本身仍然留痕")
                .isNotNull();
    }

    @Test
    void degradesInsteadOfPropagatingWhenARetrySeamThrows() {
        AgentTrajectoryRecorder recorder = recorder();

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request("学员甲 科目一 平均分 99 分", recorder, (constraint, previousDelivery, factDigest) -> {
                    throw new IllegalStateException("seam blew up");
                }));

        assertThat(assembly.run().status())
                .as("装配器不依赖某个重试实现的自律：任何 RuntimeException 都归一成空回复")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(assembly.run().orchestration().guardrailTripped())
                .isEqualTo(AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT);
        assertThat(assembly.run().delivery()).contains("99");
    }

    /**
     * <strong>用户 2026-09-20：交付物末尾"戛然而止"。</strong>
     *
     * <p>现状是没有任何收尾判据——末节丢失、正文停在半句话，都会以 {@code SUCCEEDED} 落库
     * （{@code AgentGraphResultAssembler} 此前只查"非空 / 事实安全 / 不是围栏裸清单"三条）。</p>
     *
     * <p>这条用例锁住两条：①截断的报告会被判成不完整；②不完整的报告走<strong>既有的重试缝</strong>
     * （不是新增降级分支），重试合格即被采纳。</p>
     */
    @Test
    void retriesAStudentReportThatStopsBeforeItsLastSection() {
        String truncated = """
                ## 每日题量
                学员甲 科目一练习 3 次。
                ## 复习频次
                按常规节奏复练。
                ## 错题类型分布
                单选题 14 题。
                ## 薄弱章节分布
                安全法 19 题。
                ## 针对性练习动作
                复练单选与判断题。
                """;
        String complete = """
                ## 每日题量
                学员甲 科目一练习 3 次。
                ## 复习频次
                按常规节奏复练。
                ## 错题类型分布
                单选题 14 题。
                ## 薄弱章节分布
                安全法 19 题。
                ## 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                ## 下一步行动
                1. 核对安全法错题记录，确认错因归类。
                2. 复练单选题，观察是否仍在同一章节出错。
                """;

        assertThat(AgentGraphResultAssembler.isCompleteReport(truncated))
                .as("末节缺失的报告必须被判成不完整")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isCompleteReport(complete))
                .as("七节齐全且以句末标点收尾的报告是完整的")
                .isTrue();

        AgentTrajectoryRecorder recorder = studentRecorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(studentRequest(truncated, recorder,
                        (feedback, previous, digest) -> complete));

        assertThat(assembly.retried()).as("不完整必须走既有重试缝").isTrue();
        assertThat(assembly.run().delivery()).isEqualTo(complete);
        assertThat(assembly.factConstraint()).isEmpty();
    }

    /** 重试自己也不完整时按"重试没有产出"处理，保留第一次的正文与原因。 */
    @Test
    void keepsTheFirstDeliveryWhenTheRetryIsAlsoIncomplete() {
        String truncated = "## 每日题量\n学员甲 科目一练习 3 次。\n## 下一步行动\n核对错题本记录";

        AgentTrajectoryRecorder recorder = studentRecorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(studentRequest(truncated, recorder,
                        (feedback, previous, digest) -> "## 每日题量\n学员甲 科目一练习 3 次"));

        assertThat(assembly.run().delivery())
                .as("重试不完整时保留第一次的原文与原因")
                // 出口是既有的 deliveryFactConstraint：**通知 + 原文**（同
                // retriesTheFinalAuthorExactlyOnceWithTheFactConstraintThenDegrades 的契约），
                // 因此这里断言"正文被逐字保留"，而不是"正文就是整份交付物"。
                .contains(truncated);
        assertThat(assembly.factConstraint()).as("降级原因必须写明正文未收尾").contains("收尾");
    }

    /**
     * <strong>硬边界：完整性门禁只对学员图生效。</strong>
     * 教练 / 驾校 / 管理员三份报告没有 {@code ## 下一步行动} 这一节，
     * "末节落在后 1/3"的判据对它们不成立，三张图的既有行为一字不改。
     */
    @Test
    void doesNotApplyTheCompletenessGateToTheOtherThreeGraphs() {
        String coachReportWithoutStepSection = "## 本期教学重点\n教练甲 名下学员 12 名。";

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(request(coachReportWithoutStepSection, recorder(), null));

        assertThat(assembly.factConstraint())
                .as("教练图不得因为缺少「下一步行动」而被判不完整")
                .isEmpty();
        assertThat(assembly.run().delivery()).isEqualTo(coachReportWithoutStepSection);
    }

    /** 停在半句话上（没有句末标点）的报告同样不完整。 */
    @Test
    void treatsAReportThatStopsMidSentenceAsIncomplete() {
        // 判据里还有"体量必须高于 NON_DELIVERY_REPLY_MAX_CODE_POINTS"这一条（一两百字的回复是
        // "作者没产出"，不是"没写完"），因此正例必须真的有一份报告的体量；两个样本**只差最后
        // 一个字符**，这样被观测到的差异只可能是"收没收尾"。
        String stopsMidSentence = """
                ## 每日题量
                学员甲 科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
                ## 复习频次
                按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                单选题 14 题，判断题 8 题，多选题 2 题。
                ## 薄弱章节分布
                安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
                ## 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                ## 下一步行动
                1. 核对错题本记录，确认错因归类。
                2. 复练单选题，观察是否仍在同一章节出错""";

        assertThat(AgentGraphResultAssembler.isCompleteReport(stopsMidSentence))
                .as("末节标题在但正文没有收尾")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isCompleteReport(stopsMidSentence + "。"))
                .as("以句末标点收尾才是完整")
                .isTrue();
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("（同类型题能连续两次做对。）"))
                .as("成对符号收尾：`）` 之后仍要看到句末标点")
                .isTrue();
    }

    /**
     * <strong>末节标题带装饰 emoji 是合法的（作者卡明确允许），不能因此被判成"缺末节"。</strong>
     *
     * <p>末节判据按标题文本工作，而 {@code agent-graphs.yml} 允许学员作者"在章节标题或要点前使用
     * 少量 emoji 作为装饰"——{@code ## ✅ 下一步行动} 因此是一份<em>正确</em>的报告；按字面匹配
     * {@code ## 下一步行动} 会把这条正确路径打成重试，重写仍带装饰时再降级成一次假警报。</p>
     *
     * <p>修法不在判据里各写一份容错，而在交付物的唯一入口：{@code normalizeDeliveryStructure}
     * 把标题文本开头的装饰前缀删掉。判据与 Task 4 的 {@code h2} 章节卡片于是看到同一份标题文本，
     * 而正文行一个字符都不动。</p>
     */
    @Test
    void treatsADecoratedFinalSectionAsPresentAndNormalizesItsTitle() {
        String decorated = """
                ## 📘 每日题量
                学员甲 科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
                ## 🔁 复习频次
                按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 🧩 错题类型分布
                单选题 14 题，判断题 8 题，多选题 2 题。
                ## 📚 薄弱章节分布
                安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
                ## 🎯 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                ## ✅ 下一步行动
                1. 核对安全法错题记录，确认错因归类。
                2. 复练单选题，观察是否仍在同一章节出错。
                """;

        // 作者的装饰预算是"总计不超过 6 个"（agent-graphs.yml:111），样本必须落在预算之内：
        // 图形符号（So）逐个计数，七个章节里只装饰六个。
        int decorations = 0;
        for (int index = 0; index < decorated.length(); ) {
            int codePoint = decorated.codePointAt(index);
            if (Character.getType(codePoint) == Character.OTHER_SYMBOL) {
                decorations++;
            }
            index += Character.charCount(codePoint);
        }
        assertThat(decorations)
                .as("样本的装饰正好是作者卡授权的 6 个上限（第七个章节标题不装饰）")
                .isEqualTo(6);
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(decorated))
                .as("标题行归一成逐字的骨架标题；正文行一个字符都不动")
                .startsWith("## 每日题量\n")
                .contains("\n## 下一步行动\n", "\n## 每日练习建议\n")
                .doesNotContain("## ✅", "## 📘", "## 🔁", "## 🧩", "## 📚", "## 🎯");
        assertThat(AgentGraphResultAssembler.isCompleteReport(decorated))
                .as("装饰不改判据：这是一份完整报告")
                .isTrue();
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure("## ✅\n正文。"))
                .as("标题名全是装饰时原样留着：删掉它等于删掉整节标题")
                .isEqualTo("## ✅\n正文。");

        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(studentRequest(decorated, studentRecorder(), null));

        assertThat(assembly.factConstraint())
                .as("装饰不得让运行降级：完整性判据与事实门禁都不受影响")
                .isEmpty();
        assertThat(assembly.run().delivery())
                .as("落库与展示的是归一化后的标题文本")
                .contains("## 下一步行动")
                .doesNotContain("## ✅", "## 📘");
    }

    /**
     * <strong>标题行的分隔形状也必须收敛成一个空格</strong>：{@code ##} 与标题名之间的分隔空白
     * （含不换行空格 NBSP）和装饰一样，都会让逐字的末节匹配落空——{@code ##  下一步行动} 里的第二个
     * 空格、{@code ## 📘}NBSP{@code 下一步行动} 里的 NBSP 都会让 {@code lastIndexOf("## 下一步行动")}
     * 失效，于是一份正确的报告被假重试（"末尾戛然而止"的对策反过来打自己）。</p>
     *
     * <p>多空格那条连<em>没有装饰</em>的标题都会中招，因此这不是装饰的子问题：把"分隔空白收敛成一个
     * 空格"删掉，本用例的每一条断言都会立刻变红（见报告的 mutation 证据）。</p>
     */
    @Test
    void normalizesEveryHeadingSeparatorShapeOntoASingleSpace() {
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(
                "##  下一步行动\n1. 核对错题本记录。\n"))
                .as("两个空格的分隔（连装饰都没有）同样收敛成一个普通空格")
                .isEqualTo("## 下一步行动\n1. 核对错题本记录。\n");
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(
                "##  ✅ 下一步行动\n1. 核对错题本记录。\n"))
                .as("装饰前面多一个空格同样收敛")
                .isEqualTo("## 下一步行动\n1. 核对错题本记录。\n");
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(
                "## 📘\u00A0下一步行动\n1. 核对错题本记录。\n"))
                .as("NBSP 也是分隔空白：装饰与其后的 NBSP 一起收敛")
                .isEqualTo("## 下一步行动\n1. 核对错题本记录。\n");
        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(
                "## ✅ 📘 下一步行动\n1. 核对错题本记录。\n"))
                .as("多个装饰之间夹着空格时要一路吃完，不能停在第二个装饰上")
                .isEqualTo("## 下一步行动\n1. 核对错题本记录。\n");

        String reportSized = """
                ## 每日题量
                学员甲 科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
                ## 复习频次
                按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                单选题 14 题，判断题 8 题，多选题 2 题。
                ## 薄弱章节分布
                安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
                ## 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                """;
        assertThat(AgentGraphResultAssembler.isCompleteReport(
                reportSized + "##  ✅ 下一步行动\n1. 核对安全法错题记录。\n"))
                .as("末节标题多带一个空格，报告仍然是完整的")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isCompleteReport(
                reportSized + "## 📘\u00A0下一步行动\n1. 核对安全法错题记录。\n"))
                .as("末节标题用 NBSP 分隔，报告仍然是完整的")
                .isTrue();
    }

    /**
     * <strong>头号判据（用户 2026-09-20 的原始投诉形状）：末节整节缺失。</strong>
     *
     * <p>样本刻意做成"生产形状"：报告的体量（300+ 码点）与末句收尾都成立，被拒的原因<em>只可能</em>
     * 是末节不在后段——{@code isCompleteReport} 里"末节标题必须落在后段"那一条删掉，本用例立刻变红
     * （见报告的 mutation 证据）。</p>
     */
    @Test
    void rejectsAReportSizedDeliveryWhoseFinalSectionIsGone() {
        String withoutFinalSection = """
                ## 每日题量
                学员甲 科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
                ## 复习频次
                按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                单选题 14 题，判断题 8 题，多选题 2 题。
                ## 薄弱章节分布
                安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
                ## 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                """;

        assertThat(withoutFinalSection.codePointCount(0, withoutFinalSection.length()))
                .as("用例必须落在'有报告体量'这一侧，否则测到的是体量下限而不是结构")
                .isGreaterThan(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation(withoutFinalSection))
                .as("末句是完整的：被拒的原因只能剩下'末节不在后段'")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isCompleteReport(withoutFinalSection))
                .as("末节整节缺失 ⇒ 不完整")
                .isFalse();
    }

    /**
     * <strong>末节提前也不算收尾</strong>：{@code ## 下一步行动} 出现在正文前 35%（这里是第二节），
     * 后面还被别的章节盖过去——读者翻到末尾时看到的仍不是行动清单。
     *
     * <p>体量与末句收尾都成立，因此"末节必须落在后段"那一条删掉，本用例立刻变红。</p>
     */
    @Test
    void rejectsADeliveryWhoseFinalSectionIsNotInTheTail() {
        String finalSectionTooEarly = """
                ## 每日题量
                学员甲 科目一练习 3 次，理论练习记录 2 条，最近一次练习成绩 62 分。
                ## 下一步行动
                1. 核对安全法错题记录，确认错因归类。
                ## 复习频次
                按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                ## 错题类型分布
                单选题 14 题，判断题 8 题，多选题 2 题。
                ## 薄弱章节分布
                安全法 19 题，记分 3 题，交通信号 1 题，高速公路 1 题。
                ## 针对性练习动作
                动作：复练单选题与判断题。目标：单选题最多。完成标准：同类型题能连续两次做对。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                """;

        assertThat(finalSectionTooEarly.codePointCount(0, finalSectionTooEarly.length()))
                .as("用例必须落在'有报告体量'这一侧")
                .isGreaterThan(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation(finalSectionTooEarly))
                .as("末句是完整的：被拒的原因只能剩下'末节不在后段'")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isCompleteReport(finalSectionTooEarly))
                .as("末节落在正文前段 ⇒ 不完整")
                .isFalse();
    }

    /**
     * <strong>体量下限</strong>：结构齐全（末节在后段、以句末标点收尾）但只有一两百字的回复是
     * "作者没产出"，不是"没写完"——与 {@code isNonDeliveryReply} 同一把尺子。
     *
     * <p>把 {@code isCompleteReport} 里的体量下限删掉，本用例立刻变红（它会返回 true）。</p>
     */
    @Test
    void rejectsAShortButWellFormedDeliveryBelowTheReportFloor() {
        String tooShortToBeAReport = """
                ## 每日题量
                学员甲 科目一练习 3 次。
                ## 下一步行动
                1. 核对错题本记录。
                """;

        assertThat(tooShortToBeAReport.codePointCount(0, tooShortToBeAReport.length()))
                .as("用例必须落在体量下限之下")
                .isLessThanOrEqualTo(AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS);
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation(tooShortToBeAReport))
                .as("末句是完整的：被拒的原因只能剩下'体量不足'")
                .isTrue();
        assertThat(AgentGraphResultAssembler.isCompleteReport(tooShortToBeAReport))
                .as("结构齐全但体量不足 ⇒ 仍然不是一份可交付的报告")
                .isFalse();
    }

    /**
     * <strong>重试侧的完整性判据必须承重</strong>：事实干净、而且比第一次<em>更长</em>的重写，
     * 只要自己也没收尾，同样不得顶掉第一次的交付物。
     *
     * <p>这条用例的判据是"删掉它还能不能全绿"：{@code isAcceptableRetry} 里
     * {@code studentGraph && !isCompleteReport(...)} 那一行如果不写，下面这份重试会以
     * "事实干净 + 不比原文短"被直接采纳（长度规则的另一半只拦<em>更短</em>的回复），
     * 第一次的正文与原因一起消失——这正是"重试绕过质量门"的后门形状。
     * 与 {@code aRetryThatIsAnotherFencedBareListDoesNotReplaceTheReport} 同一条纪律：
     * 保护性判据必须有能证伪它的用例。</p>
     */
    @Test
    void aLongerFactCleanRetryThatIsAlsoIncompleteDoesNotReplaceTheReport() {
        String truncated = "## 每日题量\n学员甲 科目一练习 3 次。\n## 下一步行动\n核对错题本记录";
        // 事实干净（3/14/19 都在 studentFacts 里）、比原文长，但末句停在"出错"上：只有完整性判据能拒绝它。
        String longerButUnfinished = """
                ## 每日题量
                学员甲 科目一练习 3 次。
                ## 复习频次
                按常规节奏复练。
                ## 错题类型分布
                单选题 14 题。
                ## 薄弱章节分布
                安全法 19 题。
                ## 针对性练习动作
                复练单选与判断题。
                ## 每日练习建议
                第一阶段·补最薄弱章节：练习内容为安全法错题。时长档位：常规。完成标准：能复述错因。
                第二阶段·按题型攻坚：练习内容为单选题复练。时长档位：加长。完成标准：正确率稳定。
                第三阶段·全章回顾：练习内容为全章浏览。时长档位：短。完成标准：不再有陌生章节。
                ## 下一步行动
                1. 核对安全法错题记录，确认错因归类。
                2. 复练单选题，观察是否仍在同一章节出错""";

        AgentTrajectoryRecorder recorder = studentRecorder();
        AgentGraphResultAssembler.Assembly assembly = new AgentGraphResultAssembler()
                .assemble(studentRequest(truncated, recorder,
                        (feedback, previous, digest) -> longerButUnfinished));

        assertThat(assembly.retried()).as("第一次交付物缺末节收尾").isTrue();
        assertThat(assembly.run().delivery())
                .as("更长但同样没收尾的重试按'重试没有产出'处理：第一次的原文必须留下")
                .contains(truncated)
                .doesNotContain("每日练习建议");
        assertThat(assembly.factConstraint()).contains("收尾");
    }

    /**
     * <strong>2026-09-20 最终评审 Important 3（假阳性收窄）</strong>：末句被 Markdown 装饰或
     * 由成对书名号收尾，都是<em>正常收尾</em>，不得被判成未收尾。
     *
     * <p>原先的容错集只有 {@code ）)」』”"'}，于是 {@code …记录。**}、{@code …记录。`}、
     * {@code …《错题本》。} 这三种写法都会白烧一次重试，并可能挂上一条"没有写完整"的降级通知——
     * 这是本分支新增门禁自己的假阳性。这条用例对每一种写法分别证伪：把对应字符从集合里删掉，
     * 对应用例立刻变红。</p>
     */
    @Test
    void treatsMarkdownAndBracketDecorationAsAValidSentenceEnding() {
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("核对错题本记录。**"))
                .as("末句被粗体包裹").isTrue();
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("核对错题本记录。`"))
                .as("末句被行内代码包裹").isTrue();
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("详见《错题本》。"))
                .as("书名号收尾").isTrue();
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("详见【错题本】。"))
                .as("方头括号收尾").isTrue();
        assertThat(AgentGraphResultAssembler.endsWithSentenceFinalPunctuation("核对错题本记录"))
                .as("反面：没有句末标点的半句话仍然不完整").isFalse();
    }

    /**
     * <strong>2026-09-20 最终评审 Important 3（第二个硬度点）</strong>：末节必须是<em>二级</em>标题。
     *
     * <p>原先用子串匹配，于是 {@code ### 下一步行动}（三级）与围栏里的同名标题都能让门禁放行；
     * 而前端只把 {@code ##} 当章节卡片与导航项——那种输入在页面上既没有卡片也没有导航项，
     * "没有层次"的症状会静默回来。改成行首匹配后这两种形状都必须被判成缺末节。</p>
     */
    @Test
    void doesNotAcceptADeepOrFencedFinalSectionAsTheLastSection() {
        String filler = "本次分析范围内错题本题量为 24 题，安全法 19 题，记分 3 题。".repeat(6);
        String h3Tail = "## 每日题量\n" + filler + "\n### 下一步行动\n1. 核对错题本记录。";
        String fencedTail = "## 每日题量\n" + filler + "\n```\n## 下一步行动\n```\n1. 核对错题本记录。";

        assertThat(AgentGraphResultAssembler.isCompleteReport(h3Tail))
                .as("三级标题不是章节：前端不会为它渲染卡片或导航项").isFalse();
        assertThat(AgentGraphResultAssembler.isCompleteReport(fencedTail))
                .as("围栏里的同名标题是示例文本，不是末节").isFalse();
        assertThat(AgentGraphResultAssembler.isCompleteReport(
                "## 每日题量\n" + filler + "\n## 下一步行动\n1. 核对错题本记录。"))
                .as("配对：同样体量的行首二级末节必须通过").isTrue();
    }

    /** 只允许一次模型调用的图定义：用在护栏拒绝重试的用例里。 */
    private static AgentGraphDefinition definitionMaxLlmCallsOne() {
        return new AgentGraphDefinition(
                "coach_teaching_graph",
                "COACH",
                "COACH_TEACHING",
                new AgentGraphDefinition.Supervisor("supervisor", "system", "instruction",
                        List.of("teaching_plan_author", "FINISH")),
                List.of(new AgentGraphDefinition.Expert("teaching_plan_author", "description",
                        "system", "teaching_plan", List.of(), true)),
                new AgentGraphDefinition.Guardrails(10, 1, 60_000L));
    }

    /** provider 抛异常（例如连接失败）的 stub 图模型。 */
    private static final class ThrowingChatModel implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            throw new IllegalStateException("provider unreachable");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.error(new IllegalStateException("provider unreachable"));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-plus").build();
        }
    }

    static RoleAgentFactBundle bundleWith(
            List<RoleAgentFactRows.TheoryPracticeRow> theoryPractice) {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), theoryPractice, List.of(), List.of(), AS_OF);
    }

    /** 固定回复的 stub 图模型：用于断言重试确实经过唯一的模型入口。 */
    private static final class FixedReplyChatModel implements ChatModel {

        private final String reply;

        FixedReplyChatModel(String reply) {
            this.reply = reply;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-plus").build();
        }
    }

    /**
     * 会记下每一次提示词的 stub 图模型（Task 1/D1）：重试缝发的到底是什么，只能从提示词本身断言。
     */
    private static final class RecordingChatModel implements ChatModel {

        private final String reply;
        private final List<Prompt> prompts = new ArrayList<>();

        RecordingChatModel(String reply) {
            this.reply = reply;
        }

        Prompt lastPrompt() {
            assertThat(prompts).as("模型必须真的被调用过").isNotEmpty();
            return prompts.get(prompts.size() - 1);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("qwen-plus").build();
        }
    }

    static RoleAgentFactBundle facts() {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        101L, "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", true, AS_OF)),
                List.of(new RoleAgentFactRows.CoachLoadRow(11L, "教练甲", 12, 3, 8, AS_OF)),
                List.of(new RoleAgentFactRows.AggregateRow("student_onboarding", "ACTIVE", 8, AS_OF)),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                101L, "学员甲", 1, 3, new BigDecimal("66"), 62,
                                new BigDecimal("33.3"), 2, AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                202L, "学员乙", 1, 4, new BigDecimal("75"), 71,
                                new BigDecimal("80"), 0, AS_OF, AS_OF)),
                List.of(),
                List.of("仅覆盖近期可读取的理论记录"),
                AS_OF);
    }

    static AgentTrajectoryRecorder recorder() {
        return new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
    }

    static AgentTrajectoryRecorder studentRecorder() {
        return new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
    }

    /**
     * 学员图的事实集：学员甲 的理论练习行 + 错题本"题型/章节分布"聚合行（与
     * {@code AgentGraphExecutionService#wrongBookAggregates} 写进事实的形状同源）。
     *
     * <p>分布计数在服务端是<strong>该学员本人</strong>的错题统计，但落在事实行上时是聚合行
     * （见 {@code RoleAgentNarrativeVerifier#theoryNumbers} 的注释），因此它们同时是
     * 队列数（cohort numbers），在点名学员的句子里照旧可引用。</p>
     */
    static RoleAgentFactBundle studentFacts() {
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        101L, "学员甲", 2, null, null, "SUBJECT2", 55, null, true, AS_OF)),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_type", "单选题", 14, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type", "判断题", 8, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type", "多选题", 2, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter", "安全法", 19, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter", "记分", 3, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter", "交通信号", 1, AS_OF),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter", "高速公路", 1, AS_OF)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 3, new BigDecimal("66"), 62,
                        new BigDecimal("33.3"), 2, 0, List.of(), AS_OF, AS_OF)),
                List.of(),
                List.of("仅覆盖近期可读取的理论记录"),
                AS_OF);
    }

    /** 学员图的装配入参：图身份、事实集与轨迹归属都换成 STUDENT，其余与 {@link #request} 同构。 */
    static AgentGraphResultAssembler.AssemblyRequest studentRequest(String delivery,
                                                                   AgentTrajectoryRecorder recorder) {
        return new AgentGraphResultAssembler.AssemblyRequest(
                new AgentGraphResult(
                        "student_driving_graph",
                        AgentGraphResult.STATUS_COMPLETED,
                        delivery,
                        new AgentOrchestration("student_driving_graph", "STUDENT", 4, 6, 1200, 400, 1600,
                                "study_plan_author", "", false, ""),
                        List.of()),
                recorder,
                "STUDENT_DRIVING",
                studentFacts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(),
                "route>expert>author>finalize",
                null,
                null);
    }

    /** 学员图的装配入参（带重试缝）：完整性门禁的用例必须走真实的"重试一次"路径。 */
    static AgentGraphResultAssembler.AssemblyRequest studentRequest(
            String delivery,
            AgentTrajectoryRecorder recorder,
            AgentGraphResultAssembler.FinalAuthorRetry retry) {
        return new AgentGraphResultAssembler.AssemblyRequest(
                new AgentGraphResult(
                        "student_driving_graph",
                        AgentGraphResult.STATUS_COMPLETED,
                        delivery,
                        new AgentOrchestration("student_driving_graph", "STUDENT", 4, 6, 1200, 400, 1600,
                                "study_plan_author", "", false, ""),
                        List.of()),
                recorder,
                "STUDENT_DRIVING",
                studentFacts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(),
                "route>expert>author>finalize",
                retry,
                null);
    }

    static AgentGraphResult run(String delivery) {
        return new AgentGraphResult(
                "coach_teaching_graph",
                AgentGraphResult.STATUS_COMPLETED,
                delivery,
                new AgentOrchestration("coach_teaching_graph", "COACH", 4, 6, 1200, 400, 1600,
                        "teaching_plan_author", "", false, ""),
                List.of());
    }

    static AgentGraphResultAssembler.AssemblyRequest request(
            String delivery,
            AgentTrajectoryRecorder recorder,
            AgentGraphResultAssembler.FinalAuthorRetry retry) {
        return request(delivery, recorder, retry, null);
    }

    static AgentGraphResultAssembler.AssemblyRequest request(
            String delivery,
            AgentTrajectoryRecorder recorder,
            AgentGraphResultAssembler.FinalAuthorRetry retry,
            Integer analysisPeriodDays) {
        return new AgentGraphResultAssembler.AssemblyRequest(
                run(delivery),
                recorder,
                "TEACHING_PLAN",
                facts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                List.of(),
                "route>expert>author>finalize",
                retry,
                analysisPeriodDays);
    }
}

