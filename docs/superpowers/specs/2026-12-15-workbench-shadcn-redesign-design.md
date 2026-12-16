# 驾考一点通 · 多角色工作台全面重塑设计文档（shadcn-vue + Tailwind CSS v4）

- **日期**：2026-12-15
- **分支**：`feat/workbench-shadcn-redesign`（基于已保存新版门户首页的 `feat/homepage-visual-redesign` `79f8032` 切出）
- **范围**：Vue 3 前端工作台架构、Vite 性能与零重载治理、Precision Zinc Studio 设计系统（支持浅/深模式）、首页→工作台「驾驶舱启程光幕」入场转场、侧栏功能切换方向动效，以及四角色全部 18 个工作台功能页面的逐页重塑。
- **不涉及**：后端业务接口契约不变、数据库表结构不变、新版门户首页（`HomePage.vue`）整体暖米纸视觉风格不变（仅为其「工作台」入口按钮接入转场触发器）。

---

## 1. 背景与目标（Intent & Why）

### 1.1 现状痛点（已通过代码与构建产物实证）

1. **切换功能卡顿与触发整页刷新**：
   - `vue/src/main.js` 已全量引入并注册 `ElementPlus`，但 `vue/vite.config.js` 同时启用了 `AutoImport` + `Components(ElementPlusResolver({ importStyle: 'sass' }))` + `ElementPlus({ useSource: true })` + 全局 `scss.additionalData`。
   - `vue/node_modules/.vite/deps/_metadata.json` 实证存在 50+ 个运行时按需发现的 `element-plus/es/components/*/style/index` 与整包 `echarts` 条目。用户每次点击尚未访问的侧栏菜单，Vite 都会临时触发依赖重优化与 Sass 重编译，进而通过 HMR 强制浏览器 **full page reload**。
   - `MainLayout.vue` 使用裸 `<router-view />`，无 `<KeepAlive>`、无路由预热、无过渡动画；切换路由即销毁组件、丢失 `MockExam` 进行中状态，并反复触发串行请求瀑布（如 `StudentDriving` 的 `loadProfile -> studentEnrollment -> DrivingAgentPanel`、`QuestionList` 每次翻页重复拉 `questionChapters`、`ExamRegistration` 每次进页触发外部可达性探测）。
2. **页面简陋、杂乱、样式缺失与重叠**：
   - 视觉割裂为三套体系（新首页暖米纸绿 vs 工作台冷蓝灰 vs AI 面板 Tailwind 蓝）；
   - 7 个页面模板引用了未定义的 CSS 类（`.dashboard-error`、`.list-error`、`.toolbar-actions`、`.inline-error`、`.local-error`、`.venue-error`）；
   - 存在明显重叠与溢出：`MockExam` 移动端底部 `.workspace-nav` 与 `.mobile-sheet-button` 同为 `position: sticky; bottom: 0; z-index: 1` 互相遮挡；`Dashboard` 默认 ECharts 标题与图例在窄屏碰撞且 KPI 行空出 1/3 留白；`QuestionList` 顶栏混合尺寸按钮错位；`ReportExport` 按钮 `margin-left` 与 `gap` 双倍叠加；`AgentRunHistory` 顶部 `margin-top: 20px` 导致大屏双栏错位；多处固定宽 `480px–680px` 弹窗/抽屉在小屏溢出；多处状态/角色/科目直接裸出英文码或数字。
3. **缺少从首页进入工作台的仪式感与功能切换的空间连续性**：
   - 首页点击「工作台」直接硬跳路由，且首页（暖米纸门户风）与工作台之间缺少视觉衔接。

### 1.2 核心目标（Goals）

1. **零重载、零卡顿**：彻底消除开发态路由切换触发的整页 reload 与 Sass 编译阻塞；通过 `<KeepAlive>`、角色路由预热与请求瀑布治理实现 `< 16ms` 热切体验。
2. **专属工作台视觉系统（Precision Zinc Studio）**：正式引入 **Tailwind CSS v4 + `shadcn-vue`（`reka-ui` + `lucide-vue-next`）**，打造独立于首页暖米纸风格的高效率 SaaS 精密工作台视觉，支持顶栏一键切换浅色/深色模式。
3. **保留侧栏功能结构，重塑全部 18 个页面**：严格保持 `appChildRoutes` 驱动的菜单可见性与四角色权限矩阵，逐一重构全部 18 个页面，消除简陋、杂乱、样式缺失与重叠问题。
4. **丝滑切换动效 + 帅气入场转场**：
   - 工作台内切换功能具备清晰方向感与合成层过渡；
   - 首页点击任意「工作台」入口触发 **「驾驶舱启程光幕（Cockpit Ignition Portal）」** 编排转场（点击坐标扩散光幕 + 角色 HUD 启程徽章 + 并行预加载 + 零白屏揭幕 + 壳体错落入场）。

### 1.3 非目标与反目标（Non-Goals & Anti-Goals）

