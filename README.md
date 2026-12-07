# 驾考一点通 - 驾考服务管理系统

驾考一点通是一个前后端分离的驾考服务管理系统，覆盖驾校管理、招生报名、练车预约、培训签到、考场线路、报考审核、模拟考试、错题本、报表导出和 AI 问答等业务。

AI 部分包含三层能力：首页的题库 RAG 问答、学生驾考建议 Agent，以及教练/驾校/管理员三个角色 Agent。学生和角色 Agent 走同一套 Supervisor + 专家图编排。

## 技术栈

后端：

- Spring Boot 3.2.5
- Spring Security + JWT
- MyBatis-Plus
- MySQL 8
- Redis Cache
- Lombok
- Hutool
- Apache POI

前端：

- Vue 3
- Vite 5
- Element Plus
- Pinia
- Vue Router
- Axios
- ECharts
- Sass
- 高德地图 JS API

## 快速开始

### 1. 准备环境

- JDK 17+
- Maven 3.9+
- Node.js 18+
- MySQL 8.x
- Redis 6+（后端缓存使用）

### 2. 初始化数据库与 Flyway 迁移

项目使用 **Flyway** 统一管理表结构迁移（`spring.flyway.locations=classpath:db/migration`，由 Maven 从唯一目录 `database/migrations/` 仅打包 `V*.sql`）。`database/jiakao_yidiantong.sql` 包含 `DROP TABLE` 与演示/题库数据，**不进入 classpath、也不交给 Flyway 执行**。

#### 场景 A：空库 / 新环境初始化

1. 创建空数据库：

   ```sql
   CREATE DATABASE IF NOT EXISTS jiakao_yidiantong DEFAULT CHARACTER SET utf8mb4;
   ```

2. 直接启动后端（保持 `FLYWAY_ENABLED=true`）：
   - Flyway 自动先执行纯结构基线 `database/migrations/V20260101__baseline_schema.sql`（由 `database/tools/extract_baseline_schema.py` 从主脚本机械提取 16 张基础表的 `CREATE TABLE`，不含任何 `INSERT`/`DROP`/`SET`）；
   - 再按版本顺序执行 `V20260728__*` 至最新版本的全部增量迁移。
3. **独立导入基础数据（不归 Flyway 管理）**：
   - 测试或演示环境如需题库与测试账号数据，可在表结构就绪后单独导入所需业务数据（或按既有导入流程从 `database/jiakao_yidiantong.sql` / `database/驾驶证考试科目一科目四题库_判断题解析全优化版 (1).xlsx` 准备种子数据；注意勿在已执行增量迁移的库上直接整库重放含 `DROP TABLE` 的主脚本）。

#### 场景 B：存量数据库接入 Flyway（一次性 baseline）

`spring.flyway.baseline-on-migrate` 默认固定为 `false`（防止空库被误 baseline 而跳过建表）。对已手工导入主脚本与历史迁移的存量库：

1. 先核对当前数据库实际已手工应用到的最高 `V` 版本号（例如阶段 1 合并后为 `20261124`；切勿随意填写更高或更低版本）。
2. 在备份后，通过一次显式基线接管（如临时命令行参数 `--spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=<当前最高已应用版本号>` 启动一次，或使用 Flyway CLI `baseline`），向 `flyway_schema_history` 写入该版本记录；由于该版本号大于 `20260101`，Flyway **不会**重复执行结构基线及历史脚本。
3. 恢复默认 `baseline-on-migrate=false`，后续新增的更高版本 `V*__*.sql` 将在应用启动时自动执行并校验 checksum。

说明：

- `database/migrations/` 是结构迁移脚本的唯一来源；`R*__*.sql` 仅作为人工应急回滚脚本保留，不会被 Flyway 自动执行。
- 根目录下的 `jiakao_yidiantong.sql`、`biz_exam_route (1).sql`、`biz_exam_venue (1).sql` 是历史或补充 SQL 文件，除非明确需要，一般优先参考 `database/` 下的文件。
- `database/驾驶证考试科目一科目四题库_判断题解析全优化版 (1).xlsx` 是题库相关数据文件。

已有数据库升级题目动作功能时，需要在备份后执行一次幂等迁移，避免登录学员开始练习时因缺少收藏/标记表而失败：

```powershell
Get-Content database/migrations/V20260901__question_actions.sql -Raw |
  mysql --host=127.0.0.1 --user=root --password jiakao_yidiantong
```

