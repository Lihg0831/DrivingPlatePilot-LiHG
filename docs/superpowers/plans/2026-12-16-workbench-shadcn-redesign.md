# 驾考一点通 · 多角色工作台 shadcn-vue 全面重塑实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Eliminate workbench route-switch reloads and lag, introduce a Tailwind CSS v4 + `shadcn-vue` (`reka-ui` + `lucide-vue-next`) Precision Zinc Studio workbench design system with Light/Dark mode, add the Homepage → Workbench "Cockpit Ignition Portal" entry animation and directional route transitions, and redesign all 18 workbench views across all 4 roles.

**Architecture:** Replace conflicting per-route Element Plus Sass auto-resolvers with a single static Element Plus stylesheet + pre-bundled `optimizeDeps` + scoped Tailwind CSS v4 layering (`.ws-root`), mount a `KeepAlive` + route-prewarm `MainLayout` derived exclusively from reordered 4-group `appChildRoutes`, coordinate Homepage → Workbench transitions via a root-mounted `WorkspacePortalOverlay` + `useWorkspacePortal`, and rebuild all 18 views on a shared `Ws*` composite component kit built atop `shadcn-vue` primitives.

**Tech Stack:** Vue 3.5 (`vue` JS SFC), Vite 5.4, Vue Router 4.3, Pinia 2.1, Tailwind CSS v4 (`@tailwindcss/vite`), `shadcn-vue` (`typescript: false`, `reka-ui`, `lucide-vue-next`, `class-variance-authority`, `clsx`, `tailwind-merge`, `@vueuse/core`, `tw-animate-css`), Element Plus 2.7 (retained for specialized pickers/upload/rate & portal pages), `echarts/core` (tree-shaken), Vitest 2.1 + Vue Test Utils, Playwright.

**Spec:** [docs/superpowers/specs/2026-12-15-workbench-shadcn-redesign-design.md](../specs/2026-12-15-workbench-shadcn-redesign-design.md)

## Global Constraints

- Four-role data scope is server-determined only; no client-supplied scope params; zero API Key/JWT/SQL/full-prompt exposure.
- `MainLayout.vue` must derive menus exclusively from `appChildRoutes` in `vue/src/router/routes.js` (no literal `const menus = [...]`) and must format role labels via `formatRole` from `vue/src/utils/labelMaps.js` (`AC-06-07` / `T6-8`).
- Non-admin roles (`STUDENT`, `COACH`, `SCHOOL`) must never render AI graph orchestration, node flow, round/token counters, or `AdminRunDiagnostics`; only `ADMIN` sees diagnostics and `/app/agent-model-settings`.
- Preserve all existing `--ydt-*` tokens in `vue/src/assets/css/global.css` (`tokens.test.js`) and retain `test.exclude`, `loadEnv`, and `/api` proxy in `vue/vite.config.js` (`vite.config.test.js`).
- Preserve the warm parchment + deep emerald visual design of `HomePage.vue` and `ExamHub.vue` with zero CSS regression.
- All animations must run on GPU compositor properties (`transform`, `opacity`, `clip-path`), respect `@media (prefers-reduced-motion: reduce)`, and manage focus safely.
- On Windows PowerShell, invoke npm/npx as `npm.cmd` / `npx.cmd`. Every commit must use a clear Chinese commit message on branch `feat/workbench-shadcn-redesign`.
- Never delete existing tests to force green; migrate test stubs cleanly and add TDD tests for every new behavior.

## Review Focus

1. **Dark-mode / Tailwind style leak onto `HomePage.vue`**: Leaving `/app/*` in dark mode back to `/` must clear workbench dark theme state on document portals so `HomePage` stays untouched, and Tailwind v4 must not inject global Preflight resets that alter `HomePage` or Element Plus controls (pinned in Task 1 & Task 2 tests).
2. **Cross-account `<KeepAlive>` cache leakage**: Logging out as one role/user and entering as another must reset cached workbench component instances via `userSessionKey` so stale rows/charts from the prior user never appear (pinned in Task 4 `MainLayout.test.js`).
3. **Portal overlay lock trap on double-click, unauthenticated redirect, or chunk failure**: `useWorkspacePortal` must bypass overlay when unauthenticated or under `prefers-reduced-motion` / jsdom, reject concurrent clicks cleanly, and always clear overlay & lock inside `finally` within the 1800ms safety cap (pinned in Task 3 `useWorkspacePortal.test.js`).
4. **Deleting the last row on page `> 1` in `WrongBook.vue`**: Removing the sole remaining item on page 2+ must step `query.current` back by 1 and reload instead of stranding the student on an empty page (pinned in Task 9 `WrongBook.test.js`).
5. **Duplicate error toasts, unhandled rejections, and stale race writes**: `request.js` marks handled errors to stop duplicate `ElMessage.error` popups; `KnowledgeBase`, `AppointmentList`, `TrainingList`, and `AgentModelSettings` guard async completions with `disposed` / sequence IDs and catch errors cleanly (pinned in Task 1, Task 7, and Task 10 tests).

---

## File Map Overview

- **Foundation & Runtime (Task 1–2)**: `vue/package.json`, `vue/components.json`, `vue/vite.config.js`, `vue/src/main.js`, `vue/src/assets/css/tailwind.css`, `vue/src/assets/css/global.css`, `vue/src/lib/utils.js`, `vue/src/api/request.js`, `vue/src/components/ui/*`, `vue/src/components/workspace/*`, `vue/src/features/workspace/useWorkspaceTheme.js`, `vue/src/features/workspace/useRoutePrewarm.js`.
- **Portal & Shell (Task 3–4)**: `vue/src/features/portal/useWorkspacePortal.js`, `vue/src/components/portal/WorkspacePortalOverlay.vue`, `vue/src/App.vue`, `vue/src/views/HomePage.vue`, `vue/src/components/home/HomeHero.vue`, `vue/src/components/home/HomeAiSection.vue`, `vue/src/router/routes.js`, `vue/src/layout/MainLayout.vue`.
- **18 Workbench Views (Task 5–10)**: All 18 route views in `vue/src/views/**`, embedded panels (`DrivingAgentPanel.vue`, `MockExamPanel.vue` + 5 subcomponents, `RoleAgentWorkspace.vue` + AI dashboard/history/diagnostics, `AgentModelScopeCard.vue` + `AgentModelTestDialog.vue`), `vue/src/utils/amapLoader.js`, deletion of 0-line orphan `vue/src/views/coach/MyStudents.vue`.