- **非目标**：不重写后端 API、不修改四角色权限规则、不更改首页暖米纸视觉风格、不引入重型第三方 BI 图表库或状态管理框架。
- **反目标（即使功能可用也视为失败）**：
  - 引入 Tailwind 后导致新版首页、登录/注册页或剩余 Element Plus 控件样式错乱；
  - 破坏非管理员（学员/教练/驾校）彻底隐藏 AI 图编排/图轨迹/Token/诊断技术块的阶段 3/4/6 硬约束；
  - 破坏 `MainLayout.test.js`（`AC-06-07` / `T6-8` 菜单单一真相）、`tokens.test.js`、`vite.config.test.js` 或通过删除测试来换绿；
  - 动效造成白屏闪烁、阻塞键盘焦点、卡死在遮罩层，或忽略 `prefers-reduced-motion`。

---

## 2. 方案对比与最终选型（Approaches）

| 维度 | 方案 A：仅在 Element Plus 之上覆写样式 | **方案 B（已选定）：接入 Tailwind CSS v4 + `shadcn-vue`（`reka-ui`）重塑工作台** |
|---|---|---|
| 组件与审美上限 | 受限于 Element Plus DOM 结构，表格/卡片/侧栏难以达到现代 shadcn 精细度 | 原生复用 `shadcn-vue`（`Sidebar`/`Card`/`Table`/`Badge`/`Dialog`/`Sheet`/`Tabs` 等）与 Lucide 线性图标，精密 SaaS 质感一步到位 |
| 与首页样式隔离 | 简单 | 通过 Tailwind v4 分层导入（`theme` + `utilities` + 仅限 `.ws-root` 作用域的 base reset）实现与首页、登录页零冲突共存 |
| 现有单测迁移成本 | 极低 | 中等，需同步更新受重塑页面的 Vitest 测试断言与组件 stub，但核心业务契约（`data-testid`、接口调用、权限守卫、错误恢复）完整保留并增强 |
| **选定结论** | 未选 | **采用方案 B**，兼顾全新工作台格式、高可维护组件体系与零首页回归 |

---

## 3. 不可破坏的项目约束（Constraints）

1. **权限与安全边界**：四角色数据范围仅由服务端登录身份决定；API Key、JWT、SQL、完整 Prompt 不得进入响应、日志或前端展示。
2. **菜单与路由单一真相（`AC-06-07`）**：`MainLayout.vue` 必须直接从 `vue/src/router/routes.js` 的 `appChildRoutes` 派生侧栏菜单（禁止字面量 `const menus = [...]`），且角色显示必须调用 `formatRole`（`@/utils/labelMaps`）。
3. **AI 非管理员去技术化**：`STUDENT`、`COACH`、`SCHOOL` 页面禁止出现图编排摘要、节点流向、轮次、Token、诊断抽屉等技术细节；仅 `ADMIN` 可见 `AdminRunDiagnostics` 与 `/app/agent-model-settings`。
4. **既有契约保护**：
   - `vue/src/assets/css/global.css` 保留全部现有 `--ydt-*` 变量声明（保障 `tokens.test.js` 通过）；
   - `vue/vite.config.js` 保留 `test.exclude`、`loadEnv` 与 `/api` 代理配置（保障 `vite.config.test.js` 通过）；
   - `MainLayout.vue` 保留移动抽屉无障碍契约（`.aside` 的 `inert` / `aria-hidden`、`[data-testid="mobile-nav-toggle"]`、`Escape` 关闭与焦点回退、`.nick` 文本格式 `${nickname}（${formatRole(roleCode)}）`、`[data-testid="menu-item"]` 与 `data-index`）。
5. **可访问性与现代 Web 规范（Modern Web Guidance）**：
   - 所有动效严格走 GPU 合成属性（`transform`、`opacity`、`clip-path`），并遵守 `@media (prefers-reduced-motion: reduce)`；
   - 路由与转场完成后执行语义化焦点管理（`tabindex="-1"` 主区容器/标题）；
   - 表格与卡片使用容器查询（`@container`）、逻辑属性与 `scrollbar-gutter: stable` 防止布局抖动与溢出。

---

## 4. 架构设计详情

### 4.1 彻底根治切换卡顿与整页刷新（Vite + 路由运行时架构）

