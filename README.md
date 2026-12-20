# 驾考一点通（DrivingTest）— 多角色驾考服务与 AI 智能助手系统

驾考一点通是一个前后端分离的驾考全流程服务与教学管理系统，面向**游客、学员、教练、驾校、平台管理员**五类角色，覆盖门户选校报名、驾校与账号治理、招生台账、练车预约与培训签到、考场路线与报考审核、科目一/四模拟考试与错题巩固、报表导出以及多角色 AI 问答与智能分析工作台。

系统内置三层 AI 能力且与业务进程一体化部署（无独立微服务、无 Dify/Nacos 前置依赖）：

1. **首页题库 RAG 问答**：面向游客与全部角色，支持 SSE 流式输出，按科目/关键词条件检索 Milvus 题库向量并注入引用证据；Milvus 不可用时显式提示 `RAG_UNAVAILABLE` 并降级为纯模型回答。
2. **四角色智能分析 Agent**（学员驾考建议 + 教练/驾校/管理员角色工作台）：基于 **Spring AI Alibaba** 图编排底座，默认开启 **L2 确定性并发 SQL 取证 + 条件 RAG + 结构化 JSON 作者渲染**（可一键回退至 Supervisor + 专家 ReAct 图模式），配合 SSE 实时进度流、双层视图契约（非管理员纯 SVG/CSS 通俗看板 + 管理员诊断视图）与 `-Xmx448m` 黄金评测基线。
3. **四角色动态模型管理（`/app/agent-model-settings`）**：支持全局默认 + 单角色字段级覆盖、AES-256-GCM 密钥加密与 `key_version` 轮换、SSRF 防护，兼容 DashScope 原生与 OpenAI 兼容协议（如 DeepSeek），并与首页问答/RAG 完全隔离。

---

## 技术栈

### 后端（`springboot/`）

- **基础框架**：Java 17、Spring Boot `3.5.16`、Spring Security + JWT（JJWT `0.12.5`，密钥 ≥32 字节启动 fail-fast + `token_version` 用户级吊销）
- **AI 与向量检索**：Spring AI `1.1.2`、Spring AI Alibaba `1.1.2.4-security-fix`（Agent Framework + DashScope + OpenAI 兼容）、Milvus Java SDK `2.6.10`、DashScope SDK `2.17.0`
- **数据与迁移**：MySQL 8、MyBatis-Plus `3.5.6`、Flyway（13 份增量迁移 `V20260101`–`V20261208`）、Redis / Spring Cache（本地默认 `simple`，生产 Compose 使用 `redis`）
- **运维与工具**：Spring Boot Actuator（仅暴露 `health`/`info` 且 `show-details=never`）、Lombok `1.18.36`、Hutool `5.8.26`、Apache POI `5.4.0`

### 前端（`vue/`）

- **核心框架**：Vue `3.5`、Vite `5`、Pinia `2`、Vue Router `4`、Axios
- **UI 与可视化**：Tailwind CSS `v4`、Reka UI（shadcn-vue 风格工作台组件体系）、Element Plus、Lucide Vue Icons、ECharts `5.5`、纯 SVG/CSS 轻量看板与运行诊断组件、高德地图 JS API
- **测试体系**：Vitest `2.1` + Vue Test Utils + jsdom（单元测试），Playwright（端到端测试）

---

## 核心功能与角色矩阵

### 公共门户（无需登录）

| 路由 | 页面 | 说明 |
| --- | --- | --- |
| `/` | 门户首页 | 选校展示与地图检索、学车流程引导、科目一/四体验练习、首页 AI 题库 RAG 问答、学员在线报名 |
| `/login` | 统一登录 | 支持管理员、驾校、教练、学员四角色登录 |
| `/register` | 学员注册 | 选择驾校后自助注册学员账号 |
| `/register/coach` | 教练入驻注册 | 教练自助注册入口 |
| `/register/school` | 驾校入驻注册 | 驾校自助入驻入口 |

### 工作台模块（`/app/*`，服务端强制 RBAC 数据隔离）