---

### Task 1: Vite Zero-Reload Architecture, Tailwind CSS v4, `shadcn-vue` Primitives & `request.js` Hardening

**Files:**
- Modify: `vue/package.json`
- Create: `vue/components.json`
- Modify: `vue/vite.config.js`
- Modify: `vue/src/vite.config.test.js`
- Modify: `vue/src/main.js`
- Create: `vue/src/assets/css/tailwind.css`
- Modify: `vue/src/assets/css/global.css` (additive only — keep all existing `--ydt-*` lines intact)
- Create: `vue/src/lib/utils.js`
- Create: `vue/src/components/ui/` primitives (`button`, `card`, `badge`, `table`, `input`, `textarea`, `label`, `select`, `dialog`, `sheet`, `tabs`, `separator`, `skeleton`, `avatar`, `tooltip`, `dropdown-menu`, `alert`, `switch`, `progress`)
- Modify: `vue/src/api/request.js`
- Create: `vue/src/api/request.test.js`

**Interfaces:**
- Produces:
  - `cn(...inputs): string` exported from `@/lib/utils`
  - `shadcn-vue` JS UI components under `@/components/ui/<name>/index.js` (`Button`, `Card*`, `Badge`, `Table*`, `Input`, `Textarea`, `Label`, `Select*`, `Dialog*`, `Sheet*`, `Tabs*`, `Separator`, `Skeleton`, `Avatar*`, `Tooltip*`, `DropdownMenu*`, `Alert*`, `Switch`, `Progress`)
  - `.ws-root` & `[data-ws-theme="dark"]` CSS custom properties (`--ws-canvas`, `--ws-sidebar`, `--ws-surface`, `--ws-surface-muted`, `--ws-border`, `--ws-ink`, `--ws-ink-secondary`, `--ws-ink-muted`, `--ws-primary`, `--background`, `--foreground`, `--card`, `--muted`, `--accent`, `--border`, `--ring`) in `vue/src/assets/css/tailwind.css`
  - `isHandledApiError(error): boolean` exported from `@/api/request`, plus `error.__handledByInterceptor = true` on interceptor-toasted failures and `config.silentError` opt-out

- [ ] **Step 1: Write failing tests for Vite zero-reload config and `request.js` error deduplication**
  - Extend `vue/src/vite.config.test.js` to assert:
    - retains existing `exclude`, `loadEnv`, `VITE_API_TARGET` assertions;
    - includes `@tailwindcss/vite` and `optimizeDeps.include` covering `element-plus`, `reka-ui`, `lucide-vue-next`, `echarts/core`;
    - does NOT invoke `ElementPlusResolver({ importStyle: 'sass' })` or `ElementPlus({ useSource: true })`;
    - sets `api: 'modern-compiler'` under `css.preprocessorOptions.scss`.
  - Create `vue/src/api/request.test.js` asserting:
    - non-zero envelope `{ code: 500, message: '失败' }` calls `ElMessage.error` once and sets `error.__handledByInterceptor === true` and `isHandledApiError(error) === true`;
    - `config.silentError = true` suppresses interceptor `ElMessage.error` and sets `isHandledApiError(error) === false`;
    - HTTP 401 transport error clears auth and redirects to `Login`;
    - HTTP 500 transport error shows Chinese message `'服务暂时不可用，请稍后重试'` rather than raw English axios text.

- [ ] **Step 2: Run new tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/vite.config.test.js src/api/request.test.js`
  - Expected: FAIL on new Vite and `request.js` assertions.

- [ ] **Step 3: Install Tailwind CSS v4 + `shadcn-vue` runtime dependencies**
  - Run (with network access): `Set-Location vue; npm.cmd install reka-ui lucide-vue-next class-variance-authority clsx tailwind-merge @vueuse/core && npm.cmd install -D tailwindcss @tailwindcss/vite tw-animate-css`
  - Verify `vue` resolved version is `>= 3.5` (if `package.json` still pins `^3.4.21`, align range to `^3.5.13` to match `reka-ui` peerDeps).

- [ ] **Step 4: Configure `vue/components.json`, `vue/vite.config.js`, `vue/src/main.js`, `vue/src/assets/css/tailwind.css`, `vue/src/lib/utils.js`, and `vue/src/api/request.js`**
  - Create `vue/components.json` with `"typescript": false`, `"style": "new-york"`, `"baseColor": "zinc"`, `"cssVariables": true`, `tailwind.config: ""`, `tailwind.css: "src/assets/css/tailwind.css"`.
  - Update `vue/vite.config.js` to replace the 3 per-route Element Plus plugins with `tailwindcss()`, add `scss.api: 'modern-compiler'`, `optimizeDeps.include` (all core + shadcn + echarts/core deps), and `build.rollupOptions.output.manualChunks`.
  - Update `vue/src/main.js` to statically import `'element-plus/dist/index.css'`, `'@/assets/css/tailwind.css'`, and `'@/assets/css/global.css'` in exact cascade order.
  - Author `vue/src/assets/css/tailwind.css` using `@import "tailwindcss/theme.css" layer(theme);`, `@import "tailwindcss/utilities.css" layer(utilities);`, `@import "tw-animate-css";`, `@custom-variant dark (&:where([data-ws-theme="dark"], [data-ws-theme="dark"] *));`, Precision Zinc Studio light/dark tokens scoped to `.ws-root` and `[data-ws-portal]`, and Element Plus `--el-*` variable synchronization inside `.ws-root` / `[data-ws-theme="dark"]`. Do NOT import unscoped `tailwindcss/preflight.css` globally (scope box-sizing/button/border resets to `.ws-root`).
  - Create `vue/src/lib/utils.js` exporting `cn(...inputs)`.
  - Implement `vue/src/api/request.js` error deduplication (`__handledByInterceptor`, `isHandledApiError`, `silentError`, Chinese HTTP error mapping, 401 transport handling).

- [ ] **Step 5: Scaffold `shadcn-vue` JS UI primitives under `vue/src/components/ui/`**
  - Pull exact component structures via `shadcn-vue` MCP / `npx.cmd shadcn-vue@latest add` (or clean JS equivalents matching `shadcn-vue` New York + `reka-ui` APIs) for all 19 primitives (`button`, `card`, `badge`, `table`, `input`, `textarea`, `label`, `select`, `dialog`, `sheet`, `tabs`, `separator`, `skeleton`, `avatar`, `tooltip`, `dropdown-menu`, `alert`, `switch`, `progress`).
  - Verify `tokens.test.js` still passes (all `--ydt-*` variables preserved in `global.css`).

- [ ] **Step 6: Verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/vite.config.test.js src/api/request.test.js src/assets/css/tokens.test.js src/views/HomePage.test.js`
  - Expected: All PASS, zero Sass legacy-js-api warnings.
  - Commit: `feat(工作台底座): 治理Vite依赖预构建零重载并接入Tailwind v4与shadcn-vue基础组件库`