1. **消除 Vite 开发态依赖重发现与整页重载**：
   - 在 `vue/vite.config.js` 中：
     - 移除与全局 `app.use(ElementPlus)` 重复且触发按需 Sass 编译重载的 `AutoImport` / `Components(ElementPlusResolver({ importStyle: 'sass' }))` / `ElementPlus({ useSource: true })`；
     - 启用 `@tailwindcss/vite` 插件（Tailwind CSS v4）；
     - 配置 `css.preprocessorOptions.scss.api = 'modern-compiler'` 消除 Dart Sass `legacy-js-api` 警告与性能损耗；
     - 在 `optimizeDeps.include` 显式预构建所有高频工作台依赖：`element-plus`、`element-plus/dist/locale/zh-cn.mjs`、`@element-plus/icons-vue`、`reka-ui`、`lucide-vue-next`、`@vueuse/core`、`clsx`、`tailwind-merge`、`class-variance-authority`、`axios`、`pinia`、`vue-router`、`echarts/core`、`echarts/charts`、`echarts/components`、`echarts/renderers`；
     - 配置 `build.rollupOptions.output.manualChunks` 拆分 `vendor-vue`、`vendor-shadcn`、`vendor-element`、`vendor-echarts`。
   - 在 `vue/src/main.js` 中统一静态引入 Element Plus 样式（`element-plus/dist/index.css`）+ 主题覆盖 CSS（一次加载、零逐页重编），再引入 `tailwind.css` 与 `global.css`。
   - 将 `Dashboard.vue` 的 `await import('echarts')` 改为按需导入 `echarts/core`（仅 `BarChart` + `GridComponent` + `TooltipComponent` + `LegendComponent` + `CanvasRenderer`）。
2. **工作台 `<KeepAlive>` 保活 + 身份隔离 + 路由预热**：
   - 为 18 个工作台视图统一显式声明 `defineOptions({ name: 'Ws...' })`；
   - `MainLayout.vue` 内使用 `<KeepAlive :include="cachedViewNames" :max="8">` 包裹路由视图，并以 `userSessionKey`（`${roleCode}:${id}`）绑定外层边界，确保切换账号或退出登录时彻底销毁缓存实例、绝不跨角色串数据；
   - 列表类页面实现 `onActivated` 轻量静默刷新（保留已渲染数据与滚动位置，无闪烁白屏），`MockExam` 在保活状态下切换页面不丢失作答进度与倒计时；
   - 新增 `vue/src/features/workspace/useRoutePrewarm.js`：进入工作台后在浏览器空闲期（`requestIdleCallback`，降级 `setTimeout`）及鼠标悬停/聚焦侧栏菜单项时，静默预热当前角色有权限的懒加载路由 chunk，保证点击切换 `< 16ms` 立即响应。
3. **视图级请求瀑布、后台轮询与重复 Toast 治理**：
   - `vue/src/api/request.js`：支持 `config.silentError` 或通过 `error.__handledByInterceptor = true` 标记避免页面 `catch` 二次弹出 `ElMessage.error`；为非 2xx HTTP 状态（401/403/5xx）提供清晰中文提示并触发 401 登出跳转；支持透传 `AbortSignal`。
   - `StudentDriving.vue`：若 `store.user` 已由路由守卫加载则跳过重复 `store.loadProfile()`；`studentEnrollment()` 与 `<DrivingAgentPanel />` 并行挂载、互不阻塞。
   - `QuestionList.vue`：将 `questionChapters()` 与 `questionsPage()` 改为并行拉取（`Promise.allSettled`），并按科目缓存章节选项，避免翻页时重复阻塞（同时保留章节加载失败时的友好警告提示与列表可用性）。
   - `KnowledgeBase.vue`：仅当 `status.running === true` 且 `document.visibilityState === 'visible'` 时启用轮询（空闲立即停止）；补全 `try/catch` 与内联重试 UI。
   - `useAgentRunSession.js`：严格保留阶段 4 已验收的 SSE + 1 秒兜底状态机契约（不破坏既有单测），重点消除视图层挂载瀑布与跨路由销毁重建。
   - `ExamRegistration.vue`：对 `official-info` 增加模块级会话缓存（配手动「刷新状态」按钮），对 `venues` 下拉选项增加缓存与加载态。
   - `amapLoader.js`：增加 15 秒加载超时保护与可重试错误回退，避免外部 CDN 卡死。

---

### 4.2 视觉设计系统：Precision Zinc Studio（Tailwind CSS v4 + `shadcn-vue`）

#### 工具链与依赖规划（`vue/package.json` + `vue/components.json`）
- **新增依赖**：
  - 生产依赖：`reka-ui`、`lucide-vue-next`、`class-variance-authority`、`clsx`、`tailwind-merge`、`@vueuse/core`
  - 开发依赖：`tailwindcss`、`@tailwindcss/vite`、`tw-animate-css`
  - *Vue 版本核验*：若安装的 `reka-ui` 版本要求 `vue >= 3.5`（因 `useId()`），同步将 `vue` 升级至兼容小版本 `^3.5.x` 并运行全量单测与构建验证。
- **`vue/components.json`**：配置 `"typescript": false`、`"style": "new-york"`、`"baseColor": "zinc"`、`"cssVariables": true`、`aliases.ui = "@/components/ui"`、`aliases.utils = "@/lib/utils"`。
- **零冲突 CSS 分层策略（`vue/src/assets/css/tailwind.css`）**：
  - 不使用全局无作用域 `@import "tailwindcss";`（防止 Tailwind Preflight 破坏新版 `HomePage.vue`、`Login.vue` 及 Element Plus 按钮/表单默认样式）；
  - 改用显式分层引入：`@import "tailwindcss/theme.css" layer(theme);` + `@import "tailwindcss/utilities.css" layer(utilities);` + `@import "tw-animate-css";`，并将工作台基础排版、边框色与滚动条规范限定在 `.ws-root`（及带 `data-ws-portal` 属性的弹窗/抽屉传送层）内。