| 分组 | 路由 | 模块 | 允许角色 | 核心能力与跨角色联动 |
| --- | --- | --- | --- | --- |
| 概览与智能 | `/app/dashboard` | 数据看板 | 管理员、驾校 | 经营概览指标、趋势图与快捷报表导出 |
| 概览与智能 | `/app/my-driving` | 我的学车 | 学员 | 学习阶段进度、驾校/教练信息与学员驾考建议 Agent（通俗看板 + 历史记录） |
| 概览与智能 | `/app/my-students` | 我的学员 | 教练 | 名下学员列表、预约时间与抽屉内学习阶段调整 |
| 概览与智能 | `/app/intelligent-assistant` | 智能助手 | 管理员、驾校、教练 | 角色业务分析 Agent（教练/驾校通俗看板；管理员双 Tab：平台经营概览 + 运行诊断可视化） |
| 教学与招生 | `/app/enrollments` | 招生管理 | 管理员、驾校 | 招生线索台账与状态管理；**门户在线报名同步写入 `biz_enrollment`** |
| 教学与招生 | `/app/appointments` | 练车预约 | 全部四角色 | 预约排期与历史日期禁选；**预约完成可自动生成培训签到记录** |
| 教学与招生 | `/app/trainings` | 培训签到 | 全部四角色 | 学时签到与教学评价管理 |
| 考试与题库 | `/app/venues` | 考场与线路 | 全部四角色 | 高德地图考场定位、路线规划与本地矢量考场示意图 |
| 考试与题库 | `/app/exam-reg` | 考场报考 | 全部四角色 | 报考审核、服务端筛选；**标记「考试通过（`PASSED`）」自动单调推进学员 `learning_stage`** |
| 考试与题库 | `/app/mock-exam` | 模拟考试 | 学员 | 科目一/四顺序、随机、全真模考与错题巩固模式 |
| 考试与题库 | `/app/mock-records` | 考试记录 | 学员、教练 | 历史模考成绩与答题表现回顾 |
| 考试与题库 | `/app/wrong-book` | 错题本 | 学员 | 按科目筛选错题，支持一键直达「错题巩固」按实际错题数练习 |
| 平台与治理 | `/app/schools` | 驾校管理 | 管理员 | 驾校新增、编辑与启停治理 |
| 平台与治理 | `/app/users` | 账号管理 | 管理员、驾校 | 级联驾校/教练选择、账号启停、学员阶段调整（驾校端自动收敛权限范围） |
| 平台与治理 | `/app/questions` | 题库管理 | 管理员 | 科目/章节/关键词服务端检索与单选/多选/判断题维护 |
| 平台与治理 | `/app/knowledge-base` | AI 知识库 | 管理员 | 题库 RAG 索引状态查看、增量索引（二次确认）与全量重建 |
| 平台与治理 | `/app/agent-model-settings` | Agent 模型配置 | 管理员 | 全局与四角色动态模型覆盖、ENV 回退显式标识、加密存储与连通性预检 |
| 平台与治理 | `/app/reports` | 报表导出 | 管理员、驾校 | 招生/教学/考试 Excel 报表导出 |

---

## 快速开始

### 1. 环境要求

- JDK `17+`
- Maven `3.9+`
- Node.js `18+`（建议 `20+`）
- MySQL `8.0+`
- Redis `6+`（生产共享缓存使用；本地默认 `SPRING_CACHE_TYPE=simple`，无需强制启动 Redis）
- Milvus `2.x`（可选，仅启用题库 RAG 检索时需要）

### 2. 数据库初始化与 Flyway 迁移

项目由 **Flyway** 统一管理表结构演进（`spring.flyway.locations=classpath:db/migration`），Maven 打包时仅从 `database/migrations/` 复制 `V*.sql`（当前共 13 个版本：`V20260101` 至 `V20261208`）。`database/jiakao_yidiantong.sql` 含 `DROP TABLE` 与演示/题库种子数据，**不进入 classpath、也不由 Flyway 执行**。

#### 场景 A：空库 / 新环境初始化

1. 创建空数据库：

   ```sql
   CREATE DATABASE IF NOT EXISTS jiakao_yidiantong DEFAULT CHARACTER SET utf8mb4;
   ```

2. 准备环境变量并直接启动后端（保持 `FLYWAY_ENABLED=true`）：
   - Flyway 自动先执行纯结构基线 `V20260101__baseline_schema.sql`，再依次执行 `V20260728`–`V20261208` 全部增量迁移；其中 AI 持久化与向量状态表按顺序由 `V20260729__ai_history_persistence.sql`（创建 AI 会话、消息与 Agent 运行历史表）→ `V20260729.1__ai_rag_index_state.sql`（创建 RAG 索引状态表）依次建立。
   - **缺表即视为部署未完成**：无论使用 Flyway 初始化新 MySQL 数据卷，还是对存量库做一次性 baseline，缺任一表时，部署尚未完成；管理员 AI 治理和 Agent 运行不得把缺表当成空数据，也不得跳过迁移错误。
