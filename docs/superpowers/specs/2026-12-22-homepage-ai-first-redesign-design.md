# 驾考直通车 · 首页 AI-First 重构与浅色大厂视觉升级设计方案

> 日期：2026-12-22  
> 分支：`feat/homepage-ai-first-redesign`  
> 状态：已确认（Approved，含用户补充 `home-hero.jpg` 移作登录页左栏低透明度氛围背景）

---

## 1. 背景、意图与核心目标

### 1.1 为什么改
1. **核心卖点被埋没、对话面积过小**：AI 问答是「驾考直通车」的首要产品卖点，但现状存在四重挤压：
   - `HomePage.vue` 全局内容限宽 `1240px`，在 1920px 桌面屏上两侧浪费约 35% 横向空间；
   - `HomeAiSection.vue` 被排在传统图文 Hero 与「学车流程 + 模拟考试」之后的第 3 屏；
   - 聊天框上方叠放了大标题、说明文案以及三张深色角色卡片，再套两层圆角边框与内边距；
   - `AiChatPanel.vue` 的消息区被写死为 `520px`（已登录 `500px`），实际对话视野局促。
2. **配色割裂且带有明显“AI 模板味”**：
   - 当前首页采用暗墨绿发光渐变黑箱（`#14241e` + 三角径向光晕）叠加暖黄米底（`#faf7f0`/`#f5efe2`）、森林绿、琥珀金与珊瑚红，既显脏又像常见的 AI 生成模板；
   - 首页配色与已登录工作台（`tailwind.css` 中的 `Precision Zinc Studio`：浅灰/纯白/深墨黑 + 钴蓝 `#2563eb`）严重割裂；
   - 登录页（`Login.vue`）仅在单调暗绿渐变纯色背景上悬浮一张孤立表单卡片，缺少一线产品质感。

### 1.2 用户已确认的决策
- **首屏架构**：**方案 1 — 单主舞台宽屏 AI 工作台首屏 + 下方清爽模块化承接**。
- **风格调性**：**干净明亮的浅色大厂产品风**（类飞书 / DeepSeek / Linear 浅色版，与工作台同源）。
- **改造边界**：**仅改造首页（含首页内嵌 `AiChatPanel`、`AiConversationList` 与全部首页子区块及首页弹窗）以及登录页（`Login.vue`）**；工作台（`/app/*`）、注册页（`/register*`）、`global.css` 的 `--ydt-*` 基准变量与 `BrandMark.vue` 原版 SVG 保持不动。

### 1.3 目标（Goals）、非目标（Non-Goals）与反目标（Anti-Goals）

**Goals**
- **G1 首屏即对话**：桌面端打开首页无需滚动即可使用完整的宽屏 AI 对话工作台（宽 `min(1560px, calc(100% - 48px))`，首屏净高 `calc(100dvh - 56px)`，AI 对话有效面积较旧版扩大 2.3x–2.8x）。
- **G2 体验升级且功能零丢失**：空态改为大厂风居中欢迎引导 + 一键点击推荐卡片；完整保留流式输出、实时查库状态、中文数据依据、动态追问、访客本地持久化、已登录多会话管理、侧栏收起扩宽、模拟考试专注弹窗、学车流程、驾校/教练榜单与评价轮播、报名与评价全部逻辑及并发竞态保护。
- **G3 统一浅色大厂视觉系统**：建立作用域化的浅色 Token 体系（`--hp-*`、`--lp-*`），首页与工作台视觉同源，登录页升级为明亮建筑感左右分栏布局（左侧品牌叙事 + 真实产品 AI 对话微预览卡，右侧纯白聚焦表单）。
- **G4 现代 CSS 与无障碍合规**：遵循 Modern Web Guidance（`dvh`、`@container`、逻辑属性、subgrid 降级、WCAG AA ≥ 4.5:1 文本对比度与 ≥ 3:1 非文本控件对比度、`scrollbar-gutter: stable`、`overscroll-behavior: contain`、`prefers-reduced-motion` 完整适配）。

**Non-Goals**
- 不改动任何后端接口、数据库表结构、SSE 协议或模型配置。
- 不改动 `vue/package.json`（零新增依赖）。
- 不改动 `MainLayout.vue`、`/app/*` 工作台页面、`Register*.vue`、`global.css` 的 `--ydt-*` Token、`BrandMark.vue` 原版绿金路径及 `public/favicon.svg`。

