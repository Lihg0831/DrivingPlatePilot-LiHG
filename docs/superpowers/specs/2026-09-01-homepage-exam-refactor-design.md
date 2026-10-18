# 首页与科目一/科目四答题体验重构设计

**日期：** 2026-09-01
**状态：** 已完成设计讨论，待 spec 文件审阅
**范围：** Vue 公共首页、科目一/科目四模拟考试界面，以及实现即时练习反馈所需的最小后端配套

## 1. 目标

重构驾培服务管理平台的公共首页，使游客和学员能够快速理解平台价值并完成下一步行动，同时保留现有首页中的全部业务模块：学车流程、科目一/科目四模拟考试、AI 助手、驾校与教练榜单、学员评价、报名与评价入口。

重构考试体验，使科目一和科目四支持更清晰的桌面端答题工作区、移动端适配、答题卡、收藏/标记、练习模式即时判题解析和实战模拟交卷后逐题反馈。

## 2. 已确认的产品决策

- 首页继续承载流程、考试、AI、驾校榜单、报名和评价全部模块。
- 首屏主任务优先级为：
  1. 开始科目一/科目四练题。
  2. 找驾校并查看报名信息。
  3. 使用 AI 咨询学车问题。
- 首页视觉采用“智能进度台”的信息结构，混合“深色驾驶舱”的深蓝与青绿色行动色。
- 首页桌面端优先，手机端兼容。
- 首页首屏使用真实驾培场景图片，主体为学员与教练在车内练习；图片优先落到项目本地。
- 游客与登录学员共用同一首页，但首屏内容按身份适配。
- 练习模式使用“选择答案 → 点击确认答案 → 显示反馈”的节奏。
- 随机练习和顺序练习即时显示对错、正确答案和解析。
- 实战模拟在作答期间不显示对错，交卷后统一显示逐题结果。
- 桌面答题页采用“题目区 + 右侧答题卡”的 A 型布局；移动端答题卡进入抽屉。
- 学员收藏和标记保存到服务端；游客收藏和标记保存到 `localStorage`。
- 允许对后端做最小配套扩展，但不改变现有考试会话的防泄题约束。

## 3. 现状与约束

### 3.1 技术栈

- Vue 3 Composition API
- Vite
- Element Plus
- Pinia
- Axios
- Vitest + `@vue/test-utils`
- Spring Boot + MyBatis-Plus
- 现有考试接口：`/mock-exams/start`、`/mock-exams/submit`、`/mock-exams/progress`，以及对应的公开接口

### 3.2 现有数据模型

`BizQuestion` 已包含以下字段：

- `subject`
- `qType`
- `title`
- `optionA` 至 `optionD`
- `answer`
- `analysis`
- `imageUrl`
- `chapter`

当前 `QuestionExamVO` 不包含 `answer` 和 `analysis`，这是有意的防泄题设计。当前 `MockExamResultVO` 只返回考试汇总，`BizMockExam.detailJson` 保存部分逐题结果，但不保证包含解析。

### 3.3 现有首页数据

首页已经使用以下数据能力：

- `schoolsPublic()`
- `schoolsPublicRankings()`
- `coachesPublicRankings()`
- `reviewsPublicRecent()`
- `schoolPublicDetail()`
- `coachesPublicBySchool()`
- `studentEnrollment()`
- `studentEnroll()`
- `studentReview()`
- `AiChatPanel`

学员的 `learningStage`、`canSubmitReview` 等个人属性通过 `UserProfileVO` 进入 Pinia 用户状态。错题数量和最近成绩可复用 `wrongBookPage()` 与 `mockRecords()` 查询，不新增虚构的“今日完成度”数据。

## 4. 用户体验设计

### 4.1 首页信息架构

首页由上到下保持以下顺序：

1. 固定顶部导航
2. 首屏主视觉与身份化行动
3. 学车流程
4. 科目一/科目四模拟考试入口
5. AI 学车助手
6. 驾校评分榜、教练评分榜与最新评价
7. 报名与评价
8. 页脚

首页仍为单页门户，导航使用锚点滚动。点击开始练题后打开全屏考试专注模式，答题完成或放弃后返回原首页位置。

### 4.2 顶部导航

桌面端导航展示：

- 首页
- 学车流程
- 模拟考试
- AI 助手
- 驾校榜单
- 我的报名

“我的报名”对学员显示；游客和其他角色看到公共报名入口或登录提示。右侧保留登录、注册、驾校入驻、进入工作台和退出等身份操作。

手机端顶部保留品牌、登录/工作台操作和横向可滚动的关键锚点；答题专注模式下使用独立的考试顶部栏。

