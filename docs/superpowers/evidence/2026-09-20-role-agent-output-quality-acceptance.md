# 四角色 Agent 输出质量 —— 端到端验收证据（Task 8）

日期：2026-09-20
工作树：`C:\Users\ASUS\.config\superpowers\worktrees\DrivingTest\agent-supervisor-graph`
代码基线：`b5d6562`（`fix(agent): close the delete double-submit window and stale error feedback`，即 Task 1–7 全部落地后的 HEAD）
被测实例：临时后端 `java -jar target\jiakao-ydt-server-1.0.0.jar --server.port=8081`，连本机 MySQL `jiakao_yidiantong`
绑定规范：`docs/superpowers/specs/2026-09-20-role-agent-output-quality-design.md` §6
本任务**未改动任何生产代码**。

---

## 0. 结论摘要（先读这一段）

| | Spec §6 规定的方法（**同步**） | 补充证据（**异步**，非替代） |
| --- | --- | --- |
| 运行 | runs **425 / 426 / 427 / 428** | runs **429 / 430 / 431 / 432** |
| `status` | **四条全部 `DEGRADED`** | 四条全部 `SUCCEEDED` |
| `degraded` | **四条全部 `1`** | 四条全部 `0` |
| 交付物码点 | **61 / 72 / 72 / 65**（全部 ≪ 200） | 769 / 696 / 980 / 315（全部 > 200） |
| 断言 1（非空 + `degraded=0`） | **不通过** | 通过 |
| 断言 2（无拒绝式措辞） | 交付物里无违规词，但交付物本身是降级通知 → **不构成证据** | 通过 |
| 断言 3（`priorities[]` 完整） | **通过**（9 / 11 / 3 条；学员载荷无该字段，N/A） | **通过**（9 / 11 / 4 条；学员 N/A） |
| 断言 4（无表名 / 无裸英文字段名） | 散文层 **qualified-PASS**（有保留的通过）；编排摘要见 §5 口径说明 | 散文层 **qualified-PASS**；编排摘要见 §5 |
| 断言 5（教练交付物含同校学员真值） | 交付物 **不通过**（是降级通知）；但 `priorities[]` 与 `facts.studentRisks` **通过** | **通过**（五个学员姓名全部出现） |

> **标注约定（R41）**：凡是写成 **`qualified-PASS`** 的格子，意思是
> **「在该断言被检查的那一层通过，但同一条断言还有一层不通过或被设计保留」** —— 它不是干净通过。
> 本文件里带这个标注的有两处：**断言 4**（散文层通过，编排层按设计保留英文契约值，见 §5）
> 与 **断言 2**（交付物里确实没有违规词，但交付物本身是降级通知，因此**不构成证据**）。
> 未加该标注的「通过」才是干净通过。**§0 的表格不能只扫「通过」两个字。**

**必须明说的两件事**：

1. **Spec §6 的规定方法（同步四角色）判为 FAILED。** 四条运行全部降级，交付物都是 61–72 码点的降级通知，**没有一条产出真实报告**。根因不是事实门禁、不是模型编造，而是**模型调用预算在同步档位上被 final author 预留吃光**（§2.5 的轨迹算术 + §2.6 的配置溯源）。按控制方裁决 R40，这记录为「对用户目标的 BLOCKER」，**不在本任务修**。
2. **本计划修的东西本身是对的。** 服务端侧的四处修复（优先项落地、教练学员明细、告警中文化、编排字典）在真实运行里都能验到，只是同步档位的运行**死在作者产出之前**，所以修复效果进不了 `delivery`。补充的异步四跑（120 秒预算，与 421–424 基线同一条路径）四条全部成功，交付物 315–980 码点。

**另一条必须记录的事实**：本 brief 用来对照的基线（runs 421–424，交付物 1447/533/1851/943 字符）是走 **`/async`** 端点、120 秒预算跑出来的（墙钟 77.8s / 17.8s / 63.9s / 69.3s，模型调用 24 / 3 / 20 / 23 次）。这些数字的命令出处与逐项溯源见 **附录 C**。

> **R44 更正（2026-09-20 wave-1，本条原先写的是「同步档位在此之前从未被证明产出过交付物」——那句话是错的）**：
> **同步档位确实产出过交付物，而且落库行就在库里**。用 `expires_at - started_at` 识别档位
> （同步 = 40s 预算 + 60s 宽限 = **100s**；异步 = 120s + 300s = **420s**）：
>
> ```powershell
> mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --table --execute="
>   SELECT id, role_code, status, degraded, duration_ms,
>          TIMESTAMPDIFF(SECOND, started_at, expires_at) AS ttl_s,
>          CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.delivery'))) AS delivery_cp
>   FROM biz_ai_agent_run WHERE id IN (89,94,95,421) ORDER BY id;"
> ```
>
> ```
> +-----+-----------+-----------+----------+-------------+-------+-------------+
> | id  | role_code | status    | degraded | duration_ms | ttl_s | delivery_cp |
> +-----+-----------+-----------+----------+-------------+-------+-------------+
> |  89 | SCHOOL    | SUCCEEDED |        0 |       25983 |   100 |          67 |
> |  94 | SCHOOL    | SUCCEEDED |        0 |       28162 |   100 |          67 |
> |  95 | SCHOOL    | SUCCEEDED |        0 |       24819 |   100 |          67 |
> | 421 | SCHOOL    | SUCCEEDED |        0 |       77820 |   420 |        1447 |
> +-----+-----------+-----------+----------+-------------+-------+-------------+
> ```
>
> **runs 89 / 94 / 95（2026-09-18）是 `ttl_s = 100` 的同步档位运行，全部 `SUCCEEDED`、
> `degraded = 0`、交付物 67 码点**，`finalAuthor` 列为 `operations_author`（即作者真的被派发过）。
> 墙钟 24.8 / 28.2 / 26.0 秒，都在同步 40 秒预算之内。
> **但它们不能就此洗清 `finalAuthorReserveMillis` 的嫌疑**：那三条跑在更早的
> `maxRounds = 10` / `maxLlmCalls = 24` 配置上，而且**早于本轮引入的 `finalAuthorReserveMillis: 30000` 预留**——
> 也就是说它们证明的是「**没有**那份预留时同步档位能交付」，而不是「有那份预留时同步档位还能交付」。
> 本轮的反事实对照（§11）才是针对后一个问题的测量。

**第四条必须记录的事实（R44，2026-09-20 wave-1 新增）**：为了把「预算预留的诊断」与
「取证下限（本次修复新增的闭集裁剪）是否也有份」分开，wave-1 补跑了两组此前从未做过的对照
（完整测量与命令见 **§11**）：

| 组 | 代码 | 角色 | runId | `status` | `degraded` | 交付物码点 | 作者是否被派发为节点 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 改前基线 | `98f5248` | 驾校 | 433 | DEGRADED | 1 | 90 | 否（只有 finalize） |
| 改前基线 | `98f5248` | **教练** | **434** | **SUCCEEDED** | **0** | **533** | **是（首轮路由就是作者）** |
| 改前基线 | `98f5248` | 管理员 | 435 | DEGRADED | 1 | 75 | 否 |
| 改前基线 | `98f5248` | 学员 | 436 | DEGRADED | 1 | 75 | 否 |
| HEAD（下限在） | `13a0042` | 驾校 | 437 | DEGRADED | 1 | 63 | 否 |
| HEAD（下限在） | `13a0042` | 教练 | 438 | DEGRADED | 1 | 72 | 否 |
| HEAD（下限在） | `13a0042` | 管理员 | 439 | DEGRADED | 1 | 72 | 否 |
| HEAD（下限在） | `13a0042` | 学员 | 440 | DEGRADED | 1 | 72 | 否 |
| HEAD（**下限摘掉**的对照） | `13a0042` | 驾校 | 441 | DEGRADED | 1 | 61 | 否 |
| HEAD（**下限摘掉**的对照） | `13a0042` | 教练 | 442 | DEGRADED | 1 | 72 | 否 |
| HEAD（**下限摘掉**的对照） | `13a0042` | 管理员 | 443 | DEGRADED | 1 | 72 | 否 |
| HEAD（**下限摘掉**的对照） | `13a0042` | 学员 | 444 | DEGRADED | 1 | 72 | 否 |
| HEAD（**最终树，无改动**） | `13a0042` | 驾校 | 445 | DEGRADED | 1 | 84 | 否 |
| HEAD（**最终树，无改动**） | `13a0042` | 教练 | 446 | DEGRADED | 1 | 72 | 否 |
| HEAD（**最终树，无改动**） | `13a0042` | 管理员 | 447 | DEGRADED | 1 | 72 | 否 |
| HEAD（**最终树，无改动**） | `13a0042` | 学员 | 448 | DEGRADED | 1 | 65 | 否 |

**结论（三行，读数见 §11）**：
1. **改前基线在同步档位上并不是「四条全灭」**：教练 run 434 交付成功（533 码点、`degraded = 0`），
   首轮路由就是 `teaching_plan_author`——**同步路径本身是可以走到作者的**。
   （那句话原先被写成「同步档位在此之前从未被证明产出过交付物」，是错的，本文件已按上表更正。）
2. **但那 533 码点不是取证下限造成的**：HEAD 的 8 条运行（437–440 下限在、441–444 下限摘掉）
   **首轮路由全部选了专家**，作者一次都没有被派发为节点——**下限在不在，模型的首轮选择都一样**。
   所以下限不是那份交付物的分水岭，同步档位的失败**至少不是下限单独造成的**。
3. **因此本轮不改生产代码**（任务书对该情形的规定是文档更正）。「时间维度让位线」作为一条
   **提案**完整留在 wave-1 报告里（含常量、判据与三条契约用例），**未应用**到本分支；
   因为「修了它就能恢复交付」这个预言已经**被自己的实测否证**（437–440 仍然四条全降级）。
   真正要用户裁定的仍是 §2.6 / §10 那条：`finalAuthorReserveMillis` 的**绝对值** vs 同步 40 秒预算。

---

## 1. 环境、启动与可复现命令

### 1.1 起始环境（启动实例之前）

```
> Get-NetTCPConnection -State Listen | Where-Object {$_.LocalPort -in 8080,8081,8082,3306,6379} | Select-Object LocalAddress,LocalPort,OwningProcess

LocalAddress LocalPort OwningProcess
------------ --------- -------------
::1               6379         23136
::                6379          6844
::                3306         10356
```

`:8080` / `:8081` / `:8082` 起始均空闲；MySQL `:3306` 与 Redis `:6379` 在听。**全程未绑定 `:8080`**（§9 有收尾证明）。

### 1.2 构建与启动（背景任务 `pwsh-36` / `pwsh-37`）

```powershell
cd springboot
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' -B -DskipTests package
```

```
[INFO] Building jar: ...\springboot\target\jiakao-ydt-server-1.0.0.jar
[INFO] Replacing main artifact ... with repackaged archive, adding nested dependencies in BOOT-INF/.
[INFO] BUILD SUCCESS
[INFO] Total time:  6.192 s
[INFO] Finished at: 2026-09-20T18:43:19+08:00
```

编译产物新鲜度核对（避免跑到旧 jar 上）：`target\classes` 内 `.class` 最新 mtime = **2026/9/20 18:31:53**，晚于最后一份被改的源文件（18:31:32）；jar 于 18:43:19 重新打包。

```powershell
cd springboot
java -jar target\jiakao-ydt-server-1.0.0.jar --server.port=8081
```

```
2026-09-20T18:43:42.295+08:00  INFO 7760 --- [jiakao-ydt-server] [main] o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 8081 (http) with context path '/api'
```

DashScope key 由 `application.yml` 的 `${DASHSCOPE_API_KEY:…}` 内联缺省提供，未做任何环境变量注入。**本文件不含该 key 的任何字符**（被测端点只在 §2.4 做了延迟测量，凭据从未打印）。

### 1.3 数据库回读机制（本文件**每一个数字**的来源）

所有交付物文本与长度一律来自 `biz_ai_agent_run` 的落库行，**不取 HTTP 响应体**（异步一轮的 HTTP 响应在 PowerShell 落盘时出现了编码损坏，而 MySQL 回读完好；见 §4.2 脚注）。

```powershell
# 行级列（status / degraded / duration_ms / error_type …）
$env:MYSQL_PWD='…'
mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --table `
  --execute="SELECT id, user_id, role_code, agent_type, graph_id, status, degraded, duration_ms,
             error_type, COALESCE(error_message,'') AS error_message, CHAR_LENGTH(result_json) AS rj
             FROM biz_ai_agent_run WHERE id = <ID>;"

