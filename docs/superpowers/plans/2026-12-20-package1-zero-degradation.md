# Package 1: 全角色 Agent 零降级体验治理 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans or superpowers:subagent-driven-development to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 彻底消除学员端（及全角色）Agent v2 的 8 类误杀降级与非管理员恐慌式降级 UI，在完整保留零幻觉事实门禁、非空中文兜底红线与管理员底层观测遥测的前提下，实现章节级定点修复与丝滑的无感体验。

**Architecture:** 在后端保留冻结的 `v1` 与 `golden/v1` 回归契约不动，围绕 `NarrativeVerifier`（规则消除误杀）、`ToolResultProjector`/`StudentDiagnosticSummary`（事实与常识数字对齐）、`StructuredAuthorRenderer` + `L2GraphExecutionPipeline`（弹性 JSON 提取、章节级定点校验与三档落库判据、v2 通道 RAG 故障解耦）、`NonAdminNarrativeSanitizer`（彻底剥离降级前缀）及前端 `AgentDashboardResult.vue` / `AgentRunHistory.vue` / `labelMaps.js` 分层实施。

**Tech Stack:** Java 17, Spring Boot 3.5.16, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.4, JUnit 5 + AssertJ + Mockito, Vue 3, Vitest.

**Spec:** [2026-12-20-role-agents-alerts-zero-degradation-profile-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md) (§5.1, AC-ZD-01 ~ AC-ZD-03, AC-REG-01)

## Global Constraints
- 冻结的 `golden/v1`（`GoldenSetEvaluationIT` 104/104）及所有真阳性反幻觉测试（如伪造分数/错题数、`陈杰未通过科目一考试`、`教练陈明状态异常`、`学员赵子龙`、Swapped `FactPair`）必须保持 100% 绿色，严禁删测试换绿。
- 非管理员（`STUDENT`/`COACH`/`SCHOOL`）绝不暴露内部技术术语、`[降级]` 前缀、黄色恐慌条或 `基础报告` 标签；`ADMIN` 继续如实落库并展示 `DEGRADED` 及准确原因码。
- 本机 Maven 命令在 `springboot/` 下加 `-s ../.tools/maven-settings.xml`；禁止将其写入脚本或 CI。
- 零新增 npm 外部依赖。

## Review Focus
1. **RAG 数字与“本人”同段出现**：段落中同时出现“本人”和交规数字（如“扣 6 分”“120 公里/小时”）时不能被 `NumberConsistencyRule` 误杀，但同段伪造数字（如 `888`）仍必须被拦截。
2. **真假状态词区分**：“保持正常复习节奏”“避免考试失败”“已完成 5 次模拟”必须放行，而“陈杰未通过科目一考试”“陈杰科目一考试失败”“教练陈明状态异常”仍必须被 `StatusClaimRule` 拦截。
3. **真假人名区分**：“适合学员备考。”“帮助学员提分。”必须放行，而“学员赵子龙 科目一 平均分 59.25 分”仍必须被 `UnknownNameCandidateRule` 拦截。
4. **单节定点修复与三档落库边界**：非管理员 6 节仅 1 节双次违规时仅修补该单节、保留其余 5 节且 `degraded=false`；0 节过检或超半数踩线（如 4/6 节失败）时记 `degraded=true` (`DELIVERY_FACT_CONSTRAINT`)；`ADMIN` 只要 1 节补丁即记 `degraded=true`。
5. **非管理员历史与实时结果去降级**：`DEGRADED` 运行在非管理员 `AgentRunHistory` 展示为 `已完成`（`success`），在 `AgentDashboardResult` 不渲染 `status-banner-degraded`；管理员视图均保持原样 `已降级` 与黄色提示条。

---