3. **按需导入演示与题库种子数据**（不归 Flyway 管理）：
   - 如需题库与演示账号，可在建表完成后按需导入所需业务数据（切勿在已完成增量迁移的库上直接整库重放含 `DROP TABLE` 的 `database/jiakao_yidiantong.sql`）。

#### 场景 B：存量库接入 Flyway（一次性 baseline）

`spring.flyway.baseline-on-migrate` 默认为 `false`（防止空库误跳过建表）。对已手工初始化的存量库，请先备份数据库并确认已手工应用的最高版本号，使用 `--spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=<已应用最高版本>` 启动一次完成基线登记，随后恢复默认 `false`。

> `database/migrations/R*__*.sql` 为人工应急回滚脚本，Flyway 不会自动执行。

### 3. 配置环境变量并启动后端

复制 `.env.example` 为 `.env`（或通过 IDE / Shell 注入；**严禁提交真实密钥**）。启动前务必提供以下必需安全与连接变量：

- `SPRING_DATASOURCE_URL` / `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD`
- `JWT_SECRET`：**至少 32 字节强随机密钥**（缺省或过短时启动 fail-fast 拒绝启动）
- `APP_CORS_ALLOWED_ORIGINS`：逗号分隔的前端白名单（本地默认 `http://localhost:5173,http://127.0.0.1:5173`，禁止 `*`）
- `DASHSCOPE_API_KEY`：启用 AI 问答 / RAG / 默认 Agent 模型时必填
- `AI_AGENT_CONFIG_MASTER_KEY`：在页面保存动态模型 API Key 时必填（32 字节 Base64 主密钥，详见 [密钥轮换运维手册](docs/ops/agent-model-key-rotation-runbook.md)）

启动前可先做非敏感环境校验（仅报告缺失变量名，不打印值）：

```bash
./scripts/check-env.sh --mode local --env-file .env
```

启动后端：

```bash
cd springboot
mvn spring-boot:run
```

默认服务信息：

- 服务端口：`8080`，上下文路径：`/api`，启动类：`com.jiakao.ydt.YdtApplication`
- 健康检查：`GET http://127.0.0.1:8080/api/actuator/health`
- 登录接口：`POST http://127.0.0.1:8080/api/auth/login`

### 4. 启动前端

```bash
cd vue
npm install
npm run dev
```

访问 `http://127.0.0.1:5173`（Vite 开发代理自动将 `/api` 转发至 `http://127.0.0.1:8080`）。

### 5. Docker Compose 部署

项目在 `deploy/` 下提供轻量单机部署编排（MySQL 8 + Redis 7 + 后端 JAR + Nginx）：

```bash
./scripts/build-all.sh
./scripts/check-env.sh --mode deploy --env-file deploy/.env.deploy
docker compose -f deploy/docker-compose.yml --env-file deploy/.env.deploy up -d
```

---

## AI 架构与接口说明

### 三类 AI 入口对比

| 入口 | 前端组件 | 后端接口 | 执行链路 |
| --- | --- | --- | --- |
| 首页 AI 问答 | `HomePage.vue` → `AiChatPanel.vue` | `POST /api/ai/chat`、`POST /api/ai/chat/stream` | 单轮条件 RAG 问答（非 Agent，无工具循环），支持游客访问与流式输出 |
| 学员驾考建议 | `StudentDriving.vue` → `DrivingAgentPanel.vue` | `POST /api/ai/driving-agent/advice/async`（推荐） | 默认 L2 确定性取证 + 单次结构化作者；`GET /api/ai/agent-runs/{id}/events` SSE 进度流 |
| 角色业务分析 | `RoleAgentWorkspacePage.vue` → `RoleAgentWorkspace.vue` | `POST /api/ai/role-agent/analyses/async`（推荐） | 同上，按服务端登录身份强隔离教练 / 驾校 / 管理员数据范围 |

> 同步入口 `POST /api/ai/driving-agent/advice` 与 `POST /api/ai/role-agent/analyses` 已标记 `@Deprecated`，仅保留过渡兼容期，新接入请统一使用 `/async` + SSE/轮询。

### 核心设计要点