#### 色彩与语义令牌（严格区别于首页暖米纸绿）

| 语义角色 | Light Mode（默认：Precision Zinc Studio） | Dark Mode（一键切换） | 用途 |
|---|---|---|---|
| 工作台壳底色 `--ws-canvas` | `#f4f4f5` (`zinc-100`) | `#09090b` (`zinc-950`) | Inset 侧栏与外围衬底 |
| 侧栏底色 `--ws-sidebar` | `#fafafa` (`zinc-50`) | `#0d0d11` | 左侧固定/折叠导航轨 |
| 主画布与卡片 `--ws-surface` | `#ffffff` | `#121217` | 悬浮主工作区与内容卡片 |
| 次级柔底 `--ws-surface-muted` | `#f4f4f5` (`zinc-100`) | `#1b1b22` | 表头、筛选条、统计子块 |
| 精细边框 `--ws-border` | `#e4e4e7` (`zinc-200`) | `#27272a` (`zinc-800`) | 1px 轮廓线与分隔线 |
| 主文字 `--ws-ink` | `#09090b` (`zinc-950`) | `#fafafa` (`zinc-50`) | 标题、KPI 数值、表格主列 |
| 次级文字 `--ws-ink-secondary` | `#52525b` (`zinc-600`) | `#a1a1aa` (`zinc-400`) | 副标题、表头、表单标签 |
| 弱化文字 `--ws-ink-muted` | `#71717a` (`zinc-500`) | `#71717a` (`zinc-500`) | 辅助说明、空态占位 |
| 主强调色 `--ws-primary` | `#2563eb` (`cobalt-600`) | `#3b82f6` (`cobalt-500`) | 主按钮、激活导航指示条、焦点环 |
| 状态色（成功/警告/危险/信息） | Emerald `#059669` / Amber `#d97706` / Rose `#e11d48` / Sky `#0284c7` | 对应暗色半透明底 + 高亮文字 | 全站统一 `WsStatusBadge` 与图表色板 |

- **深浅模式机制（`vue/src/features/workspace/useWorkspaceTheme.js`）**：
  - 持久化至 `localStorage['ydt_ws_theme']`（默认 `'light'`，可选 `'dark'`）；
  - 仅在工作台壳 `.ws-root` 与工作台传送层弹窗生效（离开 `/app/*` 回到首页自动移除暗色属性，绝不污染首页暖米纸主题）；
  - 同步覆写工作台内 Element Plus 的 `--el-*` 变量，让保留的日期选择器/上传/图片预览组件在深浅模式下毫无违和感；
  - 切换主题时，对支持 `document.startViewTransition` 且未开启 `prefers-reduced-motion` 的浏览器提供从切换按钮扩散的丝滑局部微过渡。

#### 共享 `shadcn-vue` 基础与工作台复合组件库

1. **`vue/src/components/ui/*`（shadcn-vue 原语，JS 版本）**：
   - `button`、`card`、`badge`、`table`、`input`、`textarea`、`label`、`select`、`dialog`、`sheet`、`tabs`、`separator`、`skeleton`、`avatar`、`tooltip`、`dropdown-menu`、`alert`、`switch`、`progress`、`scroll-area`。
2. **`vue/src/components/workspace/*`（面向 18 个页面的高频业务骨架组件）**：
   - `WsPageHeader.vue`：标准页头（标题 + 简短业务副标题 + 角色/范围胶囊 + `flex-wrap` 右侧操作组）。
   - `WsStatCard.vue`：标准 KPI 指标卡（图标、标题、等宽 `tabular-nums` 大字数值、趋势/辅助说明、加载骨架）。
   - `WsFilterBar.vue`：统一筛选工具栏（关键词搜索、状态胶囊/下拉筛选、重置按钮、`flex-wrap` 自适应防挤爆）。
   - `WsDataTable.vue`：基于 `shadcn-vue` `Table` + Modern Web Guidance `responsive-table`（`container-type: inline-size`、黏性表头、`scrollbar-gutter: stable`、加载骨架行、内置空态、内置分页插槽）。
   - `WsStatusBadge.vue`：语义化状态徽章（自动映射 `formatStatus`/`formatRole`/`formatSubject` 到统一圆点+色块 Badge，消灭全站裸英文码与裸数字）。
   - `WsErrorBanner.vue` & `WsEmptyState.vue`：统一错误提示条（带就近「重试」按钮与 `role="alert"`）和空态组件（彻底消除 7 个页面缺失 CSS 类与 2 个页面双空态问题）。
   - `WsConfirmDialog.vue`：基于 `shadcn-vue` `Dialog` 的高危确认框（用于删错题、重建知识库、删除线路等）。
   - `WsPagination.vue`：简洁现代分页器（页码、总条数、禁用态与键盘导航）。