### Task 1: 修复 NarrativeVerifier 误杀规则（StatusClaim / NumberConsistency / UnknownName / FactPair）

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/NumberConsistencyRule.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/StatusClaimRule.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/FactPairRule.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/FactLevelClaimRule.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/narrative/NarrativeRulesTest.java`

**Interfaces:**
- Produces: `DeliveryFacts.knowledgeNumbers()`、`DeliveryFacts.numbersIn(...)` 扩展结构/短日期掩码、`StatusClaimRule` 日常建议/搭配豁免、`FactLevelClaimRule.deliveryStatusTokens(...)` 对 `TheoryPracticeRow` 事实支撑、扩充 `NAME_COMPOUND_WORDS`、`FactPairRule` 章节个数与顽固错题豁免。

- [ ] **Step 1: Write failing tests in `NarrativeRulesTest.java`**
  覆盖 AC-ZD-01 与 Review Focus 1–3：
  - RAG 证据含 `扣 6 分`、`120 公里/小时`，同段含 `本人` 时放行，同段编造 `888` 仍被拒；
  - 日常表述 `保持正常复习节奏`、`避免考试失败`、`已完成 5 次模拟` 放行，真状态假断言 `陈杰未通过科目一考试`、`教练陈明状态异常` 仍被拒；
  - `第1阶段`、`连续2次`、`错2次及以上`、`12月25日`、`近30天` 被 `DeliveryFacts.numbersIn` 掩码；
  - `适合学员备考。`、`帮助学员提分。`、`满足学员要求。` 在 `displayName="学员小明"` 下放行，`学员赵子龙` 仍被拒；
  - `薄弱章节共 3 个` 与 `高速公路涉及顽固错题 6 题`（当另一章节总错题为 6 时）通过 `FactPairRule`，真键值篡改 `高速公路 6 题` 仍被拒。
- [ ] **Step 2: Run targeted Maven test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=NarrativeRulesTest`
  Expected: FAIL on new assertions.
- [ ] **Step 3: Implement minimal rule refinements across the 5 narrative classes**
- [ ] **Step 4: Run `NarrativeRulesTest` and `RoleAgentNarrativeVerifierTest` to confirm GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=NarrativeRulesTest,RoleAgentNarrativeVerifierTest`
  Expected: PASS (0 failures, 0 errors).
- [ ] **Step 5: Commit** (`git commit -m "修复叙事校验规则误杀：放行日常语义、RAG同段数字与业务词组并保持防幻觉门禁"`)

---

### Task 2: 学员端 v2 事实投影净化与常识/请求数字白名单对齐

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/student/StudentDiagnosticSummary.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/ToolResultProjector.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/student/StudentAgentV2ServicesTest.java` (or new `StudentZeroDegradationTest.java`)

**Interfaces:**
- Produces: `StudentDiagnosticSummary.diagnosticTimingNumbers()` 包含驾考常识常量（`90`, `95`, `100`, `50`, `45`, `2`）；`ToolResultProjector.projectStudentFacts(..., v2)` 移除原始 `profile.content()` 噪音文本；`L2GraphExecutionPipeline.executeStudentV2` 将脱敏后的 `<student_custom_request>`（`goal` + `preferences`）数字合并入规划节 `planBudgetNumbers`，且 `anyDegraded` 剥离 `ragResult.degraded()`。

- [ ] **Step 1: Write failing tests** verifying:
  - `diagnosticTimingNumbers()` includes `90`, `95`, `100`, `50`, `45`, `2`;
  - v2 distilled prompt text does NOT dump raw `profile.content()` street address/work hours numbers;
  - Student v2 L2 run with `goal="10天内冲刺95分"` and unavailable RAG (`RAG_UNAVAILABLE`) succeeds with `degraded = false` when LLM responds to `10` & `95` in `personalized_response` and mentions `90分及格线` in `diagnosis_overview`.
- [ ] **Step 2: Run targeted test to confirm RED**
- [ ] **Step 3: Implement changes in `StudentDiagnosticSummary`, `ToolResultProjector`, and `L2GraphExecutionPipeline`**
- [ ] **Step 4: Run targeted tests to confirm GREEN**
- [ ] **Step 5: Commit** (`git commit -m "优化学员端v2事实投影与数字白名单并解耦可选RAG降级传导"`)

---

