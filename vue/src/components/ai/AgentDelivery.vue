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
    <h3 v-if="!hideTitle" class="delivery-title">{{ title }}</h3>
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
        :class="{ 'delivery-nav-item--active': activeSectionIndex === index }"
        @click="scrollToSection(index)"
      >
        {{ section.label }}
      </button>
    </nav>
    <!--
      唯一的清洗管线来源：所有 v-html 均来自 safeMarkdown 渲染器的输出（先移除原始 HTML、
      再转义全部文本、最后只为白名单 token 生成标签），绝不是模型原文。
    -->
    <div
      v-if="deliveryHtml"
      data-testid="agent-delivery-body"
      ref="bodyRef"
      class="delivery-body"
      :class="{ 'delivery-body--carded': sectionedDelivery.sections.length > 1 }"
    >
      <template v-if="sectionedDelivery.sections.length > 1">
        <div
          v-if="sectionedDelivery.preamble"
          class="delivery-preamble"
          v-html="sectionedDelivery.preamble"
        />
        <article
          v-for="(section, index) in sectionedDelivery.sections"
          :key="`${section.heading}-${index}`"
          data-testid="delivery-section-card"
          class="delivery-section-card"
        >
          <header class="delivery-section-head">
            <span class="delivery-section-index" aria-hidden="true">{{ index + 1 }}</span>
            <h2 class="delivery-section-heading">{{ section.heading }}</h2>
          </header>
          <div
            v-if="section.bodyHtml"
            class="delivery-section-content"
            v-html="section.bodyHtml"
          />
        </article>
      </template>
      <div v-else v-html="deliveryHtml" />
    </div>
    <p v-else data-testid="agent-delivery-empty" class="delivery-empty">本次运行暂无交付物</p>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import { formatDeliveryForReadability } from '@/features/agent/deliveryReadability'
import { renderSafeMarkdown, sectionsOfRenderedHtml } from '@/features/agent/safeMarkdown'

const props = defineProps({
  /** 最终作者的 Markdown 交付物（唯一权威来源）。 */
  delivery: { type: String, default: '' },
  title: { type: String, default: '交付物' },
  /** 嵌在已有折叠标题（如 details/summary）内时可隐藏重复的 h3 标题，仍保留 aria-label。 */
  hideTitle: { type: Boolean, default: false },
})

const readableDelivery = computed(() => formatDeliveryForReadability(props.delivery))
const deliveryHtml = computed(() => renderSafeMarkdown(readableDelivery.value))

/** 正文元素的引用：章节滚动靠它取目标元素，所以导航条一个 id 都不需要。 */
const bodyRef = ref(null)
const activeSectionIndex = ref(0)

watch(deliveryHtml, () => {
  activeSectionIndex.value = 0
})

/**
 * 章节列表来自 `sectionsOfRenderedHtml`：它读的是**渲染结果**里的 `h2`，所以源码里落在代码围栏内的
 * `## 示例标题` 不会被数成章节（围栏在输出里只是 `<pre><code>` 里的惰性文本）。
 */
const deliverySections = computed(() => sectionsOfRenderedHtml(deliveryHtml.value)
  .map((heading, index) => ({ label: `${index + 1}. ${heading}` })))

/**
 * 将已清洗的 HTML 按顶层 `h2` 切分为独立章节卡片，提升长报告扫读效率；
 * 单章节或无 `h2` 交付物直接原样展示。
 */
const sectionedDelivery = computed(() => splitRenderedSections(deliveryHtml.value))

function splitRenderedSections(html) {
  if (typeof html !== 'string' || html === '') {
    return { preamble: '', sections: [] }
  }
  const parsed = new DOMParser().parseFromString(html, 'text/html')
  const children = Array.from(parsed.body.children)
  const h2Count = children.filter((el) => el.tagName === 'H2').length
  if (h2Count < 2) {
    return { preamble: html, sections: [] }
  }

  const preambleParts = []
  const sections = []
  let current = null

  for (const node of children) {
    if (node.tagName === 'H2') {
      if (current) sections.push(current)
      current = { heading: node.textContent.trim(), bodyParts: [] }
    } else if (current) {
      current.bodyParts.push(node.outerHTML)
    } else {
      preambleParts.push(node.outerHTML)
    }
  }
  if (current) sections.push(current)

  return {
    preamble: preambleParts.join(''),
    sections: sections.map((section) => ({
      heading: section.heading,
      bodyHtml: section.bodyParts.join(''),
    })),
  }
}

/** 用元素引用滚动，因此导航条不需要 id（同页两个交付物实例不会撞车）。 */
function scrollToSection(index) {
  activeSectionIndex.value = index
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
  margin: 0 0 10px;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 15px;
  font-weight: 600;
}

.delivery-nav {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0 0 16px;
}

/* 章节标题可能长到一屏放不下：胶囊必须在行内折行，否则窄屏上会撑破 flex 行。 */
.delivery-nav-item {
  max-width: 100%;
  min-height: 30px;
  padding: 4px 12px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 999px;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  overflow-wrap: anywhere;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}