---

### 4.3 工作台外壳（`MainLayout.vue`）与功能切换过渡动画

#### 侧栏与顶栏布局（Sidebar Inset 架构）
- **菜单派生与分组排序（工程裁决，严格满足 `AC-06-07`）**：
  - 将 `vue/src/router/routes.js` 中 `appChildRoutes` 按 4 个连续业务分组重排，并在每条路由 `meta` 补充非破坏性元数据 `group` 与 `icon`（保留全部 `path`、`name`、`title`、`roles` 与 `defaultWorkspacePath(role)` 不变）：
    1. **`概览与智能`**：`dashboard`（数据看板）、`my-driving`（我的学车）、`my-students`（我的学员）、`intelligent-assistant`（智能助手）
    2. **`教学与招生`**：`enrollments`（招生管理）、`appointments`（练车预约）、`trainings`（培训签到）
    3. **`考试与题库`**：`venues`（考场与线路）、`exam-reg`（考场报考）、`mock-exam`（模拟考试）、`mock-records`（考试记录）、`wrong-book`（错题本）
    4. **`平台与治理`**：`schools`（驾校管理）、`users`（账号管理）、`questions`（题库管理）、`knowledge-base`（AI知识库）、`agent-model-settings`（Agent 模型配置）、`reports`（报表导出）
  - 重排后，侧栏连续分组渲染的顺序与 `appChildRoutes` 顺序 100% 一致：`MainLayout.test.js`（`expect(renderedItems).toEqual(expectedMenuRoutes)`）无需放宽断言即可全绿，同时方向过渡（`toIdx > fromIdx`）与视觉上下顺序完全吻合。
  - `MainLayout.vue` 继续从 `appChildRoutes` 实时过滤派生菜单，并为每个菜单项保留 `data-testid="menu-item"` 与 `data-index="/app/..."` 属性。
- **侧栏交互升级**：
  - 桌面端支持 **展开（248px）↔ 精简图标轨（68px）** 一键折叠（`localStorage['ydt_ws_sidebar_collapsed']` 持久化），折叠态悬停图标显示 `Tooltip`；
  - 移动端（`<= 900px`）自动切换为抽屉导航，完整保留 `inert` / `aria-hidden`、`mobile-nav-toggle`、`Escape` 键关闭、遮罩点击关闭与焦点恢复机制；
  - 侧栏底部常驻简洁用户身份卡（首字头像 + 昵称 + 角色徽章）。
- **顶栏（`56px` 黏性半透明顶栏）**：
  - 左侧：移动抽屉按钮 / 桌面侧栏折叠按钮 + 语义面包屑（`工作台 / <分组> / <当前页面标题>`）；
  - 右侧：浅色/深色模式切换按钮 + 「门户首页」按钮 + `.nick`（`${nickname}（${formatRole(roleCode)}）`）+ 「退出」按钮；
  - 顶栏底缘内嵌一根 `2px` 路由切换细光进度条（仅在异步 chunk 尚未就绪时短暂显影）。

#### 工作台内功能切换过渡动画
- 根据目标路由与来源路由在 `appChildRoutes` 中的索引差确定切换方向：
  - 向下切换（`toIdx > fromIdx`）：`ws-route-forward`（离场微上移 `-6px` 淡出 `110ms`，入场自下 `+10px` 顺滑浮现 `190ms cubic-bezier(0.22, 1, 0.36, 1)`）；
  - 向上切换（`toIdx < fromIdx`）：`ws-route-backward`（离场微下移 `+6px` 淡出 `110ms`，入场自上 `-10px` 顺滑浮现 `190ms`）；
  - 全程仅操作 `transform` 与 `opacity`（纯 GPU 合成层，无布局抖动），配合 `<KeepAlive>` 实现瞬时切换；
  - `@media (prefers-reduced-motion: reduce)` 下关闭位移动画，仅保留极轻透明度切换；
  - 每次切换完成后将焦点优雅移至主区容器（`tabindex="-1"`）以符合无障碍导航规范。

---

### 4.4 招牌动效：首页 → 工作台「驾驶舱启程光幕（Cockpit Ignition Portal）」

#### 触发入口与统一状态机
- 新增轻量响应式协调器 `vue/src/features/portal/useWorkspacePortal.js` 与全局顶层组件 `vue/src/components/portal/WorkspacePortalOverlay.vue`（挂载于 `App.vue` 根节点，独立于路由视图不被销毁）。
- 首页所有工作台入口（`HomePage.vue` 顶栏「工作台」按钮、`HomeHero.vue` 「进入学习工作台」、`HomeAiSection.vue` 三张角色卡片 CTA）均将点击事件坐标（或键盘触发时的按钮中心坐标）传入 `launchWorkspace({ event, roleCode, targetPath, router })`。
- 未登录用户直接按既有逻辑跳转 `/login`，不触发光幕。

#### 四拍精密编排（总时长 ~580ms，100% 合成层驱动）