**Anti-Goals（出现即视为返工）**
- 首页或登录页出现任何深色发光渐变黑箱、多角霓虹径向光晕、玻璃拟态炫彩卡、红黄绿装饰图标混搭、非加载态脉冲呼吸点或公路虚线装饰。
- 1440×900 / 1920×1080 桌面上首屏看不到完整的 AI 对话区和底部输入框。
- 超宽屏下 AI 回答文字拉满 1200px+ 导致行长失控（阅读内容列必须约束在 `min(100%, 880px)` 舒适行长内）。
- 滚动显现动画残留 `transform` 导致 `ExamHub` / `el-dialog` 固定定位弹窗层级异常。
- 375px 移动端出现横向溢出或导航/输入区遮挡。

---

## 2. 备选方案对比与选定结论（Approaches）

在确认「方案 A：AI 即首屏工作台 + 干净明亮浅色大厂风」后，对比了 2 套首屏与整页架构方案：

| 方案 | 核心结构 | 优点 | 权衡 / 舍弃原因 |
|---|---|---|---|
| **方案 1（已选定）**：单主舞台宽屏 AI 工作台 + 下方模块化承接 | 56px 纯白通栏导航 → 首屏顶部极简单行状态/快捷命令条（`HomeHero`）→ 占满首屏剩余 ~80%+ 高度的宽屏 AI 对话主舞台（`AiChatPanel` 嵌入 `HomeAiSection` 上半区）→ 首屏正下方为轻量纯白 3 列角色能力卡 → 学车流程 + 模拟考试 → 驾校/教练口碑榜与评价 → 报名与合作入驻 | AI 对话横纵视野最大化（`1560px` 宽、`~600–680px` 动态消息净高），与 DeepSeek / ChatGPT / 飞书 AI 使用直觉完全一致；同时单行保留所有快捷转化与学员状态 | 原有实拍练车大图（`home-hero.jpg`）不再占据首屏，传统官网“左大字 + 右大图”Hero 收拢为紧凑命令栏 |
| **方案 2（未选定）**：首屏左右双栏（左 72% AI + 右 28% 业务边栏） | 左侧放对话区，右侧常驻品牌简介 + 统计卡 + CTA + 三角色卡 | 首屏同时呈现强业务引导与对话 | 在 1280px–1440px 笔记本下，已登录用户的“历史记录栏 + 对话区 + 右侧业务栏”形成三栏挤压，聊天气泡宽度不足 |

---

## 3. 统一浅色大厂色彩与视觉规范

### 3.1 核心设计 Token（作用域于 `.home-page` 与首页弹窗、`.login-page`）

```css
/* Surfaces */
--hp-canvas: #f7f8fa;          /* 页面明亮中性底色，彻底去除点阵与米黄 */
--hp-surface: #ffffff;         /* 主卡片与 AI 主对话画布 */
--hp-surface-soft: #f3f5f8;    /* 侧栏、次级卡片、输入框轻底 */
--hp-surface-hover: #edf1f7;   /* 列表项悬停态 */

/* Borders */
--hp-border: #e5e7eb;          /* 1px 清晰细边框 */
--hp-border-strong: #cbd5e1;   /* 卡片悬停、次级按钮边 */
--hp-border-control: #94a3b8;  /* 输入框、交互边界高可辨边框（配合 focus 环达 WCAG 1.4.11） */

/* Ink / Typography */
--hp-ink: #0f172a;             /* 主标题与正文，对比度 17.8:1 */
--hp-ink-secondary: #334155;   /* 次级正文，对比度 10.2:1 */
--hp-ink-muted: #64748b;       /* 辅助说明，对比度 4.76:1（满足 AA） */

/* Single Disciplined Brand Accent (与工作台 Precision Zinc Studio 钴蓝同源) */
--hp-primary: #2563eb;         /* 主 CTA、品牌徽章、发送按钮、激活导航（5.17:1 on white） */
--hp-primary-hover: #1d4ed8;   /* 悬停深钴蓝（6.7:1 on white） */
--hp-primary-tint: #eff6ff;    /* 轻蓝底：用户气泡、选中会话、激活卡片 */
--hp-primary-line: #bfdbfe;    /* 轻蓝边框 */

/* Strict Semantic Colors (仅表达语义，绝不作装饰混搭) */
--hp-success: #047857;
--hp-success-tint: #ecfdf5;
--hp-success-line: #a7f3d0;    /* 仅用于 AI 数据依据标签、完成/通过态 */

--hp-warning: #b45309;
--hp-warning-star: #d97706;    /* 仅用于评分星级、公开练习提示、保存异常提示 */
--hp-warning-tint: #fffbeb;
--hp-warning-line: #fde68a;

--hp-danger: #dc2626;
--hp-danger-tint: #fef2f2;
--hp-danger-line: #fecaca;

/* Depth & Motion */
--hp-shadow-xs: 0 1px 2px rgba(15, 23, 42, 0.04);
--hp-shadow-sm: 0 4px 16px rgba(15, 23, 42, 0.05);
--hp-shadow-md: 0 12px 32px rgba(15, 23, 42, 0.08);
--hp-ease: cubic-bezier(0.22, 1, 0.36, 1);
```

