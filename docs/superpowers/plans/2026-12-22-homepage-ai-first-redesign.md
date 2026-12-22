# 驾考直通车 · 首页 AI-First 重构与浅色大厂视觉升级实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将首页 AI 问答升级为首屏宽屏旗舰工作台（占满首屏 ~80%+ 面积），围绕其重构整页模块顺序，并将首页与登录页全面切换为干净明亮的浅色大厂产品配色体系（原 `home-hero.jpg` 移作登录页左栏低透明度背景氛围层）。

**Architecture:** 首页采用「56px 纯白通栏导航 → 首屏紧凑命令与状态条 (`HomeHero.vue`) → 无缝满屏级 AI 对话舞台 (`HomeAiSection.vue` + `AiChatPanel.vue` `variant="hero"`) → 下沉式三角色能力条 → 学车流程 + 模拟考试 → 驾校榜单与评价 → 报名与合作入驻」架构；配色统一为与已登录工作台同源的浅灰白 `#F7F8FA`/`#FFFFFF` + 钴蓝 `#2563EB`（作用域化 `--hp-*` / `--lp-*`，不动 `global.css`）；登录页升级为浅色建筑感左右分栏布局（左栏以低透明度低饱和 `home-hero.jpg` 铺底并嵌真实 AI 对话微预览卡，右栏纯白聚焦登录表单）。

**Tech Stack:** Vue 3.5 (`<script setup>`), Element Plus 2.7, Lucide Vue Next, Modern CSS (`dvh`, `@container`, subgrid fallback, logical properties), Vitest + `@vue/test-utils`, Vite 5.

**Spec:** `docs/superpowers/specs/2026-12-22-homepage-ai-first-redesign-design.md`

## Global Constraints

- 严禁修改任何后端 Java 代码、数据库迁移、SSE 契约与 `vue/package.json`（零新增依赖）。
- 严禁修改 `vue/src/assets/css/global.css` 中的 `--ydt-*` 基准变量，严禁在 Vue SFC `<style scoped>` 中使用 `:global(...) descendant`（由 `tokens.test.js` 强校验）。
- 严禁修改 `BrandMark.vue` 原版绿金 SVG 路径与 `public/favicon.svg`；首页与登录页使用 `<BrandMark variant="mono" />` 配合新钴蓝徽章；`HomePage.vue` 必须包含 `驾考直通车`，且不得出现 `驾考一点通` 或 `AI 驾培`（由 `BrandMark.test.js` 强校验）。
- 严禁修改工作台（`MainLayout.vue`、`/app/*`）与注册页（`Register*.vue`）。
- 保持所有既有单测绿色（不得删除测试换绿）；首屏与登录页严禁出现暗绿发光黑箱（`#14241e`/`#10261f`）、暖米底（`#faf7f0`/`#f5efe2`）、非加载态脉冲点、彩虹渐变顶条与公路虚线装饰。
- 严格遵循 TDD（红 → 绿 → 重构）与中文 Git 提交规范，所有改动留在 `feat/homepage-ai-first-redesign` 分支。

## Review Focus

1. **游客 `variant="hero"` 且 `displayPrompts` 为空数组**：空态欢迎区不得渲染空网格残影，对话态不得渲染空追问条，输入框居中可用。→ 由 Task 2 单元测试锁定。
2. **首页运行期身份切换（`GUEST ↔ STUDENT`）及 `focusInput()` 安全保护**：在 `variant="hero"` 下切换身份不残留旧侧栏/旧追问区，组件未挂载或 textarea 不存在时调用 `focusInput()` 不抛错。→ 由 Task 2 & Task 3 单元测试锁定。
3. **矮桌面屏（`1280×720`）与窄移动屏（`375×812`）输入框防裁切**：桌面端 `.ai-shell` 采用 `clamp(480px, calc(100dvh - 196px), 780px)` 保证 720p 不溢底，移动端 `<= 900px` 改为自适应高度 + 有界滚动消息区，输入框永远可见无横向溢出。→ 由 Task 2 静态/组件测试与 Task 6 浏览器三端实测锁定。
4. **超宽 Markdown 内容（宽表格、长链接）不撑破 880px 阅读列**：`.ai-text` 必须保留 `min-width: 0; max-width: 100%;` 与 `overflow-wrap: anywhere;`，`.ai-markdown :deep(table)` 保留 `overflow-x: auto;`。→ 由 Task 2 `AiChatPanel.test.js` 锁定。
5. **登录页背景图 `home-hero.jpg` 加载失败降级与窄屏折叠**：`@error` 时隐藏破图图标仅显示洁净浅色底纹；`< 960px` 移动端左栏隐藏且表单区仍完整展示品牌标识与登录表单，零横向溢出。→ 由 Task 5 `Login.test.js` 与 Task 6 浏览器实测锁定。

