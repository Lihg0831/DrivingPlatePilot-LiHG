# 驾考知识库索引与 RAG 检索设计

**状态：** 已获用户确认，作为第二阶段实现依据

## 目标

在现有驾考 Spring Boot 单体应用中增加驾考题库的向量索引和检索能力，为后续把检索证据接入 AI 问答和驾考 Agent 做准备。本阶段不拆分 AI 服务，不引入 MCP，不改变现有 `/api/ai/chat` 的行为。

## 已确认约束

- AI、RAG、Milvus 与驾考后端运行在同一个 Spring Boot 进程中。
- 不使用 MCP；工具调用边界留给后续本地 Tool 设计。
- RAG 默认关闭，不能因为 Milvus 或 DashScope 不可用而影响普通后端启动。
- MySQL 中的 `biz_question` 是运行时题库的唯一事实源。
- Excel 只作为题库导入来源，不能成为另一套独立索引数据源。
- 用户数据隔离和用户身份由现有 Spring Security/JWT 负责。

## 方案选择

### 方案 A：数据库主索引，管理员显式触发（采用）

从 `biz_question` 读取题目，管理员通过后端接口触发全量或按科目索引；检索接口面向登录用户开放。索引过程使用稳定题目 ID，实现重复执行时的更新语义。

优点是数据来源与模拟考试、错题本一致，索引不会产生题目分叉；索引耗时和 Embedding 成本由管理员可控；RAG 关闭时不会引入外部依赖。缺点是首次使用前需要显式执行一次索引。

### 方案 B：应用启动时自动索引

启动时自动读取题库并调用 Embedding。操作简单，但会让应用启动依赖 Milvus 和 DashScope，重复启动还可能产生不必要的调用成本，不适合当前单体应用的默认运行方式。

### 方案 C：直接读取 Excel 建库

能够快速演示，但 Excel 与数据库会成为两套事实源；题库经过后台新增、修改或删除后，向量库可能继续保留旧内容，不采用。

## 数据模型

### 知识片段

每道 `BizQuestion` 生成一个原子知识片段，不对题目任意截断或按普通文档段落拆分。文本按固定字段顺序构造：

```text
[驾考题库]
科目：科目一/科目四
题型：单选/判断/多选
章节：...
题目：...
选项：A. ...；B. ...；C. ...；D. ...
答案：...
解析：...
```

缺失的选项、章节或解析不写入伪造内容。答案和解析保留在检索证据中，使后续回答能够解释题目；本阶段搜索接口返回证据，尚不负责生成最终自然语言答案。

### Milvus collection

使用配置项 `rag.collection`，默认值为 `ydt_driving_knowledge`。collection 的字段固定为：

| 字段 | 类型 | 用途 |
| --- | --- | --- |
| `id` | VarChar，主键 | 稳定文档 ID，格式 `question:{questionId}` |
| `vector` | FloatVector | DashScope `text-embedding-v4` 向量，默认 1024 维 |
| `question_id` | Int64 | 回溯 MySQL 题目 |
| `subject` | Int8 | 1 或 4，支持过滤 |
| `q_type` | Int8 | 题型 |
| `chapter` | VarChar | 章节过滤和展示 |
| `content` | VarChar | 结构化知识片段 |
| `metadata` | JSON | `sourceType`、`sourceTable`、`contentHash` 等扩展信息 |

向量索引使用余弦相似度，优先采用适配当前 Milvus SDK 的 `IVF_FLAT`；索引参数通过常量集中管理。应用启动或首次操作时检查 collection 和 schema，若已存在但 schema 不兼容则返回明确错误，不自动删除用户数据。

## 运行流程

### 索引流程

1. 管理员调用索引接口，传入可选 `subject` 和 `rebuild`。
2. 服务从 `biz_question` 查询题目，并过滤无效题目。
3. 文档构造器生成内容、稳定 ID 和元数据。
4. 以小批量调用 DashScope Embedding，避免单次请求过大。
5. 对对应稳定 ID 删除旧向量后写入新向量；`rebuild=true` 时先清理本次范围内的旧题目向量。
6. flush/load collection，返回读取数量、成功数量、失败数量和 collection 名称。

索引应尽量批量处理，但单道题失败不能默默算作成功。错误结果需要带失败数量和首个可定位的错误原因；必要时整批终止并保留已写入的稳定 ID，下一次索引可以安全重试。

### 检索流程

1. 登录用户调用检索接口，服务校验 query 非空。
2. 对 query 生成 Embedding。
3. 根据可选 `subject` 构造 Milvus 标量过滤条件。
4. 以 `topK` 搜索，限制在配置允许范围内，并过滤低于 `rag.min-score` 的结果。
5. 将题目 ID、科目、章节、相似度、文本和元数据返回。

检索服务只返回知识证据，不接收或查询任意用户 ID，也不把用户身份字段交给模型。后续 Agent 查询用户模拟考试和错题数据时，继续从 `SecurityUser` 获取当前用户。

## Spring Boot 边界

### 配置开关

- `ai.rag.enabled` / `AI_RAG_ENABLED`：默认 `false`。
- `dashscope.api.key` / `DASHSCOPE_API_KEY`：仅在启用索引或检索时需要。
- `dashscope.embedding.model`：默认 `text-embedding-v4`。
- `milvus.*`：连接地址、认证、数据库和超时。
- `rag.collection`、`rag.top-k`、`rag.min-score`、向量维度和批大小：统一由配置承载。

Milvus client、Embedding client、索引服务和检索服务使用条件化装配或延迟初始化。关闭 RAG 时不能连接 `localhost:19530`，普通 `OpenAiChatService` 仍按现有 OpenAI 兼容配置工作。

### HTTP 接口

```text
POST /api/ai/rag/index
```

仅管理员可调用。请求体允许 `subject`（空表示全量）和 `rebuild`，响应返回索引统计。

```text
POST /api/ai/rag/search
```

登录用户可调用。请求体包含 `query`、可选 `subject` 和 `topK`，响应返回检索证据列表。

现有 `POST /api/ai/chat` 不在本阶段改造；第三阶段再由意图路由决定是否调用 RAG，并将证据以受控上下文注入模型。

## 错误处理

- RAG 未启用：返回明确的业务错误，不尝试连接 Milvus。
- DashScope key 缺失：返回配置错误，不打印完整密钥。
- Milvus 不可达、collection 缺失或 schema 不匹配：返回可操作的基础设施错误。
- query 为空、subject 非 1/4、topK 超出范围：返回参数错误。
- 无检索结果：返回空列表和检索状态，不编造题目内容。

不复制运维 Agent 项目中 application.yml 的真实密钥；所有密钥只从环境变量或外部配置读取。

## 测试与验收

### 离线自动化测试

- 文档构造覆盖单选、判断、多选、缺失选项和缺失解析。
- 稳定 ID、content hash 和重复索引输入保持确定性。
- 检索请求校验空 query、非法 subject、topK 边界和最小相似度。
- RAG 关闭时不创建 Milvus/Embedding 运行时客户端。
- 索引/检索服务通过可替换的 Embedding 和向量存储接口测试成功、部分失败和基础设施异常。

### 真实环境验收

在设置 `AI_RAG_ENABLED=true`、`DASHSCOPE_API_KEY` 并启动 Milvus 后：

1. 管理员全量索引成功，统计数量与 `biz_question` 有效题目数量一致。
2. 对具体题干或章节关键词检索，返回对应题目且相似度大于阈值。
3. 指定科目 1/4 后不返回另一科目。
4. 重复执行索引不会产生重复文档。
5. 关闭 RAG 后 Spring Boot 不依赖 Milvus 仍可启动。