# 交付物与全部结构化字段
mysql … --batch --raw --skip-column-names `
  --execute="SELECT result_json FROM biz_ai_agent_run WHERE id = <ID>;"
```

### 1.4 八条运行的**单表核对**（本文件所有行级数字的最终对照）

```powershell
mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --batch --skip-column-names --execute="
  SELECT id, status, degraded, duration_ms,
         CHAR_LENGTH(result_json),
         CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.delivery')))
  FROM biz_ai_agent_run WHERE id BETWEEN 425 AND 432 ORDER BY id;"
```

```
id   status     degraded duration_ms result_json_chars delivery_chars
425  DEGRADED   1         9286        7836               61
426  DEGRADED   1         9163        6349               72
427  DEGRADED   1         8873        6649               72
428  DEGRADED   1         8772        1341               65
429  SUCCEEDED  0        54590        8804              769
430  SUCCEEDED  0        72658        7226              696
431  SUCCEEDED  0        50614        8034              980
432  SUCCEEDED  0        45220        2587              315
```

MySQL 的 `CHAR_LENGTH` 计的是**字符数**，与 §2.3 / §4.2 的码点数逐一相符（两条路径都不含 emoji，故码点 = 字符数）。

### 1.5 五条断言的机械判定脚本

`%TEMP%\t8-eval2.ps1` 读取上面的落库 JSON，逐条判定断言 1–5 并打印。运行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$env:TEMP\t8-eval2.ps1"
```

（PowerShell 在本机禁用了脚本执行，因此脚本文件必须用 `-ExecutionPolicy Bypass` 调用；`npm` 同理必须走 `cmd /c`，见 §8。）

---

## 2. 规定方法：同步四角色（Spec §6）

### 2.1 请求（刻意不传 `periodDays` / `windowDays`）

```
POST /api/auth/login            {"username":"<u>","password":"123456"}        → $.data.token
POST /api/ai/role-agent/analyses   {"analysisType":"OPERATIONS_PULSE","focus":""}   ← school_001
POST /api/ai/role-agent/analyses   {"analysisType":"TEACHING_PLAN","focus":""}      ← coach_107
POST /api/ai/role-agent/analyses   {"analysisType":"PLATFORM_PULSE","focus":""}     ← admin
POST /api/ai/driving-agent/advice  {"subject":1,"goal":"提升理论考试通过率","topK":3} ← student_501
```

命令：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%TEMP%\t8-runs.ps1"`（**串行**，每角色恰好一次）

```
LOGIN_OK school user=school_001
SUBMIT_OK school http_code=0 runId=425 elapsedSec=10
LOGIN_OK coach user=coach_107
SUBMIT_OK coach http_code=0 runId=426 elapsedSec=9
LOGIN_OK admin user=admin
SUBMIT_OK admin http_code=0 runId=427 elapsedSec=9
LOGIN_OK student user=student_501
SUBMIT_OK student http_code=0 runId=428 elapsedSec=9
ALL_RUNS_DONE
```

> **`http_code=0` 的解释（R43.4）**：这是我脚本里一个**起错名字的字段**，不是 HTTP 状态码。
> 它打印的是响应信封 `R<T>` 的**业务码** `$.code`，而这个应用的 `R.ok(...)` 用
> `ResultCode.SUCCESS.getCode()` 作为成功码，其值**就是 0**（`springboot/src/main/java/com/jiakao/ydt/common/ResultCode.java:10`：`SUCCESS(0, "成功")`；
> `R.ok()` 见 `common/R.java:19-25`）。
> 真正的 HTTP 传输状态是 **200** —— `Invoke-RestMethod` 对非 2xx 会抛异常，而这四条都正常返回了 `$.data.runId`。
> 原始响应信封（`%TEMP%\t8-runs\school.response.json`）为 `{"code":0,"message":"","data":{...}}`，`code`/`message`/`data` 三个键可自行核对。
> 换言之：**`code=0` 在这个应用里恰恰是「成功」**，不是「没有状态码」。

四个账号全部登录成功、四条运行全部提交成功，**没有缺失角色**。

服务端确实按自己的缺省补齐周期（`periodDays` / `windowDays` 客户端未传）：

```
| id  | role_code | request_json
| 425 | SCHOOL    | {"analysisType":"OPERATIONS_PULSE","focus":"","agentType":"SCHOOL_OPERATION","graphId":"school_operation_graph","periodDays":365}
| 426 | COACH     | {"analysisType":"TEACHING_PLAN","focus":"","agentType":"COACH_TEACHING","graphId":"coach_teaching_graph","periodDays":365}
| 427 | ADMIN     | {"analysisType":"PLATFORM_PULSE","focus":"","agentType":"ADMIN_GOVERNANCE","graphId":"admin_governance_graph","periodDays":365}
| 428 | STUDENT   | {"goal":"提升理论考试通过率","topK":3,"windowDays":365,"internalGoal":"STUDY_PLAN","agentType":"STUDENT_DRIVING","subject":1,"graphId":"student_driving_graph"}
```

### 2.2 行级回读（`status` / `degraded`）

```powershell
powershell.exe … -File "$env:TEMP\t8-eval2.ps1"   # 首段即此行表
```

```
ROW [SYNC] school  id=425 user=school_001(id=1)   role_code=SCHOOL  graph_id=school_operation_graph  status=DEGRADED degraded=1 duration_ms=9286 error_type=NULL result_json_chars=7836
ROW [SYNC] coach   id=426 user=coach_107(id=107)  role_code=COACH   graph_id=coach_teaching_graph   status=DEGRADED degraded=1 duration_ms=9163 error_type=NULL result_json_chars=6349
ROW [SYNC] admin   id=427 user=admin(id=999)      role_code=ADMIN   graph_id=admin_governance_graph status=DEGRADED degraded=1 duration_ms=8873 error_type=NULL result_json_chars=6649
ROW [SYNC] student id=428 user=student_501(id=501) role_code=STUDENT graph_id=student_driving_graph  status=DEGRADED degraded=1 duration_ms=8772 error_type=NULL result_json_chars=1341
```

`result_json.degraded = true`、`resultState = PARTIAL`（学员载荷无 `resultState`）与行列 `degraded=1` 一致。

### 2.3 交付物字符数与开头片段（断言：≫ 200 码点）

| 角色 | runId | `delivery` 码点 | 相对 `NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200` |
| --- | --- | --- | --- |
| 驾校 `school_001` | 425 | **61** | 否（0.31×） |
| 教练 `coach_107` | 426 | **72** | 否（0.36×） |
| 管理员 `admin` | 427 | **72** | 否（0.36×） |
| 学员 `student_501` | 428 | **65** | 否（0.33×） |

（码点 = UTF-16 长度 − 高位代理项数；本轮四条交付物**均无 emoji**，两者相等。）

开头片段（逐字，来自落库 `result_json.delivery`）：

- **425 驾校**：`[降级]本次运行提前结束（模型服务异常）：模型服务调用失败（节点 school_load_expert）；以下为降级输出。`
- **426 教练**：`[降级]本次运行提前结束（本次运行时长上限）：运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）；以下为降级输出。`
- **427 管理员**：`[降级]本次运行提前结束（本次运行时长上限）：运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）；以下为降级输出。`
- **428 学员**：`[降级]本次运行提前结束（模型服务异常）：模型服务调用失败（节点 student_profile_expert）；以下为降级输出。`

**四条全部远低于 200 码点**，即 `AgentGraphResultAssembler` 判定的「作者没有产出」。**教练那份没有 533 字符的缺口叙述问题，因为它根本没有正文** —— 比基线更严重，只是严重在另一个环节。

### 2.4 降级门禁的**具体**拒绝理由（brief 要求 7）

来自各行 `result_json.orchestration`：

| runId | `guardrailTripped` | `degradedReason` |
| --- | --- | --- |
| 425 | `provider` | `模型服务调用失败（节点 school_load_expert）` |
| 426 | `maxDeadline` | `运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）` |
| 427 | `maxDeadline` | `运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）` |
| 428 | `provider` | `模型服务调用失败（节点 student_profile_expert）` |

服务端日志里的对应异常（`%TEMP%\t8-server.log`）：

```
2026-09-20T18:44:12.295  WARN 7760 --- [jiakao-ydt-server] [raph-model-call] o.s.a.r.a.SpringAiRetryAutoConfiguration : Retry error. Retry count: 1, Exception: I/O error on POST request for "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation": null
org.springframework.web.client.ResourceAccessException: I/O error on POST request for "…": null
Caused by: java.io.InterruptedIOException: null
2026-09-20T18:44:12.295  ERROR 7760 --- [nio-8081-exec-2] c.a.c.ai.graph.agent.node.AgentLlmNode : Exception during invoking model call:
com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException: 图 school_operation_graph 的节点 school_load_expert 的模型调用超过了本次授出的 1524ms 等待窗口（provider 未在窗口内返回；该调用按已消耗处理）

2026-09-20T18:44:21.615  WARN 7760 --- [nio-8081-exec-4] c.j.y.a.g.model.AgentGraphRunContext : ai_agent_run_budget_exhausted graph=coach_teaching_graph agent=theory_weakness_expert remaining=945ms reserved=0ms grantedCalls=7 totalBudget=39961ms reserveForAuthor=30000ms
2026-09-20T18:44:30.547  WARN 7760 --- [nio-8081-exec-6] c.j.y.a.g.model.AgentGraphRunContext : ai_agent_run_budget_exhausted graph=admin_governance_graph agent=data_quality_expert remaining=1247ms reserved=0ms grantedCalls=7 totalBudget=39963ms reserveForAuthor=30000ms

2026-09-20T18:44:39.427  ERROR 7760 --- [nio-8081-exec-8] c.a.c.ai.graph.agent.node.AgentLlmNode : Exception during invoking model call:
com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException: 图 student_driving_graph 的节点 student_profile_expert 的模型调用超过了本次授出的 1911ms 等待窗口（provider 未在窗口内返回；该调用按已消耗处理）
```

那条 `I/O error on POST … InterruptedIOException` **不是网络故障**：它是本进程在授出窗口到期时中断了自己（`DeadlineExceededException.callTimedOut` 与它同一毫秒）。证据是 provider 本身完全健康 —— 直连测量（凭据从 `application.yml` 读入变量，**从未打印**）：

```
> 3 次直连 https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions （极小 prompt，1 token 回复）
try1 OK elapsed_ms=537 completion_tokens=1
try2 OK elapsed_ms=312 completion_tokens=1
try3 OK elapsed_ms=666 completion_tokens=1
```

**判定：既不是「陈旧口径假阳性」，也不是「模型真的编造」。** 这是**预算饥饿导致的 provider 超时降级**：调用被授出的等待窗口（1524ms / 1911ms）小于一次真实图内模型调用的耗时，于是它在联系上 provider 之后被本进程放弃；`classify` 把它归到 `provider`，整图降级。

### 2.5 根因：一次运行的时间预算去哪了（可复现的算术）

run 425 的落库轨迹（`trajectory_json`，8 条事件）把预算消耗逐笔摊开：

```
seq event    agent                 durationMs  inChars outChars promptTok complTok tools outputKey
 0  route    school_supervisor         1832      389      30       173        8      0
 1  model    school_load_expert         657      510       0       587       18      0   school_load_digest
 2  tool     SCHOOL_COACH_LOAD            0        2     783         0        0      1   SCHOOL_COACH_LOAD
 3  model    school_load_expert        1940      512      85       921       72      0   school_load_digest
 4  route    school_supervisor          422      651      30       300        8      0
 5  model    school_load_expert        1843      675      85       741       72      0   school_load_digest
 6  route    school_supervisor          550      730      30       372        8      0
 7  finalize operations_author            0        0      61         0        0      0   school_operation_report
```

前 7 条事件共花 **7244ms**。这正是专家+监督者那一份预算的全部家当（见下面的配置溯源），
第 8 次调用只算得出 **1524ms** 窗口 —— 大于 `MINIMUM_VIABLE_TIMEOUT`（1000ms）所以**被放行**，
但远小于一次真实生成所需，于是必然超时。

### 2.6 配置溯源（控制方 R40 要求：精确到键与文件）