---

### Task 1: 首屏导航滚动联动与顶部优先 (`useHomeMotion.js`) + `index.html` 主题色

**Files:**
- Modify: `vue/src/features/home/useHomeMotion.js`
- Modify: `vue/src/features/home/useHomeMotion.test.js`
- Modify: `vue/index.html`

**Interfaces:**
- Consumes: 浏览器 `window.scrollY`、`IntersectionObserver`、`matchMedia`。
- Produces: `useHomeMotion(rootRef, sectionIds = ['top', 'ai', 'flow', 'exam', 'schools', 'enroll']) -> { activeSection, scrolled, setActiveSection }`。

- [ ] **Step 1: Write failing tests in `vue/src/features/home/useHomeMotion.test.js`**

添加 3 条测试断言：
1. 默认 `sectionIds` 顺序以 `'top'` 开头且 `'ai'` 排在 `'flow'` 之前（验证新首屏 AI 顺序）；
2. 当 `window.scrollY <= 24` 且未处于 `setActiveSection` 锁定期间时，即使 `spyObserver` 报告 `#ai` 交集占比更高，`activeSection` 仍保持 `'top'`；而当 `window.scrollY > 24` 时允许 `#ai` 成为 `activeSection`；且在 `setActiveSection('ai', { lockMs: 900 })` 锁定期间，`scroll` 事件位于顶部也不会覆盖 `'ai'`；
3. `vue/index.html` 的 `<meta name="theme-color">` 为 `#f7f8fa`。

- [ ] **Step 2: Run test to verify RED**

Run (in `vue/`): `npx vitest run src/features/home/useHomeMotion.test.js`
Expected: FAIL（默认顺序仍为旧顺序，且 `scrollY <= 24` 时 `#ai` 会抢占 `'top'`，`index.html` 仍为 `#0e6b4b`）。

- [ ] **Step 3: Implement updates in `useHomeMotion.js` and `vue/index.html`**

- 在 `useHomeMotion.js` 中将默认 `sectionIds` 更新为 `['top', 'ai', 'flow', 'exam', 'schools', 'enroll']`；
- 在 `handleScroll()` 中：更新 `scrolled.value = window.scrollY > 18`，且当 `window.scrollY <= 24 && Date.now() >= lockSpyUntil && sectionIds.includes('top')` 时设置 `activeSection.value = 'top'`；
- 在 `spyObserver` 回调中：在 `if (Date.now() < lockSpyUntil) return` 后增加 `if (window.scrollY <= 24 && sectionIds.includes('top')) { activeSection.value = 'top'; return }`；
- 在 `vue/index.html` 中将 `<meta name="theme-color" content="#0e6b4b">` 更新为 `<meta name="theme-color" content="#f7f8fa">`。

- [ ] **Step 4: Run tests to verify GREEN**

Run (in `vue/`): `npx vitest run src/features/home/useHomeMotion.test.js src/P2AuditFixesFrontend.test.js src/components/BrandMark.test.js`
Expected: PASS（0 failed）。

- [ ] **Step 5: Commit**

```bash
git add vue/index.html vue/src/features/home/useHomeMotion.js vue/src/features/home/useHomeMotion.test.js
git commit -m "feat(home): 调整首屏滚动联动顺序并增加顶部高亮优先"
```

---

### Task 2: 旗舰宽屏 AI 对话组件升级 (`AiChatPanel.vue` + `AiConversationList.vue`)

**Files:**
- Modify: `vue/src/components/ai/AiChatPanel.vue`
- Modify: `vue/src/components/ai/AiConversationList.vue`
- Modify: `vue/src/components/ai/AiChatPanel.test.js`

**Interfaces:**
- Consumes: `useAiChatSession`, `renderSafeMarkdown`, `AiConversationList`, `useUserStore`。
- Produces:
  - `AiChatPanel` props: `{ roleLabel, description, prompts, showHeader = true, variant = 'default' }`；
  - `AiChatPanel` exposed: `defineExpose({ focusInput })`（安全聚焦内部输入框，textarea 不存在时静默跳过）。

