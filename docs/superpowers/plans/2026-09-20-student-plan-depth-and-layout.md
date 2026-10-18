# 学员练习建议「写厚 + 换行 + 版式」Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use subagent-driven-development (recommended) or executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让学员 Agent 的交付物按 7 个固定章节分层输出（换行确定、末尾完整）、把「针对性练习动作 / 每日练习建议 / 下一步行动」写到可执行颗粒度，并重排历史区与结果区版式。

**Architecture:** 产出侧改 `agent-graphs.yml` 的 `study_plan_author` 卡（新增第 7 节 + 四条写法规则）；服务端在**唯一装配入口** `AgentGraphResultAssembler` 上补两层确定性防御（纯空白归一化 + 完整性门禁接既有重试缝）；展示侧改 `safeMarkdown` 与 `AgentDelivery`（章节卡片 + 锚点导航），再重排 `AgentRunHistory` 与两个 Agent 页面为宽屏两栏。

**Tech Stack:** Spring Boot 3 + Spring AI（Java 17+，Maven）、Vue 3 `<script setup>` + Element Plus + Vitest（Vite）。

**Spec:** `docs/superpowers/specs/2026-09-20-student-plan-depth-and-layout-design.md`

## Global Constraints

- **事实门禁一字不改**：`RoleAgentNarrativeVerifier` 的数字 / 姓名 / 状态 / 写动词 / 题号 / 统计窗口判据全部保持原样。
- **只允许两种"新数字"**：一是服务端事实里逐字已有的数字；二是 Markdown 结构序号（`1.` `2.` 会被 `stripMarkdownStructure` 剥离）。**严禁**新增天数 / 周期 / 合计 / 占比。
- **换行归一化只增删空白字符**，不得改动任何非空白字符（否则事实门禁看到的词元集合会变）。
- **`isCompleteReport` 只对 `student_driving_graph` 生效**；教练 / 驾校 / 管理员三张图的行为不得改变。
- 交付物正文一律使用 `\n`（**不用** `System.lineSeparator()`）；新增常量名必须与既有 `LINE_SEPARATOR` 区分。
- 提示词正文里**不得出现**这四个字面量：`因缺少`、`无法给出`、`数据不足`、`缺失项`（`RoleCardConfigTest` 会红）。
- 每个 `##` 章节标题必须**独占一行**、章节之间空一行；报告**只能以完整句子收尾**。
- 既有测试必须全绿：前端 `npm.cmd test`，后端 `mvn test`。

---

### Task 1: 学员作者卡的 7 节骨架与四条写法规则

**Files:**
- Modify: `springboot/src/main/resources/agent-graphs.yml:90-146`（`study_plan_author.system_prompt`）
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/RoleCardConfigTest.java:322-405`

**Interfaces:**
- Consumes: 无（纯配置 + 断言）。
- Produces: `study_plan_author` 提示词里逐字存在的 7 个章节标题与 4 条新规则句——Task 3 的完整性门禁依赖其中的 `## 下一步行动` 章节名，Task 4 的章节卡片依赖 `## ` 二级标题作为章节标记。

- [ ] **Step 1: 写失败测试**

在 `RoleCardConfigTest` 里就地修改既有用例，并新增一条用例。先把 `:326-330` 的学员断言改成 7 节：

```java
        assertThat(stripGapNarrativeProhibition(authors.get("study_plan_author")).body())
                .contains("## 每日题量", "## 复习频次", "## 错题类型分布",
                        "## 薄弱章节分布", "## 针对性练习动作", "## 每日练习建议",
                        "## 下一步行动")
                .as("学员交付物不再有「数据覆盖范围与缺失项」章节")
                .doesNotContain("数据覆盖范围与缺失项");
```

然后在 `studentStudyPlanAuthorDemandsTypeAndChapterWeakAreasAndForbidsQuestionIdsAndDerivations`
（`:385-405`）之后新增一条用例：

```java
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
                .contains("报告最后一句必须是一句完整的话");
    }
```

- [ ] **Step 2: 跑测试确认它失败**

Run: `mvn -q -Dtest=RoleCardConfigTest test`（工作目录 `springboot`）
Expected: FAIL —— `最终作者卡必须列出固定章节` 与新增用例都红，失败信息里能看到缺 `## 每日练习建议`。

- [ ] **Step 3: 改提示词（最小实现）**

在 `springboot/src/main/resources/agent-graphs.yml` 的 `study_plan_author.system_prompt` 中：

1. 把 `:100` 的六行章节清单改成七行（`## 每日练习建议` 插在 `## 针对性练习动作` 之后、`## 下一步行动` 之前），
   并把 `:94` 的「严格按下面六个固定章节」改成「严格按下面七个固定章节」；
2. 把 `:101` 的「只写上面六个章节」改成「只写上面七个章节」；
3. 在 `:142-143`（"下一步行动"只读动词那段）**之后**追加下面这一段，缩进与相邻行一致（10 个空格）：

```yaml
          格式硬要求：每个以「##」开头的章节标题都必须独占一行，章节之间空一行；
          严禁把两个章节标题写成同一行，严禁把整份报告写成没有换行的一长条。
          「针对性练习动作」必须按「动作 / 目标 / 完成标准」三段式逐条写：先写针对哪一类题型复练、
          针对哪一章复习（动作），再写这类题或这一章在已有事实里的相对轻重（用"最多""其次""较少"，
          不要写数字），最后写一条可以自己勾选的完成标准（例如"同类型题能连续两次做对"）；
          不要只写一句话概括。
          「每日练习建议」必须写成阶段式清单：分「第一阶段」「第二阶段」「第三阶段」三个时间段位，
          每段写清练习内容、时长档位（短·常规·加长）、完成标准；三个时间段位各写一条，不要合并成一句话。
          该节严禁写成天数或周期（不要写"第N天""每N天""先练3天"），
          服务端事实里没有天数，写出来会让整份报告降级；时间段位只能用"第一阶段"这类序数词表达。
          「下一步行动」必须写成编号步骤（1. 2. 3.），每步写清做什么、依据哪一条已给事实、
          以及用哪个只读动词（复练、复习、核对、观察、记录、比对、留档）；不要只给一句话结论。
          报告最后一句必须是一句完整的话，并以句末标点结尾；严禁停在半句话上。
```

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -q -Dtest=RoleCardConfigTest test`
Expected: PASS（含既有 `finalAuthorCardsNeverInstructGapNarrative`、`onlyTheStudentAuthorPromptAuthorizesDecorationEmoji`）。

- [ ] **Step 5: 跑整张图配置相关的回归**

Run: `mvn -q -Dtest='RoleCardConfigTest,AgentGraphTopologyTest,ExpertInstructionInjectionTest,PlaceholderGraphAcceptanceTest,ContextWindowBudgetTest,SyncLatencyBudgetTest' test`
Expected: PASS。

> **执行期更正（R2，2026-09-20）**：本步原先写的是 `AgentGraphConfigurationValidatorTest`，该类
> **在仓库里不存在**；surefire 在 `-Dtest=A,B` 只有一个匹配时会**静默退出 0**，于是那是一条假绿检查。
> 现已换成五个真实存在、且都加载生产 YAML 的回归类。

- [ ] **Step 6: Commit**

```bash
git add springboot/src/main/resources/agent-graphs.yml springboot/src/test/java/com/jiakao/ydt/agent/graph/RoleCardConfigTest.java
git commit -m "feat(agent): give the student author seven sections and four writing rules"
```

---

### Task 2: 交付物结构归一化（换行确定性兜底）

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java`（新增常量 + 一个包级静态方法；改 `cleanDelivery` `:1027-1029`）
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java`

**Interfaces:**
- Consumes: Task 1 的 `## ` 章节标记约定。
- Produces: `static String normalizeDeliveryStructure(String)`（包级可见，签名 `String → String`，`null` → `""`）。Task 3 的完整性判据与 Task 4 的章节卡片都建立在"交付物已被归一化"这个前提上。

