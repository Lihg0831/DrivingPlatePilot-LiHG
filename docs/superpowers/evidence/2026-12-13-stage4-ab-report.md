# 阶段 4（`SPEC-04 v2.0`）黄金集 `v1` A/B 对比与 448m 资源门禁报告

| 项 | 内容 |
|---|---|
| 采集日期 | 2026-12-13 |
| 规格依据 | `docs/refactor-specs/05-阶段4-Agent极速编排与角色通俗化视图.md` v2.0（`FR-04-09`、`AC-04-01`~`AC-04-05`、`AC-04-11`、`AC-04-12`） |
| 对比规则依据 | `docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md` §7（三同原则、多轮 P50/P95、质量一票否决、Token 口径隔离） |
| Git 分支与代码提交 | `refactor/agent-l2-and-ux`（基于 `main` / `post-stage-3` `8ed8db9` 切出），最新代码提交 `ecd85bd`（含 `3e81e4d`、`682b30a`、`75f5273`、`ecd85bd`） |
| 核心依赖版本 | `Spring Boot 3.2.5`、`Spring AI 1.1.0`、`Spring AI Alibaba 1.1.0.0-RC2`、`MyBatis-Plus 3.5.6`、`Flyway 9.22.3`、`Java 17.0.18`（未在阶段 4 变更底座） |
| 数据集版本 | `v1`（`springboot/src/test/resources/golden/v1/`，冻结未改，104 条纯合成用例，四角色各 26 条，零 PII） |
| 模型与评测模式 | 确定性离线夹具模式（`golden.mode=auto`，未配置 `GOLDEN_EVAL_JDBC_URL` 与实跑预算）；真实模型调用状态为 **`未执行`** |

---

## 1. 测试环境与三同原则核验

- **硬件与运行时**：`Windows 11 (amd64)`、`13th Gen Intel(R) Core(TM) i7-13700H (14C/20T)`、`15.63 GB RAM`、`OpenJDK 17.0.18`（Azul Zulu）、`Apache Maven 3.9.15`、`MySQL 8.0.46`、评测 JVM 上限 **`-Xmx448m`**（`469,762,048` 字节）。
- **三同原则核验**：
  1. **同数据集**：`git diff main -- springboot/src/test/resources/golden/v1` 为空，104 条用例与预期 100% 冻结；
  2. **同并发度与同堆上限**：均在 Maven Profile `golden-eval`（`-Xmx448m`）下分别执行 `c=1` 与 `c=4`；
  3. **多轮统计与口径隔离**：`supervisor` 与 `l2` 在 `c=1` 与 `c=4` 下各执行 **2 轮**（共 8 次完整 104 用例评测）；`PROVIDER` 与 `ESTIMATE` 严格分列，绝不交叉对比。

### 执行命令（工作目录 `springboot/`，`$env:RUN_GOLDEN_EVAL = "true"`）

```powershell
# A 组（原 Supervisor 编排基线，c=1 / c=4 各跑 2 轮）
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.orchestration=supervisor" "-Dgolden.concurrency=1" test
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.orchestration=supervisor" "-Dgolden.concurrency=4" test

# B 组（阶段 4 L2 确定性取证 + 条件 RAG + 结构化 JSON 作者，c=1 / c=4 各跑 2 轮）
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.orchestration=l2" "-Dgolden.concurrency=1" test
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.orchestration=l2" "-Dgolden.concurrency=4" test
```

> 全部 8 轮评测退出码均为 **`0`**，且全部 **104 / 104** 通过（`FAILED = 0`，`unauthorizedPassCount = 0`）。

---

## 2. 串行并发（`c=1`）A/B 对比结果（两轮实测）

