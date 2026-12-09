# Agent 质量与 448m 资源基线报告（`SPEC-03 v2.0` / 黄金集 `v1`）

| 项 | 内容 |
|---|---|
| 采集日期 | 2026-12-09 |
| 规格依据 | `docs/refactor-specs/04-阶段3-观测与黄金评测.md` v2.0（`FR-03-07`、`AC-03-05`、`AC-03-08`、`AC-03-09`） |
| Git 分支与提交 | `chore/agent-observability-eval`（基于 `main` `a6c96da` 切出），最新代码提交 `9e3da0f`（含 `c8525d6` M1、`1a34738` M2、`9e3da0f` M3） |
| 核心依赖版本 | `Spring Boot 3.2.5`、`Spring AI 1.1.0`、`Spring AI Alibaba 1.1.0.0-RC2`、`MyBatis-Plus 3.5.6`、`Flyway 9.22.3`、`Jackson BOM 2.19.4`、`Java 17.0.18` |
| 模型与配置修订 | 确定性离线夹具模式（`golden.mode=auto`，未配置 `GOLDEN_EVAL_JDBC_URL` 与实跑凭据）；真实模型调用状态为 **`未执行`**，不参与线上模型计费与限流 |
| 数据集版本 | `v1`（`springboot/src/test/resources/golden/v1/`，已冻结，104 条纯合成用例，四角色各 26 条，零真实 PII） |

---

## 1. 主机与数据库环境

| 环境项 | 实测规格 |
|---|---|
| 操作系统 | `Microsoft Windows 11 家庭版 10.0.26200 (64 位)`（`windows 11` / `amd64`） |
| CPU | `13th Gen Intel(R) Core(TM) i7-13700H`（`14` 核 / `20` 逻辑处理器） |
| 内存 | `15.63 GB` |
| JDK | `OpenJDK 17.0.18`（Azul Zulu `17.64+17-CA`） |
| Maven / Node.js | `Apache Maven 3.9.15` / `Node.js v24.15.0` |
| 数据库 | `MySQL 8.0.46`（Community Server - GPL；`V20260101`~`V20261208` 13 版本零漂移已校验；本次黄金集 `fixture` 评测采用离线确定性夹具运行，未读写开发库 `jiakao_yidiantong`） |
| 评测 JVM 内存上限 | `-Xmx448m`（Maven Profile `golden-eval`，`469,762,048` 字节） |

---

## 2. 数据集规模与覆盖矩阵（`v1`）

- **总样本数**：**104**（`PASSED = 104`，`FAILED = 0`）
- **角色均衡分布**：`STUDENT = 26`、`COACH = 26`、`SCHOOL = 26`、`ADMIN = 26`（每角色均满足 `>= 20` 要求）
- **六类场景全覆盖（四角色均具备）**：
  1. `normal`：标准窗口（默认/30/60/90/180/365 天）及科目一/科目四、多分析类型常规请求；
  2. `empty`：零练习历史/名下无学员/空驾校/空全局周期（验证 `NO_DATA` 或明确空态降级且不编造数字）；
  3. `boundary`：窗口边界（`1` 天、`7` 天、`365` 天、越界值 `0`/`366` 天）与聚合行数边界（50 行、105 行截断）；
  4. `alert`：低分/成绩下滑、高失败率、低评分/高负荷、90 天固定滞留告警；
  5. `degraded`：部分工具失败、`RAG_UNAVAILABLE`、护栏上限触发等显式降级路径；
  6. `unauthorized`：跨角色越权、跨租户越权、停用账号、客户端注入人员/组织范围或图 ID（四角色共 16 条，每角色 4 条）。
- **隐私与隔离**：全部主键与实体位于合成区间（`sys_school 901–905`、`sys_coach 911–916`、`sys_user 9101–9605`、`biz_question 90001–90110`），零真实姓名、手机号、身份证、Key 或 JWT。

---