---

### Task 2: Precision Zinc Studio Composite Kit (`Ws*`) + Theme & Route Prewarm Composables

**Files:**
- Create: `vue/src/features/workspace/useWorkspaceTheme.js`
- Create: `vue/src/features/workspace/useWorkspaceTheme.test.js`
- Create: `vue/src/features/workspace/useRoutePrewarm.js`
- Create: `vue/src/features/workspace/useRoutePrewarm.test.js`
- Create: `vue/src/components/workspace/WsPageHeader.vue`
- Create: `vue/src/components/workspace/WsStatCard.vue`
- Create: `vue/src/components/workspace/WsFilterBar.vue`
- Create: `vue/src/components/workspace/WsDataTable.vue`
- Create: `vue/src/components/workspace/WsStatusBadge.vue`
- Create: `vue/src/components/workspace/WsPagination.vue`
- Create: `vue/src/components/workspace/WsErrorBanner.vue`
- Create: `vue/src/components/workspace/WsEmptyState.vue`
- Create: `vue/src/components/workspace/WsConfirmDialog.vue`
- Create: `vue/src/components/workspace/workspaceKit.test.js`

**Interfaces:**
- Consumes: `cn` from `@/lib/utils`, `@/components/ui/*`, `formatStatus`/`formatRole`/`formatSubject` from `@/utils/labelMaps`, `appChildRoutes` from `@/router/routes`.
- Produces:
  - `useWorkspaceTheme()`: returns `{ theme, isDark, setTheme(mode), toggleTheme(event?), syncBodyPortal(active) }` (persists to `localStorage['ydt_ws_theme']`, removes `[data-ws-theme]` from `document.documentElement` when `syncBodyPortal(false)` is called on leaving `/app/*` so `HomePage` never turns dark).
  - `useRoutePrewarm()`: returns `{ prewarmRoute(path), prewarmRoleRoutes(roleCode) }` (idempotent per-path cache; skips unauthorized routes; schedules idle preloading cleanly).
  - `WsPageHeader` (`props: { title, description, badge }`, slots `actions`, `badge`).
  - `WsStatCard` (`props: { label, value, hint, tone, loading }`, slot `icon`).
  - `WsFilterBar` (default slot + `#actions` slot, responsive `flex-wrap gap-2.5`).
  - `WsDataTable` (`props: { loading, empty, emptyText, emptyDescription, minWidth }`, slots `header`, `default`, `empty`, `footer`; applies `@container` + sticky `thead` + `scrollbar-gutter: stable` per Modern Web Guidance `responsive-table`).
  - `WsStatusBadge` (`props: { value, kind: 'status' | 'role' | 'subject' | 'pass' | 'custom', label, tone }`).
  - `WsPagination` (`props: { current, size, total, disabled }`, emits `update:current`, `change`).
  - `WsErrorBanner` (`props: { message, retryTestId, loading }`, emits `retry`).
  - `WsEmptyState` (`props: { title, description }`, slots `icon`, `action`).
  - `WsConfirmDialog` (`props: { open, title, description, confirmText, cancelText, variant, loading }`, emits `update:open`, `confirm`).