验证表和索引已存在：

```sql
SHOW TABLES LIKE 'biz_question_action';
SHOW INDEX FROM biz_question_action;
```

### 3. 启动后端

启动前建议先校验必需环境变量（只提示缺失变量名，不打印任何变量值）：

```bash
./scripts/check-env.sh --mode local --env-file .env
```

```bash
cd springboot
mvn spring-boot:run
```

后端默认信息：

- 服务端口：`8080`
- 上下文路径：`/api`
- 启动类：`com.jiakao.ydt.YdtApplication`
- 健康检查：`GET http://127.0.0.1:8080/api/actuator/health`（仅暴露 `health` / `info`，且 `show-details=never`）
- 登录接口示例：`POST http://127.0.0.1:8080/api/auth/login`

### 4. 启动前端

```bash
cd vue
npm install
npm run dev
```

浏览器访问：

```text
http://127.0.0.1:5173
```

Vite 开发代理已将 `/api` 转发到 `http://127.0.0.1:8080`。

## 配置说明

### 后端环境变量

根目录提供了 `.env.example`（本地开发）与 `deploy/.env.deploy.example`（Docker Compose 部署）作为配置模板。完整的五层优先级、全量变量与实际 Java 消费者映射详见 [ADR-0003：配置分层优先级与权威变量清单](docs/adr/0003-configuration-catalog.md)。

数据库配置：

- `SPRING_DATASOURCE_URL`
- `SPRING_DATASOURCE_USERNAME`
- `SPRING_DATASOURCE_PASSWORD`

Redis 配置：

- `REDIS_HOST`，默认 `localhost`
- `REDIS_PORT`，默认 `6379`
- `REDIS_DATABASE`，默认 `0`
- `REDIS_PASSWORD`，默认空

AI 对话配置：

- `DASHSCOPE_API_KEY`：DashScope 聊天和 Embedding 共用的密钥，只在后端运行环境配置。
- `DASHSCOPE_CHAT_BASE_URL`：DashScope OpenAI 兼容接口地址，默认 `https://dashscope.aliyuncs.com/compatible-mode/v1`。
- `AI_CHAT_MODEL`：DashScope 聊天模型，默认 `qwen-plus`。
- `DASHSCOPE_CHAT_MAX_RETRIES`：网络异常、429 和 5xx 的最大重试次数，代码上限为 `2`。
- `DASHSCOPE_CHAT_RETRY_BACKOFF_MILLIS`：重试基础退避时间，默认 `200ms`。
- `DASHSCOPE_CHAT_MAX_PROMPT_CHARS`：聊天系统消息、证据、历史和当前问题的字符预算，默认 `12000`；预算不足时只丢弃旧历史。

RAG 与驾考 Agent 配置：

- `DASHSCOPE_API_KEY`：DashScope 聊天和 Embedding 共用的密钥，只在后端运行环境配置。
- `AI_RAG_ENABLED`：是否启用题库 RAG，本地默认 `true`。
- `AI_AGENT_ENABLED`：是否启用学生驾考 Agent，本地默认 `true`。
- `MILVUS_HOST`、`MILVUS_PORT`、`RAG_COLLECTION`：Milvus 连接和集合配置。
- `AI_RAG_MAX_QUERY_CHARS`、`AI_RAG_MAX_CONTEXT_CHARS`：检索查询和注入模型上下文的上限。
- `AI_RAG_VECTOR_DIMENSION`、`AI_RAG_EMBEDDING_BATCH_SIZE`、`AI_RAG_MAX_TOP_K`：向量维度、Embedding 批大小和检索条数上限。
- `RAG_MIN_SCORE`：检索相似度下限，默认 `0.25`；该值按当前 DashScope 向量模型与题库数据校准，低于该值的结果视为噪声。
- `AI_RATE_LIMIT_ENABLED`、`AI_CHAT_REQUESTS_PER_WINDOW`、`AI_AGENT_REQUESTS_PER_WINDOW`：按当前登录用户限制 AI 请求频率。

角色 Agent 开关：

- `AI_ROLE_AGENTS_ENABLED`：角色 Agent 总开关，本地默认 `true`。
- `AI_ROLE_AGENT_COACH_ENABLED`、`AI_ROLE_AGENT_SCHOOL_ENABLED`、`AI_ROLE_AGENT_ADMIN_ENABLED`：教练、驾校、管理员角色 Agent 的独立开关，本地默认均为 `true`。

