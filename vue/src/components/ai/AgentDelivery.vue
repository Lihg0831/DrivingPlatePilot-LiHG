<template>
  <!--
    刻意不给标题分配 id：id 只能硬编码，同页挂两个实例就会撞车（Vue 3.4 没有 useId）。
    区域名改用 aria-label，标题仍是普通 h3，可访问性与标题导航都不受影响。
  -->
  <section
    class="agent-delivery"
    data-testid="agent-delivery"
    :aria-label="title"
  >
    <h3 class="delivery-title">{{ title }}</h3>
    <!--
      章节导航：只渲染多于一个章节的交付物（单段落交付物保持原有 DOM 形状）。
      按钮不带 href/id——点击走元素引用 + scrollIntoView，因此同页两个交付物不会撞车。
    -->
    <nav
      v-if="deliverySections.length > 1"
      data-testid="agent-delivery-nav"
      class="delivery-nav"
      :aria-label="`${title}章节导航`"
    >
      <button
        v-for="(section, index) in deliverySections"
        :key="`${section.label}-${index}`"
        type="button"
        class="delivery-nav-item"
        @click="scrollToSection(index)"
      >
        {{ section.label }}
      </button>
    </nav>
    <!--
      唯一的 v-html 汇点：绑定的是 safeMarkdown 渲染器的输出（先移除原始 HTML、再转义全部文本、
      最后只为白名单 token 生成标签），绝不是模型原文。模型原文永远只走文本插值。
    -->
    <div
      v-if="deliveryHtml"
      data-testid="agent-delivery-body"
      ref="bodyRef"
      class="delivery-body"
      v-html="deliveryHtml"
    />
    <p v-else data-testid="agent-delivery-empty" class="delivery-empty">本次运行暂无交付物</p>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'

import { renderSafeMarkdown, sectionsOfRenderedHtml } from '@/features/agent/safeMarkdown'

const props = defineProps({
  /** 最终作者的 Markdown 交付物（唯一权威来源）。 */
  delivery: { type: String, default: '' },
  title: { type: String, default: '交付物' },
})

const deliveryHtml = computed(() => renderSafeMarkdown(props.delivery))

/** 正文元素的引用：章节滚动靠它取目标元素，所以导航条一个 id 都不需要。 */
const bodyRef = ref(null)

/**
 * 章节列表来自 `sectionsOfRenderedHtml`：它读的是**渲染结果**里的 `h2`，所以源码里落在代码围栏内的
 * `## 示例标题` 不会被数成章节（围栏在输出里只是 `<pre><code>` 里的惰性文本）。该函数的注释写明了
 * 契约：输入必须是 `renderSafeMarkdown` 的输出，**绝不是模型原文**。
 *
 * <p>这里依赖的是 `deliveryHtml` 这个字符串，而不是模板 ref `bodyRef`：ref 要到 **patch 阶段**
 * （渲染函数返回之后）才被赋值，所以首次渲染时 `bodyRef.value` 必然还是 null，导航条第一次渲染不出来；
 * 正文元素在属性更新时会被复用、ref 不再变化，computed 也就不会再被触发，标签会永远慢一拍。
 * `deliveryHtml` 在渲染前就已经是最终值，改一次就重新求值一次，两个问题都不存在。</p>
 */
const deliverySections = computed(() => sectionsOfRenderedHtml(deliveryHtml.value)
  .map((heading, index) => ({ label: `${index + 1}. ${heading}` })))

/** 用元素引用滚动，因此导航条不需要 id（同页两个交付物实例不会撞车）。 */
function scrollToSection(index) {
  const headings = bodyRef.value ? Array.from(bodyRef.value.querySelectorAll('h2')) : []
  const target = headings[index]
  if (target && typeof target.scrollIntoView === 'function') {
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}
</script>

<style scoped>
.agent-delivery {
  min-width: 0;
}

.delivery-title {
  margin: 0 0 9px;
  color: var(--ydt-text, #172033);
  font-size: 15px;
}

.delivery-nav {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0 0 14px;
}

/* 章节标题可能长到一屏放不下：胶囊必须在行内折行，否则窄屏上会撑破 flex 行。 */
.delivery-nav-item {
  max-width: 100%;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 999px;
  background: #fff;
  color: var(--ydt-text-secondary, #526071);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  overflow-wrap: anywhere;
}

.delivery-nav-item:hover {
  border-color: var(--ydt-primary, #2563eb);
  color: var(--ydt-primary, #2563eb);
}

.delivery-nav-item:focus-visible {
  outline: 3px solid var(--ydt-primary, #2563eb);
  outline-offset: 2px;
}

.delivery-body {
  max-width: 72ch;
  color: var(--ydt-text-secondary, #526071);
  line-height: 1.85;
  overflow-wrap: anywhere;
}

.delivery-body :deep(h1),
.delivery-body :deep(h3),
.delivery-body :deep(h4),
.delivery-body :deep(h5),
.delivery-body :deep(h6) {
  margin: 14px 0 7px;
  color: var(--ydt-text, #172033);
}

.delivery-body :deep(h1) {
  font-size: 18px;
}

/* 每个二级章节是一张卡片：左色条 + 序号感 + 上下留白，解决"两条建议就填满、没有层次"。 */
.delivery-body :deep(h2) {
  margin: 22px 0 10px;
  padding: 10px 12px;
  border-left: 3px solid var(--ydt-primary, #2563eb);
  border-radius: 0 6px 6px 0;
  background: #f4f7fb;
  color: var(--ydt-text, #172033);
  font-size: 15px;
  scroll-margin-top: 16px;
}

.delivery-body :deep(h2:first-child) {
  margin-top: 0;
}

.delivery-body :deep(h3),
.delivery-body :deep(h4),
.delivery-body :deep(h5),
.delivery-body :deep(h6) {
  font-size: 14px;
}

.delivery-body :deep(p) {
  margin: 0 0 9px;
}

.delivery-body :deep(strong) {
  padding: 0 2px;
  border-radius: 3px;
  background: #fff4d6;
  color: var(--ydt-text, #172033);
}

.delivery-body :deep(ul),
.delivery-body :deep(ol) {
  margin: 0 0 9px;
  padding-left: 20px;
}

.delivery-body :deep(li) {
  margin-bottom: 6px;
  line-height: 1.8;
}

.delivery-body :deep(blockquote) {
  margin: 8px 0 10px;
  padding: 8px 12px 8px 14px;
  border-left: 2px solid #c9d6e4;
  border-radius: 0 6px 6px 0;
  background: #fafcfe;
  color: var(--ydt-text-secondary, #526071);
}

.delivery-body :deep(code) {
  padding: 1px 4px;
  border-radius: 4px;
  background: #f1f4f8;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.delivery-body :deep(pre) {
  margin: 0 0 9px;
  padding: 10px 12px;
  border-radius: 6px;
  background: #f1f4f8;
  overflow-x: auto;
  white-space: pre-wrap;
}

.delivery-body :deep(pre code) {
  padding: 0;
  background: none;
}

.delivery-body :deep(a) {
  color: var(--ydt-primary, #2563eb);
}

.delivery-body :deep(table) {
  width: 100%;
  margin: 0 0 9px;
  border-collapse: collapse;
  font-size: 13px;
}

.delivery-body :deep(th),
.delivery-body :deep(td) {
  padding: 6px 9px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  text-align: left;
  vertical-align: top;
}

.delivery-body :deep(th) {
  background: #f8fafb;
  color: var(--ydt-text, #172033);
}

.delivery-empty {
  margin: 0;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 13px;
}
</style>