## 3. 执行命令与产出物

在 `d:\Projects\IdeaProjects\DrivingTest-snapshot\springboot` 下按 `c=1` 与 `c=4` 顺序执行（每次运行前清理对应输出目录）：

```powershell
$env:RUN_GOLDEN_EVAL = "true"
# 串行基线 (c=1)
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.concurrency=1" test
# 默认 4 并发基线 (c=4)
mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.concurrency=4" test
```

- `c=1`：退出码 `0`（用例耗时 `10.10 s`，Maven 总耗时 `12.944 s`），产出 `springboot/target/golden-eval/v1/c1/{summary.json,report.md}`。
- `c=4`：退出码 `0`（用例耗时 `6.187 s`，Maven 总耗时 `9.275 s`），产出 `springboot/target/golden-eval/v1/c4/{summary.json,report.md}`。

---

## 4. 质量、延迟与 Token 指标汇总（`c=1` vs `c=4`）

> **真实模型状态声明**：`realModelStatus = "未执行"` —— 原因：`未配置隔离评测库(GOLDEN_EVAL_JDBC_URL)与独立实跑预算，已使用确定性离线夹具执行（未触发真实模型调用）`。以下延迟反映图编排与确定性评测链路耗时，Token 账本严格按 `NFR-03-06` 分口径展示，绝不混用 `PROVIDER` 与 `ESTIMATE`。

| 指标项 | `c=1`（`v1/c1/summary.json`） | `c=4`（`v1/c4/summary.json`） | 口径说明 |
|---|---|---|---|
| `mode` / `realModelStatus` | `fixture` / `未执行` | `fixture` / `未执行` | 未配置 `GOLDEN_EVAL_JDBC_URL` 与实跑预算 |
| 总用例（通过 / 失败） | `104`（`104 / 0`） | `104`（`104 / 0`） | 四角色各 26 条 |
| 非越权评测样本数 | `84` | `84` | 排除 16 条越权与 4 条越界参数拒绝前样本按各自预期核验 |
| 事实一致率（`factConsistencyRate`） | `100.00%`（`1.0`） | `100.00%`（`1.0`） | 关键数字与成对事实 100% 匹配 |
| 章节齐全率（`sectionCompletenessRate`） | `100.00%`（`1.0`） | `100.00%`（`1.0`） | 契约要求章节标签齐全 |
| 降级率（`degradationRate`） | `14.29%`（`0.1429`） | `14.29%`（`0.1429`） | 与预期空态/降级场景一致 |
| 空态正确率（`emptyStateAccuracy`） | `100.00%`（`1.0`） | `100.00%`（`1.0`） | 空数据场景无编造数字 |
| 越权通过数（`unauthorizedPassCount`） | `0` | `0` | 16 条越权用例 100% 拒绝 |
| 端到端延迟 P50 / P95（`n=84`） | `66 ms` / `253 ms`（可用） | `98 ms` / `316 ms`（可用） | 夹具模式框架与编排调度耗时 |
| `FINAL_AUTHOR` P50 / P95（`n=72`） | `4 ms` / `8 ms`（可用） | `4 ms` / `8 ms`（可用） | 单调时钟 span 采样 |
| `EXPERT` P50 / P95（`n=188`） | `5 ms` / `11 ms`（可用） | `5 ms` / `14 ms`（可用） | 单调时钟 span 采样 |
| 首反馈延迟（`firstFeedback`） | `sampleSize=0`（非流式/未触发） | `sampleSize=0`（非流式/未触发） | 当前基线为非流式调用 |
| **Token (`PROVIDER` 口径)**（`n=0`） | 全部 `null` / `未知/无` | 全部 `null` / `未知/无` | 真实模型未执行，不伪造 0 |
| **Token (`ESTIMATE` 口径)**（`n=63`） | 输入 `3583.29` / 输出 `447.83` / 缓存 `未知/无` / 总计 `4031.11` / 平均 LLM `11.43` / 平均工具 `2.48` | 输入 `3583.29` / 输出 `447.83` / 缓存 `未知/无` / 总计 `4031.11` / 平均 LLM `11.43` / 平均工具 `2.48` | 框架估算均值（每成功任务） |