### 4.3 首屏

#### 游客状态

- 主标题强调从练习到拿证的路径清晰可见。
- 主按钮：开始科目一练习。
- 次按钮：找驾校。
- 辅助入口：AI 公开咨询、注册保存成绩。
- 指标只展示真实公共数据，例如驾校数、教练数、评价数。

#### 学员状态

- 主按钮：开始科目一练习或巩固错题，根据错题数量选择更合适的行动文案。
- 次按钮：查看报名或找驾校。
- 展示真实个人信息：当前学习阶段、待巩固错题数量、最近一次模拟考试成绩、报名驾校/教练状态。
- 不在本次范围内实现跨刷新恢复未完成考试，因此不使用“恢复上次考试”作为承诺性文案。

#### 其他登录角色

保留公共首页和公开考试入口，但不展示学员私有指标；AI 和工作台入口按角色权限显示。

### 4.4 学车流程

使用四阶段横向进度轨道替代单纯折叠列表：

- 科目一：道路交通安全法律、法规和相关知识
- 科目二：场地驾驶技能
- 科目三：道路驾驶技能
- 科目四：安全文明驾驶常识

学员状态高亮当前阶段，游客高亮第一阶段但标注为“了解流程”，避免误认为这是个人真实进度。桌面端横向排列，手机端支持横向浏览；点击阶段可展开说明。

### 4.5 模拟考试入口

用两个明确的科目入口展示：

- 科目一：100 题、45 分钟实战模拟；练习模式支持自定义题量。
- 科目四：50 题、45 分钟实战模拟；练习模式支持自定义题量。

入口卡片只负责选择科目和进入配置/专注模式，不在首页直接展开完整题目，以保持首页纵向浏览效率。

### 4.6 AI 区域

继续复用 `AiChatPanel.vue` 的对话记录、创建会话、历史消息和快捷提问能力。首页只负责容器、身份标签和快捷问题传递：

- 游客：公开驾考知识、报名流程、驾校选择
- 学员：个人学习阶段、错题、考试准备、预约建议
- 教练、驾校、管理员：沿用现有角色化提示

AI 区域使用深蓝背景与青绿色行动色，与首屏和考试顶部形成统一的产品识别。

### 4.7 驾校、教练与评价

保留现有公共数据接口和详情弹窗能力，但改为更适合扫描的榜单 section：

- 首屏附近展示排名前几项与评分/评价数量
- 支持查看完整榜单
- 保留学校详情、教练团队、地址、电话、价格和工作时间
- 最新评价以可读的评价摘要展示，保留时间与评分
- 单个榜单请求失败只影响对应榜单，不影响首页其他模块

### 4.8 报名与评价

`enroll` section 始终存在：

- 游客：展示报名价值、注册/登录入口和驾校选择引导
- 学员未报名：展示驾校、教练、手机、邮箱表单
- 学员已报名：展示驾校、教练、报名时间和联系方式
- 可评价学员：展示驾校与教练评分表单
- 已评价学员：展示已完成提示
- 其他角色：展示公共报名说明，不展示学员私有表单

## 5. 视觉系统

### 5.0 选定的前端设计方法

本项目采用一套适合驾培服务平台的组合方法：

- **任务中心化门户**：首屏围绕“开始练题”和“找驾校”组织内容，其他服务按任务顺序展开。
- **渐进式信息披露**：首页先给出可执行入口，再通过流程、榜单、评价和报名 section 提供详情；考试页先呈现题目，再按状态展示解析和结果。
- **状态驱动学习界面**：把 setup、active、feedback、result 作为明确的 UI 状态，答题卡同时反映未答、已答、已反馈、当前和标记。

这套方法与当前 Vue 3 + Element Plus 组件体系兼容，使用现有图标和表单能力，不新增 UI 框架，也不把公共门户强行改造成后台管理看板。

### 5.1 色彩 tokens

```text
--ydt-ink: #152B42
--ydt-navy: #0B2034
--ydt-navy-soft: #12344E
--ydt-blue: #4F7CF2
--ydt-mint: #45C9A7
--ydt-orange: #F2AD61
--ydt-danger: #D96C6C
--ydt-page: #F4F7FA
--ydt-surface: #FFFFFF
--ydt-border: #DBE5ED
--ydt-muted: #7890A4
```

颜色语义：深蓝承载品牌和专注场景，蓝色承载主要交互，青绿色承载开始/完成/正确，橙色承载提醒，红色只用于错误和危险操作。

### 5.2 布局与排版