角色入口只看自己的 `AI_ROLE_AGENT_*` 开关，不受 `AI_AGENT_ENABLED` 约束；`AI_AGENT_ENABLED` 只作用于学生入口 `/api/ai/driving-agent/*`。

图编排护栏参数（`springboot/src/main/resources/application.yml` 的 `ai.agent.graph`，当前没有对应的环境变量占位符，需要改配置才能调整）：

- `sync-max-execution-millis`（默认 `40000`）、`async-max-execution-millis`（默认 `120000`）：同步和异步入口的整条运行预算。
- `max-rounds`（默认 `24`）、`max-llm-calls`（默认 `40`）、`max-total-tokens`（默认 `60000`）、`max-prompt-tokens`（默认 `8000`）：Supervisor 轮次、模型调用次数、总 token 和单次 prompt 的护栏。
- `message-window`（默认 `8`）：注入模型的最近消息条数。
- `trajectory.database-enabled`（默认 `true`）、`trajectory.jsonl-enabled`（默认 `false`）：轨迹落库与写 JSONL 的开关。

注意 `AI_AGENT_MAX_TOOL_CALLS` 和 `AI_AGENT_MAX_REPLANS` 只服务已退役的旧执行器，**不限制图链路的专家工具循环**——图链路的专家 ReAct 轮次由上面的 `max-rounds` 和 `max-llm-calls` 约束。

第三方集成配置：

- `YDT_INTEGRATION_OFFICIAL_EXAM_SCHEDULE_URL`：官方考试能力公布页面地址
- `YDT_INTEGRATION_AMAP_KEY`：高德 Web 服务 Key
- `YDT_INTEGRATION_AMAP_SECRET`：高德 Web 服务数字签名密钥
- `YDT_INTEGRATION_AUTO_CREATE_TRAINING_ON_APPOINTMENT_COMPLETE`：预约完成后是否自动生成培训记录，默认 `true`

生产环境建议通过环境变量覆盖数据库、JWT、AI 和地图相关密钥，不要直接提交真实密钥。

### 前端环境变量

前端环境文件位于：

- `vue/.env.development`
- `vue/.env.production`

当前使用的变量：

- `VITE_BASE_URL=/api`
- `VITE_AMAP_KEY`：高德地图 JS API Key
- `VITE_AMAP_SECURITY_JS_CODE`：高德安全密钥

## RAG 与驾考 Agent 冒烟测试

首次启用持久化 RAG 状态前，或部署到新的 MySQL 数据卷时，必须先按顺序执行以下两个迁移：

1. `V20260729__ai_history_persistence.sql`：创建 AI 会话、消息和 Agent 运行历史表。
2. `V20260729.1__ai_rag_index_state.sql`：创建 RAG 索引状态表。

缺任一表时，部署尚未完成；管理员 AI 治理和 Agent 运行不得把缺表当成空数据，也不得跳过迁移错误。

先执行 AI history 迁移：

```powershell
Get-Content database/migrations/V20260729__ai_history_persistence.sql -Raw |
  mysql --host=127.0.0.1 --user=root --password jiakao_yidiantong
```

再执行 RAG 状态迁移：

```powershell
Get-Content database/migrations/V20260729.1__ai_rag_index_state.sql -Raw |
  mysql --host=127.0.0.1 --user=root --password jiakao_yidiantong
```

该迁移只新增 `sys_ai_rag_index_state` 状态表，不修改题库、业务数据或 Milvus 向量。回滚脚本为 `database/migrations/R20260729.1__ai_rag_index_state.sql`。

### 1. 启动共享向量数据库

项目复用运维 Agent 的向量数据库编排文件，不复制或修改源文件：

```powershell
docker compose -f "C:\Users\ASUS\IdeaProjects\SuperBizAgent-release-2026-05-17\vector-database.yml" up -d
```

后端默认连接 `127.0.0.1:19530`。该编排文件还会占用 MinIO 的 `9000`、`9001` 端口；如果已有容器占用这些端口，启动会报端口冲突，需要先处理已有容器或使用单独的 Compose 覆盖文件，不能直接改动共享源文件。

### 2. 开启功能并启动后端

在启动进程的环境变量中设置非空密钥和以下开关：

