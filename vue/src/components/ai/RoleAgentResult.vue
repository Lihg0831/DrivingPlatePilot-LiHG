<template>
  <section class="role-agent-result" aria-live="polite">
    <div v-if="isAdmin" class="admin-tabs-bar">
      <div
        role="tablist"
        data-testid="role-agent-admin-tabs"
        class="admin-result-tabs"
        aria-label="管理员结果视图切换"
      >
        <button
          type="button"
          role="tab"
          data-testid="admin-tab-report"
          class="admin-tab-btn"
          :class="{ 'is-active': activeTab === 'report' }"
          :aria-selected="activeTab === 'report'"
          @click="activeTab = 'report'"
        >
          平台经营概览
        </button>
        <button
          type="button"
          role="tab"
          data-testid="admin-tab-diagnostics"
          class="admin-tab-btn"
          :class="{ 'is-active': activeTab === 'diagnostics' }"
          :aria-selected="activeTab === 'diagnostics'"
          @click="activeTab = 'diagnostics'"
        >
          运行诊断可视化
        </button>
      </div>
      <div v-if="$slots['tab-actions']" class="admin-tab-actions">
        <slot name="tab-actions" />
      </div>
    </div>

    <AdminRunDiagnostics
      v-if="isAdmin && activeTab === 'diagnostics'"
      :run-id="runId"
      :fallback-orchestration="orchestration"
      :fallback-trajectory="trajectory"
    />

    <AgentDashboardResult
      v-else
      :result="result"
      :role-code="normalizedRole"
    />
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import AgentDashboardResult from './dashboard/AgentDashboardResult.vue'
import AdminRunDiagnostics from './diagnostics/AdminRunDiagnostics.vue'

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  roleCode: { type: String, default: '' },
  runId: { type: [Number, String], default: null },
  /** 受控视图态（可选）：由宿主在重置/清空/恢复会话时同步回 'report'，避免父子视图失步。 */
  activeView: { type: String, default: '' },
})

const emit = defineEmits(['view-change'])

const normalizedRole = computed(() => String(props.roleCode || '').trim().toUpperCase())
const isAdmin = computed(() => normalizedRole.value === 'ADMIN')
const activeTab = ref(props.activeView === 'diagnostics' && isAdmin.value ? 'diagnostics' : 'report')

watch(
  () => props.activeView,
  (nextView) => {
    if (nextView === 'report' || nextView === 'diagnostics') {
      activeTab.value = nextView === 'diagnostics' && isAdmin.value ? 'diagnostics' : 'report'
    }
  },
)

watch(activeTab, (nextTab) => {
  emit('view-change', nextTab)
})

watch(
  () => props.roleCode,
  () => {
    if (!isAdmin.value) activeTab.value = 'report'
  },
)

const result = computed(() => (props.result && typeof props.result === 'object' ? props.result : {}))
const orchestration = computed(() => (
  result.value.orchestration && typeof result.value.orchestration === 'object' && !Array.isArray(result.value.orchestration)
    ? result.value.orchestration
    : null
))
const trajectory = computed(() => (Array.isArray(result.value.trajectory) ? result.value.trajectory : []))
</script>

<style scoped>
.role-agent-result {
  min-width: 0;
  max-width: 100%;
}

.admin-tabs-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 12px;
  margin-bottom: 14px;
}

.admin-result-tabs {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 10px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.admin-tab-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.admin-tab-btn {
  padding: 6px 14px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  transition: background-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}

.admin-tab-btn:hover {
  color: var(--ws-ink, #09090b);
}

.admin-tab-btn.is-active {
  background: var(--ws-surface, #ffffff);
  color: var(--ws-primary, #2563eb);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.08);
}

.admin-tab-btn:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.dashboard-stack {
  display: grid;
  gap: 14px;
}
</style>