### Task 3: 弹性 JSON 提取、标点补齐与章节级定点修复（三档落库判据）

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/assembly/ChapterSanitizer.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRendererTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipelineTest.java`

**Interfaces:**
- Produces:
  - `StructuredAuthorRenderer.unwrapJsonEnvelope(String)` 平衡花括号提取（支持前后寒暄文本）；
  - `StructuredAuthorRenderer.PerSectionRenderResult` 与 `renderAndVerifyPerSection(...)`；
  - `StructuredAuthorRenderer.renderSections(...)` 按契约权威顺序合并有效 LLM 章节 + 确定性修补单节并自动补齐末节句号；
  - `L2GraphExecutionPipeline` 针对单/少数失败节发起精准单节重写，重试仍未通过时按三档判据（非管理员 `<= floor(N/2)` 节修补记 `SUCCEEDED/degraded=false` + trajectory `section_patched`；`0` 节存活或 `> floor(N/2)` 节修补或上游故障记 `DEGRADED/degraded=true`；`ADMIN` 任意 1 节修补均记 `DEGRADED/degraded=true`）生成交付物。

- [ ] **Step 1: Write failing tests** in `StructuredAuthorRendererTest` & `L2GraphExecutionPipelineTest` covering:
  - JSON preceded by prose `"好的，以下是 JSON：\n{...}\n祝顺利"` parses cleanly;
  - Missing trailing `。` in last section is auto-repaired without failing;
  - 1 of 6 sections fails fact check twice for `STUDENT` -> only that 1 section patched deterministically, other 5 LLM sections preserved, `degraded = false`, `status = COMPLETED`, trajectory records `section_patched`;
  - 4 of 6 sections fail twice (or 0 sections parse) -> full deterministic fallback + `degraded = true` + `DELIVERY_FACT_CONSTRAINT`;
  - 1 of 6 sections fails twice for `ADMIN` -> still marks `degraded = true`.
- [ ] **Step 2: Run targeted tests to confirm RED**
- [ ] **Step 3: Implement resilient extraction, per-section verification/patching, and 3-tier outcome logic**
- [ ] **Step 4: Run targeted tests to confirm GREEN**
- [ ] **Step 5: Commit** (`git commit -m "实现弹性JSON提取与章节级定点修复机制及三档降级落库判据"`)

---

### Task 4: 完善降级原因码字典、脱敏器彻底去 `[降级]` 前缀与前端非管理员零恐慌 UI

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/observability/DegradedReasonCodeMapper.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/NonAdminNarrativeSanitizer.java`
- Modify: `vue/src/utils/labelMaps.js`
- Modify: `vue/src/components/ai/dashboard/AgentDashboardResult.vue`
- Modify: `vue/src/components/ai/AgentRunHistory.vue`
- Test: `springboot/src/test/java/com/jiakao/ydt/P2AuditFixesBackendTest.java`
- Test: `vue/src/components/ai/dashboard/AgentDashboardResult.test.js`
- Test: `vue/src/components/ai/AgentRunHistory.test.js`

**Interfaces:**
- Produces:
  - `DegradedReasonCodeMapper` 与 `labelMaps.js` 同步补全 `RAG_UNAVAILABLE` 等 6 个中文原因码标签；
  - `NonAdminNarrativeSanitizer.sanitizeText` 彻底移除任何 `[降级]...` 整行（含 `模型服务调用失败，已切换降级汇总输出`），不留尴尬前缀行；
  - `AgentDashboardResult.vue` 仅对 `ADMIN` 展示 `status-banner-degraded`；
  - `AgentRunHistory.vue` 非管理员 `DEGRADED` 展示 `已完成`（`success`），管理员保持 `已降级`（`warning`）。

- [ ] **Step 1: Write/update failing backend & frontend tests**
- [ ] **Step 2: Run targeted tests to confirm RED**
- [ ] **Step 3: Implement backend mapper/sanitizer & frontend UI updates**
- [ ] **Step 4: Run targeted backend & Vitest tests to confirm GREEN**
- [ ] **Step 5: Commit** (`git commit -m "补全降级原因码中文标签并彻底消除非管理员端降级前缀与恐慌提示"`)

---

### Task 5: 包 1 全量回归、`-Xmx448m` 黄金集 `v1` 验证与合并交付

- [ ] **Step 1: Run full backend test suite + `GoldenSetEvaluationIT` (`-Xmx448m`) + `mvn package`**
  Run: `mvn -s ../.tools/maven-settings.xml test` and `mvn -s ../.tools/maven-settings.xml package -DskipTests`
  Expected: 0 failures, 0 errors; `GoldenSetEvaluationIT` 104/104 PASS.
- [ ] **Step 2: Run full frontend Vitest + `npm run build`**
  Run: `npm test -- --run` and `npm run build` (in `vue/`)
  Expected: all tests PASS, build succeeds.
- [ ] **Step 3: Merge `fix/agent-zero-degradation-experience` into `main` (`--no-ff`) & push `origin`**

---

## Self-Review Notes
- **Spec coverage**: Covers all 8 items `ZD-01` through `ZD-08` and all 3 Package 1 ACs (`AC-ZD-01`..`AC-ZD-03`) + `AC-REG-01`.
- **Conflict guard**: Explicitly protects `RoleAgentNarrativeVerifierTest` true-positive status/name tests, `GoldenSetEvaluationIT` `v1` `DEGRADED_RAG` case, `P2AuditFixesBackendTest`, and `DashboardComponents.test.js` (`StatusBannerCard` unit test).
- **Proportion**: Concise, actionable, no code transcript bloat.