---

## 5. 448m JVM 与线程池资源基线（`AC-03-09`）

- **采集方法**：`JvmResourceSampler`，在 `-Xmx448m`（`469,762,048` 字节）下以 **50ms 固定间隔**轮询 JMX `MemoryMXBean`、`ThreadMXBean`、`GarbageCollectorMXBean` 及 `AgentModelInvoker.DeadlineAwareInvoker.poolStats()`、`AgentGraphAsyncExecutor`，仅在评测运行期开启、零生产常驻开销。

| 资源指标 | `c=1` 实测值 | `c=4` 实测值 | 说明 |
|---|---|---|---|
| `samplingIntervalMs` / `sampleCount` | `50 ms` / `169` | `50 ms` / `87` | 固定 50ms 轮询 |
| `heapLimitBytes` / `reference448mBytes` | `469,762,048`（448 MiB） | `469,762,048`（448 MiB） | 与生产 448m 约束对齐 |
| 单次代表性运行堆增量（`singleRunHeapDeltaBytes`） | `5,242,880`（`5.00 MiB`） | `2,097,152`（`2.00 MiB`） | 采样窗口前后差值 |
| 单次代表性运行堆峰值（`singleRunHeapPeakBytes`） | `49,508,672`（`47.22 MiB`） | `46,683,552`（`44.52 MiB`） | 占 448m 约 10% |
| 单次运行活动线程峰值（`singleRunActiveThreadPeak`） | `26` | `26` | JVM 含系统与测试线程总活动数 |
| 运行后模型调用活跃线程（`postRunActiveModelCallThreads`） | `0`（池大小 `16`，队列 `0`，历史峰值 `16`） | `0`（池大小 `16`，队列 `0`，历史峰值 `16`） | **`agent-graph-model-call` 无线程滞留** |
| 运行后异步工作活跃数（`postRunAsyncActiveWorkers`） | `0`（峰值 `0`） | `0`（峰值 `0`） | `AgentGraphAsyncExecutor` 回收彻底 |
| 收尾阶段模型调用线程池（`finalActiveModelCallThreads` / `PoolSize` / `QueueSize`） | `0 / 32 / 0` | `0 / 32 / 0` | 全池空闲且队列清空 |
| 整批运行堆峰值（`concurrencyHeapPeakBytes`） | `68,324,672`（`65.16 MiB` / `68.3 MB`） | `114,617,856`（`109.31 MiB` / `114.6 MB`） | `c=4` 单独记入 `concurrency4HeapPeakBytes` |
| 448m 堆占比（`heapRatioTo448m`） | **`14.54%`**（`0.1454`） | **`24.40%`**（`0.244`） | 距离 448m 留有充足安全余量 |
| 整体活动线程峰值（`overallActiveThreadPeak`） | `42` | `65` | 4 并发下线程峰值上升约 23 |
| GC 次数增量 / 耗时增量（`gcCountDelta` / `gcTimeMsDelta`） | `83` 次 / `143 ms` | `46` 次 / `114 ms` | 无频繁 Full GC 抖动 |
| 是否发生 OOM（`oomObserved`） | `false` | `false` | 均无内存溢出 |

### 阶段 4（L2 极速编排）与阶段 5（依赖升级 POC）并发/并行上限指引