```powershell
$env:AI_RAG_ENABLED="true"
$env:AI_AGENT_ENABLED="true"
$env:DASHSCOPE_API_KEY="<runtime-secret>"
cd springboot
mvn spring-boot:run
```

### 3. 管理员建立索引

登录后携带管理员 JWT：

```text
GET  http://127.0.0.1:8080/api/ai/rag/status
POST http://127.0.0.1:8080/api/ai/rag/index
Body: {"subject":1,"rebuild":false}
```

分别对 `subject=1` 和 `subject=4` 执行索引，确认状态中的失败数量为 `0`，再进行检索。检索接口为 `POST /api/ai/rag/search`，请求示例：

```json
{"query":"科目四夜间安全驾驶","subject":4,"topK":3}
```

检查每条返回记录的 `subject` 都等于请求的科目。

### 4. 学生验证 Agent

使用学生 JWT 调用同步入口：

```text
POST http://127.0.0.1:8080/api/ai/driving-agent/advice
Body: {"subject":1,"windowDays":90,"goal":"强化交通标志错题","topK":3}
```

异步入口 `POST /api/ai/driving-agent/advice/async` 返回提交结果，按 1 秒轮询 `GET /api/ai/agent-runs/{id}` 直到终态；失败不会自动重复提交。

响应中的 `examCount`、`wrongQuestionCount`、`steps` 和 `sources` 应来自当前登录学生；没有模拟考试记录时会返回透明的基线建议，不会生成虚构分数。`degraded=true` 表示本次运行走了明确的降级出口，此时交付物只由已生成的结果加最小兜底文本构成。管理员、教练和未登录请求应被拒绝。

## 项目结构

```text
DrivingTest/
├── .env.example                     # 后端环境变量示例
├── README.md                        # 项目说明
├── database/                        # 数据库脚本与题库数据
├── springboot/                      # Spring Boot 后端
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/jiakao/ydt/
│       │   ├── agent/               # Agent 图编排、角色卡、工具与轨迹
│       │   ├── ai/                  # AI 角色边界、请求护栏与会话历史
│       │   ├── common/              # 统一响应、角色、异常
│       │   ├── config/              # 安全、缓存、MyBatis、AI 与第三方配置
│       │   ├── controller/          # REST API 控制器
│       │   ├── dto/                 # 请求与响应 DTO/VO
│       │   ├── entity/              # 数据实体
│       │   ├── mapper/              # MyBatis-Plus Mapper
│       │   ├── rag/                 # 题库 RAG：索引、检索与上下文装配
│       │   ├── security/            # JWT 与认证上下文
│       │   ├── service/             # 业务服务
│       │   └── util/                # 工具类
│       └── resources/
│           ├── agent-graphs.yml     # 四张 Agent 图的拓扑与角色卡（唯一提示词源）
│           ├── application.yml      # 后端默认配置
│           └── logback-spring.xml   # 日志配置
└── vue/                             # Vue 3 前端
    ├── package.json
    ├── vite.config.js
    └── src/
        ├── api/                     # 前端 API 封装
        ├── assets/                  # 样式与图片资源
        ├── components/              # 通用组件
        ├── layout/                  # 主布局
        ├── router/                  # 路由与权限守卫
        ├── stores/                  # Pinia 状态
        ├── utils/                   # 工具方法
        └── views/                   # 页面模块
```

## 主要功能

公共页面：

- 首页
- 登录
- 学员注册
- 教练注册
- 驾校注册

工作台模块：

- 数据看板：管理员、驾校
- 驾校管理：管理员
- 账号管理：管理员、驾校
- 题库管理：管理员
- 招生管理：管理员、驾校
- 我的学车：学员
- 我的学员：教练
- 练车预约：管理员、驾校、教练、学员
- 培训签到：管理员、驾校、教练、学员
- 考场与线路：管理员、驾校、教练、学员
- 考场报考：管理员、驾校、教练、学员
- 模拟考试：学员
- 考试记录：学员、教练
- 错题本：学员
- 报表导出：管理员、驾校
- AI 问答：游客与全部角色（首页，无需登录）
- 驾考建议 Agent：学员
- 角色分析 Agent：教练、驾校、管理员
- AI 治理与知识库索引：管理员

AI 对话与 Agent：

前端有三个 AI 入口，职责和链路都不同，不要混用：

