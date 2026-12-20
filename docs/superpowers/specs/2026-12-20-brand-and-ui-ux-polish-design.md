# 品牌升级「驾考直通车」与门户/工作台 6 项 UI/UX 深度优化设计说明

- **日期**：2026-12-20
- **分支**：`feat/brand-and-ui-ux-polish`
- **范围**：纯前端品牌视觉重塑、门户交互与布局修正、工作台导航增强、管理员 Agent 诊断台布局防重叠与空间重构（零后端 API / 数据库变更，零新增 npm 依赖）

---

## 1. 意图与目标

针对用户真实使用中暴露的 6 组页面视觉与交互痛点（对应图一至图七），完成一次高完成度的 UI 视觉升级与全栈前端架构收口：

1. **去模板化品牌重塑（图一）**：告别通用小汽车图标与「驾考一点通 + AI 驾培」模板化外观，全面升级为「**驾考直通车**」及原创「**绿通路盾（Express Lane Shield）**」双色几何标识，形成统一的品牌认知。
2. **做题弹窗按阶段收敛（图二）**：消除科目一/四弹窗在配置阶段被 `1080px` 过度拉宽的割裂感，配置紧凑居中、答题从容展开。
3. **首页 AI 助手扩宽与 Markdown 渲染（图三）**：大幅扩大首页 AI 对话主区可视面积与阅读宽度，并用项目既有防 XSS 渲染器彻底消除 AI 输出中的 `**`、`-` 等原始 Markdown 符号。
4. **近期评价区消除底部留白（图四）**：修复右侧「近期评价」卡片与左侧双榜等高拉伸后中部空出一大片空白的布局断裂。
5. **工作台顶部面包屑可跳转（图五）**：让顶部「工作台 > 分组 > 当前页」具备真实页面导航能力，而非静态提示。
6. **管理员 Agent 重叠缺陷根治与诊断台重构（图六、图七）**：彻底消除运行诊断可视化页内容穿透右侧历史栏与历史分页左溢碰撞的严重重叠，为管理员诊断视图提供全宽专业视野与按需切换的历史抽屉。

### 非目标与反目标

- **非目标**：不改动任何后端 Controller/Service/SQL 接口契约，不新增第三方 npm 依赖（不引入额外 Markdown 或图表库），不改变现有角色权限边界（非管理员依旧零技术术语、零诊断台 DOM）。
- **反目标**：不得引入 `v-html` XSS 风险（所有 AI Markdown 必须经 `renderSafeMarkdown` 唯一白名单管线）；不得破坏移动端（`375px` / `768px`）与工作台浅/深双主题对比度；不得删除既有测试以换取通过。

---

## 2. 选定方案与取舍记录

### 2.1 图一：品牌名「驾考直通车」与定制标识（已选定：方案 A「绿通路盾」）

- **考虑过的方向**：
  - **方案 A（选定）：绿通路盾** — 中国高速绿底路牌盾形 + 透视双车道白线 + 琥珀金直通向上箭头。优点：强业务隐喻（「一路绿灯、一次直通」）、稳重耐看、在 `16px` Favicon 与深浅背景上均有极高辨识度。
  - 方案 B（破环舵轮）：三辐方向盘 + 45° 破环航标，动感强但在 16px 极小尺寸下线条相对细碎。
  - 方案 C（直通弯道印）：号牌圆盾 + S 弯「Z」路径，风格偏抽象印章。