- [ ] **Step 1: Write failing tests in `vue/src/components/ai/AiChatPanel.test.js`**

新增针对 `variant="hero"` 的测试集（不修改任何现有 `variant="default"` 测试）：
1. **游客 `variant="hero"` 空态全宽无重复**：不渲染 `.ai-prompt-column`；渲染 `[data-testid="ai-welcome"]` 与最多 4 张 `.ai-welcome-card`（不复用 `.ai-prompt` 类）；点击 `.ai-welcome-card` 立即触发 `aiChatStream` 并清空输入；当 `displayPrompts` 为空时不渲染 `.ai-welcome-grid`；
2. **游客 `variant="hero"` 对话态动态追问条**：首轮回答后隐藏 `[data-testid="ai-welcome"]`，渲染 `[data-testid="ai-hero-followups"]` 展示动态追问芯片且点击直发；当 `displayPrompts` 为空时不渲染 `[data-testid="ai-hero-followups"]`；
3. **已登录 `variant="hero"` 去重**：保留 `.ai-conversation-column`（支持收起/展开）；空态时渲染 `[data-testid="ai-welcome"]` 并隐藏 `.ai-inline-prompts`；有消息后自动显示 `.ai-inline-prompts` 并隐藏 `[data-testid="ai-welcome"]`；
4. **身份运行期切换 & `focusInput()` 安全保护**：`GUEST -> STUDENT` 切换时无缝出现 `.ai-conversation-column` 并移除游客追问条；调用 `wrapper.vm.focusInput()` 聚焦 `textarea`（且卸载/无元素时不抛错）。

- [ ] **Step 2: Run test to verify RED**

Run (in `vue/`): `npx vitest run src/components/ai/AiChatPanel.test.js`
Expected: FAIL（新增 4 条 `variant="hero"` 与 `focusInput` 用例失败，既有测试保持绿）。

- [ ] **Step 3: Implement `AiChatPanel.vue` and `AiConversationList.vue`**

- `AiChatPanel.vue`：
  - 新增 `variant: { type: String, default: 'default', validator: (v) => v === 'default' || v === 'hero' }` prop 与 `isHero = computed(() => props.variant === 'hero')`；
  - 新增 `inputRef = ref(null)` 绑定在 `<el-input ref="inputRef" ... />`，实现 `focusInput()`（兼容 Element Plus `inputRef.value?.focus?.()` 与原生 DOM `querySelector('textarea')?.focus?.()`，安全守卫空值）并 `defineExpose({ focusInput })`；
  - 模板按 `isHero` 分流：
    - 左侧栏：`v-if="authenticated && !sidebarCollapsed"` 显示 `.ai-conversation-column`；`v-else-if="!authenticated && !isHero"` 显示 `.ai-prompt-column`；
    - 顶栏 `.ai-desktop-bar`：`v-if="authenticated"`，内部 `.ai-inline-prompts` 仅在 `!isHero || hasConversationMessages` 时显示；
    - `.ai-messages` 内新增 `.ai-messages-inner` 阅读列包裹：空态在 `isHero` 下渲染 `[data-testid="ai-welcome"]`（含 Lucide 图标、标题「有什么驾考或选校问题，直接问我」、差异化副标题「支持实时查询公开驾校评分与收费、科一/科四交规解析及备考规划」以及 `v-if="displayPrompts.length"` 下的 2×2 `.ai-welcome-card` 网格），`default` 模式继续渲染 `<el-empty>`；
    - 底部输入区：在 `isHero && !authenticated && hasConversationMessages && displayPrompts.length` 时于输入舱正上方渲染 `[data-testid="ai-hero-followups"]` 横向追问芯片条；在 `isHero` 下将 `.ai-input-area` 升级为居中 `min(100%, 880px)` 的一体化圆角输入舱（`.ai-composer-shell`），内嵌无边框 textarea + 底部快捷键提示、免责小字与清空/发送操作栏；
  - 样式全面切换为浅色大厂极简钴蓝体系（`#ffffff` / `#f8fafc` / `#0f172a` / `#2563eb` / `#eff6ff` / `#ecfdf5`），桌面端 `variant="hero"` `.ai-shell` 设为 `block-size: clamp(480px, calc(100dvh - 196px), 780px)`，移动端 `<= 900px` 改为 `block-size: auto; min-block-size: min(72dvh, 560px)` 且 `.ai-messages` 为 `min-block-size: 300px; max-block-size: 54dvh; overflow-y: auto`；保留 `.ai-text { min-width: 0; max-width: 100%; }` 与 `.ai-markdown :deep(table) { overflow-x: auto; }` 静态契约。