| 环节 | 键 / 位置 | 值 |
| --- | --- | --- |
| 图级同步预算（yml） | `ai.agent.graph.sync-max-execution-millis`，`springboot/src/main/resources/application.yml:99` | `40000` |
| 图级异步预算（yml） | `ai.agent.graph.async-max-execution-millis`，同文件 `:100` | `120000` |
| 属性缺省 | `AiAgentProperties.Graph.syncMaxExecutionMillis = 40_000L` / `asyncMaxExecutionMillis = 120_000L`，`springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java:53-54` | — |
| 同步预算取值 | `AgentGraphExecutionService.executionBudgetMillis()`，`AgentGraphExecutionService.java:910-915` | `min(MAX_BROWSER_SAFE_EXECUTION_MILLIS, max(1, syncMaxExecutionMillis))` |
| 同步上限常量 | `AgentGraphExecutionService.MAX_BROWSER_SAFE_EXECUTION_MILLIS`，`:133` | `44_000L` |
| 异步预算取值 | `AgentGraphExecutionService.asyncExecutionBudgetMillis()`，`:926-930` | `max(1, asyncMaxExecutionMillis)`（**不套 44 秒上限**） |
| 传入图的实际预算 | `AgentGraphExecutionService.java:585-587`：`registry.runTraced(…, requireRemaining(deadlineNanos), …)` | 建行+取事实之后**剩余**的时间 |
| 作者预留（yml，四图各一处） | `guardrails.finalAuthorReserveMillis`，`springboot/src/main/resources/agent-graphs.yml:154 / :262 / :373 / :474` | `30000`（四图全为 30000） |
| 预留绑定 | `AgentGraphBuilder.runContextFor()`，`AgentGraphBuilder.java:349-358` → `AgentGraphRunContext.withFinalAuthorReserve(...)` | — |
| 预留的**预扣**点 | `AgentGraphRunContext` 构造器，`AgentGraphRunContext.java:96` | `this.deadline = budget.minus(reserve)` |

**`totalBudget=39961ms` 的来源**：`sync-max-execution-millis = 40000` 不触发 44 秒上限（40000 < 44000），
绝对 deadline 在建行、解析角色范围、读事实**之前**算好；`runTraced` 拿到的是**当时剩余**的时间，
即 40000ms 减去约 39ms 的前置工作 → **39961ms**（admin 那次是 39963ms）。
异步档位对应的是 `async-max-execution-millis = 120000`（**配置值**；异步的实测 `totalBudget` 没有日志可引，见下表脚注）。

**一句话诊断（控制方 R40 的原话，已核实）**：`finalAuthorReserveMillis: 30000` 是**绝对值**，为一个约 120 秒的异步预算调的（那时占 ~25%）；同步档位总预算只有 ~40 秒，同一个绝对值就吃掉 ~75%，把「监督者 + 专家取证」这一段饿死，作者永远等不到。

| | 总预算 | 作者预留 | 留给监督者+专家 | 占比 | 该行数字的性质 |
| --- | --- | --- | --- | --- | --- |
| 同步 | 40000ms | 30000ms | **9961ms** | 24.9% | **实测**：`totalBudget=39961ms`（日志行已贴，admin 那次 39963ms）− 30000ms |
| 异步 | 120000ms | 30000ms | **90000ms** | 75.0% | **标称/推导**：两个已溯源配置值相减（120000 − 30000），**不是实测** |

> **异步那一行是标称值，不是观测值（R42 修正）**。本文件**没有**异步的 `totalBudget=…` 日志行可以贴：
> `AgentGraphRunContext` 只在 `exhausted()` 里打这条 WARN（`AgentGraphRunContext.java:314-317`），
> 而异步四条**从未耗尽预算**（§4.2，四条 `SUCCEEDED`）——所以那条 WARN 在异步轮次里根本不会出现。
> 因此上表异步行改写成**由两个已溯源配置值直接相减得到的标称值 90000ms**，并明确标注为推导。
> 早先草稿写的「≈ 89600ms / 74.7%」是一个**没有出处**的数字，已删除。
> 结论方向不受影响（约 25% vs 约 75%）；之所以要把 90000ms 明确标注成**推导值**而不是观测值，
> 就是为了不让一个没有实测出处的数字看起来像凭空捏造。
> 异步确实用了更大的预算，另有**独立佐证**：四条异步的 `duration_ms` = 54590 / 72658 / 50614 / 45220 ms，
> **全部超过同步档位的 40000ms 预算、也超过 44 秒浏览器安全上限**（§1.4 单表核对），
> 这只能由「异步不套 44 秒上限、用 `async-max-execution-millis=120000`」解释。

这解释了为什么**同步四条全灭、异步四条全成**，而两轮用的是同一份代码、同一批数据、同一批账号。

---

## 3. Spec §6 五条断言 —— 同步组的逐条判定

下表是**我对 `[A*]` 原始行的判定结论**（不是脚本输出原文）。**判定所依据的完整原始输出见 附录 A**，
**生成它的脚本源码见 附录 B** —— 两者都逐字附上，读者可以自己重新推一遍，
不需要相信我这张表。（附录 A 覆盖全部 8 条运行的每一条 `[A*]` 行，不只同步四条。）

| 断言 | school 425 | coach 426 | admin 427 | student 428 | 结论 |
| --- | --- | --- | --- | --- | --- |
| **1** 交付物非空且 `degraded=0` | 61 码点 / `degraded=1` | 72 / 1 | 72 / 1 | 65 / 1 | **FAILED** |
| **2** 不含「因缺少/无法给出/数据不足/缺失项」 | NONE | NONE | NONE | NONE | 无违规词，**但交付物是降级通知 → 不构成证据（qualified-PASS 的否定面）** |
| **3** `priorities[]` 每项 `displayName` 非空且 `evidence`/`recommendation` 至少一项非空 | 9 条，违规 NONE | 11 条，NONE | 3 条，NONE | 字段缺失 → **N/A** | **PASS**（适用部分） |
| **4** 告警/覆盖说明/编排摘要无表名、无裸英文字段名 | 散文层 NONE | NONE | NONE | NONE | 散文层 **qualified-PASS**；编排摘要见 §5 |
| **5** 教练交付物含本教练同校学员真名或统计数字 | — | 交付物内 **NONE** | — | — | **FAILED**（交付物维度） |

断言 2 / 4 的**结论摘录**（同步四条）——下面这四行是为了对照方便，把附录 A 里**分开打印**的
`[A2]` 与 `[A4a]` 两行并成一行，**不是脚本原文**（脚本从不打印 `[SYNC] <role>` 这个前缀，
它先打一行 `################ [SYNC] … ################`，再分别打 `[A2]`、`[A4a]`）：

```
[SYNC] school  [A2] refusalPhrasesInDelivery=NONE   [A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
[SYNC] coach   [A2] refusalPhrasesInDelivery=NONE   [A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
[SYNC] admin   [A2] refusalPhrasesInDelivery=NONE   [A4a] warnings=0 dataCaveats=0 proseLeaks=NONE
[SYNC] student [A2] refusalPhrasesInDelivery=NONE   [A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
```

逐行的原始形状见附录 A（`[A2]` / `[A4a]` 各自独立成行，无 `[SYNC]` 前缀）。

断言 1 的判定原文：

```
[A1] deliveryCodePoints=61  over200=False
[A1] deliveryCodePoints=72  over200=False
[A1] deliveryCodePoints=72  over200=False
[A1] deliveryCodePoints=65  over200=False
```

断言 3 的逐条明细（真实姓名/等级/证据/建议俱全 —— 这正是 Task 1 + Task 2 的产出，虽然进不了降级交付物）。
`[A3]` 汇总行对四条同步运行分别是 **9 / 11 / 3 / 字段缺失(N/A)**：

```
################ [SYNC] school / school_001 / runId=425 ################
[A3] priorities=9 violations=NONE
################ [SYNC] coach / coach_107 / runId=426 ################
[A3] priorities=11 violations=NONE
################ [SYNC] admin / admin / runId=427 ################
[A3] priorities=3 violations=NONE
################ [SYNC] student / student_501 / runId=428 ################
[A3] priorities: FIELD ABSENT/NULL -> assertion 3 N/A for this payload schema
```

coach（11 条）的逐条内容：

```
[HIGH]   name='刘宇航'        ev=(当前学习阶段 1; 模拟考试成绩 30; 模拟考试成绩低于60; 最近培训记录缺失; 报考状态 已批准)              rec='人工优先核查相关事实与近期安排'
[HIGH]   name='余佳 / 科目1'  ev=(最新理论成绩 99; 通过率低于60%; 存在错题 50 条)                                                   rec='优先安排对应科目理论复习并核对错题'
[HIGH]   name='余佳 / 科目4'  ev=(最新理论成绩 84; 通过率低于60%; 存在错题 34 条)                                                   rec='优先安排对应科目理论复习并核对错题'
[HIGH]   name='滕恒燕 / 科目1' ev=(最新理论成绩 87; 通过率低于60%; 存在错题 52 条)                                                  rec='优先安排对应科目理论复习并核对错题'
[HIGH]   name='伍颖 / 科目1'  ev=(最新理论成绩 91; 通过率低于60%; 存在错题 46 条)                                                   rec='优先安排对应科目理论复习并核对错题'
[HIGH]   name='刘宇航 / 科目1' ev=(最新理论成绩 30; 最新成绩低于60; 通过率低于60%; 存在错题 7 条)                                    rec='优先安排对应科目理论复习并核对错题'
[MEDIUM] name='陈杰 / 科目1'  ev=(最新理论成绩 99; 存在错题 2 条)                                                                   rec='安排对应科目理论复习并复盘错题'
[LOW]    name='伍颖'          ev=(当前学习阶段 2; 最近训练科目 SUBJECT3; 模拟考试成绩 91; 报考状态 已通过)                          rec='保持常规观察并按周期复核'
[LOW]    name='陈杰'          ev=(当前学习阶段 2; 最近训练科目 SUBJECT2; 模拟考试成绩 99; 报考状态 已通过)                          rec='保持常规观察并按周期复核'
[LOW]    name='滕恒燕'        ev=(当前学习阶段 2; 最近训练科目 SUBJECT3; 模拟考试成绩 87; 报考状态 已批准)                          rec='保持常规观察并按周期复核'
[LOW]    name='余佳'          ev=(当前学习阶段 5; 最近训练科目 SUBJECT2; 模拟考试成绩 84; 报考状态 已批准)                          rec='保持常规观察并按周期复核'
```

**对照基线 run 422（同一账号 `coach_107`、同一分析类型，改前）** —— 这正是设计 §3 D1 描述的空壳：

```
=== BASELINE run 422 (coach, pre-fix) ===
degraded=False priorities=3 deliveryLen=533
name='' priority='' ev=0 rec=''
name='' priority='' ev=0 rec=''
name='' priority='' ev=0 rec=''
```

**断言 3 的对象差异（必须讲清楚，避免读成假通过）**：学员载荷（`DrivingAgentResponse`）**根本没有** `priorities` / `recommendations` 字段，顶层键是
`runId, subject, advice, delivery, degraded, baseline, examCount, averageScore, latestScore, passRate, trend, wrongQuestionCount, totalWrongTimes, weakChapters, weakQuestionTypes, sources, steps, replanningRounds, knowledgeStatus, orchestration`。
所以断言 3 对学员是 **N/A**，不是「空数组也算过」。学员侧对应的结构化产物是 `weakChapters` / `weakQuestionTypes`，run 428 里它们**有真值**：

```
weakChapters:      ["安全法","记分","交通信号","高速公路"]
weakQuestionTypes: ["单选题","判断题","多选题"]
baseline=False examCount=4 averageScore=59.25 latestScore=30 passRate=25.0 wrongQuestionCount=24
sources: [3 条，question:213/214/1115，chapter=交通信号/交通信号/安全法]
```

（说明：`[A3] priorities=1 violations=NONE` 这种「空数组也过」的假通过，是 PowerShell 里 `@($null).Count = 1` 造成的；
上表与脚本已改成「字段缺失即 N/A」，本节数字取自修正后的脚本输出。）

断言 5 的判定原文（同步组）：

```
[A5] coachRosterNamesFoundInDelivery=NONE
```

---

## 4. 补充证据：异步四角色（**非** Spec §6 的规定方法）

控制方裁决 **R39**：Spec §6 的规定方法（同步）判 FAILED 并保留记录，**不重跑、不放宽**；
为了把「交付侧修复在有预算时是否成立」与「图本身是否坏了」分开，另跑一轮 `/async`（120 秒预算，
与 421–424 基线**同一条路径**）作为**明确标注的补充证据**。两者在 §0 并列呈现。

