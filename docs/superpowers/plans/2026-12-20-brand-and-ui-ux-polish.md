# 「驾考直通车」品牌升级与 6 项 UI/UX 深度优化实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline execution selected) with superpowers:test-driven-development and superpowers:verification-before-completion. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 完成品牌名「驾考直通车」与原创「绿通路盾」图标全站升级，并修复首页做题弹窗拉宽、AI 助手区偏窄与 Markdown 原样外露、近期评价底部留白、工作台顶部面包屑不可跳转以及管理员 Agent 诊断可视化重叠与历史分页左溢 6 项问题。

**Architecture:** 纯前端模块化改造，复用项目既有安全 Markdown 渲染器（`safeMarkdown.js`）、shadcn-vue `DropdownMenu` 与 Element Plus `el-drawer`；零新增 npm 依赖、零后端/数据库接口改动、保持所有角色权限边界与既有无障碍/主题体系。

**Tech Stack:** Vue 3.5 (`<script setup>`), Vite 5, Tailwind CSS v4, Element Plus 2.7, Reka UI / shadcn-vue, Vitest 2 + `@vue/test-utils`

**Spec:** `docs/superpowers/specs/2026-12-20-brand-and-ui-ux-polish-design.md`

## Global Constraints

- 零新增 npm 依赖，不修改后端接口或数据库表结构；
- 非管理员（`STUDENT`/`COACH`/`SCHOOL`）绝对不得出现技术术语、诊断台或越权路由；
- AI 聊天 Markdown 渲染必须走 `vue/src/features/agent/safeMarkdown.js` 唯一白名单管线，用户消息保持纯文本；
- 尊重 `prefers-reduced-motion: reduce`、浅/深双工作台主题与 375px/768px/1280px/1440px 响应式布局；
- 独立分支 `feat/brand-and-ui-ux-polish` 开发，中文提交信息，TDD RED → GREEN 验证，不删既有测试换绿。

## Review Focus

1. 同页多处挂载 `<BrandMark />`（如门户顶栏 + 页脚）若共用硬编码 SVG `<linearGradient id>`，会导致页脚梯度失效或渲染透明 —— 必须使用每实例唯一 `useId()` ID，并在 Task 1 单测断言多实例 ID 互异。
2. 首页弹窗打开处于 `SETUP` 时按 `Esc`/关闭再打开或切换科目，若 `panelPhase` 未同步重置为 `'SETUP'`，弹窗会错误保持 `1020px` 宽态 —— 必须在 Task 2 单测覆盖「进入答题 → 放弃/重开 → 回到紧凑配置宽」。
3. 首页 AI 流式回复在首 token 到达前 `content` 为空字符串且 `streamState === 'streaming'`，若走 `v-html` 分支会破坏「正在思考...」文案或漏渲染空态 —— 必须在 Task 3 单测覆盖流式思考占位、Markdown 富文本与 `<script>/onerror` XSS 剥离、用户消息纯文本。
4. 桌面双栏下 `SchoolDiscoverySection.vue` 若仅移除 `height: 420px` 而不隔离右列固有高度，长评价列表会反向拉高整个 Grid 行 —— 必须在 Task 4 采用绝对填充内层 `.reviews-panel-inner` 并用单测锁定无溢出与滚动契约。
5. 管理员从「运行诊断可视化」抽屉选中一条 `FAILED` 历史任务、或在 `diagnostics` 视图下直接点击「开始分析」/切换身份时，必须关闭抽屉并将 `activeResultView` 正确收口，避免空诊断或抽屉滞留 —— 必须在 Task 6 单测覆盖。

---

### Task 1: 品牌名「驾考直通车」与原创「绿通路盾」图标全站升级（图一）

**Files:**
- Create: `vue/public/favicon.svg`
- Create: `vue/src/components/BrandMark.test.js`
- Modify: `vue/src/components/BrandMark.vue`
- Modify: `vue/index.html`
- Modify: `vue/src/views/HomePage.vue`
- Modify: `vue/src/layout/MainLayout.vue`
- Modify: `vue/src/views/Login.vue`
- Modify: `vue/src/components/portal/WorkspacePortalOverlay.vue`

**Interfaces:**
- Produces: `BrandMark.vue` props `{ size: Number|String (default 28), variant: 'color'|'mono' (default 'color') }`，`aria-label="驾考直通车"`，SVG `viewBox="0 0 40 40"`，每实例唯一 `gradientId`。

