# 事实门禁的结构列掩码只对表格行生效（2026-09-20）

## 缺陷（已修）

`RoleAgentNarrativeVerifier` 从表头行 `| 指标 | 数值 |` 的 `split("\\|", -1)` 生成 **一个**
掩码（第 0 格是空串 ⇒ `mask[0]=true`），再把这个掩码按**列下标**套到文档的**每一行**上。
正文行里没有 `|`，切分后只有一个下标 0 的格子 ⇒ 整行被跳过。于是只要交付物里有任何一张
带前导竖线的 Markdown 表格，**正文部分的编造数字全部免检**。旧实现还用"文档里最后一张表"的
表头覆盖掩码，因此前面几张表的序号列反而会被当成事实。

## 修法（最小改动，只在掩码作用范围上）

`structuralTableCells(...)` → `structuralTableCellsByLine(...)`（返回 `boolean[][]`，逐行掩码）：

- **表格行**判据：脱敏后以 `|` 开头（表头行/数据行）。正文行永远拿到**空掩码**（不跳过任何列）。
  行内零星的 `|` 不算表格行——否则它下标 0 的格子会继承 `mask[0]=true`，等于把洞换个形状留着。
- **表头** = 紧跟分隔行（`isTableSeparator`）的那一行；掩码随扫描前进，**多张表各按自己的表头判定**。
- 正文行终结当前表格；其后的 `|` 行若没有自己的表头，按"没有结构列"处理（fail-closed）。
- 空行与分隔行不改变掩码。`序号/编号/序/no/no./index/#` 列照旧跳过（run 126 判据原样保留）。
- 没有表格的交付物：掩码全部为空 ⇒ 行为与修复前逐字一致。

## RED（先写测试，实测失败）

`RoleAgentNarrativeVerifierTest`：42 tests，2 failures（生产代码未动）：

```
rejectsAProseNumberThatIsAbsentFromTheFactsEvenWhenTheDeliveryHasATable:1207
[表格之后的正文行照旧必须过数字门禁：表格不能让全文正文免检]
Expecting actual:  ""   to contain:  "99"

judgesEveryTableRowAgainstItsOwnHeader:1275
[第一张表的序号列按第一张表的表头跳过：第3行的 1 不是事实断言]
Expecting actual: "第3行的数字 1 不在服务端事实中"  not to contain: "第3行"
```

两条对照断言当时**已经通过**，证明 RED 的成因就是"表格让正文行免检"：
同一句「共涉及99家驾校。」单独出现 → `第1行的数字 99 不在服务端事实中`；只留表格 → `""`；
表格 + 该句 → `""`（静默放行）。

## GREEN

- 单类：42 tests / 0 failures。
- 全量：**Tests run: 1069, Failures: 0, Errors: 0, Skipped: 8 + BUILD SUCCESS**（基线 1065 + 新增 4）。
- **没有任何既有测试变红**。最接近风险的一条是
  `FinalAuthorTrustedDataVerifierTest.legalDeliveryLongerThan180CodePointsKeepsItsLengthAndLineStructureExactly`
  （`LONG_DELIVERY` 含表格 + 正文，是旧注释专门"绕开"这个洞的用例）——它的正文数字全部由
  学员甲的合并事实支持，修复后照旧通过，**没有改弱任何测试**。

## 真实运行（8081 临时实例，四角色 ×2，runs 351–358）

| run | 角色 | 状态 | degraded | CHAR_LENGTH($.delivery) | 原因 |
|---|---|---|---|---|---|
| 351 | SCHOOL | SUCCEEDED | 0 | 2108 | |
| 352 | COACH | SUCCEEDED | 0 | 409 | |
| 353 | ADMIN | DEGRADED | 1 | 1622 | 第4行的数字 345 |
| 354 | STUDENT | SUCCEEDED | 0 | 672 | |
| 355 | SCHOOL | DEGRADED | 1 | 1642 | 第16行的数字 5 |
| 356 | COACH | SUCCEEDED | 0 | 381 | |
| 357 | ADMIN | DEGRADED | 1 | 1382 | 第4行的数字 349 |
| 358 | STUDENT | SUCCEEDED | 0 | 801 | |

**SUCCEEDED 5/8**（窗口 343–350 是 6/8：school 0/2、coach 2/2、admin 2/2、student 2/2）。

**本次修复对这份战绩没有任何贡献**：8 份落库交付物（以及基线窗口 343–350 的 8 份）**没有一行表格**
（`pipe=0, sep=0`），因此旧掩码全程为空、旧代码的判定与新代码逐字相同。三条降级都是既有的
数字门禁拒绝（正文行，无表格）：

1. run 353/357 的 `345`/`349` **不是模型编造**：trajectory 里服务端自己的
   `admin_ai_governance_digest` 工具输出就是 `345 / 4.64% / 59.71% / 0 / SUCCEEDED`，
   而冻结的事实聚合是 `ai_request_total=344 / 4.65%`（357 同理：工具 349 vs 事实 348）。
   差额来自**自增计数器**（本图自己的 LLM 调用在事实快照之后又插入了 `ai_request` 行）。
   这是一类**假阳性**（陈旧口径），与本次修复无关。
2. run 355 的 `第16行的数字 5`：该行是 `数据覆盖范围与缺失项：覆盖全部5名教练…`，
   段落名绑定把它归到 `王建国`（同一段落里唯一出现的已知人名），于是学校级数字 `5`
   被拿去与王建国个人的数字比对——同样是**既有的假阳性类**（段落绑定），与表格无关。

## 未验证项

351/354/355 的**首次尝试**（被门禁拒绝后重试的那一版）全文没有落库：`$.delivery` 只存最后一版，
trajectory 的 `summary` 截断到 200 字符，日志里也没有交付物原文。它们被拒的单元格都是正文行，
且 355 首版引用的行号（16）与最终版（16）结构一致，但我**无法证明**那些被丢弃的文本里没有表格。
若某个首次尝试含表格，旧代码会跳过它的正文行、可能直接接受它（运行状态仍是 SUCCEEDED，
只是交付物内容不同）——这是唯一无法排除的推测空间，建议下一轮把"被拒的草稿"也落库以便复核。