### 3.2 品牌标识兼容策略（架构决策）
- 首页顶栏、页脚与登录页统一使用 `<BrandMark variant="mono" />`（既有组件内置的单色 `currentColor` 变体），外层包裹一个圆角 `#2563eb` 实色图标徽章（图标为纯白 `#ffffff`），或页脚采用浅灰单色图标；
- 这样既让首页和登录页在视觉上 100% 融入极简钴蓝浅色风格，又保持 `BrandMark.vue` 原版 SVG、`public/favicon.svg` 与 `BrandMark.test.js` 全部零破坏。
- `vue/index.html` 的 `<meta name="theme-color">` 从 `#0e6b4b` 更新为 `#f7f8fa`（使移动端浏览器状态栏与浅色通栏顶栏自然融合）。

---

## 4. 首页详细重构设计

### 4.1 整页信息架构与纵向顺序

1. **顶部通栏导航（`.site-header`，56px 固定吸顶）**
   - 告别旧版悬浮大圆角胶囊浪费垂直高度，改为全宽通栏纯白半透明吸顶条（`background: rgba(255, 255, 255, 0.92)`、`backdrop-filter: blur(12px)`、`border-bottom: 1px solid var(--hp-border)`）。
   - 内部容器宽度：`min(1560px, calc(100% - 48px))`。
   - 左侧品牌区：`32×32` `#2563eb` 圆角徽章（内嵌 `<BrandMark :size="20" variant="mono" />`）+ `驾考直通车` + 副标题 `科一至科四 · 一站拿证`（严禁出现旧禁用词 `驾考一点通` 或 `AI 驾培`）。
   - 中间 6 项导航（严格维持 `.site-nav` 索引契约以兼容既有滚动与测试）：
     1. `首页`（`#top`）
     2. `AI 助手`（`#ai`，以轻量蓝底/蓝字突出核心入口）
     3. `学车流程`（`#flow`）
     4. `模拟考试`（`#exam`）
     5. `驾校榜单`（`#schools` — 保持第 5 项索引）
     6. `{{ isStudent() ? '我的报名' : '报名入口' }}`（`#enroll` — 保持末项索引）
   - `useHomeMotion(homeRootRef, ['top', 'ai', 'flow', 'exam', 'schools', 'enroll'])` 同步更新为真实自上而下的区块顺序；并在 `useHomeMotion.js` 中增加页面顶部优先逻辑（`scrollY <= 24` 且未处于点击锁定窗口 `lockSpyUntil` 时保持 `'top'` 激活），避免 `#ai` 紧贴首屏时刚加载就抢占 `首页` 高亮；同时点击顶栏 `AI 助手` 或首屏 `.ai-pill-trigger` 调用 `openAi()` 时，除滚动定位 `#ai` 外还通过 `HomeAiSection → AiChatPanel` 暴露的 `focusInput()` 自动聚焦对话框，做到点击即可直接输入（*架构师裁量*）。
   - 右侧动作区：未登录为 `登录`（ghost）、`注册`（`#2563eb` 主按钮）、`驾校入驻`（轻边胶囊）；已登录为 `用户名 · 角色` 胶囊、`工作台`（`#2563eb`）、`退出`（ghost）。