- `AiConversationList.vue`：统一为洁白卡片 + `#f8fafc` 悬停 + `#eff6ff` 激活态与 `#2563eb` 左侧高亮条及主按钮。

- [ ] **Step 4: Run tests to verify GREEN**

Run (in `vue/`): `npx vitest run src/components/ai/AiChatPanel.test.js src/assets/css/tokens.test.js`
Expected: PASS（0 failed）。

- [ ] **Step 5: Commit**

```bash
git add vue/src/components/ai/AiChatPanel.vue vue/src/components/ai/AiConversationList.vue vue/src/components/ai/AiChatPanel.test.js
git commit -m "feat(ai-chat): 升级首页宽屏对话舞台、欢迎引导与浅色大厂交互风格"
```

---

### Task 3: 首屏紧凑命令栏 (`HomeHero.vue`) + 旗舰 AI 舞台区块 (`HomeAiSection.vue`)

**Files:**
- Modify: `vue/src/components/home/HomeHero.vue`
- Modify: `vue/src/components/home/HomeHero.test.js`
- Modify: `vue/src/components/home/HomeAiSection.vue`
- Modify: `vue/src/components/home/HomeAiSection.test.js`

**Interfaces:**
- Consumes: Task 2 的 `AiChatPanel`（`variant="hero"` 与 `focusInput()`）。
- Produces:
  - `HomeHero`：保持全部现有 props & emits（`start-practice` / `find-school` / `open-workspace` / `open-ai`），渲染为单行紧凑首屏命令与状态栏（不含 `home-hero.jpg`）；
  - `HomeAiSection`：保持全部现有 props & emits，暴露 `defineExpose({ focusInput })`，渲染顺序为 `.ai-workbench-frame`（首屏核心）在前、`.ai-role-grid`（轻量浅色三栏卡）在后。

- [ ] **Step 1: Update & write failing tests in `HomeHero.test.js` and `HomeAiSection.test.js`**

- `HomeHero.test.js`：
  - 将原断言 `home-hero.jpg` 的测试更新为：断言 `HomeHero` 以紧凑首屏命令栏渲染且不再渲染实拍大图 `img`（`expect(wrapper.find('img').exists()).toBe(false)`），仍完整保留 `start-practice`/`find-school`/`open-workspace`/`.ai-pill-trigger`/`h1#home-hero-title`/`.student-snapshot`/skeleton/retry 全部测试；
- `HomeAiSection.test.js`：
  - 新增测试验证传给 `AiChatPanel` 的 `variant` 为 `'hero'`；
  - 新增测试验证 DOM 顺序上 `.ai-workbench-frame` 位于 `.ai-role-grid` 之前；
  - 新增测试验证 `wrapper.vm.focusInput()` 透传调用 `AiChatPanel` 的 `focusInput()`。

- [ ] **Step 2: Run tests to verify RED**

Run (in `vue/`): `npx vitest run src/components/home/HomeHero.test.js src/components/home/HomeAiSection.test.js`
Expected: FAIL（`HomeHero` 仍渲染 `img`，`HomeAiSection` 尚未传 `variant="hero"`、`.ai-role-grid` 仍在上方、未暴露 `focusInput`）。

- [ ] **Step 3: Implement `HomeHero.vue` and `HomeAiSection.vue`**

- `HomeHero.vue`：
  - 移除 `heroImage` 导入与右侧大图/绿色遥测卡堆叠，重构为单行紧凑纯白细边命令状态栏（`padding: 12px 18px; border-radius: 14px; border: 1px solid var(--hp-border); background: var(--hp-surface);`）；
  - 左区：`<h1 id="home-hero-title">驾考直通车 · AI 学车顾问</h1>` + 轻蓝 `.ai-pill-trigger`（无脉冲点）；
  - 中区：游客 3 项公开统计芯片（保留 `[data-testid="stat-skeleton-bar"]` x3）或学员 4 项 `.student-snapshot` 芯片（保留 4 个 `<strong>` 与 `student-wrong-book-loading/error`、`student-records-loading/error` 及重试按钮）；
  - 右区：紧凑 `[data-testid="start-practice"]`、`[data-testid="find-school"]`、`[data-testid="open-workspace"]` 按钮组；