### 4.1 请求与提交

```
POST /api/ai/role-agent/analyses/async   ← school_001 / coach_107 / admin
POST /api/ai/driving-agent/advice/async  ← student_501
```

命令：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%TEMP%\t8-async.ps1"`（四条并发提交，与基线同形状）

```
ASYNC_SUBMIT_OK school  user=school_001  runId=429
ASYNC_SUBMIT_OK coach   user=coach_107   runId=430
ASYNC_SUBMIT_OK admin   user=admin       runId=431
ASYNC_SUBMIT_OK student user=student_501 runId=432
ASYNC_DONE school  runId=429 status=SUCCEEDED degraded=False
ASYNC_DONE coach   runId=430 status=SUCCEEDED degraded=False
ASYNC_DONE admin   runId=431 status=SUCCEEDED degraded=False
ASYNC_DONE student runId=432 status=SUCCEEDED degraded=False
ASYNC_ALL_DONE
```

### 4.2 行级回读与交付物长度

```
ROW [ASYNC] school  id=429 user=school_001(id=1)   role_code=SCHOOL  graph_id=school_operation_graph  status=SUCCEEDED degraded=0 duration_ms=54590 error_type=NULL result_json_chars=8804
ROW [ASYNC] coach   id=430 user=coach_107(id=107)  role_code=COACH   graph_id=coach_teaching_graph   status=SUCCEEDED degraded=0 duration_ms=72658 error_type=NULL result_json_chars=7226
ROW [ASYNC] admin   id=431 user=admin(id=999)      role_code=ADMIN   graph_id=admin_governance_graph status=SUCCEEDED degraded=0 duration_ms=50614 error_type=NULL result_json_chars=8034
ROW [ASYNC] student id=432 user=student_501(id=501) role_code=STUDENT graph_id=student_driving_graph  status=SUCCEEDED degraded=0 duration_ms=45220 error_type=NULL result_json_chars=2587
```

| 角色 | runId | `delivery` 码点 | 相对 200 |
| --- | --- | --- | --- |
| 驾校 | 429 | **769** | 是（3.85×） |
| 教练 | 430 | **696** | 是（3.48×） |
| 管理员 | 431 | **980** | 是（4.90×） |
| 学员 | 432 | **315** | 是，但**余量最薄**（1.58×） |

**四条全部高于 200 码点，因此不是「作者没产出」。** 学员的 315 码点余量最薄，是四个角色里最接近阈值的一份，值得留意。

> 编码脚注：异步一轮的 HTTP 详情响应在 PowerShell 落盘时出现 UTF-8/Latin-1 双重编码损坏（同一份教练正文按响应体算是 1889 字符、按落库 `result_json` 算是 696 码点）。
> **本文件所有引文与长度一律取自 MySQL 落库读回**（已逐字校验中文完好），HTTP 响应只用于取得 runId。

开头片段（逐字，来自落库）：

- **429 驾校**：`## 运营结论   教练总数为5人；学员数分布为0–2人/教练，待办预约数均为0；张伟与陈明培训记录各为6条，李志强为2条，王建国与刘洋均为0条；教练评价仅王建国1条，星级4.00，其余教练无评价记录；学员理论练习数据覆盖26人，平均正确率88.31%，57.69%学员存在错题未巩固现象；…`
- **430 教练**：`## 本期教学重点   刘宇航：科目一·道路交通安全法律、法规和规章…；伍颖模拟分91，考试状态为“已批准”，陈杰模拟分99…，滕恒燕模拟分87…，余佳模拟分84…，刘宇航模拟分30…`
- **431 管理员**：`## 治理结论   平台入驻与报名流程整体可控，9所驾校、42名教练、81名学员完成入驻；报名总量80人，审批通过35人（通过率43.75%），待审30人，驳回15人；三类数据质量检查项…异常规模均为0；…`
- **432 学员**：`## 每日题量   本次分析范围内，学员错题本中共计24题，模拟考试中累计作答25题。  ## 复习频次   按常规节奏复练    ## 错题类型分布   单选题（14题）、判断题（8题）    ## 薄弱章节分布   安全法（19题）、记分（3题）、交通信号（…）…`

### 4.3 异步组的五条断言

| 断言 | 结果 | 证据 |
| --- | --- | --- |
| 1 非空 + `degraded=0` | **PASS** | 四条 `status=SUCCEEDED` / `degraded=0` / 交付物 315–980 码点 |
| 2 无拒绝式措辞 | **PASS** | 四条交付物 `refusalPhrasesInDelivery=NONE`（「因缺少」「无法给出」「数据不足」「缺失项」全无） |
| 3 `priorities[]` 完整 | **PASS**（学员 N/A） | 驾校 9 条、教练 11 条、管理员 4 条，`violations=NONE` |
| 4 无表名 / 无裸英文字段名 | 散文层 **qualified-PASS**；编排摘要见 §5 | 见下 |
| 5 教练交付物含同校学员真值 | **PASS** | `coachRosterNamesFoundInDelivery=陈杰,余佳,滕恒燕,伍颖,刘宇航` |

**断言 4 散文层的异步原文**（含 Task 6 修好的那条告警 —— 字段名现在是中文）。
这一层是 **`qualified-PASS`**：`warnings`/`dataCaveats` 这一面通过，编排摘要那一面按设计保留英文契约值（§5）：

```
[A4a] warnings=2 dataCaveats=2 proseLeaks=NONE
      | warnings = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | warnings = 兼容格式化字段未通过事实校验：提示、建议、优先事项、结论摘要、当前状态
      | dataCaveats = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | dataCaveats = 兼容格式化字段未通过事实校验：提示、建议、优先事项、结论摘要、当前状态
```

**同一条告警在基线 run 422 里的样子**（改前，直出真实表名与英文字段名）：

```
理论数据仅覆盖 biz_mock_exam 和 biz_wrong_book；当前没有独立的细粒度刷题日志，模拟考试次数不等于全部刷题次数。
兼容格式化字段未通过事实校验：warnings、situation、actions、summary
```

→ **设计 §3 D4 的两个现象（真实表名 + 裸英文字段名）在异步四条里都已消失**，这是 Task 6 的端到端证据。

**断言 5 的异步原文**：`[A5] coachRosterNamesFoundInDelivery=陈杰,余佳,滕恒燕,伍颖,刘宇航`（五个姓名全部命中，另有 `digitsInDelivery=50` 处数字）。
教练交付物正文里逐条带着本人的模拟分与考试状态，例如 `伍颖模拟分91，考试状态为“已批准”`、`刘宇航模拟分30，考试状态为“已批准”`。

---

## 5. 断言 4 的编排摘要：**口径说明，不是含糊带过**

Spec §6 第 4 条与 brief 要求把 `graphOrchestration` 一并检查，明确点名
`maxLlmCalls` / `maxRounds` / `maxTotalTokens` / `maxDeadline` / `provider` / `routing` 与任何裸 `*_graph` / `*_author` / `*_expert` 标识符。
落库的 `orchestration` 对象是这样的（run 429，未降级；四条异步同形）：

```json
{"graphId":"school_operation_graph","roleCode":"SCHOOL","turns":8,"llmCallCount":19,"promptTokens":14704,
 "completionTokens":1012,"totalTokens":15716,"finalAuthor":"operations_author","guardrailTripped":"",
 "degraded":false,"degradedReason":""}
```

**逐项判定（不粉饰）**：

| 检查项 | 结果 | 说明 |
| --- | --- | --- |
| `biz_` / `sys_` 前缀表名 | **PASS** | 8 条运行的 `warnings` / `dataCaveats` / `orchestration` 内**零命中** |
| 裸英文字段名（JSON 键） | 键为 `graphId`/`roleCode`/`turns`/`llmCallCount`/… | 这是 **API 契约的键名**，不是渲染文本；设计 §4.3 明确「标识符类不改契约值」 |
| `maxLlmCalls`/`maxRounds`/`maxTotalTokens`/`maxDeadline` | 未降级四条 **零命中**（`guardrailTripped=""`）；降级两条为 `provider` / `maxDeadline` | 降级那两条是**契约值**，见下行 |
| 裸 `*_graph` / `*_author` / `*_expert` | `graphId` 与 `finalAuthor` 的值仍是英文（如 `school_operation_graph` / `operations_author`） | **按设计保留** —— 见下 |

**因此断言 4 整体记为 `qualified-PASS`（有保留的通过），不是干净 PASS**：
「无表名 / 无裸英文字段名」这一条**在散文层成立**（上表第一行 PASS），
**在编排层的标识符值上按设计不成立**（上表第四行）。
两件事同时为真，所以这个格子只能是 `qualified-PASS`。

**这是设计 §4.3 的显式裁定，不是遗漏**：`graphId` / `finalAuthor` / `guardrailTripped` 是**稳定的接口契约值**（注册表、测试、已落库的历史行都依赖），
§4.3 决定「在**前端展示层**映射成中文，**不改动 API 契约值**」，理由是改值会破坏契约，而展示层映射连已经落库的英文旧行也一起覆盖。
Task 6 报表 §8.1 也逐字写明 `guardrailTripped()` 仍返回英文契约值。

映射确实存在于展示层，并被服务端测试跨语言锁定：

- 字典：`vue/src/utils/labelMaps.js:24-56`
  `GRAPH_ID_LABELS`（`coach_teaching_graph → 教练教学图`）、
  `FINAL_AUTHOR_LABELS`（`teaching_plan_author → 教学计划终稿`）、
  `GUARDRAIL_LABELS`（`maxRounds → 轮次上限`、`maxLlmCalls → 模型调用上限`、`maxTotalTokens → Token 上限`、`maxDeadline → 本次运行时长上限`、`provider → 模型服务异常`、`routing → 调度未收敛` …）、
  `PRIORITY_LEVEL_LABELS`（`HIGH → 高`、`MEDIUM → 中`、`LOW → 常规`）。
- 接线：`vue/src/components/ai/RoleAgentResult.vue:156,160,176`（`formatGraphId` / `formatFinalAuthor` / `formatGuardrailKind`）与 `:62,110`（`formatPriorityLevel`）；
  `vue/src/components/DrivingAgentPanel.vue:162,166,182` 同一批函数。
- 分类值**永不直出英文**（`labelMaps.js:82-89`：字典未命中一律落「未识别的运行失败」）。

**结论（供复核裁定）**：按 brief 的字面措辞（`graphOrchestration` 里不得出现任何裸 `*_graph` / `*_author`），
**落库 JSON 是不满足的**；但那是设计 §4.3 主动选择保留的契约值，用户可见处由展示层覆盖。
本文件**不把它记成通过，也不记成失败的实现缺陷**，而是把两条事实都摆出来：散文层（`warnings` / `dataCaveats`）**全绿**，编排层的**值**保持英文契约、由前端字典中文化。
若控制方要求「连落库值也中文化」，那是一次契约变更（注册表 / 测试 / 旧行都要跟着动），超出本任务范围。

---

## 6. Task 3 的端到端行为证据（教练同校学员明细）

Task 3 的两个 MySQL 行为用例是 **opt-in** 的（无 `ROLE_AGENT_IT_*` 时不执行，默认全量套件的 skipped 由 9 变成 11），
所以**本节的真实运行是那条修复唯一的端到端行为证据**。

### 6.1 独立枚举的地面真值（只读 SQL，先于任何 LLM 调用）

```sql
SELECT s.id AS student_id, u.username, u.nickname, s.learning_stage, s.school_id, s.coach_id
FROM sys_student s
JOIN sys_coach c ON c.id = s.coach_id
JOIN sys_user  u ON u.id = s.user_id
WHERE c.user_id = 107 AND s.school_id = c.school_id
ORDER BY s.id;
```

```
+------------+-------------+-----------+----------------+-----------+----------+
| student_id | username    | nickname  | learning_stage | school_id | coach_id |
+------------+-------------+-----------+----------------+-----------+----------+
|          6 | student_506 | 陈杰      |              2 |         2 |        7 |
|         38 | student_538 | 余佳      |              5 |         2 |        7 |
|         50 | student_550 | 滕恒燕    |              2 |         2 |        7 |
|         69 | student_569 | 伍颖      |              2 |         2 |        7 |
|         81 | 刘宇航      | 刘宇航    |              1 |         2 |        7 |
+------------+-------------+-----------+----------------+-----------+----------+
```

