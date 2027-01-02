# Flyway 数据库迁移历史核查与应急回滚登记（OPT-06）

- **核查日期**：2027-01-02
- **当前迁移基线**：`V20260101` ~ `V20261239`（共 30 份 `V*.sql`，28 份配对 `R*.sql`）
- **不可破坏原则**：严禁修改、重命名或向已发布历史版本区间追插 `V*.sql`/`R*.sql`，保证 Flyway `flyway_schema_history` checksum 与历史发布基线 100% 一致。

---

## 一、历史缺失配对 `R*.sql` 迁移核查清单

经全量扫描 `database/migrations/V*.sql`，除近期规范阶段（`V20260728` 起）全部严格配对 `R*.sql` 外，共有 **2 份历史早期迁移**无配对 `R*.sql`：

| 迁移文件名 | 引入阶段 / 用途 | 缺失 `R*.sql` 原因 | 处置结论 |
| --- | --- | --- | --- |
| `V20260101__baseline_schema.sql` | 全库基线初始化建表（`sys_user` / `sys_school` / `sys_coach` / `sys_student` / `biz_question` 等初始表结构） | 属于全库起点基线脚本，不设破坏性全库 `DROP TABLE` 自动回滚脚本 | **按基线保留**；灾备重置使用空库重建或 `scripts/ops/mysql-restore-drill.sh` |
| `V20260915__review_content.sql` | 为 `biz_review` 追加 `content varchar(500) NULL COMMENT '文字评价' AFTER coach_stars` | 属于 Flyway 配对规范全面固化前的早期单列加性变更 | **不追改历史版本序列**；在下方登记人工应急回滚 SQL |

> 说明：自 `V20261207` 起的全部 `V202612*.sql` 均通过 CI `migration-hygiene` 自动化校验，100% 配对 `R202612*.sql`，且经 MySQL 8.0.46 隔离库正反向演练零漂移。

---

## 二、人工应急回滚 SQL（仅极端回退场景人工评估后执行）

### 1. `V20260915__review_content.sql` 应急逆操作

```sql
-- 警告：执行前请先备份 biz_review 表，该操作将丢弃所有学员文字评价内容！
-- 1. 备份文字评价（可选）
CREATE TABLE IF NOT EXISTS `biz_review_content_bak_manual` AS
SELECT `id`, `student_user_id`, `content`, NOW() AS `backed_up_at`
FROM `biz_review`
WHERE `content` IS NOT NULL;

-- 2. 回滚列
ALTER TABLE `biz_review`
  DROP COLUMN `content`;
```

### 2. `V20260101__baseline_schema.sql` 应急重建指引

- `V20260101` 为建库起点，不存在业务保留意义的单表回滚。若需回滚至建库前状态，请在确认业务备份完成的前提下由 DBA 对隔离库执行 `DROP DATABASE` / 重建空库。

---

## 三、CI 门禁持续约束

- `.github/workflows/ci.yml` 中的 `migration-hygiene` 持续强制检查所有 `V202612*.sql` 必须存在配对 `R202612*.sql`。
- `mysql-flyway-it` 每次 PR 自动在 `mysql:8.0` Service Container 上执行全量 `V*.sql` 正向建表，并对 `R20261239..R20261236` 执行回滚后再升版及 `information_schema` 零漂移校验。