- `HomeAiSection.vue`：
  - 移除暗墨绿 `.ai-pavilion` 渐变黑箱；
  - 先渲染 `.ai-workbench-frame`：顶部 48px 洁白一体化细栏（`#ai-title`、`ai-description`、浅蓝 `.role-badge`）+ `<AiChatPanel ref="chatPanelRef" variant="hero" :show-header="false" ... />`；
  - 后渲染 `.ai-role-band` / `.ai-role-grid`（`margin-block-start: 28px`）：3 张纯白细边角色能力卡（统一低饱和灰蓝图标底，无红黄绿彩虹撞色，保留全部 3 个 `data-testid` CTA 与事件）；
  - 通过 `defineExpose({ focusInput: () => chatPanelRef.value?.focusInput?.() })` 暴露聚焦能力。

- [ ] **Step 4: Run tests to verify GREEN**

Run (in `vue/`): `npx vitest run src/components/home/HomeHero.test.js src/components/home/HomeAiSection.test.js src/P2AuditFixesFrontend.test.js`
Expected: PASS（0 failed）。

- [ ] **Step 5: Commit**

```bash
git add vue/src/components/home/HomeHero.vue vue/src/components/home/HomeHero.test.js vue/src/components/home/HomeAiSection.vue vue/src/components/home/HomeAiSection.test.js
git commit -m "feat(home): 重构首屏紧凑命令栏并将 AI 对话舞台置顶放大"
```

---

### Task 4: 首页主壳 AI-First 编排 (`HomePage.vue`) 与下方四区块浅色大厂视觉统一

**Files:**
- Modify: `vue/src/views/HomePage.vue`
- Modify: `vue/src/views/HomePage.test.js`
- Modify: `vue/src/components/home/LearningFlowSection.vue`
- Modify: `vue/src/components/home/ExamHub.vue`
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`
- Modify: `vue/src/components/home/EnrollmentSection.vue`
- Modify: `vue/src/components/home/HomeStateBlock.vue`

**Interfaces:**
- Consumes: Task 1 的 `useHomeMotion`、Task 3 的 `HomeHero` 与 `HomeAiSection`（`focusInput()`）。
- Produces: 整页浅色大厂 Token 体系（`--hp-*`）、56px 纯白通栏导航、首屏 AI-First 版面结构及统一样式的专注答题/驾校详情弹窗。

- [ ] **Step 1: Write failing tests in `vue/src/views/HomePage.test.js`**

新增 3 条测试断言：
1. 首屏编排顺序：DOM 中 `.ai-band` 位于 `.flow-exam-band` 之前，且 `.hero-band` 与 `.ai-band` 不含 `data-reveal`（确保首屏即时可见不被滚动动画延迟）；
2. `openAi()` 触发定位并聚焦：点击顶栏「AI 助手」或首屏 `.ai-pill-trigger` 会调用 `HomeAiSection` 的 `focusInput()`；
3. 视觉契约守卫：`HomePage.vue` 使用 `<BrandMark ... variant="mono"`、不含旧暗绿 `#14241e` / 暖米 `#faf7f0` / 公路 `.lane-divider`，且 `ExamHub.vue` 的 `.focused-exam-panel` 声明了 `--exam-primary: #2563eb` 浅色钴蓝 Token。

- [ ] **Step 2: Run test to verify RED**

Run (in `vue/`): `npx vitest run src/views/HomePage.test.js`
Expected: FAIL（新增 3 条断言失败）。

- [ ] **Step 3: Implement `HomePage.vue` and restyle the 5 below-the-fold home components**