```text
0ms             140ms           260ms              360ms            580ms
├─ 点击坐标捕获   ├─ HUD 徽章浮现  ├─ 路由同步落地     ├─ 光幕向上掀幕    ├─ 清理锁与焦点落位
├─ 并行预加载     ├─ 钴蓝光环扫过  │ (双屏障: ≥260ms   ├─ 侧栏左入(+0ms)  └─ 进入自由交互
│  Layout+目标页  └─ 2px 光束推进  │  且 chunk 就绪)   ├─ 顶栏轻落(+40ms)
└─ 圆形光幕扩张                    └─ 工作台在幕下就绪 └─ 卡片错落(+90ms)
```

1. **Phase 1 — 坐标扩散（`0ms → 260ms`）**：
   - 从点击坐标 `(px, py)` 以 `clip-path: circle(0px at var(--px) var(--py))` → `circle(155vmax at var(--px) var(--py))` 极速铺开深曜石精密光幕（`#09090b` 基底 + 微妙 `24px` 工程网格纹理 + 左上/右下克制钴蓝径向光晕）；
   - 同时发起 `MainLayout.vue` 与目标角色默认页 chunk 的并行 `import()` 预加载；
   - 画面中央浮现 **驾驶舱启程 HUD**：`BrandMark` 置于精细钴蓝轨迹环中（单次平滑描边扫过，无闪烁）+ 角色身份胶囊（`学员工作台` / `教练工作台` / `驾校工作台` / `平台管理工作台`）+ 目标模块副标题（如「正在进入 · 练车预约」/「正在进入 · 数据看板」）+ `2px` 流动光束进度条。
2. **Phase 2 — 幕后零白屏切换（`~260ms–320ms`）**：
   - 等待 `Promise.all([minBeat(260ms), prewarmTargetChunk, router.push(targetPath)])`（附带 `1800ms` 超时兜底与 `try/finally` 防锁死），确保工作台 DOM 在光幕下方完整渲染、零白屏闪动。
3. **Phase 3 — 掀幕与工作台阶梯入场（`320ms → 580ms`）**：
   - 光幕向上以 `clip-path: inset(0 0 100% 0)` + 轻微缩放淡出掀开；
   - 同时为 `.ws-root` 添加一次性 `data-portal-reveal="true"` 标记，驱动工作台壳体阶梯入场：侧栏从左微移归位（`0ms`）、顶栏从上微落（`40ms`）、主画布与内容卡片错落上浮（`90ms`），动画结束后自动移除标记。
4. **减弱动态偏好与兜底（Accessibility）**：
   - 检测到 `prefers-reduced-motion: reduce` 或 jsdom 测试环境时，直接执行 `router.push(targetPath)`（零延迟、零遮罩阻塞，确保 `HomePage.test.js` 等所有路由单元测试 100% 稳定通过）；
   - 从工作台点击「门户首页」返回首页时采用轻盈 `180ms` 淡切，不重复播放重型开场动画。

---

### 4.5 全部 18 个工作台功能页面逐页重塑蓝图

*(同时清理仓库中 0 行空文件 `vue/src/views/coach/MyStudents.vue`。)*