.delivery-nav-item:hover,
.delivery-nav-item--active {
  border-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary-soft, #eff6ff);
  color: var(--ws-primary, #2563eb);
}

.delivery-nav-item:focus-visible {
  outline: 3px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.delivery-body {
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 13.5px;
  line-height: 1.75;
  overflow-wrap: anywhere;
}

.delivery-body--carded {
  display: grid;
  gap: 14px;
}

.delivery-section-card {
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 10px;
  background: var(--ws-surface, #ffffff);
  overflow: hidden;
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.delivery-section-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 16px;
  border-bottom: 1px solid var(--ws-border, #e4e4e7);
  background: var(--ws-surface-muted, #f4f4f5);
}

.delivery-section-index {
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 6px;
  background: var(--ws-primary, #2563eb);
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
}

.delivery-section-heading {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 14.5px;
  font-weight: 600;
  line-height: 1.4;
  scroll-margin-top: 16px;
}

.delivery-section-content {
  padding: 14px 16px;
}

.delivery-preamble {
  padding: 10px 14px;
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.delivery-body :deep(h1),
.delivery-body :deep(h3),
.delivery-body :deep(h4),
.delivery-body :deep(h5),
.delivery-body :deep(h6) {
  margin: 14px 0 7px;
  color: var(--ws-ink, var(--ydt-text, #09090b));
}

.delivery-body :deep(h1) {
  font-size: 17px;
}

/* 单章节未卡片化时的 h2 兜底样式 */
.delivery-body:not(.delivery-body--carded) :deep(h2) {
  margin: 18px 0 10px;
  padding: 10px 12px;
  border-left: 3px solid var(--ws-primary, #2563eb);
  border-radius: 0 6px 6px 0;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 15px;
  scroll-margin-top: 16px;
}

.delivery-body:not(.delivery-body--carded) :deep(h2:first-child) {
  margin-top: 0;
}

.delivery-body :deep(h3),
.delivery-body :deep(h4),
.delivery-body :deep(h5),
.delivery-body :deep(h6) {
  font-size: 14px;
}

.delivery-body :deep(p) {
  margin: 0 0 10px;
}

.delivery-body :deep(p:last-child) {
  margin-bottom: 0;
}

.delivery-body :deep(strong) {
  display: inline;
  padding: 1px 6px;
  border-radius: 5px;
  background: var(--ws-primary-soft, #eff6ff);
  color: var(--ws-primary, #1d4ed8);
  font-weight: 600;
}

/* 列表以轻卡片条目呈现，避免“一大坨灰字”视觉疲劳 */
.delivery-body :deep(ul),
.delivery-body :deep(ol) {
  display: grid;
  gap: 8px;
  margin: 0 0 10px;
  padding: 0;
  list-style: none;
}

.delivery-body :deep(ul:last-child),
.delivery-body :deep(ol:last-child) {
  margin-bottom: 0;
}

.delivery-body :deep(ul > li),
.delivery-body :deep(ol > li) {
  position: relative;
  padding: 10px 14px 10px 26px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink, #09090b);
  line-height: 1.7;
}

.delivery-body :deep(ul > li)::before {
  content: '';
  position: absolute;
  left: 12px;
  top: 18px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ws-primary, #2563eb);
}

.delivery-body :deep(ol) {
  counter-reset: delivery-ol;
}

.delivery-body :deep(ol > li) {
  counter-increment: delivery-ol;
  padding-left: 34px;
}

.delivery-body :deep(ol > li)::before {
  content: counter(delivery-ol);
  position: absolute;
  left: 10px;
  top: 11px;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--ws-primary-soft, #dbeafe);
  color: var(--ws-primary, #1d4ed8);
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
}

.delivery-body :deep(blockquote) {
  margin: 8px 0 10px;
  padding: 8px 12px 8px 14px;
  border-left: 3px solid color-mix(in srgb, var(--ws-primary, #2563eb) 50%, transparent);
  border-radius: 0 6px 6px 0;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
}

.delivery-body :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink, #09090b);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.delivery-body :deep(pre) {
  margin: 0 0 10px;
  padding: 10px 12px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 6px;
  background: var(--ws-surface-muted, #f4f4f5);
  overflow-x: auto;
  white-space: pre-wrap;
}

.delivery-body :deep(pre code) {
  padding: 0;
  background: none;
}

.delivery-body :deep(a) {
  color: var(--ws-primary, #2563eb);
}

.delivery-body :deep(table) {
  width: 100%;
  margin: 0 0 10px;
  border-collapse: collapse;
  font-size: 13px;
}

.delivery-body :deep(th),
.delivery-body :deep(td) {
  padding: 7px 10px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  text-align: left;
  vertical-align: top;
}

.delivery-body :deep(th) {
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-weight: 600;
}

.delivery-empty {
  margin: 0;
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 13px;
}

@media (max-width: 768px) {
  .delivery-section-head {
    padding: 10px 12px;
  }

  .delivery-section-content {
    padding: 12px;
  }

  .delivery-body :deep(ul > li) {
    padding: 9px 12px 9px 22px;
  }

  .delivery-body :deep(ul > li)::before {
    left: 10px;
    top: 17px;
  }
}
</style>