- **L2 极速编排与回退开关**：`AI_AGENT_DETERMINISTIC_FACTS_ENABLED` 默认 `true`，由 `DeterministicFactCollector` 在有界并发（默认 `<= 2`）下执行纯只读 SQL 取证（0 LLM）与条件 RAG，交由单次结构化作者渲染；设为 `false` 可一键回退至 Supervisor + 专家图模式。`ai.agent.graph.parallel-graph-enabled` 当前保持 `false`。
- **双层视图契约与非管理员脱敏**：
  - 所有角色统一渲染确定性事实装配的 `BusinessDashboardView`（纯 SVG/CSS 指标卡、柱图、风险条与行动清单）；
  - 非管理员（学员/教练/驾校）调用 `GET /api/ai/agent-runs/{id}` 时，服务端自动裁剪 `graphId`、`orchestration`、`trajectory`、`toolTrace`、`modelName`、`modelAudit`、`adminDiagnostics` 等技术字段，并通过 `NonAdminNarrativeSanitizer` 清洗内部术语；
  - 管理员可访问专属诊断接口 `GET /api/admin/agent-observability/runs/{runId}` 与 `AdminDiagnosticView`（阶段耗时瀑布、Token 分口径账本、节点轨迹）。
- **四角色动态模型管理**：`AI_AGENT_MODEL_CONFIG_ENABLED` 默认 `true`，配置权威在表 `sys_agent_model_config`；运行前锁定快照修订，不影响在途任务与首页问答/RAG；设为 `false` 立即回退环境变量 `ai.agent.model.*`。
- **完整其他 AI 接口**：
  - 知识库索引：`GET /api/ai/rag/status`、`POST /api/ai/rag/index`（仅管理员）、`POST /api/ai/rag/search`（登录可用）
  - 会话历史：`POST/GET /api/ai/conversations`、`GET /api/ai/conversations/{id}/messages`
  - 运行记录与实时流：`GET /api/ai/agent-runs`、`GET /api/ai/agent-runs/{id}`、`GET /api/ai/agent-runs/{id}/events`

---

## 配置参考

完整五层优先级与 Java 消费者映射见 [ADR-0003：配置分层优先级与权威变量清单](docs/adr/0003-configuration-catalog.md)，本地模板见 `.env.example`，部署模板见 `deploy/.env.deploy.example`。

### 关键后端环境变量

| 类别 | 变量名 | 默认值 / 说明 |
| --- | --- | --- |
| 数据库与迁移 | `SPRING_DATASOURCE_URL` / `USERNAME` / `PASSWORD`、`FLYWAY_ENABLED` | Flyway 默认 `true` |
| 缓存与 Redis | `SPRING_CACHE_TYPE`、`REDIS_HOST` / `PORT` / `DATABASE` / `PASSWORD` | 本地默认 `simple`，Compose 默认 `redis` |
| 安全 | `JWT_SECRET`、`JWT_EXPIRE_MINUTES`、`APP_CORS_ALLOWED_ORIGINS` | `JWT_SECRET` 必须 ≥32 字节；CORS 默认拒绝空来源 |
| 首页问答与 RAG | `DASHSCOPE_API_KEY`、`DASHSCOPE_CHAT_BASE_URL`、`AI_CHAT_MODEL`、`AI_EMBEDDING_MODEL`、`AI_RAG_ENABLED`、`MILVUS_HOST` / `PORT`、`RAG_COLLECTION`、`RAG_MIN_SCORE` | 本地 `AI_RAG_ENABLED=true`，Compose 默认 `false`（省内存）；模型默认 `qwen-plus` / `text-embedding-v4` |
| Agent 开关与编排 | `AI_AGENT_ENABLED`、`AI_ROLE_AGENTS_ENABLED`、`AI_ROLE_AGENT_{COACH,SCHOOL,ADMIN}_ENABLED`、`AI_AGENT_DETERMINISTIC_FACTS_ENABLED`、`AI_AGENT_STREAM_PROGRESS_ENABLED`、`AI_AGENT_STRUCTURED_AUTHOR_ENABLED` | 均默认 `true`；`AI_AGENT_PARALLEL_GRAPH_ENABLED` 默认 `false` |
| 动态模型管理 | `AI_AGENT_MODEL_CONFIG_ENABLED`、`AI_AGENT_CONFIG_MASTER_KEY`、`AI_AGENT_CONFIG_KEY_VERSION`、`AI_AGENT_CONFIG_LEGACY_MASTER_KEYS`、`AI_AGENT_MODEL_ALLOWED_HOSTS`、`AI_AGENT_MODEL_{PROVIDER,BASE_URL,API_KEY,NAME}` | `AI_AGENT_MODEL_CONFIG_ENABLED` 默认 `true`；默认回退 `DASHSCOPE_NATIVE` + `qwen-plus` |
| 限流与输入预算 | `AI_RATE_LIMIT_ENABLED`、`AI_CHAT_REQUESTS_PER_WINDOW`、`AI_AGENT_REQUESTS_PER_WINDOW`、`AI_ROLE_AGENT_REQUESTS_PER_WINDOW`、`AI_ADMIN_MODEL_TEST_REQUESTS_PER_WINDOW` | 默认开启，按登录用户限流 |
| 第三方集成 | `YDT_INTEGRATION_AMAP_KEY`、`YDT_INTEGRATION_AMAP_SECRET` | 高德 Web 服务地理编码与路线规划 |

