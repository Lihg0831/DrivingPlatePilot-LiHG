# 设计补充清单（第三轮）：降级措辞统一 + 工作树基线对齐

**日期：** 2026-09-16
**评审对象：** `docs/superpowers/specs/2026-09-16-agent-supervisor-graph-design.md`（984 行，第一轮 16 条 + 第二轮 12 条已合并）
**对照基准：** `docs/agent-supervisor-graph-prompt.md`、前两轮补充清单
**本文性质：** 给实施者的**第三轮补充清单**。只改设计文档，不动任何代码。
**结论摘要：** 前两轮共 28 条已 28/28 落实。本轮 5 条（N1~N5）全部是收尾性质：N1 与 N2 涉及"契约一致性"，建议在进入实施计划前修掉；N3~N5 是完善项。

## 编号约定与应用顺序

| 编号 | 严重度 | 一句话 | 目标章节 |
| --- | --- | --- | --- |
| N1 | 中 | R1 的措辞统一没收尾，另有 8 处仍与 §13.1 冲突 | §4.2、§13 |
| N2 | 中 | §17.1 声明"不得复制 target/node_modules"，但工作树里都在（含约 110 MB 陈旧 jar 与上轮测试报告） | §17.1 |
| N3 | 低 | 基线命令缺前端（`vitest run`，现有 34 个测试文件） | §17.1、§16.3 M5 |
| N4 | 低 | 依赖树命令在 PowerShell 下会被 shell 吃掉参数 | §17.1、§16.3 M1 |
| N5 | 低 | `FinalAuthorTrustedDataVerifierTest` 已成巨型条目，建议拆分 | §16.1 |

应用顺序：**N1 → N2 → N3 → N4 → N5**（N1/N2 会改动同一批章节，建议连续处理）。

---

## 一、N1｜降级措辞统一（8 处，逐一替换）

**问题：** 第二轮 R1 只修好了 §3 决策表行 85，但同义的"旧类可用于降级"表述在文档中**还有 8 处**，与 §13.1"任何降级路径上都不得执行"直接冲突：

| # | 位置（当前行号） | 现文 |
| --- | --- | --- |
| 1 | §4.2 行 141 | 旧类只在兼容调用、**异常降级**或历史数据读取场景保留 |
| 2–7 | §13 表 行 807–812 | 六行均写"保留**兼容/降级用途**并标记退役" |
| 8 | §13 行 818 | 旧组件只能显式标记**兼容/降级** |

> 行号基于 984 行版本。这类"同一约束只改了一处"的残留最容易在实施时被选择性执行——上一轮已出现过同样的模式。

### 1.1 §4.2（行 141）替换为

> 开关开启后直接走图。旧类只保留**兼容调用与历史数据读取**用途，**不得在护栏、provider 故障、超时、final author 失败或兼容格式化失败等任何降级路径上执行**（见 §13.1），不形成第二条正常生产编排链路。

### 1.2 §13 表格六行替换为

| 组件 | 替换后的处置列 |
| --- | --- |
| `RoleAgentPlanner` | 不再驱动正常路径；保留**兼容调用与历史读取**用途并标记退役（不得在降级路径执行，见 §13.1） |
| `RoleAgentExecutor` | 同上 |
| `RoleAgentReplanner` | 不再根据 Java 状态决定正常重试；保留**兼容调用与历史读取**用途并标记退役（不得在降级路径执行，见 §13.1） |
| `DrivingAgentPlanner` | 学生正常路径不再使用；保留**兼容调用与历史读取**用途并标记退役（不得在降级路径执行，见 §13.1） |
| `DrivingAgentExecutor` | 同上 |
| `DrivingAgentReplanner` | 同上 |

### 1.3 §13 正文（行 818）替换为

> 生产路径不保留"图失败后静默调用旧 Planner"的隐式 fallback。旧组件只能以**显式兼容调用或历史数据读取**的方式使用，并写入运行状态和轨迹；**不得出现在任何降级路径上**（见 §13.1）。

### 验收

- 全文检索 `降级用途`、`异常降级`、`兼容/降级` 三个词，命中数必须为 **0**；
- §3 行 85、§4.2、§13 表、§13 正文、§13.1 五处的表述必须一致。

---

## 二、N2｜§17.1 的工作树规则与实际状态对齐

**问题：** §17.1（行 950）写明"**不得复制 `target`、`node_modules`、`.playwright-cli`、测试输出或其他生成物**"，但工作树中实际存在下列内容（实测）：