- [ ] **Step 1: Write failing test `vue/src/components/BrandMark.test.js`**
  - 断言 `BrandMark` 渲染 `viewBox="0 0 40 40"`、`aria-label="驾考直通车"`、支持 `variant="color"`（含双色绿金路径与 `linearGradient`）及 `variant="mono"`（使用 `currentColor`）；
  - 断言同时挂载两个 `<BrandMark />` 实例时其 `<linearGradient id>` 互不相同；
  - 断言 `HomePage.vue`、`MainLayout.vue`、`Login.vue`、`index.html`、`WorkspacePortalOverlay.vue` 与 `public/favicon.svg` 不再残留「驾考一点通」或「AI 驾培」，且全部切换为「驾考直通车」。
- [ ] **Step 2: Run test to verify RED**
  - Run: `npm test -- src/components/BrandMark.test.js` (in `vue/`)
  - Expected: FAIL (旧小汽车 SVG、`驾考一点通`、`AI 驾培`、缺失 `favicon.svg`)
- [ ] **Step 3: Implement `BrandMark.vue`, `favicon.svg`, and update all brand entry points**
  - 在 `BrandMark.vue` 中使用 Vue 3.5 `useId()` 生成唯一 `shieldGradientId`，实现「绿通路盾」`color` 与 `mono` 双变体；
  - 创建 `vue/public/favicon.svg`（绿通路盾独立 SVG）；
  - 更新 `vue/index.html` `<link rel="icon" type="image/svg+xml" href="/favicon.svg">` 与 `<title>驾考直通车</title>`；
  - 更新 `HomePage.vue` 顶栏/页脚：移除外层纯绿方块与 `AI 驾培` 胶囊，呈现 34px 绿通路盾 + 「驾考直通车」+ 副标「科一至科四 · 一站拿证」（移动端隐藏副标）；
  - 更新 `MainLayout.vue` 侧栏品牌按钮与 `aria-label`：移除蓝色方块背景，直接展示 30px 绿通路盾 + 「驾考直通车」；
  - 更新 `Login.vue`：卡片顶部展示 44px 绿通路盾 + `<h2>驾考直通车</h2>` + 简洁副标题；
  - 更新 `WorkspacePortalOverlay.vue`：传入 `<BrandMark :size="26" variant="mono" />`。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/components/BrandMark.test.js src/views/HomePage.test.js src/layout/MainLayout.test.js src/components/portal/WorkspacePortalOverlay.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "feat(品牌升级): 升级品牌名为驾考直通车并替换为原创绿通路盾标识"`

---

### Task 2: 首页科目一/四做题弹窗按阶段自适应宽度与表单收敛（图二）

**Files:**
- Modify: `vue/src/components/MockExamPanel.vue`
- Modify: `vue/src/components/home/ExamHub.vue`
- Modify: `vue/src/components/mock/MockExamSetup.vue`
- Test: `vue/src/components/home/ExamHub.test.js`, `vue/src/components/mock/MockExamSetup.test.js`, `vue/src/components/MockExamPanel.test.js`

**Interfaces:**
- Produces: `MockExamPanel.vue` 新增 emit `'phase-change'`，参数 `'SETUP' | 'ACTIVE' | 'RESULT'`（`immediate: true` 同步并在 `state.phase` 变更时触发）。
- Consumes: `ExamHub.vue` 监听 `@phase-change="handlePanelPhaseChange"` 并为 `.focused-exam-panel` 绑定 `:class="['focused-exam-panel', `focused-exam-panel--${panelPhase.toLowerCase()}`]"`。

- [ ] **Step 1: Add failing tests**
  - 在 `MockExamSetup.test.js` 新增测试：验证单列紧凑布局与常用题量快选按钮（`10 / 20 / 50` 题，点击更新 `localQuestionCount` 并在提交时透出；`SIMULATION` 模式下禁用/隐藏快选）；
  - 在 `ExamHub.test.js` 新增测试：打开科目一练习弹窗默认带有 `focused-exam-panel--setup`（且 CSS 中 `.focused-exam-panel--setup` 限制 `inline-size: min(92vw, 540px)`）；面板进入 `ACTIVE` 阶段时切换为 `focused-exam-panel--active`；关闭重开后恢复 `focused-exam-panel--setup`。
- [ ] **Step 2: Run tests to verify RED**
  - Run: `npm test -- src/components/home/ExamHub.test.js src/components/mock/MockExamSetup.test.js src/components/MockExamPanel.test.js`
  - Expected: FAIL (`focused-exam-panel--setup` 与快捷题量胶囊尚未实现)
- [ ] **Step 3: Implement phase-aware modal width and compact setup form**
  - `MockExamPanel.vue`: `defineEmits(['close', 'start', 'phase-change'])` + `watch(() => state.phase, (phase) => emit('phase-change', phase), { immediate: true })`；
  - `ExamHub.vue`: 增加 `panelPhase = ref('SETUP')`，重开/关闭重置为 `'SETUP'`，`@phase-change` 更新，`.focused-exam-panel--setup` 设为 `inline-size: min(92vw, 540px)`，`.focused-exam-panel--active` / `.focused-exam-panel--result` 设为 `inline-size: min(96vw, 1020px)`；
  - `MockExamSetup.vue`: `.setup-form` 改为单列清晰排版，题量步进器限制 `max-width: 176px` 搭配常用题量快选按钮（`[10, 20, 50]`，错题模式下自动按 `wrongCount` 过滤或全部保留合理值，实战模拟禁用），按钮行饱满大气。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/components/home/ExamHub.test.js src/components/mock/MockExamSetup.test.js src/components/MockExamPanel.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "fix(模拟考试): 按配置与答题阶段自适应首页做题弹窗宽度并优化题量设置表单"`