- 公共首页内容最大宽度约 1200px。
- 桌面端为默认设计基准，建议在 1200px、900px、640px 处设置响应式调整。
- 主要卡片圆角不超过 8px。
- section 使用横向内容带，避免“卡片套卡片”。
- 首屏标题使用产品级标题尺寸，但内部模块使用紧凑的工作台标题。
- 不使用随视口宽度连续缩放的字体；在断点处调整字号。
- 文本和按钮必须在桌面与手机端完整容纳，长文本允许换行。
- 继续支持 `prefers-reduced-motion`，关闭数字递增、入场和非必要状态动画。

### 5.3 主视觉素材

新增一张项目本地的真实驾培场景位图，建议路径为 `vue/src/assets/imgs/home-hero.jpg`。主体为学员与教练在车内练习，画面清晰、自然光、主体可辨识，不使用模糊、纯氛围或无法表达驾培服务的背景图。

图片需要：

- 使用 `loading="eager"` 或首屏优先加载策略
- 提供描述性 `alt`
- 设置明确的容器比例，防止加载前后布局跳动
- 加载失败时保留深蓝色区域与可读文本
- 若使用外部来源，下载到项目本地并记录来源/许可信息

## 6. 前端架构

### 6.1 页面编排

`vue/src/views/HomePage.vue` 只负责：

- 恢复公开页上的登录身份
- 按身份加载首页数据
- 维护锚点滚动和 section 引用
- 维护驾校详情、报名、评价等页面级弹窗状态
- 将数据和事件传给首页 section 组件

它不负责题目选择、答案判定、收藏标记或考试计时。

### 6.2 首页组件

新增或拆分以下组件，具体保持现有命名风格：

- `vue/src/components/home/HomeHero.vue`
  - Props：身份、用户昵称、学习阶段、错题数量、最近成绩、报名信息
  - Emits：`start-practice`、`find-school`、`open-workspace`
- `vue/src/components/home/LearningFlowSection.vue`
  - Props：学习阶段、是否学员
  - Emits：阶段展开/收起
- `vue/src/components/home/ExamHub.vue`
  - Props：是否游客、科目入口配置
  - Emits：`start-exam(subject, mode)`
  - 负责打开全屏专注考试容器
- `vue/src/components/home/HomeAiSection.vue`
  - 复用 `AiChatPanel`，传递角色说明和快捷问题
- `vue/src/components/home/SchoolDiscoverySection.vue`
  - 负责榜单、评价、详情打开、分页和局部重试
- `vue/src/components/home/EnrollmentSection.vue`
  - 负责游客引导、学员报名状态、表单与评价

原有 `AiChatPanel.vue`、驾校详情数据和报名/评价 API 继续复用。

### 6.3 考试组件

保留 `vue/src/components/MockExamPanel.vue` 作为外部兼容入口或状态容器，并将展示职责拆分为：

- `vue/src/components/mock/MockExamSetup.vue`
  - 科目、随机/顺序/实战模式、题量、起始题号
- `vue/src/components/mock/ExamWorkspace.vue`
  - 考试顶部栏、题目区、答题卡、底部操作
- `vue/src/components/mock/ExamQuestion.vue`
  - 题干、图片、单选/判断/多选选项
- `vue/src/components/mock/ExamAnswerSheet.vue`
  - 题号网格、状态图例、筛选/跳题
- `vue/src/components/mock/ExamFeedback.vue`
  - 正误、正确答案、解析、重新确认
- `vue/src/components/mock/ExamResult.vue`
  - 得分、及格状态、正确数、用时、逐题结果筛选

考试状态逻辑放入：

- `vue/src/features/mock/useMockExamSession.js`

收藏/标记逻辑放入：

- `vue/src/features/mock/questionActions.js`

### 6.4 状态模型

`useMockExamSession` 至少维护：

```js
{
  phase: 'SETUP' | 'ACTIVE' | 'RESULT',
  sessionId: '',
  subject: 1 | 4,
  mode: 'RANDOM' | 'SEQUENTIAL' | 'SIMULATION',
  startedMode: 'RANDOM' | 'SEQUENTIAL' | 'SIMULATION',
  questions: [],
  currentIndex: 0,
  answers: {},
  confirmed: {},
  feedbackByQuestion: {},
  favoriteByQuestion: {},
  markedByQuestion: {},
  remainingSec: 0,
  result: null,
  submitting: false,
  checking: false,
  error: null,
}
```

规则：

- 切换题目前保存当前答案。
- 未选择答案时禁用“确认答案”。
- 练习题确认后锁定当前反馈；返回修改答案后清除该题确认状态，需再次确认。
- 实战模拟允许回看、修改、收藏和标记，不显示正确答案。
- 计时器只在实战模拟启动后运行，时长为 45 分钟；时间到自动交卷。
- 最后一题练习反馈完成后显示“完成练习”或“查看结果”，不直接跳过反馈。
- 放弃考试清理内存会话，但不清理游客或学员的收藏/标记。