| 入口 | 前端位置 | 后端接口 | 链路 |
| --- | --- | --- | --- |
| 首页 AI 问答 | `HomePage.vue` → `HomeAiSection.vue` → `AiChatPanel.vue` | `POST /api/ai/chat`、`POST /api/ai/chat/stream` | 单轮 RAG：先检索题库，再把证据注入 system prompt，一次模型调用返回 |
| 学生驾考建议 | `DrivingAgentPanel.vue` | `POST /api/ai/driving-agent/advice`、`/advice/async` | Supervisor + 专家图编排（Agent） |
| 角色业务分析 | `RoleAgentWorkspace.vue` | `POST /api/ai/role-agent/analyses`、`/analyses/async` | Supervisor + 专家图编排（Agent） |

首页 AI 问答**不是** Agent，也没有工具调用循环：是否检索由后端代码判定（科目一/科目四，或命中题库关键词），检索结果作为上下文拼接后只调用一次模型。命中检索时响应会带 `sources` 引用，未命中时是纯模型回答。

学生和角色入口走同一套图执行服务：`AgentGraphRegistry` 在启动期读取 `agent-graphs.yml`，构建 `START -> Supervisor(LLM) -> 专家 -> Supervisor` 的拓扑。Supervisor 只做路由，专家节点内部是 ReAct 工具循环，重试与重规划由图边和护栏驱动。

`DrivingAgentPlanner` / `DrivingAgentExecutor` / `DrivingAgentReplanner` 以及角色侧同名三件套**已退役**：它们仍留在代码库中并标记 `@Deprecated(forRemoval = true)`，但生产链路没有任何调用者，只供测试夹具使用，也不会出现在任何降级路径上。

AI 本身与驾考后端在同一个 Spring Boot 进程中运行，不需要单独部署 AI 服务，也不依赖 MCP。密钥只在后端配置，前端不保存 AI 服务密钥。

开关取值优先级与默认值（容易踩坑，务必区分）：

`application.yml` 的占位符默认值优先于 Java 字段默认值，而真实环境变量优先于两者。例如 `AiRagProperties.enabled` 的 Java 字段默认值是 `false`，但 `application.yml` 写的是 `${AI_RAG_ENABLED:true}`，因此**本地不设置任何环境变量时 RAG 是开启的**。

不同环境的默认值并不一致：

| 位置 | `AI_RAG_ENABLED` | 说明 |
| --- | --- | --- |
| `springboot/src/main/resources/application.yml` | 默认 `true` | 本地开发走这里 |
| 根目录 `.env.example` | `true` | 配置模板 |
| `deploy/docker-compose.yml`、`deploy/.env.deploy.example` | `false` | ECS 轻量部署为省内存关闭 Milvus |

以进程内实际生效值为准：`GET /api/ai/rag/status` 返回的 `enabled` 才是权威值，看配置文件可能被环境变量覆盖（该接口仅管理员可调用）。

RAG 开关打开不等于问答一定带题库证据：`AI_RAG_ENABLED=true` 只表示允许检索，实际是否检索还取决于科目和问题内容（见上文首页问答说明），并且**检索失败是静默降级**——Milvus 未启动或索引未建立时，问答会正常返回纯模型回答，不会报错。想确认检索真的生效，要检查响应里是否带 `sources`，或直接调用 `POST /api/ai/rag/search`。

其他 AI 接口：

- `GET /api/ai/rag/status`、`POST /api/ai/rag/index`：RAG 索引状态和建索引，仅管理员。
- `POST /api/ai/rag/search`：直接检索题库，需要登录（任意角色），便于单独验证检索链路。
- `POST /api/ai/conversations`、`GET /api/ai/conversations`、`GET /api/ai/conversations/{id}/messages`：登录用户的会话历史。
- `GET /api/ai/agent-runs`、`GET /api/ai/agent-runs/{id}`：Agent 运行记录与轨迹。

其中只有 `/api/ai/chat` 和 `/api/ai/chat/stream` 允许游客访问（首页问答），其余 AI 接口都要求登录。

地图与官方信息：

- 高德地图用于考场、线路、地理编码和路线规划相关能力。
- 官方考试能力页面地址由 `ydt.integration.official-exam-schedule-url` 配置。

## 测试账号

初始化数据中包含以下账号：