- **落地细节**：
  - 重写 `vue/src/components/BrandMark.vue`：采用 `viewBox="0 0 40 40"` 原创「绿通路盾」双色矢量 SVG（使用每实例唯一 `useId()` 梯度 ID，避免同页顶栏+页脚出现重复 `<linearGradient id>` 冲突）；同时提供 `variant` prop（默认 `'color'` 原创双色绿金盾，另支持 `'mono'` 供特殊单色场景）。
  - 门户顶栏（`HomePage.vue`）：去掉外层通用绿色圆角方块容器与黄色「AI 驾培」胶囊，改为「34px 绿通路盾 + **驾考直通车** + 极简小字副标 `科一至科四 · 一站拿证`（移动端自动隐藏副标）」。
  - 门户页脚（`HomePage.vue`）、工作台侧栏（`MainLayout.vue`，去掉蓝色方框底直接展示 30px 绿通路盾 +「驾考直通车」）、登录页（`Login.vue`，卡片顶部增加 42px 绿通路盾徽标 +「驾考直通车」）、工作台过渡遮罩（`WorkspacePortalOverlay.vue`，显式传入 `variant="mono"` 与深蓝 HUD 视觉统一）、`vue/index.html`（`<title>驾考直通车</title>` + 新增 `vue/public/favicon.svg` 绿通路盾矢量图标，替换原本指向缺失文件 `/logo.png` 的 `<link rel="icon">`）。

### 2.2 图二：首页科目一/四弹窗按阶段自适应宽度

- **选定方案（唯一合理方案）**：
  - `MockExamPanel.vue` 通过 `watch(() => state.phase, (phase) => emit('phase-change', phase), { immediate: true })` 向外同步当前阶段（`'SETUP' | 'ACTIVE' | 'RESULT'`）。
  - `ExamHub.vue` 根据 `panelPhase` 动态切换 `.focused-exam-panel` 修饰类：
    - `SETUP` 阶段：`.focused-exam-panel--setup` 收紧为 `inline-size: min(92vw, 540px)`，居中紧凑呈现；
    - `ACTIVE` / `RESULT` 阶段：平滑过渡展开至 `inline-size: min(96vw, 1020px)`，容纳完整题干与右侧答题卡（`prefers-reduced-motion: reduce` 时禁用过渡）。
  - `MockExamSetup.vue` 视觉优化：
    - 保持现有全部 `props` / `emits` / `data-testid` 契约与 `--exam-*` token；
    - 在单栏紧凑形态（或默认）下将表单排布收敛为清晰的纵向区块：模式分段按钮独占一行、题量区域采用紧凑步进器（`max-width: 180px` 不再横向拉满）并配「常用题量快选胶囊（`10 / 20 / 50` 题，实战模拟或错题巩固时自动适配/隐藏超额项）」；底部主按钮视觉清晰饱满。

### 2.3 图三：首页 AI 助手扩宽与安全 Markdown 渲染（已选定：推荐方案）

- **考虑过的方向**：
  - **方案 1（选定）**：上方三角色介绍卡压缩为紧凑横向能力条 + 对话记录侧栏可一键折叠/展开（并略缩窄默认宽度）+ 提高对话视口高度与气泡宽度 + 接入 `renderSafeMarkdown`。
  - 方案 2：左侧记录栏常驻不可折叠，仅小幅加高。取舍：方案 1 在不损失历史管理能力的前提下最大化对话阅读和书写视野。
- **落地细节**：
  - `HomeAiSection.vue`：
    - 将 `.ai-pavilion` 顶部留白与 `.ai-role-grid` 卡片垂直高度压紧（紧凑内边距、单行/两行精炼说明与右置动作链接，保留全部 `data-testid="ai-role-student-cta" | "ai-role-coach-cta" | "ai-role-school-cta"` 与事件契约）；
    - 适当减少 `.ai-pavilion` 与 `.ai-panel-stage` 嵌套内边距，把更多横向像素让给对话舞台；
    - 顶部 `.ai-stage-bar` 展示在线状态提示，右侧预留与聊天面板视觉协调的布局节奏。
  - `AiChatPanel.vue`：
    - 桌面端登录态默认 `.ai-shell` 侧栏宽度由 `minmax(220px, 280px)` 收窄为 `220px`，并增加显式的「收起记录 / 展开记录」切换按钮（`data-testid="toggle-conversation-sidebar"`，同时在桌面收起态下于聊天顶部栏仍可直接「新建对话」与「展开记录」）；收起后 `.ai-shell` 切换为单列 `minmax(0, 1fr)`，对话框直接享受 **100% 全宽**；
    - 游客态左侧「常见咨询」同样收窄为 `220px` 并紧凑排布，或者给主区留足宽幅；
    - 对话消息视口高度提升至 `520px`（登录态 `500px`，左侧栏同步等高），消息气泡宽度由 `min(90%, 760px)` 放宽至 `min(94%, 920px)`（用户气泡 `width: fit-content; max-width: min(82%, 680px)` 更自然不拖长条空白）；
    - **安全 Markdown 渲染**：复用 `vue/src/features/agent/safeMarkdown.js` 的 `renderSafeMarkdown`：
      - `message.role === 'assistant'` 且有正文时，使用 `<div class="ai-text ai-markdown" v-html="renderAssistantMarkdown(message.content)" />` 渲染（流式尚无正文时仍显示 `正在思考...` 纯文本，保持既有测试契约）；
      - `message.role === 'user'` 保持插值纯文本 `{{ message.content }}`（`white-space: pre-wrap`），防止用户输入被误解析；
      - 为 `.ai-markdown` 编写精致聊天排版样式（段落间距、加粗语义强调、圆点/有序列表缩进、小标题层次、行内代码、代码块、表格横向可滚、HTTPS 链接样式），兼顾门户暖绿主题与通用浅色主题。

