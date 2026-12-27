<template>
  <section data-testid="simplified-flow-graph" class="diag-card flow-card" aria-label="简化节点流向图">
    <header class="diag-card-head">
      <div>
        <h4>简化节点流向图</h4>
        <p>默认收起明细，点击节点胶囊查看该阶段耗时、状态与脱敏摘要</p>
      </div>
      <span class="diag-card-meta">节点数：{{ flowNodes.length }}</span>
    </header>

    <div v-if="flowNodes.length" class="flow-svg-scroll">
      <svg
        class="flow-svg"
        :style="{ width: `${svgWidth}px`, height: `${svgHeight}px`, maxWidth: '100%' }"
        :viewBox="`0 0 ${svgWidth} ${svgHeight}`"
        role="img"
        aria-label="Agent 运行节点流向图"
      >
        <defs>
          <marker
            id="ydt-flow-arrow"
            viewBox="0 0 10 10"
            refX="8"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#94a3b8" />
          </marker>
        </defs>

        <path
          v-for="edge in layoutEdges"
          :key="edge.id"
          :d="edge.d"
          fill="none"
          stroke="#94a3b8"
          stroke-width="1.6"
          stroke-linejoin="round"
          marker-end="url(#ydt-flow-arrow)"
        />

        <g
          v-for="node in layoutNodes"
          :key="node.id"
          data-testid="flow-node"
          class="flow-node"
          :class="{ 'is-selected': selectedNodeId === node.id }"
          :data-node-id="node.id"
          :data-status="node.status || 'UNKNOWN'"
          role="button"
          tabindex="0"
          :aria-expanded="selectedNodeId === node.id"
          :aria-label="`${node.stageLabel} ${node.nodeLabel} ${node.statusLabel}`"
          @click="toggleNode(node.id)"
          @keydown.enter.prevent="toggleNode(node.id)"
          @keydown.space.prevent="toggleNode(node.id)"
        >
          <rect
            :x="node.x"
            :y="node.y"
            :width="NODE_WIDTH"
            :height="NODE_HEIGHT"
            rx="16"
            ry="16"
            class="node-capsule"
          />
          <circle
            :cx="node.x + 16"
            :cy="node.y + 20"
            r="5"
            :fill="node.lightColor"
          />
          <text :x="node.x + 28" :y="node.y + 23" class="node-title">
            {{ node.shortStage }}
          </text>
          <text :x="node.x + 16" :y="node.y + 42" class="node-sub">
            {{ node.shortSub }}
          </text>
        </g>
      </svg>
    </div>

    <p v-else class="diag-empty">暂无节点流向记录（历史指标：未知）</p>

    <div v-if="selectedNode" data-testid="flow-node-detail" class="flow-node-detail">
      <div class="detail-head">
        <strong>{{ selectedNode.stageLabel }} · {{ selectedNode.nodeLabel }}</strong>
        <button type="button" class="detail-close" @click="selectedNodeId = null">收起</button>
      </div>
      <dl class="detail-grid">
        <div>
          <dt>状态</dt>
          <dd>{{ selectedNode.statusLabel }}</dd>
        </div>
        <div>
          <dt>耗时</dt>
          <dd>{{ selectedNode.durationLabel }}</dd>
        </div>
        <div v-if="selectedNode.repeatCount > 1">
          <dt>合并次数</dt>
          <dd>{{ selectedNode.repeatCount }} 次</dd>
        </div>
        <div v-if="selectedNode.errorCategory">
          <dt>失败类别</dt>
          <dd>{{ selectedNode.errorCategory }}</dd>
        </div>
        <div class="detail-summary">
          <dt>脱敏摘要</dt>
          <dd>{{ selectedNode.summary || '未知' }}</dd>
        </div>
      </dl>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import {
  formatAgentNode,
  formatFinalAuthor,
  formatGraphId,
  formatSpanStatus,
  formatSpanType,
  formatToolName,
} from '@/utils/labelMaps'
import { normalizeSpans, redactDiagnosticText } from './diagnosticsUtils'

const NODE_WIDTH = 148
const NODE_HEIGHT = 56
const GAP_X = 28
const GAP_Y = 30
const PAD_X = 14
const PAD_Y = 14
const MAX_COLS = 4

const props = defineProps({
  spans: { type: Array, default: () => [] },
  orchestration: { type: Object, default: null },
})