2. **首屏区域（`#top` 首屏上半：紧凑命令条 `HomeHero.vue` + 首屏主体：旗舰 AI 工作台 `HomeAiSection.vue` 上半部）**
   - **容器宽度**：首屏采用宽画布 `min(1560px, calc(100% - 48px))`，使 AI 对话在 1920px 屏上拥有 ~1560px 宽敞舞台，在 1440px 屏上近乎全宽；下方传统阅读模块采用 `min(1440px, calc(100% - 48px))` 保持优雅对齐。
   - **零首屏延迟**：首屏（`hero-band` 与 `ai-band`）**不加 `data-reveal`**，保证首屏瞬间满帧渲染与极速 LCP；下方三个区域保留渐进式 `data-reveal`（且严格保持 `.is-revealed { transform: none; }` 契约）。

   - **`HomeHero.vue` — 紧凑首屏状态与快捷命令栏**（替代旧版占满整屏的图文 Hero）：
     - 形态：纯白细边框精简横向通条（`padding: 12px 18px; border-radius: 14px;`），桌面端单行排布（平板/小屏自动 2 行整齐换行），总高度约 `56px–68px`。
     - 左侧身份与定位：
       - 语义唯一 `<h1 id="home-hero-title">`：`驾考直通车 · AI 学车顾问`（`clamp(18px, 1.4vw, 22px)`，字重 800）；
       - 紧凑胶囊按钮 `.ai-pill-trigger`（`全角色 AI 智能问答`，浅蓝底无闪烁点，点击平滑聚焦/滚动到 `#ai`）。
     - 中间状态摘要（一行紧凑指标芯片）：
       - 游客态：公开数据 3 项（`{schools} 家驾校` · `{coaches} 位教练` · `{reviews} 条评价`，加载态保留 3 个 `[data-testid="stat-skeleton-bar"]`）；
       - 学员态：`.student-snapshot` 4 项（`当前阶段` / `错题待巩固` / `最近成绩` / `报名状态`，严格保持 4 个 `<strong>` 顺序与 `studentWrongBookLoading`/`studentWrongBookError`/`retryWrongBook`、`studentRecordsLoading`/`studentRecordsError`/`retryRecords` 的全部 loading、error 与重试交互）。
     - 右侧快捷操作组：
       - `[data-testid="start-practice"]`：主色/墨黑紧凑按钮（`开始科目一练习` / `巩固 N 道错题`）；
       - `[data-testid="find-school"]`：浅边按钮（`找驾校`）；
       - `[data-testid="open-workspace"]`：文字/轻底按钮（`进入学习工作台` / `进入工作台` / `登录 / 注册`）。
     - **关于 `home-hero.jpg` 的明确裁决（用户确认）**：为让 AI 问答真正占据首屏主角并消除传统官网堆砌感，首屏移除 `home-hero.jpg` 大图，将其移至登录页（`Login.vue`）左栏作为极低透明度、低饱和度的克制背景氛围层；同步更新 `HomeHero.test.js` 对首屏结构的断言（保留全部行为、无障碍、学员态与错误重试测试，不削弱覆盖率）。

   - **`HomeAiSection.vue` — 旗舰宽屏 AI 舞台（上半区）+ 下沉式轻量化三角色能力条（下半区）**：
     - 彻底移除旧版 `.ai-pavilion` 深墨绿发光黑箱！
     - **上半区（`.ai-workbench-frame`，位于首屏核心视觉中心）**：
       - 洁白通透圆角工作台容器（`background: #ffffff; border: 1px solid var(--hp-border); border-radius: 18px; box-shadow: var(--hp-shadow-sm); overflow: clip;`）。
       - 顶部一体化细栏（`48px` 高，`border-bottom: 1px solid var(--hp-border)`）：左侧 `<h2 id="ai-title">AI 学车助手</h2>` + 单行精炼 `.ai-description`，右侧 `.role-badge`（`{roleLabel}模式`，干净浅蓝胶囊 `#eff6ff`/`#2563eb`）。
       - 内嵌 `<AiChatPanel :role-label="props.roleLabel" :description="props.description" :prompts="props.prompts" :show-header="false" variant="hero" />`。
     - **下半区（`.ai-role-band`，位于首屏折叠线下方，`margin-block-start: 28px`）**：
       - 原本压在聊天框上方的 3 张深色角色卡片，下移为干净纯白 3 列能力卡（学员备考 / 教练带教 / 驾校运营）：
       - 白色卡片 + 1px `#e5e7eb` 边框 + 统一克制灰蓝圆角图标底（告别绿/黄/红三色彩虹图标）+ 简洁文字按钮，完整保留 `data-testid="ai-role-student-cta"` / `ai-role-coach-cta` / `ai-role-school-cta` 与全部事件。

