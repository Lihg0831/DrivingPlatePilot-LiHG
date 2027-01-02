# MySQL 容灾备份与季度恢复演练操作手册（OPT-05）

- **适用范围**：`jiakao_yidiantong` 生产与预发 MySQL 8.0 实例
- **关联脚本**：`scripts/ops/mysql-backup.sh`、`scripts/ops/mysql-restore-drill.sh`

---

## 1. 容灾目标（RPO / RTO）

| 指标 | 目标值 | 保障机制 |
| --- | --- | --- |
| **RPO（恢复点目标）** | 每日全量逻辑备份 `<= 24 小时`；开启 MySQL binlog 归档时 `<= 5 分钟` | 每日凌晨 03:00 执行 `mysql-backup.sh`；重要变更窗口前手动加备一次 |
| **RTO（恢复时间目标）** | `<= 30 分钟`（单库重建 + 解密导入 + Flyway 校验 + 应用重启） | 预置隔离恢复演练脚本 `mysql-restore-drill.sh`，定期验证链路耗时 |

---

## 2. 加密与密钥保管规范

1. **加密算法**：`openssl enc -aes-256-cbc -pbkdf2 -salt`，备份文件落盘前即完成加密，同时生成 `.sha256` 完整性摘要。
2. **口令注入**：通过受控密钥库或环境变量 `BACKUP_ENCRYPTION_KEY` 注入，**严禁将加密口令、数据库密码写入命令行参数、Git 仓库或日志输出**。
3. **备份保留策略**：
   - **每日备份（`daily/`）**：保留近 **14 天**；
   - **每月备份（`monthly/`）**：每月 1 号（或指定 `--monthly`）归档，保留近 **6 个月（180 天）**；
   - 配置 `S3_BUCKET`（可选 `S3_ENDPOINT`）后，自动同步上传加密归档与 `.sha256` 至对象存储异地容灾桶。

---

## 3. 日常定时备份配置（ECS Cron 示例）

```cron
# 每日 03:00 执行加密备份并同步上传至 S3/MinIO（密钥从受控 root-only 文件加载）
0 3 * * * root set -a && . /etc/ydt/backup.env && set +a && /opt/ydt/scripts/ops/mysql-backup.sh >> /var/log/ydt-mysql-backup.log 2>&1
```

`/etc/ydt/backup.env` 权限须设为 `chmod 600`，严禁进入容器镜像或代码仓库。

---

## 4. 季度容灾恢复演练 SOP

每季度至少执行一次完整恢复演练（严禁直接在生产库上覆盖演练）：

1. **选取最近一次加密备份**（如 `jiakao_yidiantong-20270102-030000.sql.gz.enc` 及同目录 `.sha256`）；
2. **在隔离实例或独立临时库执行演练脚本**：
   ```bash
   export MYSQL_HOST=127.0.0.1 MYSQL_PORT=3306 MYSQL_USER=root
   read -s -p "MYSQL_PASSWORD: " MYSQL_PASSWORD; echo; export MYSQL_PASSWORD
   read -s -p "BACKUP_ENCRYPTION_KEY: " BACKUP_ENCRYPTION_KEY; echo; export BACKUP_ENCRYPTION_KEY

   ./scripts/ops/mysql-restore-drill.sh /var/backups/mysql/daily/jiakao_yidiantong-20270102-030000.sql.gz.enc
   ```
3. **核对输出报告**：
   - SHA-256 校验通过；
   - 核心业务表（`sys_user`、`biz_question`、`biz_tuition_order`、`biz_school_ledger`、`sys_audit_log` 等）行数非零且与巡检基线一致；
   - `flyway_schema_history` 中 `failed = 0`，最新 `version` 与线上版本一致。
4. **演练归档**：记录演练日期、耗时（确认 `<= RTO 30min`）与脚本输出摘要至运维台账；演练结束后脚本自动 `DROP DATABASE` 释放隔离库。

---

## 5. 紧急生产恢复与回滚步骤

1. **停止写入流量**：通过 Nginx 维护页或停止 `backend` 容器暂停业务写入。
2. **先行留存故障现场快照**（若实例仍可读）并先用 `mysql-restore-drill.sh --keep-db` 导入到新库 `ydt_recovery_<ts>` 验证完整无误。
3. **切库 / 恢复并启动校验**：
   - 修改数据库连接指向已验证的新库（或重命名切换），启动 `backend`；
   - 核验 `/api/actuator/health` 为 `UP`、Flyway 零漂移、关键只读页面与对账接口正常后恢复网关流量。