const selectedNodeId = ref(null)

watch(
  () => [props.spans, props.orchestration],
  () => {
    selectedNodeId.value = null
  },
)

function truncateLabel(value, maxChars = 10) {
  const chars = Array.from(String(value || ''))
  return chars.length > maxChars ? `${chars.slice(0, maxChars - 1).join('')}…` : chars.join('')
}

function lightColorOf(status) {
  if (status === 'FAILED') return '#d9534f'
  if (status === 'SKIPPED' || status === 'STARTED' || status === 'DEGRADED') return '#e8a33d'
  if (status === 'SUCCEEDED') return '#22a06b'
  return '#94a3b8'
}

const flowNodes = computed(() => {
  const normalized = normalizeSpans(props.spans)
  if (normalized.length) {
    // 合并连续相同成功的 TOOL 节点（保留 FAILED 与非 TOOL 阶段），让拓扑保持简洁可读
    const compact = []
    for (const item of normalized) {
      const prev = compact[compact.length - 1]
      const canCollapseTool = prev
        && item.spanType === 'TOOL'
        && prev.spanType === 'TOOL'
        && item.status === 'SUCCEEDED'
        && prev.status === 'SUCCEEDED'
        && item.toolName === prev.toolName
      if (canCollapseTool) {
        prev.repeatCount += 1
        if (item.durationMs !== null) {
          prev.durationMs = (prev.durationMs ?? 0) + item.durationMs
        }
        if (item.summary) prev.summary = item.summary
      } else {
        compact.push({ ...item, repeatCount: 1 })
      }
    }

    return compact.map((item) => {
      const stageLabel = formatSpanType(item.spanType, '未知')
      const baseNodeLabel = item.toolName
        ? formatToolName(item.toolName, '未知')
        : formatAgentNode(item.agent, '未知')
      const nodeLabel = item.repeatCount > 1 ? `${baseNodeLabel} ×${item.repeatCount}` : baseNodeLabel
      const durationLabel = item.durationMs !== null ? `${item.durationMs} ms` : '未知'
      const statusLabel = formatSpanStatus(item.status, '未知')
      return {
        id: item.id,
        status: item.status,
        stageLabel,
        nodeLabel,
        shortStage: truncateLabel(stageLabel, 7),
        shortSub: truncateLabel(nodeLabel, 11),
        durationLabel,
        statusLabel,
        repeatCount: item.repeatCount,
        errorCategory: item.errorCategory,
        summary: redactDiagnosticText(item.summary),
        lightColor: lightColorOf(item.status),
      }
    })
  }

  // 历史运行无 spans 时，基于 orchestration 构造最简单节点兜底
  const orch = props.orchestration
  if (!orch || typeof orch !== 'object') return []
  const fallback = []
  if (orch.graphId) {
    fallback.push({
      id: 'fallback-graph',
      status: orch.degraded ? 'DEGRADED' : 'SUCCEEDED',
      stageLabel: '调度图',
      nodeLabel: formatGraphId(orch.graphId),
      shortStage: '调度图',
      shortSub: truncateLabel(formatGraphId(orch.graphId), 11),
      durationLabel: '未知',
      statusLabel: orch.degraded ? '已降级' : '成功',
      repeatCount: 1,
      errorCategory: '',
      summary: '历史运行未采集分段事件明细',
      lightColor: orch.degraded ? '#e8a33d' : '#22a06b',
    })
  }
  if (orch.finalAuthor) {
    fallback.push({
      id: 'fallback-author',
      status: orch.degraded ? 'DEGRADED' : 'SUCCEEDED',
      stageLabel: '终稿撰写',
      nodeLabel: formatFinalAuthor(orch.finalAuthor),
      shortStage: '终稿撰写',
      shortSub: truncateLabel(formatFinalAuthor(orch.finalAuthor), 11),
      durationLabel: '未知',
      statusLabel: orch.degraded ? '已降级' : '成功',
      repeatCount: 1,
      errorCategory: '',
      summary: '历史运行未采集分段事件明细',
      lightColor: orch.degraded ? '#e8a33d' : '#22a06b',
    })
  }
  return fallback
})

const colsCount = computed(() => Math.max(1, Math.min(MAX_COLS, flowNodes.value.length)))
const rowsCount = computed(() => Math.max(1, Math.ceil(flowNodes.value.length / MAX_COLS)))

