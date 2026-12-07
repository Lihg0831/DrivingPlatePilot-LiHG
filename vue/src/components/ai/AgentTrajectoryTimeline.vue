<template>
  <section
    class="agent-trajectory"
    data-testid="agent-trajectory"
    aria-label="图轨迹"
  >
    <!--
      默认收起：`open` 由 expanded 单一控制（Vue 把 `open` 当 DOM property 写入，false 即关闭）。
      危险的从来不是绑定值，而是**两个写入者**：真实浏览器里 `<summary>` 的原生默认激活行为会在
      Vue 的 patch 之后执行并把 open 翻回去，于是面板永远打不开。所以点击必须 `.prevent` 掉默认动作，
      让 expanded 成为唯一写入者。jsdom 不实现该默认动作（`trigger('click')` 又跑在非空 JS 栈上，
      微任务检查点被推迟），因此这个时序只有真实引擎能覆盖：见 e2e/agent-trajectory-timeline.spec.js。
    -->
    <details
      v-if="events.length"
      class="trajectory-details"
      :open="expanded"
    >
      <summary class="trajectory-summary" @click.prevent="toggle">
        图轨迹（{{ events.length }} 条事件）
      </summary>
      <ol class="trajectory-steps">
        <li
          v-for="(item, index) in events"
          :key="`${item.__order}-${index}`"
          class="trajectory-step"
          :class="{ 'is-degraded': item.degraded === true }"
          :data-seq="text(item.seq)"
          :data-event="text(item.event)"
        >
          <div class="step-head">
            <span class="step-seq">序号 <span data-field="seq">{{ text(item.seq) }}</span></span>
            <span class="step-event" data-field="event">{{ eventLabel(item.event) }}</span>
          </div>
          <!--
            摘要与 hash 只作为文本插值（需要等宽时套一层 <code>），永远不经过 v-html；
            这里没有任何 v-html，因此模型/事件文本不可能变成标记。
          -->
          <dl class="step-meta">
            <div v-for="row in metaRows(item)" :key="row.field" class="meta-row">
              <dt>{{ row.label }}</dt>
              <dd :data-field="row.field">
                <code v-if="row.code">{{ row.value }}</code>
                <template v-else>{{ row.value }}</template>
              </dd>
            </div>
          </dl>
        </li>
      </ol>
    </details>
    <p v-else data-testid="agent-trajectory-empty" class="trajectory-empty">
      该历史任务暂无图轨迹
    </p>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'

import {
  formatAgentNode,
  formatDegradedReason,
  formatOutputKey,
  formatToolName,
  formatUsageSource,
} from '@/utils/labelMaps'

/** 事件类型 → 展示标签；未知类型仍展示为"其他"，绝不丢弃事件本身。 */
const EVENT_LABELS = Object.freeze({
  route: '路由',
  model: '模型',
  tool: '工具',
  guardrail: '护栏',
  finalize: '终稿',
})

/** 空值统一渲染成 `-`（与后端 TrajectoryReplayService 的 EMPTY_MARKER 语义一致）。 */
const EMPTY_MARKER = '-'

const props = defineProps({
  /**
   * 运行详情里的脱敏图轨迹事件数组；旧历史行可能没有这个字段。
   *
   * <p>刻意不做硬类型校验：后端 {@code AiAgentRunDetail} 自己就把 {@code null} 强制成空列表，
   * 而"旧历史行 / 没有轨迹"必须落到兼容空态而不是刷诊断——因此渲染层把任何非数组载荷
   * （undefined/null/对象）一律当空数组处理。</p>
   */
  trajectory: { default: () => [] },
})

const expanded = ref(false)

/**
 * 按 seq 升序排列（不改动传入数组），seq 相同时保持原有顺序：
 * 受控运行可能只有一条 finalize，而 gated 运行有两条，任何一条都不能因为排序被丢掉。
 */
const events = computed(() => {
  const source = Array.isArray(props.trajectory) ? props.trajectory : []
  return source
    .map((item, index) => ({ item, index }))
    .filter((entry) => entry.item && typeof entry.item === 'object' && !Array.isArray(entry.item))
    .map((entry) => ({ ...entry.item, __order: entry.index }))
    .sort((left, right) => seqOf(left) - seqOf(right) || left.__order - right.__order)
})

function toggle() {
  expanded.value = !expanded.value
}

function seqOf(item) {
  const seq = Number(item?.seq)
  return Number.isFinite(seq) ? seq : 0
}

function text(value) {
  if (value === undefined || value === null) return EMPTY_MARKER
  const string = String(value).trim()
  return string === '' ? EMPTY_MARKER : string
}

/**
 * 数值字段的解析：缺失/非数字一律返回 null，由调用方渲染 `-`。
 * 绝不用 0 顶替"没有数据"——那等于替模型/后端断言一个它们从未说过的事实。
 */