`coach_107`（`sys_user.id=107`）→ `sys_coach.id=7`、`school_id=2`，同校名册 **5 人**。

### 6.2 改后：run 426 的 `facts.studentRisks`（真实运行 + 落库读回）

```
name=伍颖   stage=2 lastAppt=2026-05-11T14:30:00 lastTraining=2026-05-11 subject=SUBJECT3 mockScore=91 examStatus=PASSED   coachAssigned=True
name=陈杰   stage=2 lastAppt=2026-05-15T14:00:00 lastTraining=2026-05-15 subject=SUBJECT2 mockScore=99 examStatus=PASSED   coachAssigned=True
name=滕恒燕 stage=2 lastAppt=2026-05-21T10:00:00 lastTraining=2026-05-19 subject=SUBJECT3 mockScore=87 examStatus=APPROVED coachAssigned=True
name=余佳   stage=5 lastAppt=2026-05-24T14:30:00 lastTraining=2026-05-13 subject=SUBJECT2 mockScore=84 examStatus=APPROVED coachAssigned=True
name=刘宇航 stage=1 lastAppt=2026-07-29T10:00:00 lastTraining=                     subject=          mockScore=30 examStatus=APPROVED coachAssigned=True
```

### 6.3 改前：run 422（**同一账号** `coach_107`、**同一分析类型** `TEACHING_PLAN`）的四列全是 NULL

```
=== BASELINE run 422 (coach, pre-fix) ===
name=陈杰   lastAppt= lastTraining= subject='' mockScore= examStatus=''
name=余佳   lastAppt= lastTraining= subject='' mockScore= examStatus=''
name=滕恒燕 lastAppt= lastTraining= subject='' mockScore= examStatus=''
name=伍颖   lastAppt= lastTraining= subject='' mockScore= examStatus=''
name=刘宇航 lastAppt= lastTraining= subject='' mockScore= examStatus=''
```

**结论：D5 已修，且是真实运行的端到端证据。** 五个姓名由我**独立于模型**从 MySQL 枚举得到（§6.1），
与 run 426 落库事实里的五个姓名逐一对应；改前那五行的四个明细列全为 NULL，改后全部有值（刘宇航的
`lastTrainingDate` / `latestTrainingSubject` 为空是**数据本身如此**，不是窗口掐掉的 —— 他在 `biz_training` 里没有记录）。

**但必须同时说明影响面**：这些真值出现在 `facts.studentRisks` 与 `priorities[]` 里，
**没有出现在同步 run 426 的 `delivery` 中**（`delivery` 是 72 码点的降级通知），所以
**断言 5 在同步档位仍记 FAILED**；异步 run 430 的 `delivery` 里五个姓名全部出现，断言 5 在补充证据里 PASS。

---

## 7. R22 已知限制的经验数据（`llmCallCount` / `turns`，按专家拆开）

Spec §8 记录：专家 ReAct 循环在图链路上**没有** in-repo `recursionLimit`，`AiAgentProperties.maxToolCalls`（6）不被图链路消费；
T8 的四次真实运行被指定为「届时判断专家是否真的会循环」的经验数据。控制方 R39 又把补充轮次并入。

| 轮次 | 角色 | runId | `turns` | `llmCallCount` | `guardrailTripped` |
| --- | --- | --- | --- | --- | --- |
| 同步 | 驾校 | 425 | 3 | 7 | `provider` |
| 同步 | 教练 | 426 | 3 | 8 | `maxDeadline` |
| 同步 | 管理员 | 427 | 3 | 8 | `maxDeadline` |
| 同步 | 学员 | 428 | 2 | 5 | `provider` |
| 异步 | 驾校 | 429 | 8 | 19 | `""` |
| 异步 | 教练 | 430 | 10 | 23 | `""` |
| 异步 | 管理员 | 431 | 8 | 19 | `""` |
| 异步 | 学员 | 432 | 11 | 25 | `""` |

**「是否有某个专家吃掉异常多的模型调用」—— 按轨迹逐专家拆开（`trajectory_json` 事件按 `agent` 分组）**：

```
=== run 425 (同步 驾校, 8 事件) ===
  school_load_expert   events=3  modelEvents=3
  school_supervisor    events=3  modelEvents=0
  operations_author    events=1  modelEvents=0
  SCHOOL_COACH_LOAD    events=1  modelEvents=0
  max llmCallIndex = 6   max turn = 3

=== run 430 (异步 教练, 32 事件, 全场调用最多之一) ===
  coach_supervisor       events=10 modelEvents=0
  theory_weakness_expert events=4  modelEvents=4
  teaching_plan_author   events=4  modelEvents=3
  coach_roster_expert    events=3  modelEvents=3
  readiness_expert       events=3  modelEvents=3
  coach_knowledge_expert events=2  modelEvents=2
  (4 个 tool 事件)
  max llmCallIndex = 24  max turn = 10

=== run 432 (异步 学员, 31 事件, 全场调用最多) ===
  student_supervisor     events=11 modelEvents=0
  knowledge_expert       events=4  modelEvents=4
  study_plan_author      events=3  modelEvents=2
  exam_stats_expert      events=3  modelEvents=3
  student_profile_expert events=3  modelEvents=3
  wrongbook_expert       events=3  modelEvents=3
  (4 个 tool 事件)
  max llmCallIndex = 25  max turn = 11
```

**判定（2026-09-20 最终整支评审 I3 修正）：没有任何一次运行显示专家无限循环；但「专家一次工具往返」这个设计形状的上界，样本里已经被超过。**
单个专家的模型事件上限是 **4**（run 430 的 `theory_weakness_expert`、run 432 的 `knowledge_expert`），
而 `FLOOR_EXPERT_CALL_BOUND = 2`（`TracedSupervisorEdgeAction.java:151`）假设的正是**一次工具往返** ——
也就是说，R19 / R21 / R23 那条不变量所依赖的常数，在本次样本里**已经被越过**。
它没有变成事故，是因为**调用预算吸收了它**：单个运行的总调用数最高 25（学员 432），
仍远低于 `maxLlmCalls: 45`，轮次最高 11，也低于 `maxRounds: 16/24`。
调用数的大头仍然是**监督者的路由步**（run 430 路由 10 次、run 432 路由 11 次），
不是某一个专家在循环。

**能说到什么程度（如实划界）**：R19 / R21 / R23 的那条不变量因此是
**实践上成立、并未被证明** —— 它建立在「一次下限决策最多 5 次调用（3 次非法路由重试 + 专家一次工具往返 2 次）」
之上，而本次样本（单个专家 4 次模型事件 > 2）已经说明该形状的上界会被突破；仓库内仍然没有硬上限。
这 8 次运行里**没有观察到**专家 ReAct 无限循环 —— 观测的是「跑完 / 跑到预算耗尽」的 8 条运行，
单条轨迹里每个专家的模型事件最多 4 次，样本量足够说明「本轮没触发」，不足以说明「结构上不会触发」。
R22 的结论（无 in-repo 上界、`maxToolCalls` 不被图链路消费）**未被本轮数据推翻，也未被证实**。

---

## 8. 测试计数

### 8.1 后端 opt-in MySQL 集成测试（Task 3 的行为半部，默认套件会跳过）

```powershell
cd springboot
$env:ROLE_AGENT_IT_JDBC_URL='jdbc:mysql://localhost:3306/jiakao_yidiantong?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true'
$env:ROLE_AGENT_IT_USERNAME='root'
$env:ROLE_AGENT_IT_PASSWORD='<本机口令>'
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' -B test "-Dtest=RoleAgentScopeSqlContractTest,RoleAgentFactReaderTest,RoleAgentFactMapperMySqlIntegrationTest"
```

```
MAVEN_EXIT=0
[INFO] Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.939 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactMapperMySqlIntegrationTest
[INFO] Tests run: 21, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.872 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactReaderTest
[INFO] Tests run: 25, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.080 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentScopeSqlContractTest
[INFO] Tests run: 51, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

**`Skipped: 0` 是重点**：5 个 MySQL 用例**真的执行了**（对比默认套件里它们被 skip）。
这组测试与 §6 的真实运行共同构成 Task 3 的行为证据 —— **不是只靠单测结论**。

### 8.2 后端全量 `mvn -B test`（不设 `ROLE_AGENT_IT_*`，与基线同条件）

```powershell
cd springboot
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' -B test
```

```
MAVEN_EXIT=0
[WARNING] Tests run: 1164, Failures: 0, Errors: 0, Skipped: 11
[INFO] BUILD SUCCESS
```

已知 flaky 的 `AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed`
本轮**没有红**（`Failures: 0`、`Errors: 0`），因此无需复跑，也未修改该文件。
`Skipped: 11` = 基线 9 + Task 3 新增的两个 opt-in MySQL 用例（§8.1 已让它们真跑并通过）。

### 8.3 前端全量

```powershell
cd vue
cmd /c "npx vitest run"
```

```
VITEST_EXIT=0
 Test Files  54 passed (54)
      Tests  688 passed (688)
   Duration  27.01s