const svgWidth = computed(() => (
  PAD_X * 2 + colsCount.value * NODE_WIDTH + Math.max(0, colsCount.value - 1) * GAP_X
))

const svgHeight = computed(() => (
  PAD_Y * 2 + rowsCount.value * NODE_HEIGHT + Math.max(0, rowsCount.value - 1) * GAP_Y
))

const layoutNodes = computed(() => flowNodes.value.map((node, index) => {
  const row = Math.floor(index / MAX_COLS)
  const col = index % MAX_COLS
  return {
    ...node,
    row,
    col,
    x: PAD_X + col * (NODE_WIDTH + GAP_X),
    y: PAD_Y + row * (NODE_HEIGHT + GAP_Y),
  }
}))

const layoutEdges = computed(() => {
  const nodes = layoutNodes.value
  const edges = []
  for (let i = 0; i < nodes.length - 1; i += 1) {
    const left = nodes[i]
    const right = nodes[i + 1]
    if (left.row === right.row) {
      const y = left.y + NODE_HEIGHT / 2
      edges.push({
        id: `${left.id}->${right.id}`,
        d: `M ${left.x + NODE_WIDTH} ${y} L ${right.x - 2} ${y}`,
      })
    } else {
      const startX = left.x + NODE_WIDTH / 2
      const startY = left.y + NODE_HEIGHT
      const midY = left.y + NODE_HEIGHT + GAP_Y / 2
      const endX = right.x + NODE_WIDTH / 2
      const endY = right.y - 2
      edges.push({
        id: `${left.id}->${right.id}`,
        d: `M ${startX} ${startY} L ${startX} ${midY} L ${endX} ${midY} L ${endX} ${endY}`,
      })
    }
  }
  return edges
})

const selectedNode = computed(() => (
  flowNodes.value.find((node) => node.id === selectedNodeId.value) || null
))

function toggleNode(nodeId) {
  selectedNodeId.value = selectedNodeId.value === nodeId ? null : nodeId
}
</script>

<style scoped>
.diag-card {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  padding: 14px 16px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.diag-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.diag-card-head h4 {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 14px;
  font-weight: 600;
}

.diag-card-head p {
  margin: 3px 0 0;
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 12px;
}

.diag-card-meta {
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.flow-svg-scroll {
  max-width: 100%;
  overflow-x: auto;
  padding-bottom: 4px;
}

.flow-svg {
  display: block;
  height: auto;
}

.flow-node {
  cursor: pointer;
  outline: none;
}

.node-capsule {
  fill: var(--ws-surface-muted, #f4f4f5);
  stroke: var(--ws-border, #d4d4d8);
  stroke-width: 1.5;
  transition: stroke 0.15s ease, fill 0.15s ease;
}

.flow-node:hover .node-capsule,
.flow-node:focus-visible .node-capsule {
  stroke: var(--ws-primary, #2563eb);
  fill: var(--ws-primary-soft, #eff6ff);
}

.flow-node.is-selected .node-capsule {
  stroke: var(--ws-primary, #2563eb);
  stroke-width: 2;
  fill: var(--ws-primary-soft, #eff6ff);
}

.node-title {
  fill: var(--ws-ink, #09090b);
  font-size: 12px;
  font-weight: 600;
}

.node-sub {
  fill: var(--ws-ink-secondary, #52525b);
  font-size: 11px;
}

.flow-node-detail {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid color-mix(in srgb, var(--ws-primary, #2563eb) 32%, var(--ws-border, #e4e4e7));
  border-radius: 8px;
  background: var(--ws-primary-soft, #eff6ff);
}

.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.detail-head strong {
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 13px;
}

.detail-close {
  padding: 2px 8px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 6px;
  background: var(--ws-surface, #ffffff);
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  cursor: pointer;
  font-size: 12px;
}

.detail-close:hover {
  color: var(--ws-ink, #09090b);
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 8px;
  margin: 0;
}

.detail-grid dt {
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 11px;
}

.detail-grid dd {
  margin: 3px 0 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 12px;
  overflow-wrap: anywhere;
}

.detail-summary {
  grid-column: 1 / -1;
}

.diag-empty {
  margin: 0;
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 13px;
}
</style>