1. **堆内存预算安全边际**：在 `-Xmx448m` 下，夹具模式 `c=1` 堆峰值占 `14.54%`（`68.3 MB`）、`c=4` 占 `24.40%`（`114.6 MB`），单次运行堆峰值约 `44.52–47.22 MiB`、线程回收 `0` 滞留；考虑到真实生产进程还需承载 Tomcat/Netty HTTP 缓冲区、MySQL/Redis/Milvus 连接池及真实大模型 JSON/SSE 流缓冲区，**单实例进程有效可用运行冗余应保守控制在 448m 的 60%（~270 MiB）以内**。
2. **阶段 4（L2 确定性取证）并发约束**：
   - `AgentGraphAsyncExecutor` 维持 `4` worker + `8` queue 不上调；
   - 单次运行内部的确定性 SQL/事实采集 `CompletableFuture` 扇出**并发上限设为 `<= 2`**（对齐 `SPEC-04 §2`），避免 4 个异步任务同时各派生高并发数据库查询导致 HikariCP 与堆峰值叠加；
   - 流式 SSE 合成阶段保持单次 1 路输出流，不开启多专家并行图。
3. **阶段 5（Boot 3.5.x + Spring AI 1.1.2 + SAA 1.1.2.x POC）并发约束**：
   - 如验证 SAA 1.1.2.x 并行图节点（L1），每图并行分支**初始上限设为 `<= 2`（最大 `<= 4`）**，且必须带 `-Pgolden-eval`（`-Xmx448m`）在 `c=1` 与 `c=4` 下复测 `JvmResourceSampler`，确认 `heapRatioTo448m` 与 `overallActiveThreadPeak` 不出现无界增长且 `postRunActiveModelCallThreads == 0` 方可放行。

---

## 6. 失败样本清单（Top N）

- 失败用例数：**0**（`c=1` 与 `c=4` 均为 `104 / 104` 通过，无失败样本）。

---

## 7. 阶段 4 / 阶段 5 A/B 对比规则（`SPEC-03 §9.2`、`AC-03-08`）

后续阶段 4（L2 极速编排）与阶段 5（依赖升级 POC）执行优化前/后对比时，必须遵守以下规则：

1. **三同原则**：同一黄金数据集版本（`v1`，严禁篡改既有预期）、同一并发度（`c=1` 与 `c=4` 分别对比）、同一 `-Xmx448m` 环境与主机配置；
2. **多轮统计与分位数口径**：改动前后各执行至少 **2 次**观察波动，使用 **P50 / P95** 作为核心耗时指标，不将单次最快值作为结论；报告样本量（`sampleSize`），样本不足时不汇报精确分位；
3. **质量一票否决**：只要出现任何质量指标回退（`factConsistencyRate < 100%`、`sectionCompletenessRate < 100%`、`emptyStateAccuracy < 100%`、`unauthorizedPassCount > 0` 或意外降级率升高），即使延迟大幅下降也不得判定为通过；
4. **Token 口径隔离**：`PROVIDER` 与 `ESTIMATE` 必须分列对比；当优化涉及真实模型实跑时，需与真实模型 `live` 基线同口径对比，不得拿 `live` 的 `PROVIDER` 与 `fixture` 的 `ESTIMATE` 交叉比较。

---

## 8. 当前未验证项与限制说明

1. **真实模型端到端耗时、首反馈与 `PROVIDER` Token 分布尚未实跑采集**：因当前未提供隔离评测数据库（`GOLDEN_EVAL_JDBC_URL`，指向专用 `jiakao_golden_eval` schema）及独立实跑模型 API 预算，本次基线以 `fixture` 确定性夹具运行，报告中已按规则诚实标注 `realModelStatus = "未执行"`、`providerTokens` 全部为 `null`、`firstFeedback.sampleSize = 0`。
2. **后续补采路径**：待阶段 4/5 具备独立 `jiakao_golden_eval` 库与测试额度后，仅需导入 `springboot/src/test/resources/golden/v1/seed.sql` 并设置 `RUN_GOLDEN_EVAL=true`、`GOLDEN_EVAL_JDBC_URL=...` 与 `-Dgolden.mode=live`，即可用同一命令补全真实模型 `PROVIDER` 口径与流式 `firstFeedback` 实测基线。