| 路径 | 实测结果 | 与 §17.1 规则的关系 |
| --- | --- | --- |
| `springboot/target/jiakao-ydt-server-1.0.0.jar` | 存在，约 110 MB（112,844 KB） | 违反"不得复制 target" |
| `springboot/target/classes/`、`test-classes/` | 存在（上一轮编译产物） | 同上 |
| `springboot/target/surefire-reports/` | 存在（上一轮测试报告） | 违反"不得复制测试输出" |
| `vue/node_modules/` | 存在，122 个顶层包 | 违反"不得复制 node_modules" |

**为什么这不是洁癖问题：** §16.3 要求"结束后必须提供真实命令输出"。而陈旧产物会直接污染证据链——

- **陈旧 `target/classes` 与可执行 jar 是"行为与文档不符"的典型来源**：实施者或验证子任务若走 IDE 增量编译、或直接运行既有 jar，拿到的是**改动前代码的结果**，而报告看起来完全正常；
- **`surefire-reports/` 是上一轮的测试报告**，与本次运行混放时无法分辨哪份是新鲜证据；
- `vue/node_modules` 相对无害（复用可省一次安装），但它同样违背文档自己写的规则。

### 建议措辞（推荐方案 B：保留工作树，清理产物）

> 快照允许复用已存在的 `vue/node_modules` 以避免重复安装，但**构建产物与历史测试报告不属于基线**：
> M1 开始前必须删除工作树内既有的 `springboot/target`（含 `classes/`、`test-classes/`、`surefire-reports/` 与既有 jar）。基线命令统一以 `mvn clean` 起头。
> 任何"证据"必须来自**本次执行**产生的输出；**不得**引用工作树中既有的 jar、编译类或 `surefire-reports` 作为通过依据。
> 基线开始前应记录一次前置检查结果：`Test-Path springboot/target` 为 `False`。

### 备选方案 A

若倾向严格按原文执行，则重建工作树时排除 `target`、`node_modules` 与 `.playwright-cli`，并在 §17.1 保持"不得复制"的表述不变。

### 验收

- §17.1 的规则描述与实际工作树状态**不再矛盾**（读者不需要靠猜来判断哪条优先）；
- M1 的 File Map 中记录"删除既有 `target`"这一步，并附前置检查输出。

---

## 三、N3｜基线命令补前端

**问题：** §17.1 的基线命令只覆盖 Maven，但 M5 要改前端（`DrivingAgentPanel`、`RoleAgentWorkspace`、`RoleAgentResult`、`AgentRunHistory`）。前端基线是现成的：`vue/package.json` 的 `test` 脚本为 `vitest run`，**现有 34 个测试文件**；另有 `test:e2e` 为 `playwright test`。

### §17.1 命令清单追加

```powershell
# 后端（在工作树根目录）
mvn clean
mvn -DskipTests compile
mvn -DskipTests package
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test

# 前端（在 vue/ 目录）
npm run test        # vitest run，现有 34 个测试文件
```

> 说明：若已复用既有的 `vue/node_modules` 可直接运行 `npm run test`；否则先执行 `npm ci`。端到端 `npm run test:e2e`（playwright）不在默认基线内，但必须在 M5 中显式说明是否执行。

### §16.3 M5 通过标准追加

> 前端既有 34 个 `vitest` 测试文件全部通过；`npm run test` 的真实输出作为回归证据。

### 顺带确认（无需修改，仅提示不要动）

后端同步预算 40 秒 < 前端 `DRIVING_AGENT_TIMEOUT_MS = 45_000`（该值由 `vue/src/components/ai/AiChatPanel.test.js` 断言），异步提交立即返回因而不受 45 秒限制。这个关系与现有前端测试**不冲突**，实施时不要顺手改这两个数值。

---

## 四、N4｜PowerShell 下的命令引号

**问题：** `mvn -o dependency:tree -Dincludes=io.modelcontextprotocol.sdk:*` 中的 `*` 与 `-D` 参数在 PowerShell 下可能被 shell 展开或解析失败，结果是一个**空结果被误读成"没有 mcp 依赖"**——而 §17.1 存在的意义正是让基线证据可信。

### §17.1 与 §16.3 M1 两处统一改为

```powershell
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
```

### 验收

- 两处命令写法一致且带引号；
- 基线记录中保留命令原文与输出，能够区分"命令未生效导致的空结果"与"确实没有被排除的 artifact"。

---

## 五、N5｜拆分巨型测试条目

**问题：** §16.1 行 898 的 `FinalAuthorTrustedDataVerifierTest` 一条 bullet 里塞了约 9 组断言（换行保持、事实外数字/人名拒绝、同一主体跨章节重复通过、表格多数字、跨行错配、只读"待办预约数"通过、写操作动词拒绝、知识引用放行、失败后恰重试一次并 `DEGRADED`/`DELIVERY_FACT_CONSTRAINT`、兼容格式化逐字段）。