## 7. 后端接口与持久化设计

### 7.1 即时判题接口

新增两条接口：

```text
POST /mock-exams/public/check
POST /mock-exams/check
```

请求：

```json
{
  "sessionId": "opaque-session-token",
  "subject": 1,
  "questionId": 123,
  "userAnswer": "B"
}
```

响应：

```json
{
  "questionId": 123,
  "userAnswer": "B",
  "correct": true,
  "correctAnswer": "B",
  "analysis": "倒三角形边框代表减速让行。",
  "chapter": "交通标志"
}
```

安全约束：

- `sessionId` 必须存在、未过期、状态为 `ACTIVE`。
- `subject` 必须与会话一致。
- `questionId` 必须属于服务端保存的题目快照。
- 练习检查只允许 `RANDOM` 和 `SEQUENTIAL` 模式。
- `SIMULATION` 会话拒绝 check，避免模拟过程中泄露答案。
- 游客使用 `userId = null` 的公开会话校验；学员接口必须校验会话归属。
- `start` 仍不返回 `answer`、`analysis`。
- 返回的 `analysis` 为空时，前端展示“暂无解析”，不伪造解释。

实现建议：新增 `MockAnswerCheckRequest`、`MockAnswerCheckVO`，在 `MockExamService` 中复用当前的答案规范化与会话校验逻辑；新增控制器方法和服务测试。

### 7.2 交卷结果扩展

扩展 `MockExamResultVO`，增加 `details`：

```json
{
  "id": null,
  "subject": 1,
  "score": 80,
  "totalCount": 10,
  "correctCount": 8,
  "durationSec": 620,
  "passed": false,
  "createTime": "2026-09-01T10:00:00",
  "details": [
    {
      "questionId": 123,
      "userAnswer": "A",
      "correctAnswer": "B",
      "correct": false,
      "title": "这个标志表示什么？",
      "analysis": "倒三角形边框代表减速让行。",
      "chapter": "交通标志"
    }
  ]
}
```

`detailJson` 继续保存服务端结果，并补充 `analysis`、`chapter`、`title`。解析旧记录时允许缺少这些字段，前端以空值和“暂无解析”兼容显示。

实战结果页支持筛选：全部、错题、标记题；错误题优先展示解析。

### 7.3 收藏与标记

新增学员专用接口：

```text
PUT /mock-exams/actions
```

请求：

```json
{
  "sessionId": "opaque-session-token",
  "subject": 1,
  "questionId": 123,
  "favorite": true,
  "marked": false
}
```

响应返回当前题目状态：

```json
{
  "questionId": 123,
  "favorite": true,
  "marked": false
}
```

考试开始响应 `MockStartResponse` 增加可选 `actions` 字段，返回当前会话题目对应的学员动作状态；游客返回空对象。这样开始考试后不需要额外请求 100 个题目的状态。

建议新增表 `biz_question_action`：

```sql
CREATE TABLE biz_question_action (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  question_id BIGINT NOT NULL,
  favorite TINYINT NOT NULL DEFAULT 0,
  marked TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME NOT NULL,
  update_time DATETIME NOT NULL,
  UNIQUE KEY uk_user_question (user_id, question_id),
  KEY idx_question_action_user (user_id)
);
```

当 `favorite` 和 `marked` 都为 false 时可以删除记录，减少无效数据。接口必须校验当前登录用户为学员，并校验题目属于当前会话；数据库唯一键保证重复点击不会产生多条记录。

游客使用版本化本地键：

```text
ydt_question_actions_v1
```

本地结构为 `{ [questionId]: { favorite: boolean, marked: boolean } }`，解析损坏数据时清空该键并继续使用，不阻塞考试。

### 7.4 首页个人信息

本次不新增独立首页统计接口。学员首屏复用：

- Pinia 中的 `UserProfileVO.learningStage`
- `studentEnrollment()`
- `wrongBookPage({ current: 1, size: 1 })`
- `mockRecords({ current: 1, size: 1 })`

个人请求只在学员身份确认后执行，并使用 `Promise.allSettled` 或等价的逐项错误隔离。报名信息、错题数量、最近成绩分别显示骨架、空状态或重试，不阻塞主行动按钮。

## 8. 错误处理与可访问性

### 8.1 首页