| 角色 | 用户名 | 密码 |
| --- | --- | --- |
| 管理员 | `admin` | `123456` |
| 驾校 | `school_001` | `123456` |
| 教练 | `coach_101` | `123456` |
| 学员 | `student_501` | `123456` |

学员也可以在登录页进入“学员注册”，选择驾校后自助注册。

## 常用命令

一键可重复构建（后端测试 + 打包、前端 `npm ci` + 测试 + 构建，任一步失败立即停止；产物输出到 `artifacts/backend.jar` 与 `artifacts/frontend-dist/`）：

```bash
./scripts/build-all.sh
```

单独构建后端或前端、以及启动前环境变量校验：

```bash
./scripts/build-backend.sh
./scripts/build-frontend.sh
./scripts/check-env.sh --mode deploy --env-file deploy/.env.deploy
```

后端启动：

```bash
cd springboot
mvn spring-boot:run
```

后端测试：

```bash
cd springboot
mvn test
```

前端开发：

```bash
cd vue
npm run dev
```

前端构建：

```bash
cd vue
npm run build
```

前端预览：

```bash
cd vue
npm run preview
```

## 接口约定

业务 JSON 接口遵循 HTTP `200` + `R<T>` 统一信封契约（详见 [ADR-0002：HTTP 200 统一业务信封响应契约](docs/adr/0002-http-200-unified-envelope.md)），统一响应格式：

```json
{
  "code": 0,
  "message": "成功",
  "data": {}
}
```

登录后请求需要携带：

```text
Authorization: Bearer <token>
```

## 架构决策记录（ADR）

- [ADR-0001：单实例架构边界与水平扩展前置条件](docs/adr/0001-single-instance-and-scaling-prerequisites.md)
- [ADR-0002：HTTP 200 统一业务信封响应契约](docs/adr/0002-http-200-unified-envelope.md)
- [ADR-0003：配置分层优先级与权威变量清单](docs/adr/0003-configuration-catalog.md)

## 常见问题

### 数据库连接失败

检查 MySQL 是否启动、数据库是否已创建、账号密码是否正确，并确认环境变量或 `springboot/src/main/resources/application.yml` 中的连接信息一致。

### Redis 连接失败

后端启用了 Redis Cache。请确认 Redis 已启动，或通过 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` 调整连接配置。

### 前端接口请求 401/403

确认已经登录，并且请求头中携带了 `Authorization: Bearer <token>`。如果角色无权限访问某页面，前端路由守卫会自动跳转到该角色默认页面。

### AI 提示未配置

确认后端进程已读取 `DASHSCOPE_API_KEY`、`DASHSCOPE_CHAT_BASE_URL` 和 `AI_CHAT_MODEL`，修改后需要重启后端。

### RAG 或 Agent 不可用

确认 Milvus 已启动、DashScope Embedding 密钥有效、`sys_ai_rag_index_state` 迁移已执行、管理员已经完成科目一和科目四索引，并检查 `GET /api/ai/rag/status`。修改 AI 开关或密钥后需要重启后端。每个 AI 请求会返回 `X-Request-Id`，可用它关联后端日志；日志不会记录请求正文、题目全文、JWT 或密钥。

注意检索失败**不会**让首页问答报错：Milvus 不可用时检索异常被捕获，请求降级为纯模型回答。所以「首页问答能正常回答」不能证明 RAG 在生效——要确认带上了题库证据，得看响应里有没有 `sources`，或直接调 `POST /api/ai/rag/search`。

角色 Agent 不可用时，除了上面几项，还要确认 `AI_ROLE_AGENTS_ENABLED` 以及对应角色的 `AI_ROLE_AGENT_COACH_ENABLED` / `AI_ROLE_AGENT_SCHOOL_ENABLED` / `AI_ROLE_AGENT_ADMIN_ENABLED` 已开启；角色入口不受 `AI_AGENT_ENABLED` 影响。

### 地图或路线规划不可用

检查前端 `VITE_AMAP_KEY`、`VITE_AMAP_SECURITY_JS_CODE`，以及后端 `YDT_INTEGRATION_AMAP_KEY`、`YDT_INTEGRATION_AMAP_SECRET` 是否配置正确。

### IDEA 环境变量不生效

在运行配置中打开 **Edit Configurations...**，找到后端启动项的 **Environment variables**，添加环境变量后重新启动后端。

评价文字字段迁移：执行 database/migrations/V20260915__review_content.sql（在实际业务数据库中运行一次）。