### 前端环境变量（`vue/.env.development` / `vue/.env.production`）

- `VITE_BASE_URL=/api`
- `VITE_AMAP_KEY`：高德地图 JS API Key
- `VITE_AMAP_SECURITY_JS_CODE`：高德地图安全密钥

---

## 项目结构

```text
DrivingTest-snapshot/
├── .env.example                           # 本地后端环境变量模板
├── README.md                              # 项目说明（本文件）
├── AGENTS.md / CODEBUDDY.md               # 工程纪律、不可破坏约束与演进交接入口
├── database/
│   ├── jiakao_yidiantong.sql              # 历史全量建表与种子数据脚本（不入 Flyway）
│   ├── migrations/                        # Flyway 唯一迁移目录（V20260101–V20261208 + 应急回滚 R*.sql）
│   └── tools/                             # 基线结构提取等辅助工具
├── deploy/                                # Docker Compose、Nginx 与部署配置模板
├── docs/
│   ├── adr/                               # 架构决策记录（ADR-0001 ~ ADR-0003）
│   ├── ops/                               # 运维手册（含动态模型主密钥轮换 Runbook）
│   ├── refactor-specs/                    # 重构规格文档（SPEC-00 ~ SPEC-06）
│   └── superpowers/evidence/              # 各阶段与五角色实测修复验收证据报告
├── scripts/                               # build-all / build-backend / build-frontend / check-env
├── springboot/
│   ├── pom.xml                            # Maven 构建与 golden-eval 评测 Profile
│   └── src/main/
│       ├── java/com/jiakao/ydt/
│       │   ├── agent/                     # assembly / contract / dashboard / failure / graph /
│       │   │                              # model / modelconfig / observability / role / scope / service / sse / tool
│       │   ├── ai/                        # 首页问答、会话历史、运行查询与非管理员文案脱敏
│       │   ├── common/                    # 统一响应 R<T>、角色常量、全局异常处理
│       │   ├── config/                    # Security、Redis、MyBatis、AI 客户端配置
│       │   ├── controller/                # REST API 控制器
│       │   ├── dto/ / entity/ / mapper/   # 数据模型与 MyBatis-Plus Mapper
│       │   ├── rag/                       # 题库 RAG 索引、Milvus 检索与上下文装配
│       │   ├── security/                  # JWT 校验、token_version 吊销与认证上下文
│       │   └── service/                   # 业务查询与写路径 CommandService
│       └── resources/
│           ├── agent-graphs.yml           # 四角色图拓扑、共享写作契约与角色卡
│           ├── application.yml            # 后端默认配置
│           └── logback-spring.xml         # 日志配置
└── vue/
    ├── package.json
    ├── vite.config.js
    ├── public/images/exam-routes/         # 本地矢量考场示意图等静态资源
    └── src/
        ├── api/                           # 后端接口封装与请求拦截
        ├── assets/                        # 全局样式与设计 Token
        ├── components/                    # 业务组件、shadcn-vue 工作台原语、纯 SVG/CSS 看板与诊断组件
        ├── features/                      # 按领域组织的 Composables（AI/SSE/模考/首页/工作台主题）
        ├── layout/                        # 路由驱动的多角色侧边栏主布局
        ├── lib/                           # 工具函数
        ├── router/                        # 单一路由元数据定义与权限守卫
        ├── stores/                        # Pinia 状态管理
        ├── utils/                         # 统一中文标签映射、地图加载与跨账号缓存清理
        └── views/                         # 公共页面与四角色工作台视图
```

---

## 常用命令与测试

### 一键全量构建与检验

```bash
# 后端测试 + 打包、前端 npm ci + 测试 + 构建（产出 artifacts/backend.jar 与 artifacts/frontend-dist/）
./scripts/build-all.sh

# 单独构建或校验环境
./scripts/build-backend.sh
./scripts/build-frontend.sh
./scripts/check-env.sh --mode local --env-file .env
```