```

（`npm`/`npx` 在本机受 PowerShell ExecutionPolicy 限制，必须用 `cmd /c` 调用 —— 这一点已在命令里体现。）

---

## 9. 收尾：实例已关闭、端口已核对

命令与**原始输出**（逐字，不做中文转述）：

```powershell
> (Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object {$_.LocalPort -in 8080,8081,8082}).Count
0
> (Get-Process -Id 7760 -ErrorAction SilentlyContinue | Measure-Object).Count
0
```

`0` = `:8080` / `:8081` / `:8082` 上**没有任何监听**；`0` = 我的临时实例进程（PID 7760）**已经不存在**。
（同一命令在任务开始前跑过一次，见 §1.1。）

完整监听表（同一时刻，供交叉核对 —— 注意表中**没有** 8080/8081/8082）：

```powershell
Get-NetTCPConnection -State Listen | Where-Object {$_.LocalPort -lt 9000} | Sort-Object LocalPort
```

```
LocalAddress    LocalPort OwningProcess
------------    --------- -------------
::                    135          2040
0.0.0.0               135          2040
172.30.240.28         139             4
172.26.32.1           139             4
10.15.74.62           139             4
26.208.27.49          139             4
::                    445             4
127.0.0.1            1042         26264
::1                  2375          6844
127.0.0.1            2375          6844
::                   3306         10356
127.0.0.1            4001         36372
127.0.0.1            4301         36372
127.0.0.1            4310         36372
127.0.0.1            4709          3748
127.0.0.1            5037         18276
0.0.0.0              5040         15376
127.0.0.1            5283         36372
::1                  5672         23136
::                   5672          6844
::                   6379          6844
::1                  6379         23136
::                   7680          4352
127.0.0.1            7778          5492
::1                  8000         23136
::                   8000          6844
::1                  8099         23136
::                   8099          6844
127.0.0.1            8901         31224
```

- 临时实例（PID 7760）已随背景任务终止，`:8081` **已释放**。
- **`:8080` 全程未被本任务绑定或触碰**（起始空闲，收尾仍空闲）。
- 机器上另一个 java 进程 PID 28708（启动于 15:09:52，早于本任务的 18:43 实例）是 **IntelliJ IDEA 自身**的进程
  （命令行含 `C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.1\lib\jna\amd64`），**不是本任务留下的实例**，未杀。
- 本任务**未改动任何生产代码**；提交只含本证据文件（不含 `vue/dist`、`vue/node_modules`）。

---

## 10. 结论与建议（供控制方裁定）

1. **Spec §6 的规定验收方法判 FAILED。** 同步四角色 runs 425–428 全部 `DEGRADED`，交付物 61–72 码点，
   四条断言（1、2 的实质、5 的交付物维度）不成立。**记录为失败，不放宽。**
2. **失败的是预算，不是输出质量。** 根因是把为 ~120 秒异步预算调的**绝对**预留 `finalAuthorReserveMillis: 30000`
   用在 ~40 秒的同步预算上：约 75% 被预扣，监督者+专家只剩 ≈9.96 秒，作者永远等不到。
   这是**对用户目标的 BLOCKER**，按 R40 **不在本任务修**（修法取决于用户已明确推迟的产品决策：
   一次同步 HTTP 请求可以阻塞多久、按钮是否还该是同步的）。
   > **R44 限定（2026-09-20 wave-1）**：这一条**方向仍然成立，但「作者永远等不到」被本轮测量收窄了**。
   > 改前基线（runs 433–436）里作者**确实被派发过一次**（run 434 首轮路由即作者，交付 533 码点），
   > 所以准确的说法是「**作者在同步档位只拿得到约 9.96 秒的非预留池，一次完整生成几乎必然超支**」，
   > 而不是「结构上到不了作者」。§11 的三组对照是本条的测量依据；下限（本次修复新增的闭集裁剪）
   > 经测量**不是**那 533 码点的分水岭。
3. **本计划修的四处都在真实运行里得到验证**（§3 断言 3、§4.3 断言 3/4/5、§6、§7）：
   - Task 1/2：`priorities[]` 从「3 条全空壳」（run 422）变成「11 条带姓名/等级/证据/建议」（run 426）；
   - Task 3：教练同校 5 名学员的四个明细列从全 NULL 变成有值，姓名与我独立 SQL 枚举逐一对应；
   - Task 6：`biz_mock_exam`/`biz_wrong_book` 与 `warnings、situation、actions、summary` 变成
     「模拟考试记录/错题本记录」与「提示、建议、优先事项、结论摘要、当前状态」；
   - Task 5：交付物里没有出现「因缺少/无法给出/数据不足/缺失项」（同步四条不构成证据，异步四条 `NONE`）。
4. **建议的后续（不属本任务）**：
   - 让 `finalAuthorReserveMillis` 变成**比例**（或为同步/异步两档各自配置），使两条路径的专家取证预算都够用；
   - `AgentGraphBuilder.java:346` 的 javadoc 写着「生产四张图则都显式配置 **15 秒**且预算 40 秒」，
     而 `agent-graphs.yml` 四个 `finalAuthorReserveMillis` 实际是 **30000** —— 注释与配置已漂移，应一并订正；
   - R22 需要一次**专门**的「专家单卡反复调工具」压力运行才能定论（本轮的 8 条运行没有触发）。

---

## 11. wave-1（2026-09-20）：同步档位的**反事实对照** —— 下限有没有份

§0 第四条列出的三组测量，命令与原始输出如下。**三组都用同一批账号、同一批数据、同一个同步入口、
同一个端口 `:8081`**，唯一变化的是被测代码与下限是否启用。

### 11.1 被测代码与实例

| 组 | 代码 | jar 出处 | 仓库状态 |
| --- | --- | --- | --- |
| 改前基线 | `98f5248`（`chore(agent): land in-progress role-agent output work as the baseline`） | `git worktree add ../baseline-98f5248 98f5248` → `mvn -B -DskipTests package` | 独立工作树，**未触碰本工作树的 HEAD** |
| HEAD（下限在） | `13a0042` + wave-1 提案补丁 | 本工作树 `mvn -B -DskipTests package` | 补丁应用后测，测完**已还原**（§11.5） |
| HEAD（下限摘掉） | `13a0042`（原样） | 本工作树，`git checkout --` 还原生产文件后重新打包 | 用于把「下限」这一个变量摘掉 |

三组的启动方式逐字相同（只换 jar 与端口占用者）：

```powershell
java -jar target\jiakao-ydt-server-1.0.0.jar --server.port=8081
```

`application.yml` 的库连接、`ai.agent.graph.sync-max-execution-millis: 40000`、
`guardrails.finalAuthorReserveMillis: 30000`、`maxRounds: 16/24`、`maxLlmCalls: 45` 在
`98f5248` 与 `13a0042` **逐键相同**（`Select-String` 逐行比对，见 wave-1 报告 §2）。
**DASHSCOPE key 由 `application.yml` 的内联缺省提供，本文件不含它的任何字符。**

### 11.2 请求（与 §2.1 / brief 的表格逐字一致）

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$env:TEMP\t8-runs.ps1"
```

三组的脚本输出（`LOGIN_OK` / `SUBMIT_OK` 行）：

```
# 改前基线 98f5248
LOGIN_OK school user=school_001
SUBMIT_OK school http_code=0 runId=433 elapsedSec=10
LOGIN_OK coach user=coach_107
SUBMIT_OK coach http_code=0 runId=434 elapsedSec=19
LOGIN_OK admin user=admin
SUBMIT_OK admin http_code=0 runId=435 elapsedSec=9
LOGIN_OK student user=student_501
SUBMIT_OK student http_code=0 runId=436 elapsedSec=7
ALL_RUNS_DONE

# HEAD + 提案补丁（下限在）
LOGIN_OK school user=school_001
SUBMIT_OK school http_code=0 runId=437 elapsedSec=10
LOGIN_OK coach user=coach_107
SUBMIT_OK coach http_code=0 runId=438 elapsedSec=9
LOGIN_OK admin user=admin
SUBMIT_OK admin http_code=0 runId=439 elapsedSec=9
LOGIN_OK student user=student_501
SUBMIT_OK student http_code=0 runId=440 elapsedSec=9
ALL_RUNS_DONE

# HEAD 原样（下限摘掉）
LOGIN_OK school user=school_001
SUBMIT_OK school http_code=0 runId=441 elapsedSec=9
LOGIN_OK coach user=coach_107
SUBMIT_OK coach http_code=0 runId=442 elapsedSec=9
LOGIN_OK admin user=admin
SUBMIT_OK admin http_code=0 runId=443 elapsedSec=9
LOGIN_OK student user=student_501
SUBMIT_OK student http_code=0 runId=444 elapsedSec=9
ALL_RUNS_DONE
```

### 11.3 行级回读（**本节的每一个数字都出自这一条命令**）

```powershell
mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --table --execute="
  SELECT id, user_id, role_code, DATE_FORMAT(started_at,'%Y-%m-%d %H:%i:%s') AS started,
         status, degraded, duration_ms,
         TIMESTAMPDIFF(SECOND, started_at, expires_at) AS ttl_s,
         CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.delivery'))) AS delivery_cp,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.turns'))  AS turns,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.llmCallCount')) AS calls,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.guardrailTripped')) AS gt
  FROM biz_ai_agent_run WHERE id BETWEEN 433 AND 444 ORDER BY id;"
```

```
+-----+---------+-----------+---------------------+-----------+----------+-------------+-------+-------------+-------+-------+-------------+
| id  | user_id | role_code | started             | status    | degraded | duration_ms | ttl_s | delivery_cp | turns | calls | gt          |
+-----+---------+-----------+---------------------+-----------+----------+-------------+-------+-------------+-------+-------+-------------+
| 433 |       1 | SCHOOL    | 2026-09-20 19:10:31 | DEGRADED  |        1 |        9246 |   100 |          90 | 4     | 9     | maxDeadline |
| 434 |     107 | COACH     | 2026-09-20 19:10:40 | SUCCEEDED |        0 |       19306 |   100 |         533 | 2     | 3     |             |
| 435 |     999 | ADMIN     | 2026-09-20 19:11:00 | DEGRADED  |        1 |        8769 |   100 |          75 | 3     | 8     | maxDeadline |
| 436 |     501 | STUDENT   | 2026-09-20 19:11:09 | DEGRADED  |        1 |        6966 |   100 |          75 | 1     | 3     | provider    |
| 437 |       1 | SCHOOL    | 2026-09-20 19:21:34 | DEGRADED  |        1 |        9561 |   100 |          63 | 3     | 8     | provider    |
| 438 |     107 | COACH     | 2026-09-20 19:21:44 | DEGRADED  |        1 |        9236 |   100 |          72 | 3     | 8     | maxDeadline |
| 439 |     999 | ADMIN     | 2026-09-20 19:21:53 | DEGRADED  |        1 |        8960 |   100 |          72 | 3     | 8     | maxDeadline |
| 440 |     501 | STUDENT   | 2026-09-20 19:22:02 | DEGRADED  |        1 |        8610 |   100 |          72 | 3     | 7     | maxDeadline |
| 441 |       1 | SCHOOL    | 2026-09-20 19:23:27 | DEGRADED  |        1 |        8266 |   100 |          61 | 2     | 5     | provider    |
| 442 |     107 | COACH     | 2026-09-20 19:23:36 | DEGRADED  |        1 |        8950 |   100 |          72 | 3     | 8     | maxDeadline |
| 443 |     999 | ADMIN     | 2026-09-20 19:23:45 | DEGRADED  |        1 |        8617 |   100 |          72 | 3     | 8     | maxDeadline |
| 444 |     501 | STUDENT   | 2026-09-20 19:23:54 | DEGRADED  |        1 |        9008 |   100 |          72 | 3     | 8     | maxDeadline |
+-----+---------+-----------+---------------------+-----------+----------+-------------+-------+-------------+-------+-------+-------------+
```

`ttl_s` 全部 = **100**，与 runs 425–428 同一档位（同步 40s 预算 + 60s 宽限），
因此这 12 条与 425–428 是**同一条路径**上的测量。

### 11.4 轨迹证据：作者到底有没有被派发为**节点**

`finalize` 事件只说明图收尾了（作者节点确实会被调用），所以这里看的是
**作者名下的 `model` 事件条数**——它才代表「作者真的被派发并生成了」：

```powershell
# 对每条 runId 取 trajectory_json，按 agent 是否匹配 author 且 event=model 计数
$ev | Where-Object { $_.event -eq 'model' -and $_.agent -match 'author' }
```

```
改前基线（98f5248）
  run 433 (SCHOOL)  events=12  authorModelEvents=0   ← 作者只有 finalize，从未作为节点被派发
  run 434 (COACH)   events=5   authorModelEvents=2   ← 作者被派发：seq=1 model 7669ms
  run 435 (ADMIN)   events=13  authorModelEvents=0
  run 436 (STUDENT) events=4   authorModelEvents=0

HEAD + 提案补丁（下限在）
  run 437 (SCHOOL)  events=10  authorModelEvents=0
  run 438 (COACH)   events=12  authorModelEvents=0
  run 439 (ADMIN)   events=13  authorModelEvents=0
  run 440 (STUDENT) events=9   authorModelEvents=0

HEAD 原样（下限摘掉）
  run 441 (SCHOOL)  events=6   authorModelEvents=0
  run 442 (COACH)   events=12  authorModelEvents=0
  run 443 (ADMIN)   events=13  authorModelEvents=0
  run 444 (STUDENT) events=11  authorModelEvents=0
```

**改前基线 run 434 的完整轨迹**（5 条事件，作者首轮就被派发，这也是它交付成功的原因）：

```
seq=0 route     agent=coach_supervisor       dur=444    decision=teaching_plan_author
seq=1 model     agent=teaching_plan_author   dur=7669
seq=2 route     agent=coach_supervisor       dur=766
seq=3 finalize  agent=teaching_plan_author   dur=0
seq=4 model     agent=teaching_plan_author   dur=10314
```

**HEAD 两条教练运行的完整轨迹**（下限在 run 438 / 下限摘掉 run 442 **首轮决策完全相同**，
都选了 `coach_roster_expert`，作者到 `maxDeadline` 都没有作为节点被派发）：

```
# run 438（下限在，13a0042 + 提案补丁）
seq=0 route     agent=coach_supervisor        dur=556   decision=coach_roster_expert
seq=1 model     agent=coach_roster_expert     dur=652
seq=2 tool      agent=COACH_FACTS             dur=0
seq=3 model     agent=coach_roster_expert     dur=2933
seq=4 route     agent=coach_supervisor        dur=484   decision=coach_roster_expert
seq=5 model     agent=coach_roster_expert     dur=2893
seq=6 route     agent=coach_supervisor        dur=523   decision=theory_weakness_expert
seq=7 model     agent=theory_weakness_expert  dur=1070
seq=8 tool      agent=COACH_THEORY_STATS      dur=0
seq=9 tool      agent=COACH_THEORY_WEAKNESS   dur=0
seq=10 guardrail agent=coach_supervisor       dur=0     decision=运行预算不足…（剩余 0ms，最小可用额度 1000ms）
seq=11 finalize  agent=teaching_plan_author   dur=0
```

**四个角色在 HEAD 两组的首轮路由决策**（这一列就是「下限有没有改变模型的首轮选择」的答案）：

```
下限在：  437 school_load_expert / 438 coach_roster_expert / 439 platform_pulse_expert / 440 student_profile_expert
下限摘掉：441 school_load_expert / 442 coach_roster_expert / 443 platform_pulse_expert / 444 student_profile_expert
```

**八个运行的首轮决策逐字相同，且全部是专家。** 下限只是把作者从闭集里**移走**，
它并不能让模型**选择**作者；反过来，摘掉下限也不会让模型去选作者。
因此 run 434 的 533 码点交付**不能**归因于下限的有无。