- `HomePage.vue`：
  - 将 `.home-page` CSS 变量全面更新为设计文档 §3.1 浅色大厂 Token 体系（彻底去除点阵背景、径向光晕与暖米底）；
  - 顶栏 `.site-header` 改为 56px 全宽纯白半透明通栏（无悬浮大圆角胶囊），内部容器宽 `min(1560px, calc(100% - 48px))`，品牌图标改用 `<span class="brand-mark-badge"><BrandMark :size="20" variant="mono" /></span>`（副标题保持 `科一至科四 · 一站拿证`）；
  - `.site-nav` 6 按钮顺序更新为：`首页`（`top`）、`AI 助手`（`ai`）、`学车流程`（`flow`）、`模拟考试`（`exam`）、`驾校榜单`（`schools`，保持第 5 项）、`{{ isStudent() ? '我的报名' : '报名入口' }}`（`enroll`，保持末项）；
  - `<main id="top">` 内区块顺序调整为：`.hero-band` → `.ai-band`（均无 `data-reveal`，宽 `min(1560px, calc(100% - 48px))`）→ `.flow-exam-band`（`data-reveal`，宽 `min(1440px, calc(100% - 48px))`）→ `.discovery-band`（`data-reveal`）→ `.enroll-band`（`data-reveal`）；移除 `.lane-divider`；
  - `openAi()` 同时执行 `scrollTo('ai')` 与 `homeAiSectionRef.value?.focusInput?.()`；页脚图标改用 `<BrandMark :size="20" variant="mono" />`；保持 `.is-revealed { opacity: 1; transform: none; }` 契约。
- `LearningFlowSection.vue`：纯白卡片 + `#e2e8f0` 细实线轨道 + `#2563eb` 激活节点与步骤号 + `#eff6ff` 激活步骤卡。
- `ExamHub.vue`：去除 `.exam-entry--s1/s4::before` 彩虹顶条，按钮改用 `#2563eb` 主色 + 干净次按钮，并在 `.focused-exam-panel` 上显式定义浅色钴蓝 `--exam-*` / `--hp-*` Token（使 Teleport 出的 `MockExamPanel` 弹窗彻底对齐新配色）。
- `SchoolDiscoverySection.vue`：纯白榜单与评价卡片、`#f8fafc` 列表行、低饱和 1/2/3 名徽章、`#d97706` 评分星级、`#2563eb` 详情链接，并全面换肤 `.school-detail-dialog` 弹窗内部样式（保持 `width="min(92vw, 680px)"` 与 `append-to-body`）。
- `EnrollmentSection.vue`：纯白报名卡与公开驾校网格、`#2563eb` 驾校首字徽章与表单控件主色；右侧 `.partner-wing` 彻底去除暗绿渐变，重塑为通透浅蓝调卡片（`linear-gradient(180deg, #eff6ff 0%, #f8fafc 100%)`、`1px solid #bfdbfe`、`#0f172a` 标题、`#2563eb` 主按钮）。
- `HomeStateBlock.vue`：中性灰骨架 `#e2e8f0` 与钴蓝重试按钮。

- [ ] **Step 4: Run tests to verify GREEN**

Run (in `vue/`): `npx vitest run src/views/HomePage.test.js src/components/home/ src/components/BrandMark.test.js src/assets/css/tokens.test.js src/P2AuditFixesFrontend.test.js`
Expected: PASS（0 failed）。

- [ ] **Step 5: Commit**

```bash
git add vue/src/views/HomePage.vue vue/src/views/HomePage.test.js vue/src/components/home/LearningFlowSection.vue vue/src/components/home/ExamHub.vue vue/src/components/home/SchoolDiscoverySection.vue vue/src/components/home/EnrollmentSection.vue vue/src/components/home/HomeStateBlock.vue
git commit -m "feat(home): 重排 AI-First 首页结构并统一浅色大厂配色体系"
```

---

### Task 5: 登录页建筑感浅色分栏重构 (`Login.vue`) + 单元测试 (`Login.test.js`)

**Files:**
- Modify: `vue/src/views/Login.vue`
- Create: `vue/src/views/Login.test.js`

**Interfaces:**
- Consumes: `BrandMark` (`variant="mono"`), `@/assets/imgs/home-hero.jpg`, `@/api/auth` (`login`), `@/stores/user`, `defaultWorkspacePath`。
- Produces: 浅色分栏登录页（保留 `/login` 路由、`username`/`password` 表单校验、登录后 redirect 与 4 条导航链接）。

- [ ] **Step 1: Write failing tests in `vue/src/views/Login.test.js`**

创建 `Login.test.js` 覆盖：
1. 渲染浅色建筑感分栏结构：左侧展示区包含装饰性低透明度背景图 `img[alt=""][aria-hidden="true"]`（来源为 `home-hero.jpg`，触发 `@error` 后安全隐藏）、品牌名 `驾考直通车`、核心卖点文案与含 `数据依据：公开驾校信息` 的产品对话微预览卡；
2. 右侧表单区渲染 `BrandMark`、用户名与密码显式标签、登录按钮，以及 `/register`、`/register/coach`、`/register/school`、`/` 四条链接；
3. 提交成功调用 `login(form)`、`store.setAuth(token, user)` 并跳转 `route.query.redirect || defaultWorkspacePath(roleCode)`；
4. 样式守卫：`Login.vue` 源码不含旧暗绿渐变 `#10261f` / `#164436`。