3. **`AiChatPanel.vue` & `AiConversationList.vue` — 旗舰级宽屏对话交互升级**
   - **新增可选 Prop 与暴露方法**：`variant: { type: String, default: 'default' }`（支持 `'default' | 'hero'`），保持 `default` 模式与所有既有单测 100% 向后兼容；首页传入 `variant="hero"` 开启无缝一体化全屏舞台布局。同时通过 `defineExpose({ focusInput })` 暴露聚焦输入框方法供首屏快捷入口调用。
   - **尺寸与空间解放（`variant === 'hero'`）**：
     - **已登录态**：`.ai-shell` 为无缝双栏（`grid-template-columns: 276px minmax(0, 1fr); gap: 0;`），动态占满首屏视口高度 `block-size: clamp(540px, calc(100dvh - 196px), 780px);`，收起侧栏时 `.ai-shell.is-sidebar-collapsed` 变为 `minmax(0, 1fr)` 让主对话区独享 100% 宽度。
     - **游客态（*架构师裁量：零重复、零跳变、更大画布*）**：`variant="hero"` 下游客不再渲染左侧静态 `.ai-prompt-column`，主对话画布直接独享 100% 宽度（彻底避免首轮从单栏跳双栏的布局抖动、消除空态问题重复、并最大化首屏视野）。
       - 当 `!messages.length`（空态）：居中呈现欢迎引导区 + 2×2 网格 4 张大号推荐提问卡片（`.ai-welcome-card`，点击直接发送）；
       - 当 `messages.length > 0`（对话态）：动态推荐追问（`推荐追问` + 追问芯片）以紧凑横向芯片条形式贴靠在底部输入框正上方（靠近用户视线与鼠标），底部保留精简免责提示（`AI 建议仅供参考，具体安排以驾校通知为准。`）。
     - **已登录空态去重（*架构师裁量*）**：`variant="hero"` 下当 `!messages.length` 时，顶部 `.ai-desktop-bar` 仅保留左侧「收起/展开记录 + 新建对话」按钮、隐藏 `.ai-inline-prompts`，由画布中央的 2×2 `.ai-welcome-card` 承载推荐提问；一旦产生消息（`messages.length > 0`），自动切回顶部 `.ai-inline-prompts` 展示动态「推荐追问」，绝不同时渲染两套相同推荐问题。
     - **移动端（`<= 900px`，如 `375×812`）防裁切布局（*架构师裁量*）**：取消刚性定高，改用弹性自适应容器（`min-block-size: min(74dvh, 580px); block-size: auto;`），消息视口设为 `min-block-size: 300px; max-block-size: 54dvh; overflow-y: auto;`，游客无顶部堆叠侧栏、登录态历史记录收进 `el-drawer`，保证底部输入舱与发送按钮在 375px 屏上永远完整可见、绝不被 `.ai-workbench-frame` 裁切。
   - **左侧栏（已登录态 `.ai-conversation-column`）**：
     - 取消“白框里再套灰框”的双重嵌套，改为无缝贴边浅灰侧栏（`background: #f8fafc; border-inline-end: 1px solid #e5e7eb; block-size: 100%;`）。
     - `AiConversationList.vue` 统一为钴蓝 `#2563eb` 新建按钮、柔和悬停项、浅蓝 `#eff6ff` 激活会话（左侧 3px 钴蓝竖条标识），高度 `100%` 内部滚动。
   - **右侧主对话区（`.ai-main`）**：
     - 采用三段式弹性网格：`grid-template-rows: auto minmax(0, 1fr) auto; block-size: 100%; background: #ffffff;`。
     - **顶部工具条（`.ai-desktop-bar`，已登录显示）**：贴边薄栏（`padding: 10px 20px; border-bottom: 1px solid #f1f5f9;`），左侧「收起/展开记录」与折叠态 `+ 新建对话` 按钮，右侧在 `messages.length > 0`（或 `default` 模式）时显示横向可滚动推荐追问芯片（保留 `.ai-inline-prompts button` 契约）。
     - **中间消息滚动视口（`.ai-messages`）**：
       - 无边框、纯白背景、撑满 `1fr` 全部剩余高度，`overflow-y: auto; overscroll-behavior: contain; scrollbar-gutter: stable;`。
       - 内部包裹内容阅读列（`.ai-messages-inner`，`inline-size: min(100%, 880px); margin-inline: auto;`），确保宽屏开阔但文字行长保持 65–75 字符黄金阅读体验。
       - **全新欢迎空态（当 `!messagesLoading && !messages.length`）**：替代旧版冷冰冰的 `<el-empty>`，居中呈现简洁 AI 欢迎区（干净 Lucide 图标 + 标题「有什么驾考或选校问题，直接问我」+ 差异化能力简述「支持实时查询公开驾校评分与收费、科一/科四交规解析及备考规划」——不与外层 48px 顶栏的 `props.description` 重复 + 最多 4 张 2×2 网格推荐提问卡片 `.ai-welcome-card`，点击直接调用 `handlePromptClick`，注意 class 名不与 `default` 模式侧栏 `.ai-prompt` 冲突，保证既有测试对 `.ai-prompt` 计数的精确性）。
       - **消息气泡精修**：
         - 用户消息（`.ai-bubble.user`）：右对齐，轻盈钴蓝底 `#eff6ff` + `1px solid #bfdbfe` + `#0f172a` 高对比文字，圆角 `16px 16px 4px 16px`；
         - AI 消息（`.ai-bubble.assistant`）：左对齐宽排版（`width: 100%`），干净无冗余重边框（极淡 `#f8fafc` 底或细底分隔 + 小巧 `AI` 钴蓝标签），正文字号 `15px`、行高 `1.74`；Markdown 加粗用 `#0f172a`、链接用 `#2563eb`、引用块用浅灰底 + 钴蓝左边线、表格保持 `overflow-x: auto`；保留 `.ai-text { min-width: 0; max-width: 100%; }` 静态测试锚点；数据依据徽章（`[data-testid="ai-data-sources"]`）采用克制浅绿胶囊（`#ecfdf5`/`#047857`）；题库依据（`.ai-sources`）与 RAG 不可用提示保持优雅层次。
     - **底部一体化大厂输入框（`.ai-composer-dock` / `.ai-input-area`）**：
       - 与消息流同宽对齐（`inline-size: min(100%, 880px); margin-inline: auto;`），距底边留白 `14px–18px`。
       - 外层一体化圆角输入壳（`border: 1.5px solid #cbd5e1; border-radius: 16px; background: #ffffff; box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);`），`:focus-within` 平滑切换为 `border-color: #2563eb; box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);`。
       - 上半部为无框透明内边距的 `<el-input type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" />`，下半部为一体化工具底栏（左侧快捷键提示 `Enter 发送 · Shift+Enter 换行` + 游客态精简免责提示，右侧游客清空按钮 + 钴蓝圆角发送按钮）。

