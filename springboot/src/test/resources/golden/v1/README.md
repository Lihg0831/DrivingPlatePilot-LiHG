# Golden Dataset v1 (`golden/v1`)

## 1. 版本冻结策略（Immutability Policy）

- **版本**: `v1`（随 `SPEC-03` 阶段 3 冻结）。
- **不可变规则**: 已发布的 `v1` 用例（`cases.jsonl`、`expectations.jsonl`、`seed.sql`）严禁就地修改预期以迁就实现退化；若需新增或调整口径，必须升级为 `v2/` 并保留 `v1/` 作为历史回归基准（NFR-03-04）。
- **定位**: 阶段 3 基线报告、阶段 4（L2 极速编排）与阶段 5（Spring Boot / Spring AI 依赖升级 POC）共用本数据集作为 A/B 对比基准。

## 2. 数据规模与覆盖矩阵

- **总用例数**: **104 条**（四角色各 **26 条**，满足 `>= 100` 且每角色 `>= 20`）。
- **四角色覆盖**: `STUDENT`（26）、`COACH`（26）、`SCHOOL`（26）、`ADMIN`（26）。
- **六类场景全覆盖**（每角色均包含以下全部 6 类）：
  1. `normal`：标准窗口（30/90/365 天）与多分析类型 / 科目一与科目四；
  2. `empty`：零数据范围（验证 `NO_DATA` / 空态准确且不编造数字）；
  3. `boundary`：窗口边界（`1` 天、`7` 天、`365` 天、越界值如 `0`/`366`）与数据量边界（~50 行、`>100` 行截断上限）；
  4. `alert`：超过 90 天滞留报名、低模拟分、高失败率/降级率、低评分告警；
  5. `degraded`：部分事实工具失败、RAG 不可用、护栏上限触发等显式降级场景；
  6. `unauthorized`：跨角色越权、跨租户越权、停用账号、客户端注入人员/组织范围或工具/重试字段。

## 3. 合成 ID 范围与无真实 PII 保证

- 所有数据均为 100% 合成数据，不包含任何真实姓名、手机号（`1[3-9]\d{9}`）、身份证号、邮箱、API Key（`sk-`）或 JWT（`eyJ`）。
- 合成数据库名：`jiakao_golden_eval`（严禁指向生产/开发库 `jiakao_yidiantong`）。
- 合成主键区间：
  - 驾校 `sys_school.id`：`901`–`905`
  - 教练 `sys_coach.id`：`911`–`916`
  - 用户 `sys_user.id`：`9101`–`9605`
  - 题库 `biz_question.id`：`90001`–`90110`
  - 运行/报名/预约/评价记录：`90001`–`90299`

## 4. 执行命令

### 常态化离线契约检查（随 `mvn test` 自动运行）

```powershell
mvn -B test -Dtest=GoldenSetContractTest
```

### 黄金集评测与 448m 资源基线采集

```powershell
# 确定性夹具模式（默认离线，真实模型状态显式记为"未执行"）
$env:RUN_GOLDEN_EVAL="true"
mvn -B -Pgolden-eval -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.concurrency=1 test
mvn -B -Pgolden-eval -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.concurrency=4 test

# 真实模型 + 隔离评测库模式（需显式提供真实凭据与独立评测库）
$env:RUN_GOLDEN_EVAL="true"
$env:GOLDEN_EVAL_JDBC_URL="jdbc:mysql://127.0.0.1:3306/jiakao_golden_eval?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
mvn -B -Pgolden-eval -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=live -Dgolden.concurrency=1 test
```