- [ ] **Step 2: Run test to verify RED**

Run (in `vue/`): `npx vitest run src/views/Login.test.js`
Expected: FAIL（`Login.vue` 仍为旧暗绿纯色背景单卡结构）。

- [ ] **Step 3: Implement `vue/src/views/Login.vue`**

- 采用浅色中性画布 `#f7f8fa` + 居中双栏建筑感卡片（`inline-size: min(1040px, calc(100% - 48px)); min-block-size: 600px; border-radius: 24px;`）；
- 左栏（`.login-showcase`）：
  - 铺底装饰图 `<img v-if="!heroImageFailed" class="showcase-bg-img" :src="heroImage" alt="" aria-hidden="true" @error="heroImageFailed = true" />`（`opacity: 0.14; filter: saturate(0.28) contrast(0.96); object-fit: cover;`）+ 通透日间浅色渐变柔光层 `.showcase-veil`（确保深墨文字对比度 > 12:1 且毫无刺眼色彩）；
  - 顶部 `<span class="brand-badge"><BrandMark :size="22" variant="mono" /></span>` + `驾考直通车`；
  - 中部清晰标题「AI 伴学，让拿证每一步都有数」+ 3 条 Lucide 图标精简卖点；
  - 下部纯白「AI 对话微预览卡」（含示例问句、结构化要点答复与浅绿 `数据依据：公开驾校信息` 胶囊）。
- 右栏（`.login-auth`）：
  - 纯白背景 + 移动端顶部品牌 Lockup + 清晰标题 `欢迎登录` / 副标题；
  - 显式标签「用户名」「密码」+ `44px` 输入框（`--el-color-primary: #2563eb`）+ 全宽 `44px` 钴蓝 `登录` 按钮；
  - 底部 4 条快捷分流链接；`< 960px` 移动端隐藏左栏仅居中呈现纯白登录卡片。
- 保持 `BrandMark.test.js` 对 `Login.vue` 包含 `驾考直通车` 与 `BrandMark` 的检查全绿。

- [ ] **Step 4: Run tests to verify GREEN**

Run (in `vue/`): `npx vitest run src/views/Login.test.js src/components/BrandMark.test.js src/assets/css/tokens.test.js`
Expected: PASS（0 failed）。

- [ ] **Step 5: Commit**

```bash
git add vue/src/views/Login.vue vue/src/views/Login.test.js
git commit -m "feat(login): 重构登录页为浅色建筑感分栏并融入低饱和实拍背景"
```

---

### Task 6: 全量前端回归、生产构建与浏览器三端实景验收

**Files:**
- Verify all modified files; polish any visual issue discovered in live browser review.

- [ ] **Step 1: Run full frontend Vitest suite and production Vite build**

Run (in `vue/`): `npm test` and `npx vite build`
Expected: 全部测试文件通过（0 failed），`vite build` 退出码 0。

- [ ] **Step 2: Live browser visual verification across 3 viewports (`1920×1080`, `1440×900`, `375×812`)**

启动本地 Vite 开发服务（或检查既有 `localhost:5173`），通过浏览器核验：
1. 首页 `1920×1080` 与 `1440×900`：首屏无需滚动即可看到完整宽屏 AI 对话舞台 + 底部输入框，空态欢迎卡片居中美观、发起模拟输入/滚动查看下方「角色能力条 / 学车流程 + 模拟考试 / 驾校榜单 / 报名与入驻」配色统一清爽无“AI 味”；
2. 首页 `375×812` 移动端：无横向滚动条、导航与输入框完整可见无裁切；
3. 登录页 `1440×900` 与 `375×812`：左栏低透明度 `home-hero.jpg` 质感克制柔和、文字清晰锐利、右栏登录表单居中利落，移动端单栏清爽。
若实测发现任何视觉瑕疵，立刻微调并重跑全量测试与构建直至完美。

- [ ] **Step 3: Final verification & commit polish (if any)**

按 `verification-before-completion` 确认最后一次提交后全量 `npm test` + `npx vite build` 全绿并向用户汇报结果与关键截图/改版对照。