---

### Task 3: 首页 AI 助手对话区扩宽/可折叠侧栏与安全 Markdown 渲染（图三）

**Files:**
- Modify: `vue/src/components/home/HomeAiSection.vue`
- Modify: `vue/src/components/ai/AiChatPanel.vue`
- Test: `vue/src/components/ai/AiChatPanel.test.js`, `vue/src/components/home/HomeAiSection.test.js`

**Interfaces:**
- Consumes: `renderSafeMarkdown` from `@/features/agent/safeMarkdown.js`。
- Produces: `AiChatPanel.vue` 新增桌面端可折叠记录侧栏按钮 `[data-testid="toggle-conversation-sidebar"]` 与助手富文本容器 `.ai-markdown`（用户消息保持纯文本）。

- [ ] **Step 1: Add failing tests in `AiChatPanel.test.js`**
  - 断言助手消息含 `**考前3天**\n- 全真模拟2-3次\n- 熟记点位` 时渲染 `<strong>考前3天</strong>` 与 `<ul><li>` 列表，文本内容中不再出现字面量 `**`；
  - 断言助手消息含 `<script>alert(1)</script><img src=x onerror=alert(1)>**安全内容**` 时严格剥离恶意载荷且保留 `<strong>安全内容</strong>`；
  - 断言用户消息含 `**不要解析**` 时保持纯文本原样显示，不生成 `<strong>`；
  - 断言登录态点击 `[data-testid="toggle-conversation-sidebar"]` 可折叠/展开 `.ai-conversation-column` 并为 `.ai-shell` 切换 `.is-sidebar-collapsed`（折叠后在聊天顶栏仍保留新建对话按钮）。
- [ ] **Step 2: Run tests to verify RED**
  - Run: `npm test -- src/components/ai/AiChatPanel.test.js src/components/home/HomeAiSection.test.js`
  - Expected: FAIL (当前渲染原始 `**` 且无折叠按钮)