| 指标项 | `supervisor` R1 | `supervisor` R2 | `l2` R1 | `l2` R2 | `l2` vs `supervisor`（两轮均值变化） |
|---|---:|---:|---:|---:|---|
| 退出码 / Surefire / Maven 总耗时 | `0` / `7.863 s` / `10.664 s` | `0` / `8.069 s` / `10.895 s` | `0` / `2.948 s` / `5.854 s` | `0` / `2.886 s` / `5.695 s` | Surefire 耗时 **-63.4%** |
| 总用例 / 通过 / 失败（`evalNonUnauth`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | 零回退 |
| 事实一致率（`factConsistencyRate`） | `100.00%` | `100.00%` | `100.00%` | `100.00%` | **100% 保持（0.00 pp）** |
| 章节齐全率（`sectionCompletenessRate`） | `100.00%` | `100.00%` | `100.00%` | `100.00%` | **100% 保持（0.00 pp）** |
| 空态正确率（`emptyStateAccuracy`） | `100.00%` | `100.00%` | `100.00%` | `100.00%` | **100% 保持（0.00 pp）** |
| 越权通过数（`unauthorizedPassCount`） | `0` | `0` | `0` | `0` | **严格 0** |
| 降级率（`degradationRate`） | `14.29%` | `14.29%` | `7.14%` | `7.14%` | **-7.15 pp（-50.0%）** |
| 端到端延迟 P50 / P95（`n=84`） | `37 ms` / `199 ms` | `37 ms` / `228 ms` | `5 ms` / `19 ms` | `5 ms` / `15 ms` | P50 **-86.5%**，P95 **-92.0%** |
| `FINAL_AUTHOR` P50 / P95（`n=72`） | `2 ms` / `6 ms` | `2 ms` / `6 ms` | `1 ms` / `4 ms` | `1 ms` / `4 ms` | P50 **-50.0%**，P95 **-33.3%** |
| `EXPERT` Span 数（P50 / P95） | `n=188`（`3 / 9 ms`） | `n=188`（`3 / 9 ms`） | `n=0`（无 ReAct 专家） | `n=0`（无 ReAct 专家） | L2 消除全部 ReAct 专家往返 |
| 首反馈延迟 `firstFeedbackMs`（中位/均值） | `n=0`（非流式/未触发） | `n=0`（非流式/未触发） | `n=72`（`3 ms / 5.85 ms`） | `n=72`（`2 ms / 6.13 ms`） | 首反馈打点生效（夹具 `2–3 ms`） |
| **Token (`PROVIDER` 口径，`n=0`)** | 全部 `null` | 全部 `null` | 全部 `null` | 全部 `null` | 真实模型 `未执行`，不伪造 0 |
| **Token (`ESTIMATE`)** 成功样本数 | `63` | `63` | `66` | `66` | +3 非降级成功任务 |
| **Token (`ESTIMATE`)** 平均输入 Token | `3577.38` | `3577.38` | `1000.09` | `1000.09` | **-72.04%** |
| **Token (`ESTIMATE`)** 平均输出 Token | `447.83` | `447.83` | `170.06` | `170.06` | **-62.03%** |
| **Token (`ESTIMATE`)** 平均总 Token | `4025.21` | `4025.21` | `1170.15` | `1170.15` | **-70.93%** |
| **平均 LLM 调用次数（每成功任务）** | **`11.43`** | **`11.43`** | **`1.0`** | **`1.0`** | **-91.25%**（严格满足 `1–3` 次） |
| 平均工具调用次数（每成功任务） | `2.48` | `2.48` | `3.73` | `3.73` | 确定性 SQL 全量读取（0 次 LLM） |
| 448m 整批堆峰值（字节 / 448m 占比） | `78,418,432`（`16.69%`） | `74,791,584`（`15.92%`） | `50,178,120`（`10.68%`） | `50,043,008`（`10.65%`） | **-34.6%** 堆峰值 |
| 活动线程峰值（单次 / 整体） | `26` / `42` | `26` / `42` | `14` / `45` | `14` / `45` | 运行后模型/异步活跃线程均为 **`0 / 0`** |
| GC 次数增量 / 耗时增量 / OOM | `71` / `102 ms` / `false` | `73` / `104 ms` / `false` | `5` / `11 ms` / `false` | `4` / `11 ms` / `false` | GC 次数 **-93.8%**，`oomObserved = false` |

---

## 3. 并发执行（`c=4`）A/B 对比结果（两轮实测）