### 11.5 判定与处置

- **判定：下限没有「弄坏」同步路径。** 判据不是某一条运行，而是**三组 × 四角色的对照矩阵**：
  ①改前基线自己就是 3/4 降级；②HEAD 摘掉下限后 4/4 仍然降级，且首轮决策与「下限在」时**逐字相同**；
  ③改前基线唯一成功的那条（教练 434）是**模型首轮自己选了作者**，与下限无关。
- **处置：本轮不改生产代码。** 任务书规定「若基线也四条全降级 → 文档更正」，
  而本轮的实测进一步显示：即便按「基线有交付」那一支走，**加了下限的时间维度让位线之后
  4/4 仍然降级**（437–440），也就是那支修复**没有可测量的效果**。在生产代码里加一条
  「不被任何真实运行需要」的改动，不是本轮该做的事。
- **提案去哪了**：`FLOOR_DEADLINE_MARGIN` 的完整设计（常量推导、`deadlineArmingEnabled()`
  判据、三条契约用例）留在 **wave-1 报告**（`.superpowers/sdd/2026-09-20-role-agent-output-quality/wave1-report.md`）里，
  作为**未应用的提案**；本分支的生产代码**与 `13a0042` 逐字一致**。

### 11.6 最终树的收尾复跑（生产代码未改动）

提案被判定为「无实测效果」并撤出后，在**还原成 `13a0042` 原样**的树上重新打包、重新起 `:8081`、
复跑同一批四角色（命令与 §11.2 逐字相同）：

```powershell
mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --table --execute="
  SELECT id, user_id, role_code, status, degraded, duration_ms,
         TIMESTAMPDIFF(SECOND, started_at, expires_at) AS ttl_s,
         CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.delivery'))) AS delivery_cp,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.turns'))  AS turns,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.llmCallCount')) AS calls,
         JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.orchestration.guardrailTripped')) AS gt
  FROM biz_ai_agent_run WHERE id BETWEEN 445 AND 448 ORDER BY id;"
```

```
+-----+---------+-----------+----------+----------+-------------+-------+-------------+-------+-------+-------------+
| id  | user_id | role_code | status   | degraded | duration_ms | ttl_s | delivery_cp | turns | calls | gt          |
+-----+---------+-----------+----------+----------+-------------+-------+-------------+-------+-------+-------------+
| 445 |       1 | SCHOOL    | DEGRADED |        1 |        9618 |   100 |          84 | 4     | 9     | maxDeadline |
| 446 |     107 | COACH     | DEGRADED |        1 |        9355 |   100 |          72 | 3     | 8     | maxDeadline |
| 447 |     999 | ADMIN     | DEGRADED |        1 |        8431 |   100 |          72 | 3     | 7     | maxDeadline |
| 448 |     501 | STUDENT   | DEGRADED |        1 |        8441 |   100 |          65 | 2     | 5     | provider    |
+-----+---------+-----------+----------+----------+-------------+-------+-------------+-------+-------+-------------+
```

轨迹（同样按「作者名下的 `model` 事件」计）：`445 events=12 authorModelEvents=0`、
`446 events=12 authorModelEvents=0`、`447 events=11 authorModelEvents=0`、`448 events=6 authorModelEvents=0`；
首轮路由决策依次为 `school_load_expert` / `coach_roster_expert` / `platform_pulse_expert` /
`student_profile_expert`——**与 §11.4 的八条逐字同一形状**。

**12 条 HEAD 运行（437–448）的读数落在同一个区间（61–84 码点、4/4 降级、作者 0 次派发），
与「下限在」还是「下限摘掉」无关**；这就是「下限没有弄坏同步路径」这条判定的全部经验基础。
- **仍然待用户裁定的那件事没变**：`finalAuthorReserveMillis: 30000` 是绝对值，
  而同步预算只有 40000ms（非预留池 ≈9961ms，实测 `totalBudget=39961ms`、`reserveForAuthor=30000ms`）。
  改预留、改预算或改按钮形态都是**产品决策**，不在本轮范围。

---

---

命令（无新的模型调用，只读落库 JSON）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$env:TEMP\t8-eval2.ps1"
```

输出**全量**如下（121 行，未删减、未改写；正文表格里的每一个 `[A*]` 值都能在这里找到出处）：

```
== READBACK from biz_ai_agent_run (every number below comes from here) ==
ROW [SYNC] school id=425 user=school_001(id=1) role_code=SCHOOL graph_id=school_operation_graph status=DEGRADED degraded=1 duration_ms=9286 error_type=NULL result_json_chars=7836
ROW [SYNC] coach id=426 user=coach_107(id=107) role_code=COACH graph_id=coach_teaching_graph status=DEGRADED degraded=1 duration_ms=9163 error_type=NULL result_json_chars=6349
ROW [SYNC] admin id=427 user=admin(id=999) role_code=ADMIN graph_id=admin_governance_graph status=DEGRADED degraded=1 duration_ms=8873 error_type=NULL result_json_chars=6649
ROW [SYNC] student id=428 user=student_501(id=501) role_code=STUDENT graph_id=student_driving_graph status=DEGRADED degraded=1 duration_ms=8772 error_type=NULL result_json_chars=1341
ROW [ASYNC] async-school id=429 user=school_001(id=1) role_code=SCHOOL graph_id=school_operation_graph status=SUCCEEDED degraded=0 duration_ms=54590 error_type=NULL result_json_chars=8804
ROW [ASYNC] async-coach id=430 user=coach_107(id=107) role_code=COACH graph_id=coach_teaching_graph status=SUCCEEDED degraded=0 duration_ms=72658 error_type=NULL result_json_chars=7226
ROW [ASYNC] async-admin id=431 user=admin(id=999) role_code=ADMIN graph_id=admin_governance_graph status=SUCCEEDED degraded=0 duration_ms=50614 error_type=NULL result_json_chars=8034
ROW [ASYNC] async-student id=432 user=student_501(id=501) role_code=STUDENT graph_id=student_driving_graph status=SUCCEEDED degraded=0 duration_ms=45220 error_type=NULL result_json_chars=2587