4. **首屏下方 3 个业务区块（统一浅色极简大厂卡片体系，`min(1440px, calc(100% - 48px))`）**
   - **区块 1：学车流程 + 模拟考试（`.flow-exam-band`，`5fr : 7fr` 双栏）**
     - 去掉旧版黄色公路虚线 `.lane-divider`，以清晰的 `52px` 垂直呼吸间距分隔。
     - `LearningFlowSection.vue`：纯白卡片 + 细灰实线轨道（`#e2e8f0`）+ 钴蓝激活节点与步骤编号（`#2563eb`）+ 浅蓝激活卡片（`#eff6ff`），保留全部 4 阶段展开/收起与结业徽章。
     - `ExamHub.vue`：纯白卡片，取消科目一/科目四 4px 彩色渐变顶条；主按钮改用 `#2563eb`、次按钮用白底蓝字轻边框；同步将 Teleport 出去的专注答题弹窗 `.focused-exam-panel` 改为同套浅色钴蓝 Token（`--exam-primary: #2563eb`、`--exam-surface: #ffffff`、`--exam-border: #e5e7eb`），消除弹窗里残留的旧墨绿/暖米色。
   - **区块 2：驾校榜单与学员评价（`SchoolDiscoverySection.vue`）**
     - 纯白大卡片 + `#f8fafc` 轻灰排行项 + 悬停浅蓝高亮；
     - 排名 1/2/3 名改用清爽低饱和徽章（暖金 `#fef3c7/#b45309`、冷银 `#f1f5f9/#475569`、浅铜 `#ffedd5/#9a3412`）；星级用 `#d97706` 与 `#e2e8f0` 轨道；`查看详情` 为浅蓝胶囊按钮；
     - 驾校详情弹窗（`el-dialog`，保留 `width="min(92vw, 680px)"` 与 `append-to-body`）全面换肤为纯白 + 浅灰格 + 轻蓝价格卡，清除 `#faf7f0`/`#0e6b4b`/`#fff6df` 残留。
   - **区块 3：报名与评价 + 合作入驻（`EnrollmentSection.vue`）**
     - 左侧报名/公开驾校卡片：纯白卡片 + `#f8fafc` 驾校网格 + `#2563eb` 驾校首字徽章 + 蓝/灰价格标签 + `--el-color-primary: #2563eb` 表单控件。
     - 右侧合作入驻区（`.partner-wing`）：彻底弃用暗绿渐变卡片，改为明亮通透的**浅蓝调专业转化面板**（`background: linear-gradient(180deg, #eff6ff 0%, #f8fafc 100%)`、`border: 1px solid #bfdbfe`、深墨黑主标题 `#0f172a`、钴蓝主按钮 `申请驾校入驻`、纯白轻边次按钮 `教练免费注册`、钴蓝链接 `先体验 AI 学车助手 →`）。
   - **区块 4：`HomeStateBlock.vue` 与 `.site-footer`**
     - 骨架屏条改为清爽中性灰 `#e2e8f0`，重试按钮与页脚链接统一为 `#2563eb`。

