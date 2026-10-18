# 首页公共榜单与评价渲染修复 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 修复首页公共榜单与近期评价为空的问题，让游客和所有登录角色都能看到接口已返回的内容，并保留原有重试、分页和收起行为。

**Architecture:** 将 `SchoolDiscoverySection.vue` 中使用运行时 `template` 字符串的内联 `StateBlock` 提取为独立的 `HomeStateBlock.vue` 单文件组件，由 Vite 在构建期编译。页面数据流和公开 API 不变，状态组件继续通过 props 接收状态、通过 slot 渲染成功内容、通过 `retry` 事件请求重试。

**Tech Stack:** Vue 3 `<script setup>`、Vite 5、Vue Test Utils、Vitest、Playwright CLI。

---

### Task 1: 为状态组件建立失败测试

**Files:**
- Create: `vue/src/components/home/HomeStateBlock.test.js`
- Test: `vue/src/components/home/SchoolDiscoverySection.test.js`
- Test: `vue/e2e/home-exam.spec.js`

- [x] **Step 1: 在状态组件测试中写出期望的成功渲染行为**

创建测试，挂载待实现的 `HomeStateBlock`，传入非空 `items`，通过默认 slot 渲染 `榜单内容`，断言该文本存在且 `暂无数据` 不存在。

```js
it('renders the default slot when items are available', () => {
  const wrapper = mount(HomeStateBlock, {
    props: { items: [{ id: 1 }] },
    slots: { default: '<p data-testid="content">榜单内容</p>' },
  })

  expect(wrapper.get('[data-testid="content"]').text()).toBe('榜单内容')
  expect(wrapper.text()).not.toContain('暂无数据')
})
```

- [x] **Step 2: 在状态组件测试中覆盖加载、错误、空数据和重试事件**

追加四个独立断言：`loading: true` 显示 `正在加载...`；`error: '评价服务离线'` 显示错误和重试按钮；空数组显示 `暂无数据`；点击错误状态的 `重试` 发出一次 `retry`。

- [x] **Step 3: 在 `SchoolDiscoverySection.test.js` 中验证真实内容不会被吞掉**

新增一个测试，传入至少四条驾校榜单、四条教练榜单和一条评价，断言初始 DOM 包含第一条驾校、第一条教练和评价学员；点击驾校榜单的“查看完整榜单”后，断言第二页按钮出现且点击后显示第四条数据。传入 `retryReviews` spy，点击“刷新评价”后断言回调只调用一次。

- [x] **Step 4: 运行新增测试，确认当前实现按预期失败**

Run: `npm test -- --run src/components/home/HomeStateBlock.test.js src/components/home/SchoolDiscoverySection.test.js`

Expected: 新组件文件尚不存在导致测试失败；现有内联 `StateBlock` 在 runtime-only 环境不能成为可用的编译期组件，新增的内容渲染断言不能通过。

同时运行新增的浏览器回归用例：`npm run test:e2e -- e2e/home-exam.spec.js -g "guest sees public rankings"`。修复前该用例应因榜单和评价区域为空而失败。

### Task 2: 用编译期单文件组件替换运行时模板

**Files:**
- Create: `vue/src/components/home/HomeStateBlock.vue`
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`

- [x] **Step 1: 创建 `HomeStateBlock.vue` 并保持原状态契约**

使用 `<script setup>` 声明 `loading`、`error`、`items` props，声明 `retry` emit，并将状态模板写入 SFC：

```vue
<template>
  <div>
    <div v-if="loading" class="state-skeleton">
      <span></span><span></span><span></span><p>正在加载...</p>
    </div>
    <div v-else-if="error" class="state-error">
      加载失败：{{ error }}
      <button type="button" class="text-button" @click="emit('retry')">重试</button>
    </div>
    <div v-else-if="!items.length" class="state-empty">暂无数据</div>
    <slot v-else />
  </div>
</template>

<script setup>
defineProps({
  loading: Boolean,
  error: { type: String, default: '' },
  items: { type: Array, default: () => [] },
})
const emit = defineEmits(['retry'])
</script>
```

将状态组件需要的 `.state-*` 和 `.text-button` 样式从 `SchoolDiscoverySection.vue` 保持可用；由于父组件当前为 scoped style，给新组件复制必要的样式定义，避免状态组件失去现有布局。

- [x] **Step 2: 显式导入并使用 `HomeStateBlock`**

在 `SchoolDiscoverySection.vue` 的 `<script setup>` 中加入 `import StateBlock from './HomeStateBlock.vue'`，保留三个 `<StateBlock>` 标签并让它们解析到这个编译期组件，保留原 props、slot 和 `@retry` 绑定。

- [x] **Step 3: 删除旧的运行时模板注册**

删除 `SchoolDiscoverySection.vue` 中普通 `<script>` 的 `export default { components: { StateBlock: ... } }`，使文件不再依赖运行时模板编译。

- [x] **Step 4: 运行测试确认变绿**

Run: `npm test -- --run src/components/home/HomeStateBlock.test.js src/components/home/SchoolDiscoverySection.test.js`

Expected: 新增状态测试和公共发现区测试全部通过，且不再出现 `Component provided template option but runtime compilation is not supported` 警告。

### Task 3: 集成验证首页各身份与构建产物

**Files:**
- Test: `vue/src/views/HomePage.test.js`
- Verify: `vue/src/components/home/HomeStateBlock.vue`
- Verify: `vue/src/components/home/SchoolDiscoverySection.vue`

- [x] **Step 1: 运行首页编排测试**

Run: `npm test -- --run src/views/HomePage.test.js src/components/home/SchoolDiscoverySection.test.js src/components/home/HomeStateBlock.test.js`

Expected: 首页接口编排、局部失败/重试、榜单分页和评价刷新测试全部通过。

- [x] **Step 2: 运行完整前端单元测试与构建**

Run: `npm test`

Expected: Vitest 全部通过。

Run: `npm run build`

Expected: Vite 构建成功，无 runtime compiler 相关告警。

- [x] **Step 3: 用真实浏览器验证游客首页**

打开 `http://localhost:5173/`，等待公开接口返回，确认 `#schools .rank-panel ol li` 数量大于 0，近期评价列表包含学员标签；点击两个榜单的完整榜单按钮和 `刷新评价`，确认内容仍可见且网络请求次数增加。检查控制台没有 runtime compiler 警告。

- [x] **Step 4: 检查工作区差异并提交实现**

Run: `git diff --check -- vue/src/components/home/HomeStateBlock.vue vue/src/components/home/HomeStateBlock.test.js vue/src/components/home/SchoolDiscoverySection.vue vue/src/components/home/SchoolDiscoverySection.test.js`

只提交本次新增/修改的首页公共发现区文件，保留工作区中其他已有变更。
