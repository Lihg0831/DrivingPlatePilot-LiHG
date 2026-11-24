# 凭据扫描记录（T0-4）

| 项 | 内容 |
|---|---|
| 日期 | 2026-11-24 |
| 范围 | 当前工作区（排除 `node_modules/`、`target/`、`dist/`、`.git/`）、两个提交的配置文件、Git 历史中的 `application.yml` |
| 输出原则 | 只记录文件名、命中形状、数量与判定；**不记录任何匹配值** |

## 1. 当前配置

`springboot/src/main/resources/application.yml` 的全部敏感键均为占位符：

- `SPRING_DATASOURCE_PASSWORD`
- `REDIS_PASSWORD`
- `DASHSCOPE_API_KEY`
- `JWT_SECRET`
- `MILVUS_PASSWORD`
- `YDT_INTEGRATION_AMAP_SECRET`

`.env` 不存在；`deploy/.env.deploy` 不存在；只有 `.env.example` / `deploy/.env.deploy.example` / `vue/.env.example`，其值均为示例文本或空。

## 2. Git 历史

- 提交：`c85dd57`、`190505f`（以及本轮文档提交）。
- `git log -p --all -- springboot/src/main/resources/application.yml` 只出现 `${DASHSCOPE_API_KEY:}` 等占位符。
- 未发现 `sk-` + 长字母数字的真实 Key。
- 未发现以明文写入的数据库口令或 JWT 密钥。

## 3. 已知误报（已排除）

| 位置 | 形状 | 判定 |
|---|---|---|
| `docs/test-inventory.md` | `task-10-fix…` 文件名 | 文件名误命中 `sk-`，不是密钥 |
| `springboot/src/test/.../RoleAgentFactContractTest.java` | `sk-` 开头的测试假值 | 测试固定值，不是密钥 |
| `docs/handoff/.../transcript.json` | `password` + 中文说明 | 说明性文字，不是密钥 |

## 4. 结论

- 当前仓库与可见 Git 历史**没有可确认的有效凭据**。
- 四角色报告所称“历史版本 application.yml 内联真实 Key”在当前两个提交中**无法复现**；报告原始版本/运行环境不在仓库内，结论为“无法取证”。
- 未执行轮换：缺少“曾泄露”的证据，也缺少凭据控制台访问；是否保守轮换由负责人在基线报告中确认。
- 未清理 Git 历史：需要团队批准。