---

## 5. 登录页（`Login.vue`）明亮建筑感分栏重构设计

### 5.1 布局结构
- **整体画布**：`min-block-size: 100dvh; background: #f7f8fa;`，告别单调暗绿纯色背景。
- **桌面端（`>= 960px`）左右分栏容器**：居中建筑感双栏卡片（`inline-size: min(1040px, calc(100% - 48px)); min-block-size: 600px; border-radius: 24px; border: 1px solid #e5e7eb; background: #ffffff; box-shadow: 0 20px 50px rgba(15, 23, 42, 0.06);`），采用 `grid-template-columns: minmax(0, 1.12fr) minmax(0, 0.88fr)`：
  - **左栏（品牌叙事与 AI 产品实景微预览）**：
    - 明亮浅灰蓝底（`#f8fafc`），将原首页实拍图 `@/assets/imgs/home-hero.jpg` 移作左栏全幅铺底背景氛围图：使用装饰性 `<img src="heroImage" alt="" aria-hidden="true" />` 设为 `object-fit: cover; opacity: 0.14; filter: saturate(0.28) contrast(0.96);`（低饱和 + 极低透明度，避免原图色彩喧宾夺主），上方叠加通透浅色日间柔光遮罩（`linear-gradient(155deg, rgba(248, 250, 252, 0.86) 0%, rgba(239, 246, 255, 0.76) 55%, rgba(248, 250, 252, 0.92) 100%)`），既赋予驾驶场景质感又确保前景深墨文字对比度 > 12:1 且整体保持极简明亮大厂风；
    - 顶部品牌 Lockup：`<span class="login-brand-badge"><BrandMark :size="22" variant="mono" /></span>` + `驾考直通车`；
    - 中部价值大标题（「AI 伴学，让拿证每一步都有数」）+ 3 条带清晰 Lucide 图标的简短卖点（公开驾校与收费即时查 · 科一至科四模拟与错题复盘 · 学员/教练/驾校协同工作台）；
    - 下部「产品对话微预览卡」（纯白圆角卡片 `1px solid #e5e7eb`）：展示一轮真实感驾考问答示意（用户问驾校评分与 C1 收费 → AI 结构化要点答复 + 浅绿 `数据依据：公开驾校信息` 胶囊），直观呈现平台第一卖点。
  - **右栏（极简聚焦登录表单）**：
    - 纯白表面，垂直居中，清晰层级：顶部 `<h2>驾考直通车</h2>`（或 `欢迎登录` 搭配语义标题，保留 `驾考直通车` 文本与 `BrandMark` 组件以满足 `BrandMark.test.js` 契约）+ 副标题「使用账号登录，继续你的 AI 备考与工作台」；
    - 显式标签「用户名」「密码」+ `44px` 高度高质感输入框（`--el-color-primary: #2563eb`）+ `44px` 全宽钴蓝 `登录` 按钮；
    - 底部轻量分隔线 + 4 个快捷入口（`学员注册`、`教练注册`、`驾校入驻`、`返回首页`），保持全部现有 `<router-link>`、`rules`、`onSubmit` 与 `redirect` 逻辑 100% 不变。
- **平板与移动端（`< 960px`）**：左侧品牌叙事面板优雅收拢隐藏（仅保留右栏顶部的简洁居中品牌徽章 + `驾考直通车` Lockup），表单卡片居中展示（`width: min(100%, 440px)`），无横向滚动。

