<template>
  <el-button
    v-if="validSuggestion"
    data-testid="role-agent-shortcut"
    type="primary"
    plain
    :icon="MagicStick"
    @click="navigate"
  >
    {{ label }}
  </el-button>
</template>

<script setup>
import { computed } from 'vue'
import { MagicStick } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'

import { ALLOWED_PERIOD_DAYS, ANALYSES, resolveWorkspace } from '@/features/role-agent/catalog'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  suggestion: { type: Object, default: null },
})

const router = useRouter()
const store = useUserStore()

const validSuggestion = computed(() => {
  const suggestion = props.suggestion
  if (!suggestion || typeof suggestion !== 'object' || Array.isArray(suggestion)) return false
  const keys = Object.keys(suggestion)
  if (keys.some((key) => !['analysisType', 'periodDays', 'label'].includes(key))) return false
  if (!Object.prototype.hasOwnProperty.call(suggestion, 'analysisType')) return false
  if (!Object.prototype.hasOwnProperty.call(suggestion, 'periodDays')) return false
  if (typeof suggestion.analysisType !== 'string' || !ANALYSES[suggestion.analysisType]) return false
  if (!Number.isInteger(suggestion.periodDays) || !ALLOWED_PERIOD_DAYS.includes(suggestion.periodDays)) return false
  if (suggestion.label !== undefined && typeof suggestion.label !== 'string') return false
  const workspace = resolveWorkspace(store.user?.roleCode)
  return Boolean(workspace?.analyses.includes(suggestion.analysisType))
})

const label = computed(() => props.suggestion?.label || '智能分析')

function navigate() {
  if (!validSuggestion.value) return
  router.push({
    name: 'RoleAgentWorkspace',
    query: {
      analysisType: props.suggestion.analysisType,
      periodDays: props.suggestion.periodDays,
    },
  })
}
</script>