### 后端测试与黄金集评测

```bash
cd springboot
mvn -B test                                # 全量单元与集成测试（默认离线）
mvn -B package -DskipTests                 # 打包可执行 Spring Boot JAR
mvn -B -Pgolden-eval test                  # -Xmx448m 冻结黄金集 v1（104 条）离线评测
```

> 真实在线 DashScope / 双协议连通验收默认跳过，需按需在临时 Shell 注入 `RUN_REAL_DASHSCOPE_TESTS=true` 与有效密钥运行（详见 [Agent 图编排说明](docs/agent-supervisor-graph-readme.md)）。

### 前端开发与测试

```bash
cd vue
npm run dev                                # 本地开发服务器（:5173）
npm run test                               # 全量 Vitest 单元测试
npm run build                              # 生产构建（产出 vue/dist/）
npm run preview                            # 本地预览生产构建
npm run test:e2e                           # Playwright 端到端测试
```

---

## 测试账号（演示种子数据）

| 角色 | 用户名 | 默认密码 | 说明 |
| --- | --- | --- | --- |
| 管理员 | `admin` | `123456` | 全平台治理、模型配置与运行诊断 |
| 驾校 | `school_001` | `123456` | 本校招生、账号、考场审核与驾校助手 |
| 教练 | `coach_101` | `123456` | 名下学员、约车签到与教学助手 |
| 学员 | `student_501` | `123456` | 模拟考试、错题巩固、约车报考与学车助手 |

---

## 接口约定

所有业务 JSON 接口遵循 HTTP `200` + `R<T>` 统一信封契约（详见 [ADR-0002](docs/adr/0002-http-200-unified-envelope.md)）：

```json
{
  "code": 0,
  "message": "成功",
  "data": {}
}
```

受保护接口需在请求头携带 `Authorization: Bearer <token>`；所有 AI 请求响应均携带 `X-Request-Id` 便于日志链路关联（日志与轨迹严禁记录 API Key、JWT、SQL 或完整 Prompt）。

---

## 延伸文档与验收证据

- **架构决策记录（ADR）**
  - [ADR-0001：单实例架构边界与水平扩展前置条件](docs/adr/0001-single-instance-and-scaling-prerequisites.md)
  - [ADR-0002：HTTP 200 统一业务信封响应契约](docs/adr/0002-http-200-unified-envelope.md)
  - [ADR-0003：配置分层优先级与权威变量清单](docs/adr/0003-configuration-catalog.md)
- **运维与 AI 专题**
  - [四角色动态模型主密钥轮换运维手册](docs/ops/agent-model-key-rotation-runbook.md)
  - [Agent 图编排架构与真实在线验收说明](docs/agent-supervisor-graph-readme.md)
  - [阶段 6 契约统一与结构收敛验收报告](docs/superpowers/evidence/2026-12-14-stage6-verification.md)
  - [五角色真实工作台走查 P0/P1/P2 修复验收报告](docs/superpowers/evidence/2026-12-19-five-role-audit-fixes.md)

---

## 常见问题

- **启动报 `JWT_SECRET` 校验失败**：系统强制要求至少 32 字节非空随机密钥，请在环境变量或 `.env` 中配置后重启。
- **前端请求返回 `401` / `403`**：检查是否已携带有效 `Authorization: Bearer <token>`（修改账号状态或权限变更会递增 `token_version` 使旧 Token 立即失效，重新登录即可）；越权页面访问会被前端路由守卫重定向至当前角色默认首页。
- **首页 AI 问答没有题库引用（`sources`）**：先通过管理员账号调用 `GET /api/ai/rag/status` 确认进程内 `enabled=true` 且 Milvus 连通、科目一/四索引均已完成；Milvus 不可用时首页问答会返回 `RAG_UNAVAILABLE` 并自动降级为纯模型回答。
- **动态模型配置页面无法保存新 Key**：确认后端已配置合法的 32 字节 Base64 `AI_AGENT_CONFIG_MASTER_KEY`；若仅使用环境变量回退模型，全局卡片会显示 `Key: 已配置 (ENV)` 并支持直接发起连通性测试。
- **地图定位或路线规划不可用**：核对前端 `VITE_AMAP_KEY` / `VITE_AMAP_SECURITY_JS_CODE` 及后端 `YDT_INTEGRATION_AMAP_KEY` / `YDT_INTEGRATION_AMAP_SECRET` 是否已正确配置。