---

## 6. 影响文件清单与测试回归策略

### 6.1 计划改动文件
1. `vue/index.html` — 更新 `theme-color` 为 `#f7f8fa`。
2. `vue/src/views/HomePage.vue` — 新浅色 Token 体系、56px 纯白通栏顶栏、首屏 AI-First 顺序编排（`Hero 命令条 + AI 主舞台` 置顶，`flow-exam`、`discovery`、`enroll` 下移）、放宽视口宽度至 `1560px`/`1440px`、更新 `useHomeMotion` 区块顺序。
3. `vue/src/features/home/useHomeMotion.js` — 调整默认 `sectionIds` 顺序为 `['top', 'ai', 'flow', 'exam', 'schools', 'enroll']`（保持外部传参兼容）。
4. `vue/src/components/home/HomeHero.vue` — 重塑为紧凑首屏命令与状态栏，保留所有 props、emits、`data-testid`、学员 4 项状态与加载/错误重试。
5. `vue/src/components/home/HomeAiSection.vue` — 彻底去除暗绿发光黑箱，上半区承载满屏级纯白 AI 工作台框架，下半区承载轻量化纯白 3 列角色能力卡。
6. `vue/src/components/ai/AiChatPanel.vue` — 新增 `variant="hero"` 满高无缝布局、880px 舒适阅读列、全新居中欢迎引导与推荐卡片空态、一体化底部圆角输入舱、全面浅色钴蓝换肤。
7. `vue/src/components/ai/AiConversationList.vue` — 对齐清爽中性浅色与钴蓝高亮风格。
8. `vue/src/components/home/LearningFlowSection.vue` — 浅色钴蓝路线时间轴风格统一。
9. `vue/src/components/home/ExamHub.vue` — 去除彩色顶条、统一钴蓝风格，并同步更新 Teleport 专注答题弹窗的 `--exam-*` 浅色钴蓝 Token。
10. `vue/src/components/home/SchoolDiscoverySection.vue` — 统一浅色榜单、评价轮播与驾校详情弹窗样式。
11. `vue/src/components/home/EnrollmentSection.vue` — 统一浅色报名卡、公开驾校网格与明亮浅蓝调合作入驻区。
12. `vue/src/components/home/HomeStateBlock.vue` — 统一中性灰骨架与钴蓝重试按钮。
13. `vue/src/views/Login.vue` — 升级为浅色建筑感左右分栏登录页（含品牌叙事与 AI 对话微预览卡）。

### 6.2 测试与验收契约（留给实施计划细化）
- **保持零回归的既有测试**：`BrandMark.test.js`、`tokens.test.js`、`HomePage.test.js`、`HomeAiSection.test.js`、`AiChatPanel.test.js`、`ExamHub.test.js`、`SchoolDiscoverySection.test.js`、`EnrollmentSection.test.js`、`P2AuditFixesFrontend.test.js`、`useHomeMotion.test.js`。
- **随设计演进同步更新与新增测试**：
  - `HomeHero.test.js`：同步更新首屏不再渲染 `home-hero.jpg` 的结构断言，新增紧凑命令栏与 AI 触发契约断言；
  - `HomeAiSection.test.js` / `AiChatPanel.test.js`：新增 `variant="hero"` 宽屏舞台、欢迎空态推荐卡片点击直发、以及不与侧栏 `.ai-prompt` 冲突的单元测试；
  - `HomePage.test.js`：新增首屏区块顺序（`ai-band` 在 `flow-exam-band` 之前）断言；
  - 新增 `Login.test.js`：覆盖浅色分栏登录页渲染、表单校验、登录成功跳转及注册/首页导航链接。
- **浏览器实景视觉核验**：实施完成后使用前端本地开发服务在浏览器中实拍 `1920×1080`、`1440×900`、`375×812` 三档视口下的首页（空态 + 对话态 + 滚动下方各区块）与登录页，逐项核查首屏 AI 占比、行长、对比度、无“AI 味”与零横向溢出。

### 6.3 留给实施者的细部裁量
- 具体微间距（4px/8px 网格内的精细调校）、Lucide 图标具体选型（需统一 `1.75–2px` 线宽）、过渡时长（`150–250ms`）与窄屏折叠断点细节，由实施阶段结合浏览器实景视觉打磨敲定。