| 分组 | 路由 & 文件 | 角色 | 重塑布局格式与缺陷修复清单 |
|---|---|---|---|
| **概览与智能** | `/app/dashboard`<br>`views/Dashboard.vue` | ADMIN<br>SCHOOL | 顶部 `WsPageHeader`（含 `RoleAgentShortcut` + shadcn 导出下拉菜单）；**4 列响应式 KPI 卡片行**（学员总数 / 模拟考试均分 / 招生与预约总量 / 考场报考总量，全部由现有 `reportDashboard()` 聚合计算）；下方双列/主宽图表卡片（标题与图例上下分离根治重叠），改用按需 `echarts/core` + `ResizeObserver` + 深浅模式配色联动 + 骨架屏 + `WsErrorBanner` 重试。 |
| | `/app/intelligent-assistant`<br>`views/ai/RoleAgentWorkspacePage.vue` + `RoleAgentWorkspace.vue` / `AgentDashboardResult.vue` / `AgentRunHistory.vue` / `AdminRunDiagnostics.vue` | ADMIN<br>SCHOOL<br>COACH | 全面套入 Precision Zinc Studio 卡片容器（修复原裸灰背景无对比度与未定义 `var(--ydt-primary)`）；将原高 280px 的垂直表单压缩为紧凑水平工具条，让结果区首屏可见；修复大屏下 `AgentRunHistory` 顶部多出 `20px` 导致与主列错位；严格保留非管理员隐藏所有技术诊断块与全部既有 `data-testid`。 |
| | `/app/my-driving`<br>`views/student/StudentDriving.vue` + `DrivingAgentPanel.vue` | STUDENT | 拆分为上下两张清爽卡片：① **我的学车进度卡**（横向 5 阶段步骤条「科一→科二→科三→科四→已结业」+ 2 列紧凑报名档案格 + 快捷操作「预约练车 / 模拟考试」+ 符合条件时展开精致评价表单）；② **AI 练习建议面板**（Precision Zinc Studio 换肤、并行加载不再被档案骨架阻塞、修复历史侧栏错位）。 |
| | `/app/my-students`<br>`views/teaching/CoachStudents.vue` | COACH | 顶部 3 项汇总指标条（名下学员数 / 实操阶段人数 / 理论备考人数）+ `WsFilterBar`（按姓名/阶段筛选）；`WsDataTable` 移除重复 `<el-empty>`，以 `WsStatusBadge` 展示学习阶段与结构化计数徽章（预约/培训/报考）；点击「详情」滑出响应式 `Sheet`/弹窗展示学员完整档案。 |
| **教学与招生** | `/app/enrollments`<br>`views/enrollment/EnrollmentList.vue` | ADMIN<br>SCHOOL | `WsPageHeader` + 服务端状态筛选胶囊（全部/待审核/已通过/已拒绝，对接 `GET /enrollments?status=`，切换重置 `current=1`）；`WsDataTable` 状态徽章化，已终态行禁用「通过/拒绝」按钮防误点；修复未定义 `.toolbar-actions`；新增弹窗响应式宽度并重置表单。 |
| | `/app/appointments`<br>`views/teaching/AppointmentList.vue` | ALL 4 | `WsPageHeader` + 服务端状态筛选胶囊（对接 `GET /appointments?status=`，切换重置 `current=1`）；`WsDataTable` 精简操作列宽度、仅开放合法状态流转按钮、展示状态/科目 `WsStatusBadge`；补齐 `latestLoadId`/`disposed` 防竞态；学员预约弹窗增加教练加载态与关闭重置；错误条移至表格上方。 |
| | `/app/trainings`<br>`views/teaching/TrainingList.vue` | ALL 4 | `WsPageHeader` + 轻量本页统计概览；补齐列宽与时长/科目徽章；修复未定义 `.inline-error`；补齐 `latestLoadId`/`disposed` 防竞态；新增培训记录弹窗支持响应式布局与对齐输入框。 |
| **考试与题库** | `/app/venues`<br>`views/exam/VenueList.vue` | ALL 4 | `WsPageHeader` + 搜索栏（搜索自动重置 `current=1`）；精简考场表格，点击行展开为精致线路卡片/轻量列表（消除嵌套双横向滚动条）；高德地图弹窗升级为 `92vw` 响应式分栏视图并加入 15s 脚本加载超时兜底；管理员新增/编辑考场与线路弹窗改用响应式 2 列网格表单。 |
| | `/app/exam-reg`<br>`views/exam/ExamRegistration.vue` | ALL 4 | 顶部 12123 官方公告收拢为可折叠紧凑提示条（会话缓存 + 手动刷新，不再把表格挤出首屏）；修复教练双空态与未定义 `.local-error`/`.venue-error`；明确标注教练筛选作用范围；已审核行禁用审批按钮；报考弹窗缓存考场列表并加加载态。 |
| | `/app/mock-exam`<br>`views/mock/MockExam.vue` + `MockExamPanel.vue` 等 5 个子组件 | STUDENT | 采用 `shadcn-vue` 风格双科 Tab（`lazy` 懒挂载，避免后台科目倒计时空转）+ 路由 `<KeepAlive>` 切页不丢卷；统一美化题干卡、A/B/C/D 选项卡片与答题卡侧栏；**双主题令牌桥接（工程裁决）**：`MockExamPanel` 及 5 个子组件使用语义变量（`--exam-*`），在 `.ws-root` 工作台内自动映射为 Precision Zinc Studio（含深浅模式），在首页 `ExamHub.vue` 弹窗内自动映射回暖米纸+深松绿 `--hp-*`，彻底保护新版首页视觉一致性；**根治移动端重叠**：将 `.workspace-nav` 与 `.mobile-sheet-button` 合并为单一底部吸底操作条；交卷确认改用标准居中弹窗（修复 `position: absolute` 滚出视口）；替换废弃 `:label` 与裸 `<button>`。 |
| | `/app/mock-records`<br>`views/mock/MockRecords.vue` | STUDENT<br>COACH | 顶部 4 格统计条（本页考试次数 / 及格率 / 最高分 / 平均分）+ 服务端科目筛选胶囊（全部/科目一/科目四，对接 `GET /mock-exams/records?subject=`）+ `WsDataTable`；科目码 `1`/`4` 转为语义徽章、及格/不及格使用绿/红 `WsStatusBadge`、耗时秒数格式化为 `mm分ss秒`；修复未定义 `.local-error`；补齐竞态保护与空态快捷入口（「去模拟考试」）。 |
| | `/app/wrong-book`<br>`views/mock/WrongBook.vue` | STUDENT | 充分利用后端 `WrongItemVO` 已返回的完整 `question` 字段，升级为可展开错题复习工作台（展示科目徽章、章节标签、题干、错题次数警告徽章、最近出错时间；展开直接查看 A/B/C/D 选项、高亮正确答案与完整解析）；移出错题前增加二次确认防误删；删空末页自动回退上一页；提供「去模拟考试巩固」快捷入口；修复未定义 `.local-error`。 |
| **平台与治理** | `/app/schools`<br>`views/admin/SchoolList.vue` | ADMIN | `WsPageHeader` + 轻量本页统计条；`WsDataTable` 状态徽章化；保持既有「列表 + 新增驾校」写操作边界（不凭空新增未确认的编辑写链路）；新增弹窗改为 2 列分组表单，严格对应后端 `CreateSchoolBody` 真实字段（基本信息：名称/代码/城市；联系与营业：地址/电话/营业时间；收费标准：C1/C2 价格；初始驾校管理员账号：用户名/密码），彻底消除超长单列弹窗溢出。 |
| | `/app/users`<br>`views/admin/UserList.vue` | ADMIN<br>SCHOOL | 补齐服务端四角色筛选胶囊 + 用户名搜索框（对接 `GET /users?roleCode=&username=`，切换自动重置 `current=1`）；表格中 `roleCode` 与 `status` 全部渲染为 `WsStatusBadge`；修复未定义 `.list-error`；修复 `openCoach`/`openStudent` 未重置上次表单数据的问题；弹窗改响应式宽度。 |
| | `/app/questions`<br>`views/admin/QuestionList.vue` | ADMIN | 修复顶栏上传/导出/新增按钮尺寸与对齐错乱；服务端科目筛选切换重置 `current=1`；表格科目列转为中文徽章；`questionChapters` 与 `questionsPage` 并行拉取并按科目缓存消除翻页阻塞；修复弹窗中 `form.chapter` 被两个字段重复绑定的 Bug，并将科目改为下拉选择。 |
| | `/app/knowledge-base`<br>`views/admin/KnowledgeBase.vue` | ADMIN | 顶部 4 格索引状态卡（索引状态 / 文档总数 / 分片总数 / 最近更新）；响应式元数据网格；重建索引加 `WsConfirmDialog` 二次确认；将无条件 10 秒轮询改为「仅运行中且页面可见时轮询」并补齐完整错误捕获与重试 UI。 |
| | `/app/agent-model-settings`<br>`views/admin/AgentModelSettings.vue` + `AgentModelScopeCard.vue` | ADMIN | 将多层堆叠提示压缩为顶部统一紧凑状态条；ENV 摘要改用 1→2→4 列自适应网格（替代溢出 `<el-descriptions :column="4">`）；角色卡片内部改为顶部标签表单彻底解除 110px 左标签挤压；版本历史抽屉改用响应式 `Sheet`（`w-full sm:max-w-xl`）；补全请求序号与 `disposed` 保护。 |
| | `/app/reports`<br>`views/report/ReportExport.vue` | ADMIN<br>SCHOOL | 彻底重做为 **6 张结构化导出中心卡片网格**（招生 / 预约 / 培训 / 报考 / 账号 / 题库，其中「题库」仅管理员可见，与后端 `@PreAuthorize` 严格一致），每张卡片含 Lucide 图标、报表名称、导出字段说明、独立加载态下载按钮（保留 `data-testid="export-*"`）与成功反馈；根治 Element Plus 按钮 `margin-left + gap` 双倍间距 Bug。 |