- [ ] **Step 3: Implement wider AI stage, collapsible sidebar, and safe Markdown rendering**
  - `HomeAiSection.vue`：压紧顶部间距与三张角色卡片为紧凑横向展示卡，减少 `.ai-pavilion` 与 `.ai-panel-stage` 冗余内边距，保留全部测试 ID 与点击行为；
  - `AiChatPanel.vue`：
    - 引入 `renderSafeMarkdown`；助手非空正文用 `v-html="renderSafeMarkdown(message.content)"` 渲染于 `.ai-text.ai-markdown`，空内容且 `streamState === 'streaming'` 时仍渲染 `正在思考...` 纯文本，用户消息保持 `{{ message.content }}`；
    - 登录态新增 `sidebarCollapsed = ref(false)` 与顶栏紧凑工具行（左侧「收起/展开记录」按钮 + 折叠时显示「新建对话」按钮，右侧快捷提示条）；侧栏宽度收窄至 `220px`，折叠后 `.ai-shell.is-sidebar-collapsed` 切为 `minmax(0, 1fr)` 全宽；
    - 对话视口高度提升至 `520px`（登录态 `500px`，左侧栏匹配高度）；助手气泡放宽至 `width: min(94%, 920px)`，用户气泡改为自适应内容宽度 `width: fit-content; max-width: min(82%, 680px)`；
    - 编写 `.ai-markdown` 排版样式（`p`, `strong`, `ul/ol/li`, `h1-h6`, `code/pre`, `blockquote`, `table`, `a`）。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/components/ai/AiChatPanel.test.js src/components/home/HomeAiSection.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "feat(首页AI助手): 扩宽加高对话主区支持侧栏折叠并接入安全Markdown渲染"`

---

### Task 4: 首页「近期评价」消除底部留白并防行高撑爆（图四）

**Files:**
- Modify: `vue/src/components/home/HomeStateBlock.vue`
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`
- Test: `vue/src/components/home/SchoolDiscoverySection.test.js`

**Interfaces:**
- Produces: `HomeStateBlock.vue` 根元素添加 class `home-state-block`。

- [ ] **Step 1: Update & add failing tests in `SchoolDiscoverySection.test.js`**
  - 更新原 2 处硬编码 `height: 420px` 源码断言，改为断言 `.reviews-panel-inner` 桌面绝对填充（阻断反向拉高左侧双榜）与 `.review-carousel` 使用 `flex: 1` 填满卡片（不再写死 `height: 420px` 导致底部留白）且 `.review-pages` 保持 `min-height: 0; overflow-y: auto;` 与 `.review-slide { min-width: 0; }`；
  - 断言 `.reviews-trust-note` 不再使用 `margin: auto 0 0;` 制造中部悬空空白。
- [ ] **Step 2: Run test to verify RED**
  - Run: `npm test -- src/components/home/SchoolDiscoverySection.test.js`
  - Expected: FAIL (旧 CSS 仍为写死 `height: 420px` 与 `margin: auto 0 0`)
- [ ] **Step 3: Implement flex-fill absolute-pinned desktop review panel**
  - `HomeStateBlock.vue`：根 `<div>` 加 `class="home-state-block"`；
  - `SchoolDiscoverySection.vue`：`.reviews-panel` 内部增加 `.reviews-panel-inner` 包裹 header + `<StateBlock>` + `.reviews-trust-note`；桌面端（`@media (min-width: 981px)`）`.reviews-panel` 设置 `position: relative; min-height: 480px; padding: 0;`，`.reviews-panel-inner` 设置 `position: absolute; inset: 0; padding: 24px; display: flex; flex-direction: column;`；移动端（`<= 980px`）`.reviews-panel-inner` 为 `position: static; display: flex; flex-direction: column;` 且 `.review-carousel` 设为 `min-height: 420px; max-height: 520px;`；打通 `:deep(.home-state-block)` 的 `flex: 1; display: flex; flex-direction: column; min-height: 0;` 与 `.review-carousel` 的 `flex: 1; min-height: 0;`；`.reviews-trust-note` 设为 `margin: 12px 0 0;`。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/components/home/SchoolDiscoverySection.test.js src/views/HomePage.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "fix(首页评价区): 打通近期评价自适应高度链消除卡片底部大片留白"`

---

### Task 5: 工作台顶部面包屑支持页面跳转与分组快切（图五）

**Files:**
- Modify: `vue/src/layout/MainLayout.vue`
- Test: `vue/src/layout/MainLayout.test.js`

**Interfaces:**
- Consumes: `DropdownMenu*` from `@/components/ui/dropdown-menu`, `menuGroups`, `visibleMenus`, `navigateTo`, `prewarmRoute` in `MainLayout.vue`.
- Produces: `[data-testid="breadcrumb-home"]`（跳转当前角色首页）、`[data-testid="breadcrumb-group-trigger"]`（打开分组与模块跳转菜单）、`[data-testid="breadcrumb-group-item"]`（菜单项）。

- [ ] **Step 1: Add failing tests in `MainLayout.test.js`**
  - 断言点击 `[data-testid="breadcrumb-home"]` 触发 `router.push` 跳转当前角色首个可见工作台主页（如学员 `/app/my-driving`，管理员 `/app/dashboard`）；
  - 断言 `[data-testid="breadcrumb-group-trigger"]` 渲染为可交互按钮并列出当前角色可见分组菜单项（当前分组置顶 + 其他可见分组入口，绝不包含当前角色无权限路由）；点击菜单项触发 `router.push(targetPath)`；
  - 断言当前页面 `<h1>` 带有 `aria-current="page"`。
- [ ] **Step 2: Run test to verify RED**
  - Run: `npm test -- src/layout/MainLayout.test.js`
  - Expected: FAIL (`breadcrumb-home` 与 `breadcrumb-group-trigger` 尚未存在)
- [ ] **Step 3: Implement interactive breadcrumb navigation in `MainLayout.vue`**
  - 计算 `workspaceHomePath`（取 `visibleMenus.value[0]?.path || defaultWorkspacePath(store.user?.roleCode)`）与 `currentGroupMenu` / `otherGroupMenus`；
  - 将「工作台」改为 `<button data-testid="breadcrumb-home" @click="navigateTo(workspaceHomePath)">`，带 hover 高亮与焦点环；
  - 将 `currentGroup` 封装为 `<DropdownMenu>` + `<DropdownMenuTrigger as-child>` 按钮（含 `ChevronDown` 图标），菜单内渲染当前分组全部页面（当前页带 `Check` 图标与主色高亮），若有其他分组则以 `<DropdownMenuSeparator />` 分隔展示其余分组及子页，点击直达并同步 `prewarmRoute`；
  - 当前页标题 `<h1 aria-current="page">`。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/layout/MainLayout.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "feat(工作台导航): 顶部面包屑支持一键返回角色首页及分组下拉快速跳转"`