- [ ] **Step 1: Write failing tests for theme scoping, route prewarming, and composite kit**
  - `useWorkspaceTheme.test.js`: verifies default `'light'`, `toggleTheme()` persists `'dark'` to `ydt_ws_theme`, `syncBodyPortal(true)` sets `data-ws-theme="dark"` on `document.documentElement`, and `syncBodyPortal(false)` removes `data-ws-theme` so Homepage is never leaked into dark mode (Review Focus #1).
  - `useRoutePrewarm.test.js`: verifies `prewarmRoleRoutes('STUDENT')` invokes lazy `component()` only for routes including `'STUDENT'` and deduplicates repeat calls.
  - `workspaceKit.test.js`: verifies `WsStatusBadge` maps `APPROVED`/`REJECTED`/`PENDING`/`ADMIN`/`STUDENT`/`1`/`4` to Chinese labels & semantic tones; `WsErrorBanner` renders `role="alert"` and emits `retry`; `WsPagination` calculates page bounds and disables prev/next at edges; `WsConfirmDialog` emits `confirm` and closes cleanly.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/features/workspace/ src/components/workspace/`
  - Expected: FAIL with module not found.

- [ ] **Step 3: Implement `useWorkspaceTheme.js`, `useRoutePrewarm.js`, and all 9 `Ws*` components**
  - Keep every component concise, focused, keyboard-accessible, and responsive (`375px`–`1440px`).

- [ ] **Step 4: Run tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/features/workspace/ src/components/workspace/`
  - Expected: All PASS.
  - Commit: `feat(工作台组件): 新增深浅主题治理、路由预热与 shadcn-vue 复合骨架组件库`

---

### Task 3: Signature Homepage → Workbench Transition ("Cockpit Ignition Portal")

**Files:**
- Create: `vue/src/features/portal/useWorkspacePortal.js`
- Create: `vue/src/features/portal/useWorkspacePortal.test.js`
- Create: `vue/src/components/portal/WorkspacePortalOverlay.vue`
- Create: `vue/src/components/portal/WorkspacePortalOverlay.test.js`
- Modify: `vue/src/App.vue`
- Modify: `vue/src/views/HomePage.vue`
- Modify: `vue/src/components/home/HomeHero.vue`
- Modify: `vue/src/components/home/HomeAiSection.vue`

**Interfaces:**
- Consumes: `defaultWorkspacePath` from `@/router`, `appChildRoutes` from `@/router/routes`, `formatRole` from `@/utils/labelMaps`, `BrandMark` from `@/components/BrandMark.vue`, `useRoutePrewarm` from `@/features/workspace/useRoutePrewarm`.
- Produces:
  - `useWorkspacePortal()`: singleton composable returning `{ state, launchWorkspace({ event, roleCode, targetPath, router }), consumeRevealFlag(), resetPortal() }` where `state` holds `{ active, phase: 'idle' | 'expand' | 'ready' | 'reveal', originX, originY, roleLabel, targetTitle, revealReady }`.

- [ ] **Step 1: Write failing tests for portal state machine and overlay**
  - `useWorkspacePortal.test.js`:
    - under `prefers-reduced-motion: reduce` or missing `matchMedia`, skips overlay and calls `router.push(targetPath)` immediately;
    - when motion enabled: captures click `(clientX, clientY)` (or element bounding box center), triggers parallel `MainLayout` + target chunk prewarm, moves through `expand → ready → reveal → idle`, calls `router.push(targetPath)`, and sets `revealReady`;
    - double-click while `active === true` is ignored (no duplicate `router.push`) (Review Focus #3);
    - if `router.push` rejects or redirects to `/login`, `finally` ALWAYS resets `active = false` and `phase = 'idle'` (Review Focus #3);
    - safety timeout (`1800ms`) guarantees overlay never hangs on slow chunk promise (Review Focus #3).
  - `WorkspacePortalOverlay.test.js`: verifies overlay renders role badge, target module title, `BrandMark`, `role="status"`, `aria-live="polite"`, and hides completely when `phase === 'idle'`.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/features/portal/ src/components/portal/`
  - Expected: FAIL.

- [ ] **Step 3: Implement `useWorkspacePortal.js`, `WorkspacePortalOverlay.vue`, mount in `App.vue`, and wire Homepage triggers**
  - Mount `<WorkspacePortalOverlay />` beside `<RouterView />` in `vue/src/App.vue`.
  - Update `HomePage.vue` (`goWorkspace(event)` / `openWorkspace(event)`), `HomeHero.vue` (`emit('open-workspace', $event)`), and `HomeAiSection.vue` (`emit('open-workspace', $event)`) so all 3 workspace triggers pass the triggering event into `launchWorkspace` when `store.token` exists (keeping unauthenticated click going straight to `/login`).
  - Choreograph the 4-beat CSS animation in `WorkspacePortalOverlay.vue` using GPU `clip-path`, `transform`, `opacity` with deep obsidian backdrop `#09090b`, 24px engineering grid, cobalt radial aura, single telemetry ring sweep, and 2px light beam (`@media (prefers-reduced-motion: reduce)` disables all spatial motion).

- [ ] **Step 4: Run portal + all 11 homepage test files to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/features/portal/ src/components/portal/ src/views/HomePage.test.js src/components/home/`
  - Expected: All PASS (zero regressions in 173 homepage tests).
  - Commit: `feat(入场转场): 实现首页进入工作台驾驶舱启程光幕转场与并行预热`

---

### Task 4: Reordered 4-Group `routes.js` & Precision Zinc Studio Sidebar Inset `MainLayout.vue`

**Files:**
- Modify: `vue/src/router/routes.js`
- Modify: `vue/src/layout/MainLayout.vue`
- Modify: `vue/src/layout/MainLayout.test.js`

**Interfaces:**
- Consumes: `appChildRoutes` (`meta: { title, roles, group, icon }`), `useWorkspaceTheme`, `useRoutePrewarm`, `useWorkspacePortal`, `formatRole` from `@/utils/labelMaps`, `BrandMark`, Lucide icons.
- Produces:
  - `appChildRoutes` in 4 contiguous groups (`概览与智能`, `教学与招生`, `考试与题库`, `平台与治理`) with `meta.group` and `meta.icon`.
  - `MainLayout.vue` hosting `.ws-root`, `[data-ws-theme]`, `<KeepAlive :include="KEEP_ALIVE_VIEWS" :max="8">` scoped by `userSessionKey`, directional `<Transition :name="routeTransitionName" mode="out-in">`, desktop collapsible rail, accessible mobile drawer, top breadcrumbs, Light/Dark toggle, and staggered `data-portal-reveal` entrance.

- [ ] **Step 1: Add new failing tests to `vue/src/layout/MainLayout.test.js`**
  - Keep ALL existing `MainLayout.test.js` tests untouched (including mobile `inert`/`aria-hidden`, focus restoration, `Escape`, role visibility, `T6-8` source check, `AC-06-07` strict `renderedItems` equality with `appChildRoutes`).
  - Add new tests asserting:
    - grouped sidebar headers render cleanly for visible groups only (no empty group headers);
    - desktop collapse toggle persists state to `ydt_ws_sidebar_collapsed` and toggles collapsed class;
    - Light/Dark toggle button calls theme switch and cleans up `data-ws-theme` on unmount;
    - changing `store.user` (account/role switch) updates `userSessionKey` binding to discard previous `<KeepAlive>` cache (Review Focus #2);
    - route direction switches between `ws-route-forward` and `ws-route-backward` based on `appChildRoutes` index order.

- [ ] **Step 2: Run `MainLayout.test.js` and router tests to verify RED on new assertions**
  - Run: `Set-Location vue; npx.cmd vitest run src/layout/MainLayout.test.js src/router/`
  - Expected: New assertions FAIL.

- [ ] **Step 3: Reorder `appChildRoutes` with `group`/`icon` metadata and rebuild `MainLayout.vue`**
  - Update `vue/src/router/routes.js` per §4.3 contiguous 4-group order (`dashboard`, `my-driving`, `my-students`, `intelligent-assistant` | `enrollments`, `appointments`, `trainings` | `venues`, `exam-reg`, `mock-exam`, `mock-records`, `wrong-book` | `schools`, `users`, `questions`, `knowledge-base`, `agent-model-settings`, `reports`).
  - Rebuild `vue/src/layout/MainLayout.vue`:
    - Pure `shadcn-vue` Sidebar Inset shell (zinc backdrop + elevated rounded white/dark main canvas);
    - Derive `menus` and `menuGroups` exclusively from `appChildRoutes` (keeping `data-testid="menu-item"` & `data-index` on every nav item and avoiding any literal `const menus = [` array so `T6-8` & `AC-06-07` stay green);
    - Wire `prewarmRoleRoutes(roleCode)` on mount and `prewarmRoute(item.path)` on pointerenter/focus;
    - Wire `syncBodyPortal(true)` on mount and `syncBodyPortal(false)` on `onBeforeUnmount`;
    - Wire `consumeRevealFlag()` for staggered cockpit entrance (`data-portal-reveal="true"`, auto-cleared after 500ms);
    - Wrap `<router-view v-slot="{ Component, route: viewRoute }">` inside `:key="userSessionKey"`, `<Transition :name="routeTransitionName" mode="out-in">`, and `<KeepAlive :include="KEEP_ALIVE_VIEWS" :max="8">`;
    - Focus main workspace region (`tabindex="-1"`) on route settle when not focused inside a dialog.

- [ ] **Step 4: Run `MainLayout.test.js` + router tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/layout/MainLayout.test.js src/router/`
  - Expected: All PASS.
  - Commit: `feat(工作台外壳): 重构 shadcn-vue Sidebar Inset 布局、四分组侧栏、KeepAlive 与方向切换动效`

---

### Task 5: Analytics & Export Workspaces (`Dashboard.vue`, `ReportExport.vue`)

**Files:**
- Modify: `vue/src/views/Dashboard.vue`
- Modify: `vue/src/views/Dashboard.test.js`
- Modify: `vue/src/views/report/ReportExport.vue`
- Modify: `vue/src/views/report/ReportExport.test.js`

**Interfaces:**
- Consumes: `WsPageHeader`, `WsStatCard`, `WsErrorBanner`, `DropdownMenu*`, `Button`, `Card*`, `Badge`, `Skeleton`, `useWorkspaceTheme`, `echarts/core` (`BarChart`, `GridComponent`, `TooltipComponent`, `LegendComponent`, `CanvasRenderer`).
- Produces: `WsDashboard` and `WsReportExport` named views (matching `KEEP_ALIVE_VIEWS`).

- [ ] **Step 1: Update & add failing tests in `Dashboard.test.js` and `ReportExport.test.js`**
  - `Dashboard.test.js`: mock `echarts/core` (`use`, `init`) + charts/components/renderers; verify 4 KPI stat cards render derived counts (`studentTotal`, `mockAvgScore`, enrollment/appointment total, examReg total), loading skeleton shows during fetch, retry recovers from error, unmount aborts chart init, and chart config places `legend` cleanly separated from card header (no title/legend collision).
  - `ReportExport.test.js`: verify 6 cards render for `ADMIN` (5 for `SCHOOL`, hiding `questions`), each preserving `data-testid="export-*"`, per-card loading lock prevents duplicate export, and description copy renders cleanly.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/Dashboard.test.js src/views/report/ReportExport.test.js`
  - Expected: FAIL on new assertions.

- [ ] **Step 3: Rebuild `Dashboard.vue` and `ReportExport.vue`**
  - `Dashboard.vue`: `defineOptions({ name: 'WsDashboard' })`, `WsPageHeader` + `RoleAgentShortcut` + shadcn export dropdown, 4-col responsive KPI `WsStatCard` strip, tree-shaken `echarts/core` bar chart with `ResizeObserver`, dark-mode theme reactive re-option, clean empty chart state, `onActivated` background refresh.
  - `ReportExport.vue`: `defineOptions({ name: 'WsReportExport' })`, `WsPageHeader` + 6-card responsive Export Center grid (`grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4`) with Lucide icons, scope copy, CSV column summary, individual button loading states, and zero Element Plus `margin-left` double-gap bug.

- [ ] **Step 4: Run tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/Dashboard.test.js src/views/report/ReportExport.test.js`
  - Expected: All PASS.
  - Commit: `feat(数据看板与报表): 重塑数据看板与六卡报表导出中心并接入按需 ECharts`

---

### Task 6: Core Management CRUD Workspaces (`SchoolList.vue`, `UserList.vue`, `QuestionList.vue`)

**Files:**
- Modify: `vue/src/views/admin/SchoolList.vue`
- Modify: `vue/src/views/admin/SchoolList.test.js`
- Modify: `vue/src/views/admin/UserList.vue`
- Modify: `vue/src/views/admin/UserList.test.js`
- Modify: `vue/src/views/admin/QuestionList.vue`
- Modify: `vue/src/views/admin/QuestionList.test.js`

**Interfaces:**
- Consumes: `WsPageHeader`, `WsFilterBar`, `WsDataTable`, `WsStatusBadge`, `WsPagination`, `WsErrorBanner`, `WsConfirmDialog`, `Dialog*`, `Button`, `Input`, `Select*`, `isHandledApiError`.
- Produces: `WsSchoolList`, `WsUserList`, `WsQuestionList` named views.

- [ ] **Step 1: Add failing tests for fixed bugs & upgraded layouts**
  - `SchoolList.test.js`: verify formatted status badge, `disposed` unmount guard, 2-col create form submits real `CreateSchoolBody` fields and preserves existing retry/concurrency tests.
  - `UserList.test.js`: verify role filter includes all 4 roles (`ADMIN`/`SCHOOL`/`COACH`/`STUDENT`), changing role or username filter resets `query.current = 1`, `openCoach`/`openStudent` resets previous form values, and table renders `formatRole`/`formatStatus` badges.
  - `QuestionList.test.js`: verify `questionChapters` and `questionsPage` execute in parallel (not sequential waterfall) and chapters are cached across page changes for the same subject, changing subject filter resets `query.current = 1`, dialog has single chapter field (no duplicate binding) and subject selector (`1`/`4`), and preserves all existing resilience tests.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/admin/SchoolList.test.js src/views/admin/UserList.test.js src/views/admin/QuestionList.test.js`
  - Expected: FAIL on new assertions.

- [ ] **Step 3: Rebuild `SchoolList.vue`, `UserList.vue`, and `QuestionList.vue`**
  - Apply Precision Zinc Studio layout (`WsPageHeader` + `WsFilterBar` + `WsErrorBanner` above `WsDataTable` + `WsPagination` + responsive `max-w-[92vw]` shadcn `Dialog`), eliminate all undefined CSS classes, keep `el-upload` cleanly styled as a compact button trigger in `QuestionList.vue`, and deduplicate `ElMessage.error` via `isHandledApiError`.

- [ ] **Step 4: Run tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/admin/SchoolList.test.js src/views/admin/UserList.test.js src/views/admin/QuestionList.test.js`
  - Expected: All PASS.
  - Commit: `feat(后台管理): 重塑驾校管理、账号管理与题库管理页面并消除翻页瀑布与字段冲突`

---

### Task 7: Enrollment & Teaching Operations (`EnrollmentList.vue`, `AppointmentList.vue`, `TrainingList.vue`, `CoachStudents.vue`) + Orphan Cleanup

**Files:**
- Modify: `vue/src/views/enrollment/EnrollmentList.vue`
- Modify: `vue/src/views/enrollment/EnrollmentList.test.js`
- Modify: `vue/src/views/teaching/AppointmentList.vue`
- Modify: `vue/src/views/teaching/AppointmentList.test.js`
- Modify: `vue/src/views/teaching/TrainingList.vue`
- Modify: `vue/src/views/teaching/TrainingList.test.js`
- Modify: `vue/src/views/teaching/CoachStudents.vue`
- Modify: `vue/src/views/teaching/CoachStudents.test.js`
- Delete: `vue/src/views/coach/MyStudents.vue` (0-line unused orphan)

**Interfaces:**
- Consumes: `Ws*` kit, `RoleAgentShortcut`, `Sheet*` / `Dialog*`, `el-date-picker` (inside `AppointmentList` / `TrainingList` dialogs synced with Precision Zinc tokens).
- Produces: `WsEnrollmentList`, `WsAppointmentList`, `WsTrainingList`, `WsCoachStudents` named views.

- [ ] **Step 1: Add failing tests for server filters, terminal button disabling, race guards, and single empty state**
  - `EnrollmentList.test.js`: verify server `status` filter pill resets `current = 1` and passes `status` to `enrollmentsPage`, already-`APPROVED`/`REJECTED` rows disable approve/reject buttons, `openAdd` resets form cleanly.
  - `AppointmentList.test.js`: verify server `status` filter resets `current = 1`, out-of-order responses cannot overwrite newer page (`latestLoadId`), unmount guard prevents stale writes (Review Focus #5).
  - `TrainingList.test.js`: verify `latestLoadId` + `disposed` race protection and styled `WsErrorBanner` above table (Review Focus #5).
  - `CoachStudents.test.js`: verify 3 KPI cards, client search & stage filter, single empty state (no duplicate empty render), and detail `Sheet`/dialog renders student record cleanly.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/enrollment/ src/views/teaching/`
  - Expected: FAIL on new assertions.

- [ ] **Step 3: Rebuild all 4 views and remove `vue/src/views/coach/MyStudents.vue`**
  - Keep all existing `data-testid` attributes (`enrollment-retry`, `status-${row.id}-*`, `appointments-retry`, `coach-options-retry`, etc.) and `RoleAgentShortcut` buttons intact.

- [ ] **Step 4: Run tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/enrollment/ src/views/teaching/`
  - Expected: All PASS.
  - Commit: `feat(教学招生): 重塑招生、练车预约、培训签到与我的学员页面并补齐竞态保护`

---

### Task 8: Exam Operations, Venues & AMap Resilience (`VenueList.vue`, `ExamRegistration.vue`, `amapLoader.js`)

**Files:**
- Modify: `vue/src/utils/amapLoader.js`
- Modify: `vue/src/utils/amapLoader.test.js`
- Modify: `vue/src/views/exam/VenueList.vue`
- Modify: `vue/src/views/exam/VenueList.test.js`
- Modify: `vue/src/views/exam/ExamRegistration.vue`
- Modify: `vue/src/views/exam/ExamRegistration.test.js`

**Interfaces:**
- Consumes: `Ws*` kit, `Dialog*`, `Button`, `Badge`, `loadAmapScript(key, securityJsCode, { timeoutMs })`.
- Produces: `WsVenueList`, `WsExamRegistration` named views; timeout-safe `loadAmapScript` (`15000ms` default, cleans up `loadPromise` on timeout so retry works).

- [ ] **Step 1: Add failing tests for AMap timeout, venue search reset, and cached official info**
  - `amapLoader.test.js`: verify `loadAmapScript` rejects with timeout error when script never fires `onload` within `timeoutMs`, resets `loadPromise`, and allows subsequent retry.
  - `VenueList.test.js`: verify search resets `query.current = 1`, compact expandable routes panel renders without nested horizontal table overflow, and preserves all existing route/geocode/map resilience tests.
  - `ExamRegistration.test.js`: verify collapsible official-info banner caches result across remounts (with manual refresh trigger), coach view renders only ONE empty state when empty, already-processed rows disable approve/reject, and venue options show loading state + session cache.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/utils/amapLoader.test.js src/views/exam/`
  - Expected: FAIL on new assertions.

- [ ] **Step 3: Implement `amapLoader.js` timeout and rebuild `VenueList.vue` & `ExamRegistration.vue`**
  - Keep all `data-testid` hooks (`venues-error`, `retry-venues`, `routes-error-*`, `retry-routes-*`, `save-venue`, `save-route`, `venue-geocode-error`, etc.).

- [ ] **Step 4: Run tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/utils/amapLoader.test.js src/views/exam/`
  - Expected: All PASS.
  - Commit: `feat(考场报考): 重塑考场线路与考场报考页面并增加高德地图超时兜底`

---

### Task 9: Student Learning & Mock Exam Suite (`StudentDriving.vue`, `DrivingAgentPanel.vue`, `MockExam*`, `MockRecords.vue`, `WrongBook.vue`)

**Files:**
- Modify: `vue/src/views/student/StudentDriving.vue`
- Modify: `vue/src/views/student/StudentDriving.test.js`
- Modify: `vue/src/components/DrivingAgentPanel.vue`
- Modify: `vue/src/views/mock/MockExam.vue`
- Modify: `vue/src/components/MockExamPanel.vue`
- Modify: `vue/src/components/MockExamPanel.test.js`
- Modify: `vue/src/components/mock/ExamQuestion.vue`
- Modify: `vue/src/components/mock/ExamQuestionSheet.vue`
- Modify: `vue/src/components/mock/ExamResult.vue`
- Modify: `vue/src/components/mock/ExamStartView.vue`
- Modify: `vue/src/components/mock/ExamWorkspaceHeader.vue`
- Modify: `vue/src/views/mock/MockRecords.vue`
- Modify: `vue/src/views/mock/MockRecords.test.js`
- Modify: `vue/src/views/mock/WrongBook.vue`
- Modify: `vue/src/views/mock/WrongBook.test.js`

**Interfaces:**
- Consumes: `Ws*` kit, `Tabs*`, `Dialog*`, `WsConfirmDialog`, `AgentDashboardResult`, `AgentRunHistory`, `useAgentRunSession`, `--exam-*` CSS semantic variables bridged to Precision Zinc Studio inside `.ws-root` and Warm Parchment `--hp-*` inside `HomePage`/`ExamHub`.
- Produces: `WsStudentDriving`, `WsMockExam`, `WsMockRecords`, `WsWrongBook` named views.

- [ ] **Step 1: Add failing tests for student suite fixes**
  - `StudentDriving.test.js`: verify skips redundant `store.loadProfile()` when `store.user` already exists, mounts `DrivingAgentPanel` in parallel without waiting for enrollment skeleton, renders 5-step stage stepper, preserves existing retry & review tests.
  - `MockExamPanel.test.js`: verify mobile bottom action bar is unified (no dual overlapping sticky bars), submit confirmation renders as modal dialog, and `--exam-*` token classes preserve existing practice/simulation flows.
  - `MockRecords.test.js`: verify 4-stat KPI strip, server `subject` filter resets `current = 1`, formats subject (`科目一`/`科目四`), pass badge, and `mm分ss秒` duration.
  - `WrongBook.test.js`: verify expandable detail reveals `question.optionA..D`, `question.answer`, and `question.analysis` from `WrongItemVO`; delete opens confirmation before calling `wrongBookDelete`; deleting the last row on page `> 1` decrements `query.current` and reloads (Review Focus #4).

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/student/ src/views/mock/ src/components/MockExamPanel.test.js`
  - Expected: FAIL on new assertions.

- [ ] **Step 3: Rebuild StudentDriving, DrivingAgentPanel, MockExam (+ 5 subcomponents), MockRecords, and WrongBook**
  - In `MockExam.vue`: use `lazy` subject tabs so inactive subject never mounts eagerly; keep `defineOptions({ name: 'WsMockExam' })` for `<KeepAlive>` active-exam preservation.
  - In `MockExamPanel.vue` + 5 subcomponents: replace deprecated `:label` with `:value`, replace raw unstyled `<button>` controls, merge mobile sticky nav + sheet trigger into ONE clean sticky bottom bar, move `.submit-confirmation` into a centered dialog, and wire `--exam-*` dual-theme CSS variables so `ExamHub.vue` on `HomePage.vue` stays warm parchment + emerald!
  - In `DrivingAgentPanel.vue`: reskin to Precision Zinc Studio Light/Dark, align sticky history sidebar (remove 20px top misalignment), and preserve 100% of existing `data-testid` hooks & non-admin hiding rules!

- [ ] **Step 4: Run student + mock + homepage ExamHub tests to verify GREEN and commit**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/student/ src/views/mock/ src/components/MockExamPanel.test.js src/components/home/ExamHub.test.js src/components/home/ExamHub.integration.test.js src/components/ai/`
  - Expected: All PASS.
  - Commit: `feat(学员与模考): 重塑我的学车、模拟考试双主题适配、考试记录与可展开错题本`

---

### Task 10: AI Governance, Admin Settings, KnowledgeBase & Full End-to-End Verification

**Files:**
- Modify: `vue/src/views/ai/RoleAgentWorkspacePage.vue`
- Modify: `vue/src/components/ai/RoleAgentWorkspace.vue`
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Modify: `vue/src/components/ai/AgentRunHistory.vue`
- Modify: `vue/src/components/ai/dashboard/AgentDashboardResult.vue`
- Modify: `vue/src/components/ai/dashboard/StatusBannerCard.vue`
- Modify: `vue/src/components/ai/dashboard/MetricCardStrip.vue`
- Modify: `vue/src/components/ai/dashboard/SimpleBarChart.vue`
- Modify: `vue/src/components/ai/dashboard/RiskSegmentBar.vue`
- Modify: `vue/src/components/ai/dashboard/HighlightActionList.vue`
- Modify: `vue/src/components/ai/diagnostics/AdminRunDiagnostics.vue`
- Modify: `vue/src/views/admin/AgentModelSettings.vue`
- Modify: `vue/src/components/admin/AgentModelScopeCard.vue`
- Modify: `vue/src/components/admin/AgentModelTestDialog.vue`
- Modify: `vue/src/views/admin/AgentModelSettings.spec.js`
- Modify: `vue/src/views/admin/KnowledgeBase.vue`
- Create: `vue/src/views/admin/KnowledgeBase.test.js`

**Interfaces:**
- Consumes: `Ws*` kit, `Sheet*`, `Dialog*`, `WsConfirmDialog`, `Tabs*`, `Badge`, `Button`, Precision Zinc Studio Light/Dark variables.
- Produces: `WsRoleAgentWorkspace`, `WsAgentModelSettings`, `WsKnowledgeBase` named views.

- [ ] **Step 1: Write failing tests for `KnowledgeBase` smart polling & error recovery + `AgentModelSettings` guards**
  - Create `vue/src/views/admin/KnowledgeBase.test.js`: verifies initial status load failure renders `WsErrorBanner` with retry without unhandled rejection (Review Focus #5); verifies polling interval ONLY starts when `status.running === true` and stops immediately when `running` transitions to `false` or `document.visibilityState === 'hidden'`; verifies rebuild triggers `WsConfirmDialog` confirmation before calling `ragIndex`.
  - Extend `vue/src/views/admin/AgentModelSettings.spec.js`: verifies responsive ENV grid renders without 4-col description overflow, request sequence guard prevents stale overview overwrite, and preserves all existing model-config tests (API key never echoed, origin change forces key re-entry, scope overrides).

- [ ] **Step 2: Run tests to verify RED**
  - Run: `Set-Location vue; npx.cmd vitest run src/views/admin/KnowledgeBase.test.js src/views/admin/AgentModelSettings.spec.js src/components/ai/`
  - Expected: New assertions FAIL.

- [ ] **Step 3: Reskin AI Workspace + Dashboard/History/Diagnostics, and rebuild `AgentModelSettings` & `KnowledgeBase`**
  - `RoleAgentWorkspace.vue` & AI components: wrap in Precision Zinc Studio cards, compact top horizontal analysis control bar so results start above the fold, remove `AgentRunHistory` 20px top offset misalignment, replace undefined `var(--ydt-primary)` with `var(--ws-primary)`, adapt all pure SVG/CSS dashboard & diagnostic components cleanly to Light + Dark modes while keeping zero new chart deps and 100% of Stage 3/4/6 non-admin hiding rules & `data-testid` contracts!
  - `AgentModelSettings.vue` + `AgentModelScopeCard.vue`: consolidate stacked alerts into a sleek top status strip, responsive `grid-cols-1 sm:grid-cols-2 lg:grid-cols-4` ENV card, top-aligned form labels inside 2-col role cards, responsive revision `Sheet` (`w-full sm:max-w-xl`), request-seq & `disposed` guards.
  - `KnowledgeBase.vue`: 4-KPI strip + responsive metadata grid + `WsConfirmDialog` rebuild + conditional visibility-aware polling + full `try/catch`.

- [ ] **Step 4: Run ALL unit tests + production build**
  - Run: `Set-Location vue; npm.cmd test`
  - Run: `Set-Location vue; npm.cmd run build`
  - Expected: 100% Vitest pass (0 failures), `vite build` succeeds cleanly with zero Sass deprecation warnings and split vendor chunks.

- [ ] **Step 5: Live Browser Visual & Zero-Reload Verification**
  - Start local Vite dev server (and backend if running, or verify dev server cleanly via Playwright/browser subagent) to inspect:
    1. Homepage (`/`) warm parchment visual integrity (zero Tailwind/dark-mode bleed);
    2. Click 「工作台」 → Cockpit Ignition Portal radial obsidian curtain + HUD + smooth reveal into Precision Zinc Studio workbench;
    3. Rapidly switch across sidebar items for all 4 roles — verify zero `[vite] optimized dependencies changed. reloading`, zero full page reloads, crisp directional transitions, and instant `<KeepAlive>` re-entry;
    4. Toggle Light ↔ Dark mode across key pages (`Dashboard`, `RoleAgentWorkspace`, `AgentModelSettings`, `MockExam`, `WrongBook`, `ReportExport`) and return to `/` confirming zero dark leak;
    5. Check 1440px desktop & 375px mobile viewports for zero overlaps or horizontal overflow.

- [ ] **Step 6: Final commit and push branch `feat/workbench-shadcn-redesign`**
  - Commit: `feat(AI治理与系统配置): 重塑智能助手、模型配置与AI知识库页面并完成全量验收`
  - Push branch `feat/workbench-shadcn-redesign` (and `feat/homepage-visual-redesign` if desired) to `origin`.