| 指标项 | `supervisor` R1 | `supervisor` R2 | `l2` R1 | `l2` R2 | `l2` vs `supervisor`（两轮均值变化） |
|---|---:|---:|---:|---:|---|
| 退出码 / Surefire / Maven 总耗时 | `0` / `5.627 s` / `8.413 s` | `0` / `5.612 s` / `8.390 s` | `0` / `2.771 s` / `5.592 s` | `0` / `2.739 s` / `5.540 s` | Surefire 耗时 **-51.0%** |
| 总用例 / 通过 / 失败（`evalNonUnauth`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | `104 / 104 / 0`（`84`） | 零回退 |
| 事实一致 / 章节齐全 / 空态正确率 | `100% / 100% / 100%` | `100% / 100% / 100%` | `100% / 100% / 100%` | `100% / 100% / 100%` | **三项 100% 保持** |
| 越权通过数（`unauthorizedPassCount`） | `0` | `0` | `0` | `0` | **严格 0** |
| 降级率（`degradationRate`） | `14.29%` | `14.29%` | `7.14%` | `7.14%` | **-7.15 pp（-50.0%）** |
| 端到端延迟 P50 / P95（`n=84`） | `87 ms` / `271 ms` | `91 ms` / `261 ms` | `10 ms` / `42 ms` | `10 ms` / `32 ms` | P50 **-88.8%**，P95 **-86.1%** |
| `FINAL_AUTHOR` P50 / P95（`n=72`） | `4 ms` / `11 ms` | `4 ms` / `8 ms` | `3 ms` / `12 ms` | `3 ms` / `8 ms` | P50 **-25.0%**，P95 基本持平 |
| `EXPERT` Span 数（P50 / P95） | `n=188`（`4 / 11 ms`） | `n=188`（`5 / 15 ms`） | `n=0` | `n=0` | L2 消除全部 ReAct 专家往返 |
| 首反馈延迟 `firstFeedbackMs`（中位/均值） | `n=0`（非流式/未触发） | `n=0`（非流式/未触发） | `n=72`（`5 ms / 10.53 ms`） | `n=72`（`5 ms / 10.10 ms`） | 首反馈打点生效（夹具 `5 ms`） |
| **Token (`PROVIDER` 口径，`n=0`)** | 全部 `null` | 全部 `null` | 全部 `null` | 全部 `null` | 真实模型 `未执行`，不伪造 0 |
| **Token (`ESTIMATE`)** 成功样本数 | `63` | `63` | `66` | `66` | +3 非降级成功任务 |
| **Token (`ESTIMATE`)** 平均输入 / 输出 / 总计 | `3577.38 / 447.83 / 4025.21` | `3577.38 / 447.83 / 4025.21` | `1000.05 / 170.06 / 1170.11` | `1000.12 / 170.06 / 1170.18` | **总 Token -70.93%** |
| **平均 LLM 调用次数（每成功任务）** | **`11.43`** | **`11.43`** | **`1.0`** | **`1.0`** | **-91.25%**（单用例硬断言 `<= 3`） |
| 448m 整批堆峰值（字节 / 448m 占比） | `97,842,208`（`20.83%`） | `132,624,624`（`28.23%`） | `50,164,016`（`10.68%`） | `49,771,560`（`10.60%`） | **-56.6%** 堆峰值（`10.64%` vs `24.53%`） |
| 活动线程峰值（单次 / 整体） | `26` / `65` | `26` / `65` | `14` / `68` | `14` / `68` | 运行后模型/异步活跃线程 = `0 / 0`，尾队列 = `0` |
| GC 次数增量 / 耗时增量 / OOM | `51` / `109 ms` / `false` | `48` / `95 ms` / `false` | `5` / `11 ms` / `false` | `5` / `12 ms` / `false` | GC 次数 **-89.9%**，`oomObserved = false` |

---

## 4. 关键结论与阶段 5 回归基线声明

1. **质量一票否决门禁全过**：`l2` 在 `c=1` 与 `c=4` 两轮评测中均达到 `factConsistencyRate = 100%`、`sectionCompletenessRate = 100%`、`emptyStateAccuracy = 100%`、`unauthorizedPassCount = 0`，且每个非越权/非拒绝用例均验证 `BusinessDashboardView` 非空并与服务端事实一致、`llmCalls <= 3`；降级率由 `14.29%` 降至 `7.14%`。
2. **极速与降本显著**：LLM 调用次数由 `11.43` 降至 `1.0`（**-91.25%**），`ESTIMATE` 总 Token 由 `4025.21` 降至 `1170.15`（**-70.93%**），编排链路 P50/P95 延迟下降 **86%–92%**。
3. **448m 资源门禁大幅优于基线**：受单次运行确定性并发上限 `<= 2`（`DeterministicFactCollector`）约束，`c=4` 堆峰值由 `24.53%`（`~115 MB`）大幅回落至 **`10.64%`（`~50 MB`）**，GC 次数减少约 **90%**，无线程滞留、无线程池饱和退化（`AbortPolicy` 零 `CallerRunsPolicy`）、`oomObserved = false`。
4. **未验证项诚实声明**：因当前环境未配置隔离评测数据库（`GOLDEN_EVAL_JDBC_URL` 指向专用 `jiakao_golden_eval`）及独立线上实跑预算，本次 A/B 在离线夹具模式下运行，真实模型端到端耗时（目标 8–25s）、首反馈时间（目标 <3–5s）及 `PROVIDER` Token 账本诚实记为 **`未执行`**；在生产或预发环境具备隔离评测库与额度后，仅需运行相同 `-Pgolden-eval -Dgolden.mode=live -Dgolden.orchestration=l2` 即可按同口径补采真实模型对比报告，灰度上线仍严格遵守 `AI_AGENT_DETERMINISTIC_FACTS_ENABLED=false` 默认关闭、按角色分批放量的策略。
