# 四角色 Agent 模型配置主密钥轮换与应急回滚运维手册

- **适用范围**：阶段 1（`SPEC-01` §17.1 / §19 / `AC-01-12`）四角色 Agent 模型动态配置模块（`sys_agent_model_config`）
- **加密机制**：AES-256-GCM（12 字节随机 IV + AAD `scope|revision|keyVersion`）+ HMAC-SHA256 指纹
- **建议轮换周期**：90 天（或怀疑主密钥泄露时立即执行；**不在管理页面提供“一键换钥”**，必须通过本手册离线/受控滚动执行）

---

## 1. 核心环境变量说明

| 环境变量 | Spring 属性路径 | 默认值 | 说明 |
|---|---|---|---|
| `AI_AGENT_MODEL_CONFIG_ENABLED` | `ai.agent.model.config-enabled` | `false` | **总开关与一键回滚开关**。按启动配置读取，关闭并重启后四角色立即回退环境配置（`ai.agent.model.*`），数据库历史修订保留不删 |
| `AI_AGENT_CONFIG_MASTER_KEY` | `ai.agent.model.master-key` | 空 | 当前生效的 32 字节（256-bit）AES 主密钥，**Base64 编码**。缺失时系统仍可启动，但加密/保存/连接测试返回受控错误 |
| `AI_AGENT_CONFIG_KEY_VERSION` | `ai.agent.model.key-version` | `1` | 当前主密钥版本号（正整数，每次轮换单调递增：`1 -> 2 -> ...`） |
| `AI_AGENT_CONFIG_LEGACY_MASTER_KEYS` | `ai.agent.model.legacy-master-keys` | 空 | 轮换过渡期保留的历史主密钥映射（按旧 `keyVersion` 索引），供读取旧版本密文及 `KEEP` 重加密使用；轮换收敛完成后移除 |
| `AI_AGENT_MODEL_ALLOWED_HOSTS` | `ai.agent.model.allowed-hosts` | 空 | 可选允许访问的模型网关域名白名单（逗号分隔）；未配置时仅允许校验通过的公网 HTTPS 地址，内网地址须显式放行 |

> **Spring Boot `Map<Integer, String>` 注入提示**：`AgentModelConfigProperties.legacyMasterKeys` 为 `Map<Integer, String>` 类型。在环境变量/Compose 中，除预留 `AI_AGENT_CONFIG_LEGACY_MASTER_KEYS` 外，Spring Boot 宽松绑定支持以下等效注入方式之一：
> 1. **按键拆分的环境变量**（推荐用于 `.env` / Compose）：`AI_AGENT_MODEL_LEGACY_MASTER_KEYS_1=<旧版Base64主密钥>`（或 YAML 配置 `ai.agent.model.legacy-master-keys[1]`）；
> 2. **`SPRING_APPLICATION_JSON`**：`SPRING_APPLICATION_JSON='{"ai":{"agent":{"model":{"legacy-master-keys":{"1":"<旧版Base64主密钥>"}}}}}'`。
>
> **安全红线**：严禁将真实主密钥、API Key、数据库口令写入 Git 仓库、`.env.example`、日志或文档；严禁复用 `JWT_SECRET`。

---

## 2. 轮换前检查清单

1. **备份数据库**：至少对 `sys_agent_model_config` 与 `biz_ai_agent_run` 执行逻辑备份（存于仓库外安全路径）。
2. **确认当前生效修订**：
   - 登录管理员账号打开“系统设置 → Agent 模型配置”（或调用 `GET /api/admin/ai-agent-models`），记录 `GLOBAL`、`STUDENT`、`COACH`、`SCHOOL`、`ADMIN` 五个作用域当前修订号及 `keyVersion`。
   - 或在只读数据库会话检查各作用域最新行的 `key_version`：
     ```sql
     SELECT scope_code, revision, key_version, use_config, create_time
     FROM sys_agent_model_config t
     WHERE revision = (
       SELECT MAX(revision) FROM sys_agent_model_config s WHERE s.scope_code = t.scope_code
     )
     ORDER BY scope_code;
     ```
3. **排程提示**：
   - 轮换过程中正在运行或已排队的任务持有提交时解析出的内存快照（`ResolvedAgentModelConfig`），不受轮换窗口影响；
   - 新密钥生效需重启后端实例（单实例短窗）。

---

## 3. 零停机/滚动主密钥轮换步骤（以 `keyVersion: 1 -> 2` 为例）

### 第 1 步：生成新的 32 字节 Base64 主密钥

在安全运维终端生成强随机 32 字节 Base64 密钥（**不要输出到共享聊天或持久化日志**）：

```bash
# Linux / macOS / Git Bash
openssl rand -base64 32
```

```powershell
# PowerShell
$b = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Fill($b)
[Convert]::ToBase64String($b)
```

### 第 2 步：进入过渡期（启用新主密钥并保留旧版本密钥）

在运行环境密钥托管配置（如受保护的 `.env` 或容器编排密钥注入）中更新：

- `AI_AGENT_CONFIG_MASTER_KEY=<新生成的主密钥(v2)>`
- `AI_AGENT_CONFIG_KEY_VERSION=2`
- 配置旧版本映射 `AI_AGENT_CONFIG_LEGACY_MASTER_KEYS`（按 Spring 属性 `ai.agent.model.legacy-master-keys[1]=<旧主密钥(v1)>` / `AI_AGENT_MODEL_LEGACY_MASTER_KEYS_1=<旧主密钥(v1)>` 注入）

重启后端服务使新配置生效。