---

### Task 6: 管理员 Agent 诊断可视化重叠根治、全宽重构与历史抽屉/分页修复（图六、图七）

**Files:**
- Modify: `vue/src/components/ai/diagnostics/AdminRunDiagnostics.vue`
- Modify: `vue/src/components/ai/diagnostics/SpanWaterfallChart.vue`
- Modify: `vue/src/components/ai/diagnostics/TokenBreakdownBar.vue`
- Modify: `vue/src/components/ai/diagnostics/SimplifiedFlowGraph.vue`
- Modify: `vue/src/components/ai/AgentRunHistory.vue`
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Modify: `vue/src/components/ai/RoleAgentWorkspace.vue`
- Test: `vue/src/components/ai/diagnostics/AdminRunDiagnostics.test.js`, `vue/src/components/ai/AgentRunHistory.test.js`, `vue/src/components/ai/RoleAgentResult.test.js`, `vue/src/components/ai/RoleAgentWorkspace.test.js`

**Interfaces:**
- Produces:
  - `AgentRunHistory.vue`: 新增 prop `compact: Boolean (default false)`（开启时 `.run-list` 强制单列，分页紧凑双行防溢出）；
  - `RoleAgentResult.vue`: 新增 emit `'view-change'`（参数 `'report' | 'diagnostics'`）与 Tab 行具名插槽 `tab-actions`；
  - `RoleAgentWorkspace.vue`: 监听 `@view-change`，管理员进入 `diagnostics` 视图时为 `.workspace-layout` 添加 `.workspace-layout--diagnostics-wide`（全宽单列并隐藏右侧停靠栏），通过 `[data-testid="admin-diagnostics-history-toggle"]` 按钮打开 `<el-drawer>` 内的 `<AgentRunHistory :compact="true" />`。

- [ ] **Step 1: Add failing tests**
  - `AdminRunDiagnostics.test.js`: 断言 `AdminRunDiagnostics.vue` 样式包含 `grid-template-columns: minmax(0, 1fr)` 与 `min-width: 0`，`SimplifiedFlowGraph.vue` 的 `.diag-card` 含 `min-width: 0` 且 `<svg class="flow-svg">` 绑定显式 `:style` 宽度不撑爆父 Grid；
  - `AgentRunHistory.test.js`: 断言 `compact` prop 触发 `.run-history--compact`，`.history-pagination` 允许 `flex-wrap: wrap` 且 `<el-pagination>` 传入 `:pager-count="5"`，保留既有 `.run-item--{status}` 左色条断言；
  - `RoleAgentResult.test.js`: 断言切换管理员 Tab 时 emit `view-change`（`'diagnostics'` / `'report'`）并渲染 `tab-actions` 插槽内容；
  - `RoleAgentWorkspace.test.js`: 断言管理员切换至诊断视图时 `.workspace-layout` 切为 `.workspace-layout--diagnostics-wide` 全宽态、提供 `[data-testid="admin-diagnostics-history-toggle"]` 抽屉触发器、从抽屉选中成功或失败历史记录后自动收起抽屉且状态正确收敛，发起新分析或切换身份时重置回 `'report'`。