**为什么建议拆：** §16.4 要求"验证子任务专门找反例"。单条断言与单条防线一一对应时，验证者才能定位"哪条防线的反例没被覆盖"；塞在一个类里时，一个类通过无法说明每条防线都被验证过。

### 建议措辞（§16.1 两条替代原一条）

> - `FinalAuthorTrustedDataVerifierTest`：`delivery` 使用不截断文本的布尔门禁与抽取式事实断言。断言：① 超过 180 字且含换行的合法 `delivery` 保持长度与换行结构不变；② 事实外数字被拒；③ 事实外人名被拒；④ 同一事实主体跨章节重复出现可通过；⑤ Markdown 表格含多个事实数字可通过；⑥ 表格数字跨行错配被拒；⑦ 只读业务词"待办预约数"可通过；⑧ 写操作动词被拒；⑨ 题库知识引用可通过；⑩ 事实约束失败后 final author 恰重试一次，随后返回 `DEGRADED` 且 `guardrailTripped=DELIVERY_FACT_CONSTRAINT`。
> - `NarrativeFormatterFieldVerificationTest`：兼容格式化按叙事字段（`summary`、`priorities[]`、`recommendations[]`、`actions[]`、`situation`、`warnings[]`）**逐字段**校验，不校验 JSON 信封；断言合法 JSON 可整体通过（证明未对信封校验），且单个字段的事实失败只使该字段降级，不影响已通过的 `delivery` 与其他字段。

> 若希望保持测试类数量不变，也必须把⑩与格式化两组断言作为**独立方法**存在，并在验收报告里逐条列出通过情况。

---

## 六、补充项 → 验收映射

| 编号 | 证明它被落实的证据 |
| --- | --- |
| N1 | 全文检索 `降级用途`/`异常降级`/`兼容/降级` 命中数为 0；§3、§4.2、§13、§13.1 表述一致 |
| N2 | §17.1 规则与工作树状态一致；M1 File Map 含"删除既有 `target`"及 `Test-Path` 前置检查输出为 `False` |
| N3 | §17.1 命令清单含 `npm run test`；M5 通过标准含"前端 34 个测试全绿"及真实输出 |
| N4 | §17.1 与 §16.3 M1 的命令均带引号；基线记录保留命令原文 |
| N5 | §16.1 拆分为两条；验收报告逐条列出 ①~⑩ 与格式化断言结果 |

---

## 七、仍然正确的部分（**保留原样，不要重写**）

前两轮已落实、本轮复核无问题的部分：

- §5.2 启动期 fail-fast 校验 11 条与 §5.3 的 19 张卡 prompt 落地规则；
- §6.2 状态键表（含 `known_outputs` 为 String）与 `includeContents=true` 负向断言；
- §6.3 路由语义、§6.4 final author 锁；
- §7.1 模型候选唯一 + 离线构建声明；
- §10.1.1~10.1.6 事实约束的全部规格（本轮复核未发现新问题）；
- §11.1 轨迹默认落库的偏离说明、§11.2 事件合同全部字段（含"hash 基于脱敏后文本"）、§11.3/§11.4 两项轨迹交付、§11.5 日志与流式边界；
- §12.1 两口径核算表（5/11、5/9、3.6 秒/4.4 秒，算术已复核正确）；
- §12.2 降级合同、§13.1 降级权限约束；
- §14 I0~I5、§15 前端设计、§16.2 真实验收、§16.3 M1~M5 与 M4/M5 依赖关系、§16.4 subagent 规则、§18 文档交付五节；
- §17.1 的**基线思路本身**是正确的（针对 worktree 缺少未提交功能导致"找不到符号"的真实风险），本轮只调整其与产物的关系。

---

## 八、落地顺序与提交

**顺序**

1. **N1**（8 处措辞，一次性统一，避免又只改一处）；
2. **N2**（§17.1 规则与工作树对齐，推荐方案 B）；
3. **N3、N4**（基线命令补前端与引号，两处同步改）；
4. **N5**（拆分测试条目）；
5. 更新设计文档"状态"行。

**建议提交信息**

```
docs(design): 统一降级措辞并对齐工作树基线

- 修正 §4.2、§13 表与正文共 8 处"兼容/降级用途"表述，与 §13.1 保持一致
- §17.1 明确允许复用 node_modules，但须在 M1 前清理既有 target 与 surefire-reports
- §17.1 基线命令补前端 npm run test（vitest run，现有 34 个测试文件）
- §17.1 与 §16.3 M1 的 dependency:tree 命令补齐 PowerShell 引号
- §16.1 拆分 FinalAuthorTrustedDataVerifierTest，新增 NarrativeFormatterFieldVerificationTest
```

**说明**：本文只提出对设计文档的补充，未修改 `2026-09-16-agent-supervisor-graph-design.md`（位于 superpowers worktree），也未改动任何代码。