**过渡期预期行为**：
- `AgentModelConfigCrypto` 使用 `v2` 作为加密主密钥，同时保留 `keysByVersion[1]` 解密既有密文；
- 既有 `key_version=1` 的最新配置仍可被 `DefaultAgentModelResolver` 正常解密运行，不会中断四角色 Agent 服务。

### 第 3 步：通过 `KEEP` 动作逐作用域重加密为新版本

对每个**当前最新修订已配置密文（`apiKeyConfigured=true`）**的作用域（依次检查 `GLOBAL`、`STUDENT`、`COACH`、`SCHOOL`、`ADMIN`）：

1. 通过管理页点击保存（密钥操作选择 **保持现有密钥 `KEEP`**），或调用管理员接口：
   ```http
   PUT /api/admin/ai-agent-models/{scope}
   Content-Type: application/json
   ```
   ```json
   {
     "expectedRevision": 1,
     "providerType": "<保持当前值或null继承>",
     "baseUrl": "<保持当前值或null继承>",
     "modelName": "<保持当前值或null继承>",
     "apiKeyAction": "KEEP",
     "apiKey": null,
     "useConfig": true,
     "changeNote": "主密钥轮换重加密至 keyVersion=2"
   }
   ```
2. **内部发生了什么**：
   - `AgentModelConfigService.saveRevision` 使用旧 `keyVersion`（`1`）和旧 `revision` 作为 AAD 解密原 API Key；
   - 生成新的 12 字节随机 IV，以新 `revision` 和新 `keyVersion=2` 作为 AAD 重新 AES-256-GCM 加密，并用新主密钥重新计算 HMAC-SHA256 指纹，追加写入新修订行；
   - 由于 `previousKeyVersion != keyVersion`，服务端自动调用 `AgentModelClientCache.invalidateKeyVersion(1)`，驱逐旧版本指纹缓存的模型客户端。

> 注意：若某角色当前仅继承 `GLOBAL`（自身无独立 Key 密文），无需对其单独执行 `KEEP`；仅对自身最新修订存有 API Key 的作用域执行即可。

### 第 4 步：核对数据库与连接可用性

1. 查询各作用域最新修订，确认所有含密文的最新行 `key_version` 均已更新为 `2`：
   ```sql
   SELECT scope_code, revision, key_version,
          (api_key_ciphertext IS NOT NULL) AS has_key,
          use_config
   FROM sys_agent_model_config t
   WHERE revision = (
     SELECT MAX(revision) FROM sys_agent_model_config s WHERE s.scope_code = t.scope_code
   );
   ```
2. 在管理页对已配置的 `GLOBAL` 及自定义角色执行“测试连接”，确认普通对话与工具调用均返回 `OK`。

### 第 5 步：移除旧版主密钥并最终验证

确认**没有处于运行中的旧版本任务仍依赖旧密钥**且所有活跃作用域均已重加密到 `key_version=2` 后：

1. 从环境配置中彻底删除 `AI_AGENT_CONFIG_LEGACY_MASTER_KEYS` / `AI_AGENT_MODEL_LEGACY_MASTER_KEYS_1`；
2. 重启后端服务，彻底清空内存中的旧版密钥映射与客户端缓存；
3. 验证：
   - 管理页 `GET /api/admin/ai-agent-models` 正常返回且 `masterKeyConfigured=true`；
   - 四个角色（`STUDENT` / `COACH` / `SCHOOL` / `ADMIN`）各提交一次任务或测试连接，确认无解密失败或降级；
   - **重要预期**：移除 `v1` 密钥后，历史 `key_version=1` 的旧修订（仅历史审计行）若被尝试 `resolvePinned` 解密将受控拒绝（`"密钥解密失败，配置不可用"`），而所有活跃最新修订均正常使用 `v2`；如需要查看/执行历史运行记录，请留意此边界，并确认已过过渡窗口再下线旧密钥。

---

## 4. 应急回滚操作

| 异常场景 | 应急处置动作 | 说明 |
|---|---|---|
| 轮换后出现批量解密失败或新配置异常 | **优先切回开关**：设置 `AI_AGENT_MODEL_CONFIG_ENABLED=false` 并重启服务 | 四角色立即回退至环境变量回退源（`AI_AGENT_MODEL_*` / `DASHSCOPE_API_KEY`）；数据库修订完整保留，不丢失审计历史 |
| 过渡期提前误删了旧版 `legacyMasterKeys` | 立即补回对应 `keyVersion` 的旧主密钥到 `AI_AGENT_MODEL_LEGACY_MASTER_KEYS_<ver>` 并重启 | 恢复后可继续读取未重加密的旧修订，再完成第 3 步 `KEEP` 重加密 |
| 单作用域配置误改（非主密钥问题） | 在管理页“变更历史”中对该作用域执行回滚（复制旧修订值生成新修订） | 若更换了 Origin，须重新输入该地址的 API Key（不可 `KEEP`） |
| 主密钥本身丢失且无法找回 | 关闭开关 `AI_AGENT_MODEL_CONFIG_ENABLED=false` 恢复服务后，配新主密钥并通过 `REPLACE` 重新录入各作用域 API Key | AES-256-GCM 密文无主密钥无法恢复明文，必须重新录入 |

---

## 5. 自动化演练验证参考

仓库单元测试 `AgentModelKeyRotationTest`（对应 `AC-01-12`）固化了完整的 `v1 -> v2 (legacyMasterKeys) -> KEEP 重加密 -> 缓存按 keyVersion 失效 -> 移除 v1 -> 四角色解析` 演练流程，可在不依赖外部网络的情况下于每次修改加解密/缓存逻辑后执行回归验证：

```bash
cd springboot
mvn -B test -Dtest=AgentModelKeyRotationTest
```