### 2.4 图四：首页「近期评价」消除底部留白

- **选定方案（唯一合理方案）**：
  - `SchoolDiscoverySection.vue` + `HomeStateBlock.vue`：
    - 给 `HomeStateBlock.vue` 根容器补充 class（如 `home-state-block`），使宿主容器能以 `flex: 1; display: flex; flex-direction: column; min-height: 0;` 贯通高度链；
    - 在 `SchoolDiscoverySection.vue` 中：桌面双栏模式下（`> 980px`），`.reviews-panel` 设置 `position: relative; min-height: 480px;`，内部以 `.reviews-panel-inner`（桌面端 `position: absolute; inset: 0; padding: 24px; display: flex; flex-direction: column;`，移动端回落 `position: static;`）承载标题、`<StateBlock>` 与底部提示，从根源阻断右侧评价撑高 CSS Grid 行高（不反向拉高左侧双榜），同时保证右侧严格贴合左侧双榜总高；
    - `:deep(.home-state-block)` 设为 `flex: 1; display: flex; flex-direction: column; min-height: 0;`；`.review-carousel` 从固定 `height: 420px; min-height: 420px;` 改为 `flex: 1; min-height: 0;`（移动端单列下保留 `min-height: 420px; max-height: 520px;` 防塌陷与无限拉长）；
    - `.review-pages` 保留 `min-height: 0; overflow-y: auto; scrollbar-gutter: stable;` 并自然吃满全部剩余高度；`.reviews-trust-note` 改为 `margin: 12px 0 0;` 紧贴分页条下方，彻底消灭中间空白区。
  - **测试同步**：更新 `SchoolDiscoverySection.test.js` 中 2 处写死 `.review-carousel { display: grid; height: 420px;` 的源码字符串断言，改为验证 `min-height: 420px` + `flex: 1` 与 `.review-pages` 的 `min-height: 0; overflow-y: auto;` 滚动约束，保留全部交互与轮播契约测试。

### 2.5 图五：工作台顶部面包屑支持页面跳转