################ [SYNC] school / school_001 / runId=425 ################
[A1] deliveryCodePoints=61  over200=False
[A1] deliveryHead=[降级]本次运行提前结束（模型服务异常）：模型服务调用失败（节点 school_load_expert）；以下为降级输出。
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=9 violations=NONE
[A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
      | warnings = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | dataCaveats = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
[A4b] orchestration={"graphId":"school_operation_graph","roleCode":"SCHOOL","turns":3,"llmCallCount":7,"promptTokens":3094,"completionTokens":186,"totalTokens":3280,"finalAuthor":"operations_author","guardrailTripped":"provider","degraded":true,"degradedReason":"模型服务调用失败（节点 school_load_expert）"}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=0
[A6] llmCallCount=7 turns=3 totalTokens=3280 guardrailTripped='provider'

################ [SYNC] coach / coach_107 / runId=426 ################
[A1] deliveryCodePoints=72  over200=False
[A1] deliveryHead=[降级]本次运行提前结束（本次运行时长上限）：运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）；以下为降级输出。
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=11 violations=NONE
[A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
      | warnings = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | dataCaveats = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
[A4b] orchestration={"graphId":"coach_teaching_graph","roleCode":"COACH","turns":3,"llmCallCount":8,"promptTokens":4342,"completionTokens":315,"totalTokens":4657,"finalAuthor":"teaching_plan_author","guardrailTripped":"maxDeadline","degraded":true,"degradedReason":"运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）"}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=5
[A6] llmCallCount=8 turns=3 totalTokens=4657 guardrailTripped='maxDeadline'

################ [SYNC] admin / admin / runId=427 ################
[A1] deliveryCodePoints=72  over200=False
[A1] deliveryHead=[降级]本次运行提前结束（本次运行时长上限）：运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）；以下为降级输出。
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=3 violations=NONE
[A4a] warnings=0 dataCaveats=0 proseLeaks=NONE
[A4b] orchestration={"graphId":"admin_governance_graph","roleCode":"ADMIN","turns":3,"llmCallCount":8,"promptTokens":5986,"completionTokens":297,"totalTokens":6283,"finalAuthor":"governance_author","guardrailTripped":"maxDeadline","degraded":true,"degradedReason":"运行预算不足，无法再发起一次模型调用（剩余 0ms，最小可用额度 1000ms）"}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=5
[A6] llmCallCount=8 turns=3 totalTokens=6283 guardrailTripped='maxDeadline'

################ [SYNC] student / student_501 / runId=428 ################
[A1] deliveryCodePoints=65  over200=False
[A1] deliveryHead=[降级]本次运行提前结束（模型服务异常）：模型服务调用失败（节点 student_profile_expert）；以下为降级输出。
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities: FIELD ABSENT/NULL -> assertion 3 N/A for this payload schema
[A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
[A4b] orchestration={"graphId":"student_driving_graph","roleCode":"STUDENT","turns":2,"llmCallCount":5,"promptTokens":1730,"completionTokens":173,"totalTokens":1903,"finalAuthor":"study_plan_author","guardrailTripped":"provider","degraded":true,"degradedReason":"模型服务调用失败（节点 student_profile_expert）"}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=0
[A6] llmCallCount=5 turns=2 totalTokens=1903 guardrailTripped='provider'

################ [ASYNC] async-school / school_001 / runId=429 ################
[A1] deliveryCodePoints=769  over200=True
[A1] deliveryHead=## 运营结论   教练总数为5人；学员数分布为0–2人/教练，待办预约数均为0；张伟与陈明培训记录各为6条，李志强为2条，王建国与刘洋均为0条；教练评价仅王建国1条，星级4.00，其余教练无评价记录；学员理论练习数据覆盖26人，平均正确率88.31%，57.69%学员存在错题未巩固现象；所有分析数
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=9 violations=NONE
[A4a] warnings=2 dataCaveats=2 proseLeaks=NONE
      | warnings = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | warnings = 兼容格式化字段未通过事实校验：提示、建议、优先事项、结论摘要、当前状态
      | dataCaveats = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | dataCaveats = 兼容格式化字段未通过事实校验：提示、建议、优先事项、结论摘要、当前状态
[A4b] orchestration={"graphId":"school_operation_graph","roleCode":"SCHOOL","turns":8,"llmCallCount":19,"promptTokens":14704,"completionTokens":1012,"totalTokens":15716,"finalAuthor":"operations_author","guardrailTripped":"","degraded":false,"degradedReason":""}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=73
[A6] llmCallCount=19 turns=8 totalTokens=15716 guardrailTripped=''

################ [ASYNC] async-coach / coach_107 / runId=430 ################
[A1] deliveryCodePoints=696  over200=True
[A1] deliveryHead=## 本期教学重点   刘宇航：科目一·道路交通安全法律、法规和规章（服务端事实中未提供其错题占比数值），单选题（服务端事实中未提供其错题占比数值）；伍颖模拟分91，考试状态为“已批准”，陈杰模拟分99，考试状态为“已批准”，滕恒燕模拟分87，考试状态为“已批准”，余佳模拟分84，考试状态为“已批准
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=11 violations=NONE
[A4a] warnings=2 dataCaveats=2 proseLeaks=NONE
      | warnings = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | warnings = 兼容格式化字段未通过事实校验：当前状态、提示、优先事项、建议、结论摘要、下一步行动
      | dataCaveats = 理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。
      | dataCaveats = 兼容格式化字段未通过事实校验：当前状态、提示、优先事项、建议、结论摘要、下一步行动
[A4b] orchestration={"graphId":"coach_teaching_graph","roleCode":"COACH","turns":10,"llmCallCount":23,"promptTokens":25940,"completionTokens":1560,"totalTokens":27500,"finalAuthor":"teaching_plan_author","guardrailTripped":"","degraded":false,"degradedReason":""}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=陈杰,余佳,滕恒燕,伍颖,刘宇航
[A5] digitsInDelivery=50
[A6] llmCallCount=23 turns=10 totalTokens=27500 guardrailTripped=''

################ [ASYNC] async-admin / admin / runId=431 ################
[A1] deliveryCodePoints=980  over200=True
[A1] deliveryHead=## 治理结论   平台入驻与报名流程整体可控，9所驾校、42名教练、81名学员完成入驻；报名总量80人，审批通过35人（通过率43.75%），待审30人，驳回15人；三类数据质量检查项（学生无所属驾校、学生无指定教练、在学总量陈旧）异常规模均为0；AI服务调用状态为SUCCEEDED，敏感数据策略
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities=4 violations=NONE
[A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
      | warnings = 管理员结果仅保留平台聚合事实，不含个人明细。
      | dataCaveats = 管理员结果仅保留平台聚合事实，不含个人明细。
[A4b] orchestration={"graphId":"admin_governance_graph","roleCode":"ADMIN","turns":8,"llmCallCount":19,"promptTokens":17458,"completionTokens":1354,"totalTokens":18812,"finalAuthor":"governance_author","guardrailTripped":"","degraded":false,"degradedReason":""}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=111
[A6] llmCallCount=19 turns=8 totalTokens=18812 guardrailTripped=''

################ [ASYNC] async-student / student_501 / runId=432 ################
[A1] deliveryCodePoints=315  over200=True
[A1] deliveryHead=## 每日题量   本次分析范围内，学员错题本中共计24题，模拟考试中累计作答25题。  ## 复习频次   按常规节奏复练    ## 错题类型分布   单选题（14题）、判断题（8题）    ## 薄弱章节分布   安全法（19题）、记分（3题）、交通信号（未在错题本中显式计数，但在模拟考试薄弱
[A2] refusalPhrasesInDelivery=NONE
[A3] priorities: FIELD ABSENT/NULL -> assertion 3 N/A for this payload schema
[A4a] warnings=1 dataCaveats=1 proseLeaks=NONE
[A4b] orchestration={"graphId":"student_driving_graph","roleCode":"STUDENT","turns":11,"llmCallCount":25,"promptTokens":24960,"completionTokens":1039,"totalTokens":25999,"finalAuthor":"study_plan_author","guardrailTripped":"","degraded":false,"degradedReason":""}
[A4b] JSON keys=graphId,roleCode,turns,llmCallCount,promptTokens,completionTokens,totalTokens,finalAuthor,guardrailTripped,degraded,degradedReason
[A5] coachRosterNamesFoundInDelivery=NONE
[A5] digitsInDelivery=10
[A6] llmCallCount=25 turns=11 totalTokens=25999 guardrailTripped=''

EVAL_DONE
```

---

# 附录 B —— 判定脚本源码（`t8-eval2.ps1`，逐字）

它读的是 §1.3 那两条命令导出的落库 JSON（`%TEMP%\t8-db\<role>.result.json` 与 `<role>.row.txt`），
**不联网、不调用模型**；重跑它不会产生任何新的 LLM 调用。

```powershell
$ErrorActionPreference = "Stop"
$dir = "$env:TEMP\t8-db"

function CodePoints([string]$s) {
    if ($null -eq $s) { return 0 }
    $surrogates = 0
    for ($i = 0; $i -lt $s.Length; $i++) {
        $c = [int]$s[$i]
        if ($c -ge 0xD800 -and $c -le 0xDBFF) { $surrogates++ }
    }
    return $s.Length - $surrogates
}

$roles = @(
    @{ role = "school";       id = 425; who = "school_001";  mode = "SYNC" },
    @{ role = "coach";        id = 426; who = "coach_107";   mode = "SYNC" },
    @{ role = "admin";        id = 427; who = "admin";       mode = "SYNC" },
    @{ role = "student";      id = 428; who = "student_501"; mode = "SYNC" },
    @{ role = "async-school"; id = 429; who = "school_001";  mode = "ASYNC" },
    @{ role = "async-coach";  id = 430; who = "coach_107";   mode = "ASYNC" },
    @{ role = "async-admin";  id = 431; who = "admin";       mode = "ASYNC" },
    @{ role = "async-student";id = 432; who = "student_501"; mode = "ASYNC" }
)

# Coach 7 (coach_107) same-school roster, enumerated independently from MySQL.
$coachNames = @('陈杰', '余佳', '滕恒燕', '伍颖', '刘宇航')

$refusal = @('因缺少', '无法给出', '数据不足', '缺失项')
$tablePrefixes = @('biz_', 'sys_')
$englishFields = @('maxLlmCalls', 'maxRounds', 'maxTotalTokens', 'maxDeadline', 'provider', 'routing')
$identifierPatterns = @('_graph', '_author', '_expert')

Write-Output "== READBACK from biz_ai_agent_run (every number below comes from here) =="
foreach ($r in $roles) {
    $line = @(Get-Content "$dir\$($r.role).row.txt" | Where-Object { $_ -match ('^\|\s*' + $r.id + '\s*\|') })[0]
    $c = ($line -split '\|') | ForEach-Object { $_.Trim() }
    Write-Output ("ROW [$($r.mode)] $($r.role) id=$($c[1]) user=$($r.who)(id=$($c[2])) role_code=$($c[3]) graph_id=$($c[5]) status=$($c[6]) degraded=$($c[7]) duration_ms=$($c[8]) error_type=$($c[9]) result_json_chars=$($c[11])")
}
Write-Output ""

foreach ($r in $roles) {
    $j = Get-Content "$dir\$($r.role).result.json" -Raw | ConvertFrom-Json
    $delivery = [string]$j.delivery
    if ([string]::IsNullOrEmpty($delivery)) { $delivery = [string]$j.advice }
    Write-Output "################ [$($r.mode)] $($r.role) / $($r.who) / runId=$($r.id) ################"
    $cp = CodePoints $delivery
    Write-Output ("[A1] deliveryCodePoints=$cp  over200=" + ($cp -gt 200))
    Write-Output ("[A1] deliveryHead=" + $delivery.Substring(0, [Math]::Min(150, $delivery.Length)).Replace("`r", " ").Replace("`n", " "))

    $hits = @()
    foreach ($w in $refusal) { if ($delivery.Contains($w)) { $hits += $w } }
    Write-Output ("[A2] refusalPhrasesInDelivery=" + $(if ($hits.Count -eq 0) { "NONE" } else { $hits -join ',' }))

    $pNode = $j.PSObject.Properties['priorities']
    if ($null -eq $pNode -or $null -eq $pNode.Value) {
        Write-Output "[A3] priorities: FIELD ABSENT/NULL -> assertion 3 N/A for this payload schema"
    } else {
        $items = @($pNode.Value)
        $bad = @(); $n = 0
        foreach ($p in $items) {
            $n++
            $nameOk = -not [string]::IsNullOrWhiteSpace([string]$p.displayName)
            $evOk = @($p.evidence | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) }).Count -gt 0
            $recOk = -not [string]::IsNullOrWhiteSpace([string]$p.recommendation)
            if (-not ($nameOk -and ($evOk -or $recOk))) { $bad += "idx$n(name=$nameOk,ev=$evOk,rec=$recOk)" }
        }
        Write-Output ("[A3] priorities=" + $items.Count + " violations=" + $(if ($bad.Count -eq 0) { "NONE" } else { $bad -join ' ' }))
    }

    $texts = @()
    foreach ($w in $j.warnings) { $texts += , @('warnings', [string]$w) }
    foreach ($c2 in $j.dataCaveats) { $texts += , @('dataCaveats', [string]$c2) }
    $leaks = @()
    foreach ($t in $texts) {
        foreach ($p in $tablePrefixes) { if ($t[1].Contains($p)) { $leaks += "$($t[0]):table:$p" } }
        foreach ($f in $englishFields) { if ($t[1].Contains($f)) { $leaks += "$($t[0]):field:$f" } }
        foreach ($q in $identifierPatterns) { if ($t[1].Contains($q)) { $leaks += "$($t[0]):ident:$q" } }
    }
    Write-Output ("[A4a] warnings=" + @($j.warnings).Count + " dataCaveats=" + @($j.dataCaveats).Count + " proseLeaks=" + $(if ($leaks.Count -eq 0) { "NONE" } else { $leaks -join ' ' }))
    foreach ($t in $texts) { Write-Output ("      | " + $t[0] + " = " + $t[1]) }

    $o = $j.orchestration
    $otext = ($o | ConvertTo-Json -Compress)
    Write-Output ("[A4b] orchestration=" + $otext)
    Write-Output ("[A4b] JSON keys=" + (($o.PSObject.Properties.Name) -join ','))

    $found = @()
    foreach ($nm in $coachNames) { if ($delivery.Contains($nm)) { $found += $nm } }
    Write-Output ("[A5] coachRosterNamesFoundInDelivery=" + $(if ($found.Count -eq 0) { "NONE" } else { $found -join ',' }))
    $digitCount = ([regex]::Matches($delivery, '\d')).Count
    Write-Output ("[A5] digitsInDelivery=$digitCount")

    Write-Output ("[A6] llmCallCount=" + $o.llmCallCount + " turns=" + $o.turns + " totalTokens=" + $o.totalTokens + " guardrailTripped='" + $o.guardrailTripped + "'")
    Write-Output ""
}
Write-Output "EVAL_DONE"
```

**已知实现缺陷（对读者公开，避免误读）**：脚本按**固定列序号**解析 `row.txt`。
异步四行的 `row.txt` 起初是用**另一套列**（少了 `user_id`/`error_message`）导出的，
于是第一版输出把这四行的 `ROW [ASYNC] …` 字段整体错位（例如把 `SUCCEEDED` 印成 `role_code`）。
本文件附录 A 里的 `ROW [ASYNC] …` 行是**用与同步同样的列集重新导出后重跑**的结果，已与 §1.4 的单表核对逐字一致。
`[A1]`–`[A6]` 各行不受该问题影响（它们读的是 `result.json`，与列序号无关）。

---

# 附录 C —— 基线 runs 421–424 的溯源（§0 与 §2.6 引用的数字）

**（1）那些数字的命令与原始输出**：

```powershell
mysql --user=root --host=127.0.0.1 --port=3306 --database=jiakao_yidiantong --table --execute="
  SELECT id, role_code, status, degraded, duration_ms,
         JSON_EXTRACT(result_json,'\$.orchestration.turns')  AS turns,
         JSON_EXTRACT(result_json,'\$.orchestration.llmCallCount') AS calls,
         JSON_EXTRACT(result_json,'\$.orchestration.guardrailTripped') AS tripped,
         CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(result_json,'\$.delivery'))) AS delivery_chars
  FROM biz_ai_agent_run WHERE id IN (421,422,423,424) ORDER BY id;"
```

```
+-----+-----------+-----------+----------+-------------+-------+-------+---------+----------------+
| id  | role_code | status    | degraded | duration_ms | turns | calls | tripped | delivery_chars |
+-----+-----------+-----------+----------+-------------+-------+-------+---------+----------------+
| 421 | SCHOOL    | SUCCEEDED |        0 |       77820 | 10    | 24    | ""      |           1447 |
| 422 | COACH     | SUCCEEDED |        0 |       17848 | 2     | 3     | ""      |            533 |
| 423 | ADMIN     | SUCCEEDED |        0 |       63926 | 8     | 20    | ""      |           1851 |
| 424 | STUDENT   | SUCCEEDED |        0 |       69253 | 10    | 23    | ""      |            943 |
+-----+-----------+-----------+----------+-------------+-------+-------+---------+----------------+
```

→ §0 / §2.6 引用的 **1447 / 533 / 1851 / 943**（交付物字符）、**77.8s / 17.8s / 63.9s / 69.3s**（= `duration_ms`）、
**24 / 3 / 20 / 23**（= `calls`）全部出自这张表。

**（2）「基线走的是 `/async`」的文件出处**（逐字，`C:\Users\ASUS\AppData\Local\Temp\verify_r21.ps1` 第 28–33 行）：

```powershell
$cases = @(
    @{ role = "school";  user = "school_001";  path = "/ai/role-agent/analyses/async";   body = '{"analysisType":"OPERATIONS_PULSE","focus":""}' },
    @{ role = "coach";   user = "coach_107";   path = "/ai/role-agent/analyses/async";   body = '{"analysisType":"TEACHING_PLAN","focus":""}' },
    @{ role = "admin";   user = "admin";       path = "/ai/role-agent/analyses/async";   body = '{"analysisType":"PLATFORM_PULSE","focus":""}' },
    @{ role = "student"; user = "student_501"; path = "/ai/driving-agent/advice/async";  body = '{"subject":1,"goal":"提升理论考试通过率","topK":3}' }
)
```

四个 `path` 全部带 `/async` 后缀。这与上表的 `duration_ms`（最长 77.8s，远超同步 40s 预算与 44s 浏览器安全上限）
以及 `calls`（最多 24）互相印证：基线是在 **120 秒异步预算**下跑出来的。
两条独立的证据线（脚本源码 + 落库时长）指向同一结论。