- 首屏骨架和主行动不依赖榜单接口成功。
- 榜单、评价、驾校列表分别显示局部 loading 和局部空状态。
- 局部请求失败显示明确的重试按钮。
- 骨架和真实内容保持固定尺寸，避免页面跳动。
- 锚点导航使用语义按钮或链接，并保持可见焦点状态。

### 8.2 考试

- 题目加载失败：展示“重新开始”并保留 setup 配置。
- 判题请求失败：保留选择，不切换题目，显示重试。
- 保存收藏/标记失败：回滚乐观状态并提示；游客本地存储失败时仍允许继续答题。
- 交卷前若存在未答题，先展示未答数量确认。
- 放弃、交卷、自动交卷均有明确的确认或结果提示。
- 会话过期或重复交卷时停止请求，提示重新开始。
- 使用 `aria-live` 宣布判题结果、倒计时临界状态和交卷结果。
- 答题卡状态不只依赖颜色，同时使用文字、图标或 aria-label 区分。
- 键盘可完成选项选择、确认、上一题、下一题和打开/关闭答题卡抽屉。

## 9. 测试与验收

### 9.1 Vue 单元测试

新增或扩展：

- `vue/src/features/mock/useMockExamSession.test.js`
  - setup 到 active 到 result 状态切换
  - 单选、判断、多选答案规范化
  - 未选答案不能确认
  - 确认后保存反馈，回改答案后要求再次确认
  - simulation 不调用 check
  - 最后一题、放弃、计时器和自动交卷
- `vue/src/features/mock/questionActions.test.js`
  - 游客本地读写
  - 损坏 JSON 的恢复
  - favorite/marked 独立切换
- `vue/src/components/mock/ExamAnswerSheet.test.js`
  - 未答、已答、已反馈、当前、标记状态
  - 点击题号跳转
- `vue/src/components/mock/ExamFeedback.test.js`
  - 正确、错误、暂无解析、重试
- 首页相关测试
  - 游客/学员首屏内容分支
  - 公共接口部分失败时其他 section 仍渲染
  - 报名 section 对游客和学员展示不同状态

### 9.2 后端测试

新增或扩展：

- `MockExamSessionTest`
  - check 只能检查当前会话题目
  - subject 不匹配拒绝
  - 其他用户会话拒绝
  - simulation 模式 check 拒绝
  - start 不含答案和解析
  - submit details 含逐题结果和解析
- action service/controller tests
  - 学员只能写入本人记录
  - 非学员拒绝
  - 题目不属于会话拒绝
  - 重复写入保持单条记录
- migration/schema test
  - `uk_user_question` 唯一约束存在
  - favorite 和 marked 默认值正确

### 9.3 浏览器验收

使用 Playwright 或项目已有浏览器验收方式检查：

- 1440px：首屏双栏主视觉、横向流程、考试入口和全屏答题工作区无重叠
- 900px：首页 section 合理折叠，答题卡仍可用
- 390px：无横向溢出，答题卡抽屉可打开/关闭，底部操作栏不遮挡题目
- 游客可从首页开始公开考试并完成交卷
- 学员看到个人阶段、错题和最近成绩，且能进入练习
- 练习确认后显示判题和解析
- 模拟考试中不显示正确答案，交卷后显示逐题反馈
- 收藏和标记可在答题卡中看到
- 失败状态有可操作的重试或重新开始入口
- 键盘焦点、Esc、`aria-live` 和 reduced motion 行为可用

## 10. 范围外

- 不迁移 Vue、Vite、Element Plus 或 Pinia。
- 不重做后台工作台的整体视觉体系。
- 不新增跨刷新恢复未完成考试的服务端会话恢复功能。
- 不实现正式考试报名、交管平台数据同步或真实支付。
- 不把答案和解析加入 start 接口。
- 不新增与首页重构无关的业务模块或数据库清理。

## 11. 完成标准

当以下条件全部满足时，设计对应的实现视为完成：

1. 首页在游客和学员状态下均可完成首屏主任务，且所有既有业务模块仍可访问。
2. 首页使用统一深蓝/蓝色/青绿色视觉 tokens，并在桌面与手机端保持清晰层级。
3. 科目一和科目四答题页具备桌面右侧答题卡与移动端抽屉答题卡。
4. 随机/顺序练习在确认答案后得到服务端判题、正确答案和解析。
5. 实战模拟作答期间不泄露正确答案，交卷后得到逐题反馈。
6. 学员收藏/标记服务端持久化，游客收藏/标记本地持久化。
7. 关键接口和状态均有单元/接口测试，桌面、平板和手机浏览器验收通过。
8. 局部接口失败、判题失败、会话过期和重复交卷均不会造成页面白屏或丢失当前可恢复状态。