- **选定方案（唯一合理方案）**：
  - 在 `MainLayout.vue` 顶部 `<nav aria-label="当前位置" class="ws-breadcrumb">` 中：
    - **第一级「工作台」**：改为可点击 `<button data-testid="breadcrumb-home">`，点击调用 `navigateTo(workspaceHomePath)`（优先取 `visibleMenus[0]?.path`——学员为 `/app/my-driving`、教练为 `/app/my-students`、驾校/管理员为 `/app/dashboard`，与侧栏第一项一致且 100% 保证当前角色有权限，fallback 为 `defaultWorkspacePath(user?.roleCode)`）；若当前已在主页仍可无害点击并给出清晰 hover 反馈；
    - **第二级「当前分组」**（如 `概览与智能`）：使用项目已有的 `@/components/ui/dropdown-menu` 封装为可点击分组切换器（`<button data-testid="breadcrumb-group-trigger">` 带轻量 `ChevronDown` 图标）：
      - 展开后列出 `currentGroupItems`（当前角色在该分组下全部可见路由），含对应图标与标题，当前所在页带勾/高亮标识；点击任一项调用 `navigateTo(item.path)`（悬停时同步 `prewarmRoute(item.path)`）；
      - 若当前分组仅包含 1 个页面（极少见场景），仍可在下拉菜单中显示其他分组快捷入口，或直接列出全部分组让面包屑成为高效的全局跳板。这里采取：**下拉菜单展示当前分组全部页面；若分组只有 1 项，则改为直接渲染无下拉的分组标签或展示全部角色分组**——更清晰且实用的是：**始终展示当前分组内所有页面（高亮当前项），下方加一条分隔线提供「切换到其他分组首页」或仅展示同组页面（当同组 `> 1` 项时为下拉菜单，当同组只有 1 项时直接作为该组入口按钮跳转）**。经核对 `routes.js`：学员在「概览与智能」仅 1 项（我的学车），在「教学与招生」2 项，在「考试与题库」5 项；教练在「概览与智能」2 项，在「教学与招生」2 项，在「考试与题库」3 项；驾校/管理员每个分组均有 `>= 2` 项。**因此为了让学员在「概览与智能 > 我的学车」也能真切感受到图五的跳转能力**，分组下拉菜单采用分组列表结构：优先置顶展示「当前分组」所有页面，并用细分隔线附带「其他工作台模块」（各其他分组的快捷跳转入口，或点击展开全部分组项），这样无论处于哪个角色、哪个页面，点「工作台」能回首页、点「分组名」都能直接跳页！
    - **第三级「当前页标题」**：保持 `<h1 aria-current="page">`，清晰标识当前落位。

### 2.6 图六 & 图七：管理员 Agent 布局重叠根治与诊断可视化全宽重构（已选定：方案 1）

- **CSS 缺陷根治（全角色受益）**：
  1. `AdminRunDiagnostics.vue`：`.admin-run-diagnostics` 显式设置 `grid-template-columns: minmax(0, 1fr); min-width: 0; max-width: 100%;`；`.diag-card` 设置 `min-width: 0; overflow: hidden;`；
  2. `SpanWaterfallChart.vue` / `TokenBreakdownBar.vue` / `SimplifiedFlowGraph.vue`：每个 `.diag-card` 设置 `min-width: 0; max-width: 100%;`；`SimplifiedFlowGraph.vue` 的 `.flow-svg-scroll` 明确 `max-width: 100%; overflow-x: auto;`，且 `.flow-svg` 改为显式绑定 `:style="{ width: svgWidth + 'px', minWidth: '100%' }"`（而非让无 `width` 属性的 SVG 以 `min-content` 撑爆父 Grid）；
  3. `AgentRunHistory.vue`：
     - `.run-history` 增加 `min-width: 0; overflow: hidden;`；
     - `.history-pagination` 改为 `flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px;`，`<el-pagination>` 增加 `:pager-count="5"`（紧凑页码数），并将 `.page-size-select` 设为 `width: 96px; flex-shrink: 0;`；在 320px 窄侧栏内（通过宿主 `.workspace-layout-side :deep(.history-pagination)` 或组件默认自适应）页容量选择器与分页器自动整洁排布、绝不溢出左侧边界。