---

## 5. 留给实施阶段的合理裁量空间（Left to Builder）

- 具体 Tailwind 工具类微调、间距与圆角像素微调（遵循 `4px` 栅格与 `rounded-lg`/`rounded-xl` 层次即可）；
- 个别复杂表单控件（日期时间选择器 `el-date-picker`、上传 `el-upload`、星级 `el-rate`、图片预览 `el-image`）在视觉已与 Precision Zinc Studio 对齐的前提下，可继续保留 Element Plus 成熟交互以防引入不稳定的自定义日期控件；
- 测试 stub 的最小适配写法，只要保留并增强核心交互、权限与可访问性断言。

---

## 6. 验收与验证标准（Verification Plan）

1. **零重载与性能验证**：启动 Vite dev 后，以四个角色依次点击全部侧栏菜单项，验证控制台无 `[vite] ✨ optimized dependencies changed. reloading`、Network 无二次页面整刷、热切响应顺滑无白屏。
2. **全量单元测试**：`cd vue && npm.cmd test` 全部既有与新增测试 100% 通过（涵盖 Vite 配置、主题切换、驾驶舱转场状态机、侧栏派生与无障碍、全部重构页面行为与防回归测试）。
3. **生产构建验证**：`cd vue && npm.cmd run build` 成功，无 Sass 废弃警告与打包错误，chunk 拆分合理。
4. **真机浏览器视觉与交互走查**：启动本地开发/联调服务，用浏览器实测并截图验收：
   - 首页点击「工作台」的 **Cockpit Ignition Portal** 入场转场；
   - 四角色（学员/教练/驾校/管理员）工作台浅色模式与深色模式；
   - 桌面宽屏（1440px）与移动端窄屏（375px）无重叠、无横向溢出、无未定义样式残留。