- [ ] **Step 2: Run tests to verify RED**
  - Run: `npm test -- src/components/ai/diagnostics/AdminRunDiagnostics.test.js src/components/ai/AgentRunHistory.test.js src/components/ai/RoleAgentResult.test.js src/components/ai/RoleAgentWorkspace.test.js`
  - Expected: FAIL
- [ ] **Step 3: Implement CSS overflow fixes, compact pagination, and full-width diagnostics + history drawer**
  - `AdminRunDiagnostics.vue`: `.admin-run-diagnostics` 添加 `grid-template-columns: minmax(0, 1fr); min-width: 0; max-width: 100%;`，`.diag-card` 添加 `min-width: 0; max-width: 100%;`；
  - `SpanWaterfallChart.vue`、`TokenBreakdownBar.vue`、`SimplifiedFlowGraph.vue`: `.diag-card` 添加 `min-width: 0; max-width: 100%;`；`SimplifiedFlowGraph.vue` `.flow-svg-scroll` 添加 `max-width: 100%; overflow-x: auto;`，`<svg>` 绑定 `:style="{ width: `${svgWidth}px`, minWidth: '100%' }"` 并收紧 `max-width` 防止未受约束时撑开容器；
  - `AgentRunHistory.vue`: 新增 `compact` prop，`.run-history` 添加 `min-width: 0; overflow: hidden;`，`.run-history--compact .run-list` 单列；`.history-pagination` 改为 `flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px;`，`.page-size-select` 设为 `width: 96px; flex-shrink: 0;`，`<el-pagination :pager-count="5" ... />`；
  - `RoleAgentResult.vue`: 将 Tab 条包裹在 `.admin-tabs-bar`（`display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 14px;`），右侧放入 `<slot name="tab-actions" />`，`watch(activeTab, ...)` emit `'view-change'`；
  - `RoleAgentWorkspace.vue`: 增加 `activeResultView = ref('report')` 与 `historyDrawerOpen = ref(false)`；`isDiagnosticsWide = computed(() => roleCode.value === 'ADMIN' && mainState.value === 'result' && activeResultView.value === 'diagnostics')`；在 `isDiagnosticsWide` 时隐藏停靠侧栏并切换全宽网格，同时在 `tab-actions` 插槽展示「历史任务」按钮打开 `<el-drawer>`（内置 `<AgentRunHistory :compact="true" />`，选中成功/失败记录时自动关闭抽屉）；提交新分析或身份变化时重置 `activeResultView = 'report'` 与 `historyDrawerOpen = false`。
- [ ] **Step 4: Run targeted tests to verify GREEN**
  - Run: `npm test -- src/components/ai/diagnostics/AdminRunDiagnostics.test.js src/components/ai/AgentRunHistory.test.js src/components/ai/RoleAgentResult.test.js src/components/ai/RoleAgentWorkspace.test.js`
  - Expected: PASS (0 failures)
- [ ] **Step 5: Commit**
  - `git commit -m "fix(管理员诊断台): 修复网格撑爆与分页溢出并将运行诊断可视化升级为全宽+历史抽屉布局"`

---

### Task 7: 全量前端回归、生产构建与整分支独立 Code Review

- [ ] **Step 1: Run full Vitest suite**
  - Run: `npm test` (in `vue/`)
  - Expected: All test files & tests PASS, 0 failures
- [ ] **Step 2: Run Vite production build**
  - Run: `npm run build` (in `vue/`)
  - Expected: Exit 0, zero build errors
- [ ] **Step 3: Whole-branch fresh code review**
  - Dispatch fresh reviewer subagent over `git diff main..HEAD` against spec & Review Focus; fix any Critical/Important findings via TDD RED → GREEN and re-run full `npm test` + `npm run build`.