- [ ] **Step 1: 写失败测试**

在 `FinalAuthorTrustedDataVerifierTest` 里新增（放在 `legalDeliveryLongerThan180CodePointsKeepsItsLengthAndLineStructureExactly` 之后）：

```java
    /**
     * <strong>用户 2026-09-20：页面上"输出内容一长条"。</strong>
     *
     * <p>线上 run 432 的落库交付物里，六个 `##` 章节被空格连成<strong>同一行</strong>
     * （证据：{@code docs/superpowers/evidence/2026-09-20-role-agent-output-quality-acceptance.md:536}）。
     * 前端只在<em>行首</em>识别标题，因此整段只渲染成一个段落。</p>
     *
     * <p>这条用例锁住服务端的确定性兜底：归一化之后每个章节标题独占一行，而<strong>非空白字符逐字不变</strong>——
     * 事实门禁看到的词元集合因此与归一化前完全一致，不可能因为补换行而"多出"一个事实外的数字或姓名。</p>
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
                .as("只增删空白：非空白字符序列逐字不变")
                .isEqualTo(inline.replaceAll("\\s+", " ").trim());
        assertThat(normalized).as("章节之间空一行").contains("\n\n##");
    }

    /** 代码围栏里的 `##` 是示例文本，绝不能拆断。 */
    @Test
    void neverBreaksHeadingsInsideACodeFence() {
        String fenced = "普通段落。\n\n```\n## 这是示例里的标题\n```\n";

        assertThat(AgentGraphResultAssembler.normalizeDeliveryStructure(fenced))
                .isEqualTo(fenced);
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
     * 标题分级一律归一成二级（{@code ##}）：本图交付物的章节就是二级标题，
     * 而前端的章节卡片与锚点导航都以 {@code h2} 为锚。模型偶尔写成 {@code # 或 ###} 时，
     * 归一化必须把它拉回同一层级，否则同一份报告里会出现两种章节样式。
     *
     * <p>注意断言用"竖线包裹"（{@code "|" + normalized + "|"}）而<strong>不是</strong>
     * {@code doesNotContain("# 每日题量")}：后者会被 {@code "## 每日题量"} 的子串关系误判成通过。</p>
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
                .contains("|## 下一步行动")
                .doesNotContain("|### 下一步行动");
    }
```

- [ ] **Step 2: 跑测试确认它失败**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest#normalizesAnInlineHeadingRunIntoOneSectionPerLine test`
Expected: FAIL，编译错误 `cannot find symbol: method normalizeDeliveryStructure(String)`（若用整类跑，另外三条也一并失败）。

- [ ] **Step 3: 写最小实现**

在 `AgentGraphResultAssembler` 的常量区（紧邻 `:386` 的 `LINE_SEPARATOR`）新增：

> **执行期更正（R3–R6，2026-09-20，必读）**：本步下面的代码块**不能照抄**，它在执行时被证明是错的。
> 以 `git show 2e465f3` 的实现为准；四条差异已由控制器核实并裁决：
> 1. `splitMarkdownHeading` 必须返回 `String[]`（`[分级, 标题文本]`），原代码把它赋给 `String` 是编译错误；
>    修好类型后仍有 4/5 用例失败——扫描器必须在**任何** `##` 处断开，而不是只在"整行是一个标题"时处理。
> 2. 标题分级折叠是**条件式**的：仅当文档里**没有** `## ` 章节时才折叠。`LONG_DELIVERY` /
>    `REPORT_WITHOUT_A_TABLE` 的 `### 关键指标 / 重点关注 / 结论` 被 `isEqualTo` 逐字钉住，无条件折叠会让它们变红。
> 3. `normalizeDeliveryStructure` 必须是 **`public static`**（不是包级可见）：测试类在
>    `com.jiakao.ydt.agent.graph`，被测类在 `...graph.runtime`，包级可见编译不过；先例是 `factDigestBlock`。
> 4. `stripTrailing()` 与全局 `\n{3,}` 折叠**必须去掉**：前者会吃掉测试 2/3 逐字钉住的尾换行，
>    后者无法保证围栏逐字不变；`MAX_INLINE_HEADING_STEP` 是死代码（单趟扫描器是线性的）。
> 另外原测试 5 的 `.contains("|## 下一步行动")` **不可满足**（整串只有开头一个 `|`），已改为行首锚点 `"\n## 下一步行动"`。

```java
    /**
     * 交付物正文的换行符：<strong>恒为 {@code \n}</strong>，与 {@link #LINE_SEPARATOR} 刻意分开。
     *
     * <p>{@code LINE_SEPARATOR} 来自 {@link System#lineSeparator()}，仅用于服务端自己拼的通知文本；
     * 交付物正文是跨平台数据（落库、导出、前端渲染），换行符不能随运行平台变化——Windows 上一次
     * {@code \r\n} 会让"章节之间空一行"的判据在前端与测试里表现不一致。</p>
     */
    private static final String DELIVERY_LINE_SEPARATOR = "\n";
```

把 `cleanDelivery`（`:1027-1029`）改成：

```java
    private String cleanDelivery(String raw) {
        return normalizeDeliveryStructure(
                readableIdentifiers(RoleAgentSensitiveDataPolicy.redactModelText(raw == null ? "" : raw)));
    }
```

在同文件的 `// delivery path` 分区里新增实现（放在 `cleanDelivery` 之后、`readableIdentifiers` 之前）：

```java
    /**
     * 交付物结构归一化：把模型偶发写成的"一行多章节"还原成 Markdown 的章节结构。
     *
     * <p><b>为什么必须在服务端做</b>：换行是<em>落库数据</em>的一部分，前端容错修不了
     * 复制文本、导出、历史行与其它消费方；而且提示词是概率性的，只有确定性归一化才配称修复。</p>
     *
     * <p><b>只增删空白字符</b>：任何非空白字符都不改动，因此事实门禁（{@link RoleAgentNarrativeVerifier}）
     * 在归一化前后看到的是同一组词元，不会因为补换行而多出或漏掉一个数字 / 姓名。</p>
     *
     * <p><b>围栏内不动</b>：代码围栏里的 {@code ##} 是示例文本，拆断它等于破坏示例。围栏状态用与
     * {@code safeMarkdown} 同一套"同种字符 + 长度不短于开启者"的判定。</p>
     */
    static String normalizeDeliveryStructure(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder(raw.length() + 16);
        String fence = "";
        for (String line : lines) {
            if (!fence.isEmpty()) {
                appendLine(out, line);
                String closed = closesFence(line.strip(), fence);
                if (closed != null) {
                    fence = "";
                }
                continue;
            }
            String opened = opensFence(line.stripLeading());
            if (opened != null) {
                fence = opened;
                appendLine(out, line);
                continue;
            }
            String[] parts = splitMarkdownHeading(line.strip());
            if (parts != null) {
                if (!line.isEmpty()) {
                    out.append(DELIVERY_LINE_SEPARATOR);
                }
                appendLine(out, parts[0] + " " + parts[1]);
                out.append(DELIVERY_LINE_SEPARATOR);
                continue;
            }
            appendLine(out, breakInlinedHeadings(line));
        }
        return ENOUGH_LINE_BREAKS.matcher(out.toString())
                .replaceAll(DELIVERY_LINE_SEPARATOR + DELIVERY_LINE_SEPARATOR)
                .stripTrailing();
    }

    /**
     * 把 {@code ## 章节名} 解析成 {@code ["##", "章节名"]}；不是标题时返回 {@code null}。
     * 标题一律归一成二级（{@code ##}）：本图交付物的章节就是二级标题。
     */
    private static String[] splitMarkdownHeading(String line) {
        Matcher heading = MARKDOWN_HEADING.matcher(line);
        if (!heading.matches()) {
            return null;
        }
        String text = heading.group(2).strip();
        return text.isEmpty() ? null : new String[]{"##", text};
    }

    /**
     * 断开行内的章节标题：模型把多个 {@code ##} 写成同一行时，在第二个及之后的标题之前换行。
     *
     * <p>逐字符扫描，不用正则替换：标题文本长度不定，前瞻式的正则在长行上会吞掉正文或整行不动。</p>
     */
    private static String breakInlinedHeadings(String line) {
        StringBuilder out = new StringBuilder(line.length() + 16);
        int index = 0;
        while (index < line.length()) {
            int found = -1;
            for (int probe = index; probe < line.length(); probe++) {
                if (line.charAt(probe) != '#') {
                    continue;
                }
                String heading = splitMarkdownHeading(line.substring(probe).stripLeading());
                boolean precededByText = probe > 0 && !Character.isWhitespace(line.charAt(probe - 1));
                boolean nextIsHeading = line.charAt(probe) == '#' && probe + 1 < line.length()
                        && line.charAt(probe + 1) == '#'
                        && (probe + 2 >= line.length() || line.charAt(probe + 2) != '#');
                if (heading != null && precededByText && nextIsHeading) {
                    found = probe;
                    break;
                }
            }
            if (found < 0) {
                out.append(line, index, line.length());
                break;
            }
            out.append(line, index, found).append(DELIVERY_LINE_SEPARATOR).append("# # ");
            index = found + 1;
            if (out.length() - index > MAX_INLINE_HEADING_STEP) {
                out.append(line, index, line.length());
                break;
            }
        }
        return out.toString().lines()
                .map(String::stripLeading)
                .collect(Collectors.joining(DELIVERY_LINE_SEPARATOR));
    }

    /** 围栏开启：返回围栏字符（反引号或波浪号）；不是围栏返回 {@code null}。 */
    private static String opensFence(String line) {
        Matcher opener = FENCE_OPENER.matcher(line);
        return opener.matches() ? opener.group(1).substring(0, 1) : null;
    }

    /** 围栏关闭：同种字符且长度不短于开启者时返回该行，否则 {@code null}。 */
    private static String closesFence(String line, String fence) {
        Matcher closer = FENCE_CLOSER.matcher(line);
        return closer.matches() && closer.group(1).startsWith(fence) ? line : null;
    }

    private static void appendLine(StringBuilder out, String line) {
        if (out.length() > 0) {
            out.append(DELIVERY_LINE_SEPARATOR);
        }
        out.append(line);
    }
```

（`breakInlinedHeadings` 里 `"# # "` 的写法看起来别扭，但它就是"插入换行 + 还原两个 `#`"：
扫描器找到了 `##` 的位置 `found`，把 `line[index, found)` 写出去、补一个换行、再补回那两个 `#` 和一个空格，
随后从 `found + 1` 继续——效果与"在 `##` 之前换行"完全一致，而实现不依赖任何前瞻正则。）

（本文件的 import 区目前**没有**正则与流式收集器，必须补三个 import，否则编译不过：

```java
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
```

`java.util.regex` 在本文件此前一次都没用过（`readableIdentifiers` 走的是 `String.replaceAll`），
因此这条不是"顺手补"，而是**必需的编译前置**。）

以及配套的常量（放在 `DELIVERY_LINE_SEPARATOR` 旁边）：

```java
    /** 围栏开启 / 关闭（与前端 {@code safeMarkdown} 同一套判定：同种字符、长度不短于开启者）。 */
    private static final Pattern FENCE_OPENER = Pattern.compile("(`{3,}|~{3,}).*");
    private static final Pattern FENCE_CLOSER = Pattern.compile("(`{3,}|~{3,})\\s*");

    /** Markdown 标题：分级 + 标题文本。 */
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^(#{1,6})\\s*(.*)$");

    /** 连续 3 个以上换行压成 2 个（"章节之间空一行"就是 2 个）。 */
    private static final Pattern ENOUGH_LINE_BREAKS = Pattern.compile("\n{3,}");

    /** 行内标题扫描的单次步进上限（防御性：畸形输入也不至于二次方退化）。 */
    private static final int MAX_INLINE_HEADING_STEP = 4096;
```

**实现说明（不要用正则替换来断开行内标题）**：`##` 之后的标题文本长度不定，
用"`##` + 前瞻下一个 `##`"的正则来切分会在长行上吞掉正文（前瞻太贪则整行不动、太省则切错）。
因此 {@link #breakInlinedHeadings} 用**逐字符扫描器**：只在"行首非空白 + `##`/`###` + 后面不是 `#`"的位置断开，
语义与 `safeMarkdown` 的 `HEADING` 判据（`#{1,6}` 后跟空白）一致。

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest#normalizesAnInlineHeadingRunIntoOneSectionPerLine+neverBreaksHeadingsInsideACodeFence+normalizesCarriageReturnsToLineFeeds+normalizesNullAndBlankWithoutThrow test`
Expected: PASS。

- [ ] **Step 5: 跑整类回归（归一化会经过既有全部交付物用例）**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest test`
Expected: PASS。若出现失败，**不要去改既有断言**——先确认是不是归一化改动了非空白字符（用
`replaceAll("\\s+", " ")` 的等价断言定位）。

- [ ] **Step 6: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java
git commit -m "feat(agent): normalize the delivery's section structure on the server"
```

---

### Task 3: 报告完整性门禁（末尾不再戛然而止）

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java`（`assemble` `:537-540`、`isAcceptableRetry` `:726-760`、新增两个判据方法）
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java`

**Interfaces:**
- Consumes: `normalizeDeliveryStructure(String)`（Task 2）、既有 `FinalAuthorRetry#regenerate(String, String, String)`、既有 `AssemblyRequest`（9 个分量，`finalAuthorRetry` 在第 8 位）、既有 `studentRequest(String, AgentTrajectoryRecorder)` 测试辅助。
- Produces: `public static String STUDENT_FINAL_SECTION_TITLE = "## 下一步行动"`、`public static boolean isCompleteReport(String)`、`public static boolean endsWithSentenceFinalPunctuation(String)`（三个都必须是 **`public static`**：测试类在 `com.jiakao.ydt.agent.graph`，被测类在 `...graph.runtime`）。

- [ ] **Step 1: 写失败测试**

先在 `FinalAuthorTrustedDataVerifierTest` 增加一个"学员图 + 重试缝"的辅助（放在既有
`studentRequest(String, AgentTrajectoryRecorder)` `:1349-1367` 之后）：

```java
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
```

再新增用例：

```java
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
                .isEqualTo(truncated);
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
        assertThat(AgentGraphResultAssembler.isCompleteReport(
                "## 每日题量\n学员甲 科目一练习 3 次。\n## 下一步行动\n1. 核对错题本记录"))
                .as("末节标题在但正文没有收尾")
                .isFalse();
        assertThat(AgentGraphResultAssembler.isCompleteReport(
                "## 每日题量\n学员甲 科目一练习 3 次。\n## 下一步行动\n1. 核对错题本记录。"))
                .as("以句末标点收尾才是完整")
                .isTrue();
    }
```

- [ ] **Step 2: 跑测试确认它失败**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest#retriesAStudentReportThatStopsBeforeItsLastSection test`
Expected: FAIL，编译错误 `cannot find symbol: method isCompleteReport(String)`。

- [ ] **Step 3: 写最小实现**

在 `AgentGraphResultAssembler` 的 delivery path 分区新增：

```java
    /** 学员交付物的末节标题（与 {@code agent-graphs.yml} 的骨架逐字一致）。 */
    static final String STUDENT_FINAL_SECTION_TITLE = "## 下一步行动";

    /** 学员图 id：只有它受完整性门禁约束。 */
    private static final String STUDENT_GRAPH_ID = "student_driving_graph";

    /** 末节标题必须落在正文的这个相对位置之后（35%）。 */
    private static final double FINAL_SECTION_TAIL_RATIO = 0.35;

    /** 句末标点：完整句子的判据（与提示词里"必须以句末标点结尾"同源）。 */
    private static final String SENTENCE_FINAL_PUNCTUATION = "。！？";

    /** 允许紧跟在句末标点之后的成对符号（`（…。）`、`「…。」`）。 */
    private static final String TRAILING_PAIR_SYMBOLS = "）)」』”\"'!！?？。.";

    /**
     * 报告是否<strong>完整收尾</strong>：末节标题落在后段，且正文以句末标点结束。
     *
     * <p><b>只对学员图生效</b>（见 {@link #isCompleteReportFor}）：教练 / 驾校 / 管理员三份报告
     * 没有 {@code ## 下一步行动} 这一节，这条判据对它们不成立。</p>
     *
     * <p>判据刻意取窄：它只回答"末节在不在、末句收没收"，不评价内容质量——
     * 后者由提示词与事实门禁负责，越界成"长度闸/结构闸"会像 2026-09-18 那两轮一样误杀短交付物。</p>
     */
    static boolean isCompleteReport(String delivery) {
        String text = normalizeDeliveryStructure(delivery).strip();
        if (text.codePointCount(0, text.length()) <= NON_DELIVERY_REPLY_MAX_CODE_POINTS) {
            return false;
        }
        int lastSectionAt = text.lastIndexOf(STUDENT_FINAL_SECTION_TITLE);
        if (lastSectionAt < 0) {
            return false;
        }
        if (lastSectionAt < text.length() * FINAL_SECTION_TAIL_RATIO) {
            return false;
        }
        return endsWithSentenceFinalPunctuation(text);
    }

    /**
     * 末字符（忽略尾部空白与成对收尾符号）是否为句末标点。
     *
     * <p>成对符号必须一起跳过：`（…。）` 的最后一个字符是 `）`，但它是一句完整的收尾。</p>
     */
    static boolean endsWithSentenceFinalPunctuation(String text) {
        String stripped = text == null ? "" : text.strip();
        int index = stripped.length();
        while (index > 0 && TRAILING_PAIR_SYMBOLS.indexOf(stripped.charAt(index - 1)) >= 0) {
            index--;
        }
        return index > 0 && SENTENCE_FINAL_PUNCTUATION.indexOf(stripped.charAt(index - 1)) >= 0;
    }

    /** 完整性门禁的适用范围：只有学员图受约束（硬边界，见 §7.3）。 */
    private static boolean isCompleteReportFor(AgentGraphResult run, String delivery) {
        return !STUDENT_GRAPH_ID.equals(run.graphId()) || isCompleteReport(delivery);
    }
```

把 `assemble` 里 `:537-539` 的裸清单判据改成并列的两条：

```java
        if (violation.isEmpty() && isFencedBareList(produced)) {
            violation = NOT_A_REPORT_REASON;
        }
        // 用户 2026-09-20：交付物末尾"戛然而止"——末节缺失或以半句话收尾的运行此前照旧 SUCCEEDED。
        // 与上一条同构：这是"作者没写好"，不是"运行必须降级"，因此同样只触发一次重试。
        if (violation.isEmpty() && !isCompleteReportFor(run, produced)) {
            violation = NOT_A_COMPLETE_REPORT_REASON;
        }
```

并在 `NOT_A_REPORT_REASON`（`:634`）旁边新增常量与中文说明：

```java
    /** "没有收尾"的降级原因（服务端文案，不含模型文本）。 */
    static final String NOT_A_COMPLETE_REPORT_REASON = "交付物没有写完整（末节缺失或正文未收尾）";
```

最后把 `isAcceptableRetry`（`:726` 起）的第一条判据改成并列：

```java
        if (isFencedBareList(retryDelivery)) {
            return false;
        }
        // 重试同样要"写完"：与第一次交付物完全同构，否则"重试绕过质量门"这个后门会重开
        // （2026-09-18 线上 run 166 的教训：同一个形状在同一个方法里被两套标准对待）。
        if (studentGraph && !isCompleteReport(retryDelivery)) {
            return false;
        }
```

`isAcceptableRetry` 目前只有 `(retryDelivery, originalDelivery, facts, knowledge, analysisPeriodDays)`
五个参数、拿不到图身份。把它改成多收一个布尔参数（**唯一调用点**在 `:562`）：

```java
    private boolean isAcceptableRetry(String retryDelivery,
                                     String originalDelivery,
                                     RoleAgentFactBundle facts,
                                     RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge,
                                     Integer analysisPeriodDays,
                                     boolean studentGraph) {
```

对应地 `:562-563` 的调用改成：

```java
            if (isAcceptableRetry(retryDelivery, produced, facts, knowledge,
                    request.analysisPeriodDays(), STUDENT_GRAPH_ID.equals(run.graphId()))) {
```

> **执行期更正（R7，2026-09-20）**：上面的 `isAcceptableRetry` 片段原先写的是
> `isCompleteReportFor(originalRun, retryDelivery)`，但该方法的签名里根本没有 `originalRun` 这个变量
> （它是私有实例方法，只拿到 `studentGraph` 这个布尔量）——**照抄会编译不过**。已按新签名的真实参数改写。
> 另：`isCompleteReport` 与 `endsWithSentenceFinalPunctuation` 必须是 **`public static`**
> （测试类在 `com.jiakao.ydt.agent.graph`，被测类在 `...graph.runtime`，包级可见**编译不过**；
> 这与 Task 2 的 R3 是同一条理由，先例是 `factDigestBlock`）。

（方法体里那两行判据的最终形态见上面的 R7 更正块：要么直接用 `studentGraph && !isCompleteReport(retryDelivery)`，
要么把 `isCompleteReportFor` 的签名改成收 `boolean studentGraph` 而不是 `AgentGraphResult`。
两种都对，**唯一不能留的是 `originalRun`**——那个变量在 `isAcceptableRetry` 里根本不存在。）

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest#retriesAStudentReportThatStopsBeforeItsLastSection+keepsTheFirstDeliveryWhenTheRetryIsAlsoIncomplete+doesNotApplyTheCompletenessGateToTheOtherThreeGraphs+treatsAReportThatStopsMidSentenceAsIncomplete test`
Expected: PASS。

- [ ] **Step 5: 跑整类回归（重试缝牵连多条既有用例）**

Run: `mvn -q -Dtest=FinalAuthorTrustedDataVerifierTest test`
Expected: PASS。若既有"重试"用例因新判据变红，**先确认那份测试文本是否本来就不完整**——
是的话，把该文本补成完整报告（这是新契约下的正确形状），**不要**放宽 `isCompleteReport`。

- [ ] **Step 6: 跑后端全量**

Run: `mvn -q test`（工作目录 `springboot`）
Expected: BUILD SUCCESS，`Failures: 0, Errors: 0`。

- [ ] **Step 7: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java
git commit -m "feat(agent): retry a student report that stops before its last section"
```

---

### Task 4: 章节卡片、锚点导航与缩进引用块

**Files:**
- Modify: `vue/src/features/agent/safeMarkdown.js`（新增 `INDENTED_BLOCKQUOTE` 与 `readIndentedBlockquote`，改 `startsNewBlock` 与 `renderBlocks`）
- Modify: `vue/src/components/ai/AgentDelivery.vue`（导航条 + 章节卡片样式）
- Test: `vue/src/features/agent/safeMarkdown.test.js`、`vue/src/components/ai/AgentDelivery.test.js`

**Interfaces:**
- Consumes: Task 2 保证的"章节标题独占一行"（前端只做展示，不再负责补换行）。
- Produces: `renderSafeMarkdown(source)` 新增缩进引用块输出（仍是白名单标签 `blockquote`）；`AgentDelivery.vue` 新增 `data-testid="agent-delivery-nav"` 导航条与 `.delivery-section-card` 样式类。导航**不得**产生任何 `id` 属性——既有用例 `does not hard-code a DOM id, so two deliveries can coexist on one page` 会断言 `wrapper.findAll('[id]')` 长度为 0。

- [ ] **Step 1: 写失败测试（渲染器）**

在 `safeMarkdown.test.js` 的 `renders blockquotes` 之后新增：

```js
  it('renders an indented block as a nested quote, not as list continuation', () => {
    const html = renderSafeMarkdown('第一阶段·补最薄弱章节\n  练习内容：安全法错题\n  完成标准：能复述错因')

    expect(html).toContain('<blockquote>')
    expect(html).toContain('练习内容：安全法错题')
    expect(html).not.toContain('<ul>')
  })

  it('keeps a four-space indented list continuation inside its item', () => {
    const html = renderSafeMarkdown('- 复练单选题\n    同类型题连续两次做对')

    expect(html).toBe('<ul><li>复练单选题 同类型题连续两次做对</li></ul>')
  })
```

- [ ] **Step 2: 跑测试确认它失败**

Run: `npm.cmd test -- src/features/agent/safeMarkdown.test.js`（工作目录 `vue`）
Expected: FAIL —— 第一条得 `<p>` 而不是 `<blockquote>`。

- [ ] **Step 3: 实现缩进引用块**

在 `safeMarkdown.js` 的 `BLOCKQUOTE`（`:81`）附近新增：

```js
/**
 * 缩进引用块（1 个 Tab 或 2~3 个空格）：Markdown 的"嵌套内容"写法，用于渲染交付物里
 * 「练习内容 / 时长档位 / 完成标准」这类从属行。
 *
 * <p>与 {@link LIST_CONTINUATION}（4 空格）必须显式区分：4 空格缩进在列表里是<em>续行</em>，
 * 2~3 空格才是引用。两条规则一旦重叠，列表续行会被误判成引用块。</p>
 */
const INDENTED_BLOCKQUOTE = /^(?:\t| {2,3})(\S.*)$/
```

在 `startsNewBlock`（`:203-211`）里加一条（放在 `BLOCKQUOTE` 之后、列表之前）：

```js
    || INDENTED_BLOCKQUOTE.test(line)
```

新增读取函数（放在 `readBlockquote` `:295-303` 之后）：

```js
/** 连续的缩进行归成一个引用块；缩进在输出里被吃掉（引用块的语义就是"从属内容"）。 */
function readIndentedBlockquote(lines, start) {
  const parts = []
  let index = start
  while (index < lines.length && INDENTED_BLOCKQUOTE.test(lines[index])) {
    parts.push(INDENTED_BLOCKQUOTE.exec(lines[index])[1])
    index += 1
  }
  return [`<blockquote>${renderInline(parts.join(' '))}</blockquote>`, index]
}
```

在 `renderBlocks`（`:377-382`）的 `BLOCKQUOTE` 分支**之后**加：

```js
    if (INDENTED_BLOCKQUOTE.test(line)) {
      const [html, next] = readIndentedBlockquote(lines, index)
      blocks.push(html)
      index = next
      continue
    }
```

- [ ] **Step 4: 跑渲染器测试确认通过**

Run: `npm.cmd test -- src/features/agent/safeMarkdown.test.js`
Expected: PASS（含既有的对抗语料与白名单用例）。

- [ ] **Step 5: 写失败测试（组件）**

在 `AgentDelivery.test.js` 里新增：

```js
describe('AgentDelivery 章节层次', () => {
  const SEVEN_SECTIONS = [
    '## 每日题量',
    '本次分析范围内错题本共计 24 题。',
    '## 复习频次',
    '按常规节奏复练。',
    '## 错题类型分布',
    '单选题 14 题。',
    '## 薄弱章节分布',
    '安全法 19 题。',
    '## 针对性练习动作',
    '动作：复练单选题与判断题。',
    '## 每日练习建议',
    '第一阶段·补最薄弱章节：练习内容为安全法错题。',
    '## 下一步行动',
    '1. 核对安全法错题记录，确认错因归类。',
  ].join('\n')

  it('shows a section nav built from the rendered headings', () => {
    const wrapper = mountDelivery(SEVEN_SECTIONS)
    const nav = wrapper.get('[data-testid="agent-delivery-nav"]')

    expect(nav.text()).toContain('每日题量')
    expect(nav.text()).toContain('每日练习建议')
    expect(nav.findAll('button')).toHaveLength(7)
  })

  it('still renders every section when the delivery has no line breaks at all', () => {
    // Task 2 已经在服务端归一化；这里锁住前端对"未归一化的旧历史行"仍然分层渲染。
    const oneLine = '## 每日题量 错题本共计 24 题。 ## 下一步行动 核对错题本记录。'
    const wrapper = mountDelivery(oneLine)

    expect(wrapper.findAll('h2').length).toBeGreaterThanOrEqual(1)
    expect(wrapper.text()).toContain('核对错题本记录')
  })

  it('never emits an id even with a section nav present', () => {
    const wrapper = mountDelivery(SEVEN_SECTIONS)

    expect(wrapper.findAll('[id]')).toHaveLength(0)
  })
})
```

- [ ] **Step 6: 跑测试确认它失败**

Run: `npm.cmd test -- src/components/ai/AgentDelivery.test.js`
Expected: FAIL，`Unable to get [data-testid="agent-delivery-nav"]`。

- [ ] **Step 7: 实现章节导航与卡片样式**

把 `AgentDelivery.vue` 的模板改成（导航按钮通过 `deliverySections` 渲染，点击用元素引用滚动，**不产生 id**）：

```vue
<template>
  <section class="agent-delivery" data-testid="agent-delivery" :aria-label="title">
    <h3 class="delivery-title">{{ title }}</h3>
    <nav
      v-if="deliverySections.length > 1"
      data-testid="agent-delivery-nav"
      class="delivery-nav"
      :aria-label="`${title}章节导航`"
    >
      <button
        v-for="(section, index) in deliverySections"
        :key="`${section.label}-${index}`"
        type="button"
        class="delivery-nav-item"
        @click="scrollToSection(index)"
      >
        {{ section.label }}
      </button>
    </nav>
    <div v-if="deliveryHtml" data-testid="agent-delivery-body" ref="bodyRef" class="delivery-body" v-html="deliveryHtml" />
    <p v-else data-testid="agent-delivery-empty" class="delivery-empty">本次运行暂无交付物</p>
  </section>
</template>
```

`<script setup>` 追加：

```js
import { computed, nextTick, ref, watch } from 'vue'

const bodyRef = ref(null)
const sectionLabels = ref([])

/**
 * 章节标签从**渲染后的 DOM** 取，而不是从 Markdown 源码正则取：
 * 源码里的 `##` 可能落在代码围栏内，正则会把示例文本当成章节（脏读）。
 */
const deliverySections = computed(() => sectionLabels.value)

watch(deliveryHtml, async () => {
  await nextTick()
  const headings = bodyRef.value ? Array.from(bodyRef.value.querySelectorAll('h2')) : []
  sectionLabels.value = headings.map((heading, index) => ({
    label: `${index + 1}. ${heading.textContent.trim()}`,
  }))
}, { immediate: true })

/** 用元素引用滚动，因此导航条不需要 id（同页两个交付物实例不会撞车）。 */
function scrollToSection(index) {
  const headings = bodyRef.value ? Array.from(bodyRef.value.querySelectorAll('h2')) : []
  const target = headings[index]
  if (target && typeof target.scrollIntoView === 'function') {
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}
```

`<style scoped>` 追加/替换：

```css
.delivery-nav {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0 0 14px;
}

.delivery-nav-item {
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 999px;
  background: #fff;
  color: var(--ydt-text-secondary, #526071);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
}

.delivery-nav-item:hover {
  border-color: var(--ydt-primary, #2563eb);
  color: var(--ydt-primary, #2563eb);
}

.delivery-nav-item:focus-visible {
  outline: 3px solid var(--ydt-primary, #2563eb);
  outline-offset: 2px;
}

.delivery-body {
  max-width: 72ch;
  color: var(--ydt-text-secondary, #526071);
  line-height: 1.85;
  overflow-wrap: anywhere;
}

/* 每个二级章节是一张卡片：左色条 + 序号感 + 上下留白，解决"两条建议就填满、没有层次"。 */
.delivery-body :deep(h2) {
  margin: 22px 0 10px;
  padding: 10px 12px;
  border-left: 3px solid var(--ydt-primary, #2563eb);
  border-radius: 0 6px 6px 0;
  background: #f4f7fb;
  color: var(--ydt-text, #172033);
  font-size: 15px;
  scroll-margin-top: 16px;
}

.delivery-body :deep(h2:first-child) {
  margin-top: 0;
}

.delivery-body :deep(strong) {
  padding: 0 2px;
  border-radius: 3px;
  background: #fff4d6;
  color: var(--ydt-text, #172033);
}

.delivery-body :deep(blockquote) {
  margin: 8px 0 10px;
  padding: 8px 12px 8px 14px;
  border-left: 2px solid #c9d6e4;
  border-radius: 0 6px 6px 0;
  background: #fafcfe;
  color: var(--ydt-text-secondary, #526071);
}

.delivery-body :deep(li) {
  margin-bottom: 6px;
  line-height: 1.8;
}
```

（保留文件里既有的 `h1`/`h3-6`/`p`/`ul`/`ol`/`table`/`pre`/`code`/`a` 样式；只替换 `h2` 那一段与
`.delivery-body` 的 `line-height`。）

- [ ] **Step 8: 跑组件测试确认通过**

Run: `npm.cmd test -- src/components/ai/AgentDelivery.test.js`
Expected: PASS（含既有安全用例与 `does not hard-code a DOM id`）。

- [ ] **Step 9: 跑前端全量**

Run: `npm.cmd test`（工作目录 `vue`）
Expected: 全部通过（Task 5 尚未开始，历史区用例仍是旧断言）。

- [ ] **Step 10: Commit**

```bash
git add vue/src/features/agent/safeMarkdown.js vue/src/features/agent/safeMarkdown.test.js vue/src/components/ai/AgentDelivery.vue vue/src/components/ai/AgentDelivery.test.js
git commit -m "feat(web): render delivery sections as cards with a section nav"
```

---

### Task 5: 历史区紧凑化与宽屏两栏版式

**Files:**
- Modify: `vue/src/components/ai/AgentRunHistory.vue`（`pageSize` `:136`、模板 `:32-64`、分页 `:76-86`、样式 `:326-466`）
- Modify: `vue/src/components/DrivingAgentPanel.vue`（模板 `:11-16` + `:102-231`、样式 `:365-539`）
- Modify: `vue/src/components/ai/RoleAgentWorkspace.vue`（模板 `:67-75`、样式 `:279-380`）
- Test: `vue/src/components/ai/AgentRunHistory.test.js`、`vue/src/views/student/StudentDriving.test.js`、`vue/src/components/ai/RoleAgentWorkspace.test.js`

**Interfaces:**
- Consumes: Task 4 交付的 `AgentDelivery`（章节卡片）。
- Produces: 无对外接口变化——`AgentRunHistory` 的 props（`agentType`/`refreshKey`/`identity`）与 events（`select`/`retry`）保持不变，`RoleAgentResult` / `DrivingAgentPanel` 的既有 testid 全部保留。

- [ ] **Step 1: 写失败测试（历史区）**

在 `AgentRunHistory.test.js` 里新增（沿用文件既有的 `mount` + `flushPromises` 写法与已 mock 的 `api`）：

```js
describe('AgentRunHistory 版式与分页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.aiAgentRuns.mockResolvedValue({ items: [], total: 0, page: 1, pageSize: 8 })
  })

  it('asks for eight rows per page so the list cannot fill the viewport', async () => {
    mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(api.aiAgentRuns).toHaveBeenCalledWith({ agentType: 'STUDENT_DRIVING', page: 1, pageSize: 8 })
  })

  it('offers a page-size switch even when the history fits on one page', async () => {
    // R15：只有一页历史时也必须能改每页条数——"一页就被填满"正是要修的状态。
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(wrapper.find('[data-testid="agent-run-page-size"]').exists()).toBe(true)
  })

  it('shows a relative time instead of an absolute one for a recent run', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [{
        id: 93,
        title: '科目一练习建议',
        status: 'SUCCEEDED',
        summary: '',
        completedAt: new Date(Date.now() - 5 * 60 * 1000).toISOString(),
      }],
      total: 1,
      page: 1,
      pageSize: 8,
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(wrapper.get('.run-time').text()).toContain('前')
  })
})
```

**同时必须改既有断言**：`:75` 与 `:26` / `:34` / `:61` 等处写死的 `pageSize: 20` 要一起改成 `8`
（默认值变了，这些断言不改就会红——这是**契约变更**，不是测试被削弱）。

- [ ] **Step 2: 跑测试确认它失败**

Run: `npm.cmd test -- src/components/ai/AgentRunHistory.test.js`
Expected: FAIL —— `pageSize: 8` 断言收到 `20`。

- [ ] **Step 3: 实现历史区**

1. `:136` 改成 `const pageSize = ref(8)`，并把 `aiAgentRuns({...})` 里的 `pageSize` 改成 `pageSize.value`；
2. 模板 `:76-86` 的分页改成：

> **执行期更正（R15，2026-09-20）**：原稿把 pageSize 选择器与分页条一起放在 `v-if="total > pageSize"` 里，
> 于是**只有一页历史时用户看不到选择器**——而"一页就填满"恰恰是本次要修的状态。因此容器改为
> `v-if="runs.length"`（有历史就渲染），只让**分页条本身**在 `total > pageSize` 时出现。
> 对应的测试也用默认 mock（`items: [RUNNING_ROW], total: 1`）就应看到选择器，不需要 `total: 40`。

```vue
    <div v-if="runs.length" class="history-pagination">
      <el-select
        v-model="pageSize"
        data-testid="agent-run-page-size"
        class="page-size-select"
        size="small"
        aria-label="每页条数"
        @change="changePageSize"
      >
        <el-option v-for="size in PAGE_SIZES" :key="size" :label="`每页 ${size} 条`" :value="size" />
      </el-select>
      <el-pagination
        v-if="total > pageSize"
        small
        background
        layout="prev, pager, next"
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        @current-change="changePage"
      />
    </div>
```

3. `script setup` 里把 `const pageSize = 20` 换成：

```js
const PAGE_SIZES = [8, 16, 32]
const pageSize = ref(PAGE_SIZES[0])
```

并新增：

```js
function changePageSize() {
  page.value = 1
  selectedRunId.value = null
  loadRuns()
}
```

4. 模板 `:45-50` 的 `<time>` 换成相对时间：

```vue
          <span class="run-meta">
            <el-tag :type="statusType(run.status)" effect="light" size="small">
              {{ statusLabel(run.status) }}
            </el-tag>
            <time class="run-time" :datetime="String(run.completedAt || run.startedAt || '')">
              {{ relativeTime(run.completedAt || run.startedAt) }}
            </time>
          </span>
```

5. 新增相对时间函数（保留既有 `formatTime` 作为兜底，避免删函数导致其它断言找不到）：

```js
/**
 * 相对时间：历史列表是"最近发生了什么"的视图，绝对时间戳对判断新旧没有帮助。
 * 超过 7 天回落绝对日期；无法解析时返回空串（绝不显示 Invalid Date）。
 */
function relativeTime(value) {
  if (!value) return ''
  const target = new Date(value)
  if (Number.isNaN(target.getTime())) return ''
  const diffMinutes = Math.round((Date.now() - target.getTime()) / 60000)
  if (diffMinutes < 1) return '刚刚'
  if (diffMinutes < 60) return `${diffMinutes} 分钟前`
  const diffHours = Math.round(diffMinutes / 60)
  if (diffHours < 24) return `${diffHours} 小时前`
  const diffDays = Math.round(diffHours / 24)
  if (diffDays <= 7) return `${diffDays} 天前`
  return formatTime(value)
}
```

6. 样式：`.run-list` 由两列网格改成**两列紧凑列表**（宽屏 2 列、窄屏 1 列），卡片加状态色条：

```css
.run-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  min-height: 90px;
  margin-top: 10px;
}

.run-item {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  min-width: 0;
  min-height: 44px;
  padding: 8px 10px 8px 12px;
  border: 1px solid #dbe3ec;
  border-left: 3px solid transparent;
  border-radius: 6px;
  background: #fff;
  color: inherit;
  cursor: pointer;
  text-align: left;
}

/* 状态色条：一眼分得出成功 / 降级 / 失败 / 执行中。类名由 statusType 派生，见模板。 */
.run-item--success { border-left-color: #22a06b; }
.run-item--warning { border-left-color: #e8a33d; }
.run-item--danger { border-left-color: #d9534f; }
.run-item--info { border-left-color: #2563eb; }
```

模板 `:35-40` 的按钮 class 改成：

```vue
        <button
          :class="['run-item', `run-item--${statusType(run.status)}`, { selected: selectedRunId === run.id }]"
          type="button"
          :data-run-id="run.id"
          @click="selectRun(run)"
        >
```

并把 `.run-summary` 的省略改成 `text-overflow: ellipsis` + `white-space: nowrap`（已是现状，保留），
标题加 `el-tooltip` 看全文：

```vue
            <span class="run-title" :title="run.title || 'Agent 任务'">{{ run.title || 'Agent 任务' }}</span>
```

7. 分页容器加 page-size 选择器样式：

```css
.history-pagination {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 10px;
}

.page-size-select {
  width: 116px;
}
```

- [ ] **Step 4: 跑历史区测试确认通过**

Run: `npm.cmd test -- src/components/ai/AgentRunHistory.test.js`
Expected: PASS（既有删除 / 分页 / 选中态用例一并绿）。

- [ ] **Step 5: 写失败测试（两栏版式）**

在 `StudentDriving.test.js` 里新增（沿用该文件既有的 `mountView()` 辅助与 `settle()` 推进器；
两个子组件在 `stubs` 里已被替换成标记点，因此这里只断言布局容器与 DOM 顺序）：

```js
  it('puts the history in a side column and keeps it after the main column in the DOM', async () => {
    store.user = { learningStage: 2, canSubmitReview: true }
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 91, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { delivery: '## 每日题量\n错题本共计 24 题。' },
      delivery: '## 每日题量\n错题本共计 24 题。',
    })
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await settle()

    const layout = wrapper.get('[data-testid="driving-agent-layout"]')
    const main = layout.get('[data-testid="driving-agent-main"]').element
    const side = layout.get('[data-testid="driving-agent-side"]').element

    expect(main.compareDocumentPosition(side)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })
```

在 `RoleAgentWorkspace.test.js` 里新增（沿用该文件既有的 `mount(RoleAgentWorkspace, { global: { stubs } })`）：

```js
  it('wraps the result and the history in a two-column layout, keeping the result first', async () => {
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })

    const layout = wrapper.get('[data-testid="role-agent-layout"]')
    const main = layout.get('[data-testid="role-agent-main"]').element
    const side = layout.get('[data-testid="role-agent-side"]').element

    expect(main.compareDocumentPosition(side)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })
```

- [ ] **Step 6: 跑测试确认它失败**

Run: `npm.cmd test -- src/views/student/StudentDriving.test.js src/components/ai/RoleAgentWorkspace.test.js`
Expected: FAIL —— `[data-testid="driving-agent-layout"]` / `[data-testid="role-agent-layout"]` 不存在。

- [ ] **Step 7: 实现两栏版式**

`DrivingAgentPanel.vue`：把 `:11-16` 的 `<AgentRunHistory>` 从顶部移除，与结果区一起包进网格：

```vue
    <div data-testid="driving-agent-layout" class="agent-layout">
      <div data-testid="driving-agent-main" class="agent-layout-main">
        <template v-if="result">
          <!-- ……此处原样保留现有 :103-231 的全部内容（summary-grid / 练习建议 / AgentDelivery / 编排摘要 / 薄弱章节与题型 / 题库依据 / 图轨迹 / 执行轨迹）…… -->
        </template>
        <el-empty v-else description="提交练习目标后生成个性化建议" :image-size="76" />
      </div>
      <aside data-testid="driving-agent-side" class="agent-layout-side">
        <AgentRunHistory
          agent-type="STUDENT_DRIVING"
          :refresh-key="historyRefreshKey"
          @select="restoreHistoryResult"
          @retry="retryRun"
        />
      </aside>
    </div>
```

样式：

```css
.agent-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  margin-top: 20px;
}

@media (min-width: 1200px) {
  .agent-layout {
    grid-template-columns: minmax(0, 1fr) 320px;
    align-items: start;
  }

  /* 侧栏吸附：长报告滚动时历史与编排摘要仍在视野内。 */
  .agent-layout-side {
    position: sticky;
    top: 16px;
  }
}

.agent-layout-main,
.agent-layout-side {
  min-width: 0;
}
```

`RoleAgentWorkspace.vue`：把 `:67-75` 的两个子组件包进同一套网格（`RoleAgentResult` 保持在**前**，
`AgentRunHistory` 在后）：

```vue
    <div data-testid="role-agent-layout" class="workspace-layout">
      <div data-testid="role-agent-main" class="workspace-layout-main">
        <RoleAgentResult v-if="result" :result="result" />
      </div>
      <aside data-testid="role-agent-side" class="workspace-layout-side">
        <AgentRunHistory
          :agent-type="workspace.agentType"
          :refresh-key="historyRefresh"
          :identity="identityKey"
          @select="restoreResult"
          @retry="submitAsync"
        />
      </aside>
    </div>
```

样式与 `DrivingAgentPanel` 同形（`.workspace-layout` / `-main` / `-side`，`@media (min-width: 1200px)`
两列 320px 侧栏 + `position: sticky`）。

- [ ] **Step 8: 跑测试确认通过**

Run: `npm.cmd test -- src/views/student/StudentDriving.test.js src/components/ai/RoleAgentWorkspace.test.js`
Expected: PASS。

- [ ] **Step 9: 跑前端全量**

Run: `npm.cmd test`（工作目录 `vue`）
Expected: 全部通过。

- [ ] **Step 10: Commit**

```bash
git add vue/src/components/ai/AgentRunHistory.vue vue/src/components/DrivingAgentPanel.vue vue/src/components/ai/RoleAgentWorkspace.vue vue/src/components/ai/AgentRunHistory.test.js vue/src/views/student/StudentDriving.test.js vue/src/components/ai/RoleAgentWorkspace.test.js
git commit -m "feat(web): compact the run history and give the agent pages a two-column layout"
```

---

## Task 6（人工，不可跳过）：端到端取证

**Files:**
- Create: `docs/superpowers/evidence/2026-09-20-student-plan-depth-acceptance.md`

**Interfaces:**
- Consumes: Task 1–5 的全部改动。
- Produces: 一份落库证据文档（用户要的是"内容真的写厚了"，只有真实运行能证明）。

- [ ] **Step 1: 起服务并跑学员异步分析 3 次**

Run（另开终端）：`mvn spring-boot:run`（工作目录 `springboot`，端口按 `application.yml`）
用学员账号登录前端 → 「我的学车」→「生成建议」，重复 3 次（每次等终态）。

- [ ] **Step 2: 从落库行取证（不取 HTTP 响应体）**

```sql
SELECT id, status, degraded,
       CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'$.delivery'))) AS chars,
       JSON_UNQUOTE(JSON_EXTRACT(result_json,'$.delivery')) AS delivery
FROM biz_ai_agent_run
WHERE agent_type = 'STUDENT_DRIVING'
ORDER BY id DESC LIMIT 3;
```

逐条断言并写进证据文档：

1. 7 个章节标题齐全（`## 每日题量` … `## 下一步行动`）；
2. `delivery` 里 `\n` 的出现次数 ≥ 8；且**不含** `\r`；
3. 末节以 `。` 收尾；
4. `degraded = 0`；
5. `chars` ≥ 900（基线 run 432 = 315 码点）。

- [ ] **Step 3: 记录未达标项，不粉饰**

若某次运行因模型自造数字降级，把 `guardrailTripped` / `degradedReason` 与**该次正文原文**一并写进文档，
并明确写"这是模型概率性行为，门禁拒绝是正确的"——不得把降级运行算作通过。

- [ ] **Step 4: Commit**

```bash
git add docs/superpowers/evidence/2026-09-20-student-plan-depth-acceptance.md
git commit -m "docs(agent): record the end-to-end evidence for the student plan depth"
```

---

## Self-Review

**1. Spec coverage**

| Spec 条目 | 落在哪个 Task |
| --- | --- |
| §5-W1 7 节骨架 + 四条写法规则 | Task 1 |
| §5-W2 结构归一化（含 `\r` → `\n`、围栏保护） | Task 2 |
| §5-W3 完整性门禁（接既有重试缝、只对学员图） | Task 3 |
| §5-W4 缩进引用块 + 章节卡片 + 锚点导航 | Task 4 |
| §5-W5 pageSize 8 / 紧凑列表 / 宽屏两栏 | Task 5 |
| §6.1 单元与组件用例 | Task 1–5 各自的 Step 1 |
| §6.2 端到端取证 | Task 6 |
| §7.3 完整性门禁的学员图边界 | Task 3 Step 1 的 `doesNotApplyTheCompletenessGateToTheOtherThreeGraphs` |
| §7.4 两栏不得改变 DOM 顺序 | Task 5 Step 5 的两条顺序断言 |

**2. Placeholder scan**：无 `TBD` / `TODO` / "add appropriate error handling" 类步骤；每个代码步骤都给了可直接落地的代码。

**3. Type consistency**：`normalizeDeliveryStructure(String) → String`、`isCompleteReport(String) → boolean`、
`endsWithSentenceFinalPunctuation(String) → boolean` 在 Task 2/3 与测试里同名同签名；
`isAcceptableRetry` 的**唯一调用点**（`:562`）在 Task 3 里被显式改写为 6 参数版本，避免了签名漂移。
前端 `pageSize` 在 Task 5 里从 `const` 变 `ref` 后，`aiAgentRuns` 的入参同步改成 `pageSize.value`，
`el-pagination` 的 `:page-size` 绑定不变（Vue 模板自动解包 ref）。