- **管理员诊断视图空间重构（方案 1）**：
  - `RoleAgentResult.vue`：
    - 保持现有双 Tab（`平台经营概览` / `运行诊断可视化`）及全部 `data-testid`（`role-agent-admin-tabs`、`admin-tab-report`、`admin-tab-diagnostics`）；
    - 当 `activeTab` 切换时向宿主 `emit('view-change', nextTab)`（同时提供 `v-model:activeTab` 或 prop 同步可选）；
    - 在管理员 Tab 行右侧提供具名插槽 `<slot name="tab-actions" />`，当处于诊断视图时由 `RoleAgentWorkspace.vue` 注入「历史任务」抽屉唤起按钮（`data-testid="admin-diagnostics-history-toggle"`，展示「历史任务（共 N 条）」或「切换历史任务」）。
  - `RoleAgentWorkspace.vue`：
    - 追踪 `activeResultView`（`'report' | 'diagnostics'`，角色切离 `ADMIN` 或发起新分析时自动重置为 `'report'`）；
    - 当 `roleCode === 'ADMIN' && mainState === 'result' && activeResultView === 'diagnostics'` 时：
      - `.workspace-layout` 添加 `.workspace-layout--diagnostics-wide` 修饰类，将两栏网格切换为单栏全宽 `grid-template-columns: minmax(0, 1fr)`，隐藏右侧常驻 `.workspace-layout-side`（视觉上避免右侧挤占，**给运行诊断可视化 100% 满宽**）；
      - 通过点击 Tab 行右侧的「历史任务」按钮打开 `<el-drawer>`（`size="min(92vw, 380px)"`，内嵌复用 `<AgentRunHistory :compact="true" />`，由 `compact` prop 强制内部 `.run-list` 单列排布避免被 teleport 到 `body` 后丢失侧栏样式）；选中任意历史运行（含成功或失败）后自动关闭抽屉，切回失败态时由失败卡内嵌 `AdminRunDiagnostics` 承接，保持状态一致。
    - 在 `report`（平台经营概览）以及其他角色（教练/驾校）视图下，保持原有右栏 320px 吸附布局（并受益于分页防溢出修复与 `.workspace-layout-side :deep(.run-list)` 单列约束），`RoleAgentWorkspace.test.js` 既有断言全部保持兼容。

---

## 3. 验收标准（AC）

- **AC-UI-01（品牌与图标）**：页面全链路（`index.html`、`favicon.svg`、`BrandMark.vue`、`HomePage.vue`、`MainLayout.vue`、`Login.vue`）统一使用「驾考直通车」与原创「绿通路盾」SVG，无「驾考一点通」界面残留、无「AI 驾培」胶囊、同页多实例 SVG gradient ID 互不冲突。
- **AC-UI-02（做题弹窗自适应）**：首页打开科目一/四弹窗处于 `SETUP` 时应用紧凑宽度类（`<= 560px`），进入 `ACTIVE` / `RESULT` 时切换为宽屏答题模式，且 `MockExamSetup` 表单不再拉满整行、支持常用题量快选。
- **AC-UI-03（AI 助手扩宽与 Markdown）**：首页 AI 聊天区支持折叠/展开记录侧栏、消息视口加高且气泡放宽；AI 助手回复经 `renderSafeMarkdown` 渲染为语义 HTML（无原始 `**` / `-` 暴露，且恶意 `<script>` / `onerror` 载荷被严格剥离），用户消息保持纯文本，流式「正在思考...」契约不破。
- **AC-UI-04（近期评价无留白）**：`SchoolDiscoverySection` 右侧评价卡与左侧双榜高度自然齐平，评价列表区撑满卡片中部无大块空白，轮播分页与悬停暂停交互全绿。
- **AC-UI-05（工作台面包屑跳转）**：点击「工作台」跳转当前角色默认主页；点击分组名弹出下拉菜单并可跳转同组及其他分组有效页面，且严格遵循当前角色权限边界（绝不暴露无权限路由）。
- **AC-UI-06（管理员 Agent 零重叠）**：`AdminRunDiagnostics` 与其 3 个子卡片均设置 `min-width: 0` 与 `minmax(0, 1fr)` 防止横向撑爆；`AgentRunHistory` 分页栏在 `320px` 侧栏内不溢出；管理员切换至「运行诊断可视化」自动全宽展示并通过抽屉随时切换历史任务。
- **AC-UI-07（全量回归与构建）**：`vue` 目录下 `npm test` 全部单元测试通过 + `npm run build` 构建成功；使用无头浏览器或人工核验关键页面在桌面端（1440px / 1280px）和移动端（375px）的真实渲染效果（若启动本地预览则核查视觉无重叠）。

---

## 4. 留给实施阶段的细节

- 各组件具体色值微调与浅/深色主题变量对接（沿用 `--hp-*` 门户变量与 `--ws-*` 工作台变量）；
- 现有测试中依赖旧品牌名「驾考一点通」或旧 `height: 420px` 字符串断言的同步更新清单，在实施计划中逐文件列明。