function metric(value) {
  if (typeof value === 'boolean' || value === null || value === undefined) return null
  if (typeof value === 'string' && value.trim() === '') return null
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : null
}

function metricText(value) {
  const parsed = metric(value)
  return parsed === null ? EMPTY_MARKER : String(parsed)
}

/** 缺失的 degraded 渲染 `-`：不知道就不替数据说"未降级"。 */
function degradedText(value) {
  if (value === true) return '已降级'
  if (value === false) return '未降级'
  return EMPTY_MARKER
}

function eventLabel(value) {
  return EVENT_LABELS[String(value ?? '')] || '其他'
}

/**
 * 工具名与后端 {@code TrajectoryReplayService.toolName} 的规则一致：显式 {@code tool} 优先，
 * 其次 {@code toolCalls[0].name}，最后退回节点名。事件里没有工具信息时是 `-`，绝不编造。
 */
function toolName(item) {
  const explicit = typeof item.tool === 'string' ? item.tool.trim() : ''
  if (explicit) return explicit
  const calls = Array.isArray(item.toolCalls) ? item.toolCalls : []
  const first = calls.find((call) => (
    call && typeof call === 'object' && typeof call.name === 'string' && call.name.trim() !== ''
  ))
  if (first) return first.name.trim()
  return typeof item.agent === 'string' ? item.agent.trim() : ''
}

function decisionText(item) {
  const raw = text(item.decision)
  if (raw === EMPTY_MARKER) return EMPTY_MARKER
  if (String(item.event ?? '') === 'guardrail') {
    return formatDegradedReason(raw) || EMPTY_MARKER
  }
  return formatAgentNode(raw, EMPTY_MARKER)
}

/** 每个事件只展示白名单字段：turn/agent/decision/tool/outputKey/duration/tokens/degraded + hash/摘要。 */
function metaRows(item) {
  const duration = metric(item.durationMs)
  return [
    { field: 'turn', label: '轮次', value: metricText(item.turn) },
    { field: 'llmCallIndex', label: '模型调用序号', value: metricText(item.llmCallIndex) },
    { field: 'agent', label: '节点', value: formatAgentNode(item.agent, EMPTY_MARKER) },
    { field: 'model', label: '模型', value: text(item.model) },
    { field: 'decision', label: '决策', value: decisionText(item) },
    { field: 'tool', label: '工具', value: formatToolName(toolName(item), EMPTY_MARKER) },
    { field: 'outputKey', label: '输出键', value: formatOutputKey(item.outputKey, EMPTY_MARKER) },
    { field: 'duration', label: '耗时', value: duration === null ? EMPTY_MARKER : `${duration}ms` },
    {
      field: 'tokens',
      label: 'Token（输入/输出）',
      value: `${metricText(item.promptTokens)}/${metricText(item.completionTokens)}`,
    },
    { field: 'totalTokens', label: 'Token 合计', value: metricText(item.totalTokens) },
    { field: 'usageSource', label: 'Token 来源', value: formatUsageSource(item.usageSource, EMPTY_MARKER) },
    { field: 'degraded', label: '降级', value: degradedText(item.degraded) },
    { field: 'summary', label: '摘要', value: text(item.summary), code: true },
    { field: 'systemPromptHash', label: '系统提示摘要', value: text(item.systemPromptHash), code: true },
    { field: 'inputHash', label: '输入指纹', value: text(item.inputHash), code: true },
    { field: 'outputHash', label: '输出指纹', value: text(item.outputHash), code: true },
  ]
}
</script>

<style scoped>
.agent-trajectory {
  min-width: 0;
}

.trajectory-summary {
  color: var(--ydt-text, #172033);
  cursor: pointer;
  font-size: 14px;
  font-weight: 600;
}

.trajectory-steps {
  display: grid;
  gap: 8px;
  margin: 10px 0 0;
  padding-left: 18px;
}

.trajectory-step {
  min-width: 0;
  padding: 9px 11px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #fff;
}

.trajectory-step.is-degraded {
  border-color: #f3d48a;
  background: #fffdf5;
}

.step-head {
  display: flex;
  align-items: baseline;
  gap: 9px;
  flex-wrap: wrap;
}

.step-seq {
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.step-event {
  color: var(--ydt-text, #172033);
  font-size: 13px;
  font-weight: 600;
}

.step-meta {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 3px 14px;
  margin: 7px 0 0;
}

.meta-row {
  display: flex;
  align-items: baseline;
  gap: 7px;
  min-width: 0;
}

.meta-row dt {
  flex: 0 0 auto;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.meta-row dd {
  min-width: 0;
  margin: 0;
  color: var(--ydt-text-secondary, #526071);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.meta-row dd code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11px;
  overflow-wrap: anywhere;
}

.trajectory-empty {
  margin: 0;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 13px;
}
</style>
