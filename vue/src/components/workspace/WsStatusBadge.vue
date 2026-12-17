<script setup>
import { computed } from 'vue'
import { Badge } from '@/components/ui/badge'
import { formatRole, formatStatus, formatSubject } from '@/utils/labelMaps'
import { cn } from '@/lib/utils'

const TONE_CLASSES = {
  neutral: 'border-zinc-200 bg-zinc-100 text-zinc-700 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-200',
  primary: 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/70 dark:text-blue-200',
  success: 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200',
  warning: 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200',
  danger: 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200',
  info: 'border-sky-200 bg-sky-50 text-sky-800 dark:border-sky-800 dark:bg-sky-950/70 dark:text-sky-200',
}

const STATUS_TONE_MAP = {
  APPROVED: 'success',
  PASSED: 'success',
  COMPLETED: 'success',
  ACTIVE: 'success',
  ENABLED: 'success',
  '1': 'success',
  PENDING: 'warning',
  SUBMITTED: 'warning',
  REJECTED: 'danger',
  FAILED: 'danger',
  ERROR: 'danger',
  TIMEOUT: 'warning',
  BOOKED: 'info',
  CHECKED_IN: 'info',
  CANCELLED: 'neutral',
  '0': 'neutral',
  DISABLED: 'neutral',
}

const ROLE_TONE_MAP = {
  ADMIN: 'primary',
  SCHOOL: 'info',
  COACH: 'success',
  STUDENT: 'neutral',
}

const SUBJECT_MAP = {
  '1': '科目一',
  SUBJECT1: '科目一',
  '2': '科目二',
  SUBJECT2: '科目二',
  '3': '科目三',
  SUBJECT3: '科目三',
  '4': '科目四',
  SUBJECT4: '科目四',
}

const STAGE_MAP = {
  '1': { label: '科目一', tone: 'neutral' },
  '2': { label: '科目二', tone: 'info' },
  '3': { label: '科目三', tone: 'info' },
  '4': { label: '科目四', tone: 'info' },
  '5': { label: '已结业', tone: 'success' },
}

const EXTRA_STATUS_LABELS = {
  '1': '正常',
  '0': '停用',
  ACTIVE: '正常',
  ENABLED: '正常',
  DISABLED: '已停用',
  INACTIVE: '停用',
  FAILED: '失败',
  ERROR: '异常',
  TIMEOUT: '超时',
}

const props = defineProps({
  value: { type: [String, Number, Boolean], default: undefined },
  kind: {
    type: String,
    default: 'status',
    validator: (v) => ['status', 'role', 'subject', 'pass', 'enabled', 'stage', 'custom'].includes(v),
  },
  label: { type: String, default: '' },
  tone: {
    type: String,
    default: undefined,
    validator: (v) =>
      v === undefined || ['neutral', 'primary', 'success', 'warning', 'danger', 'info'].includes(v),
  },
  class: { type: [String, Array, Object], default: '' },
})

function isTruthyFlag(val) {
  if (typeof val === 'string') {
    const normalized = val.trim().toLowerCase()
    if (!normalized || normalized === '0' || normalized === 'false' || normalized === 'no' || normalized === 'failed') {
      return false
    }
    return true
  }
  return Boolean(val)
}

const resolved = computed(() => {
  const raw = props.value
  const text = raw === null || raw === undefined ? '' : String(raw).trim()
  const upper = text.toUpperCase()

  if (props.kind === 'role') {
    return {
      label: formatRole(raw),
      tone: ROLE_TONE_MAP[upper] || 'neutral',
    }
  }

  if (props.kind === 'subject') {
    return {
      label: SUBJECT_MAP[upper] || formatSubject(raw),
      tone: SUBJECT_MAP[upper] ? 'info' : 'neutral',
    }
  }

  if (props.kind === 'pass') {
    const passed = isTruthyFlag(raw)
    return {
      label: passed ? '及格' : '不及格',
      tone: passed ? 'success' : 'danger',
    }
  }

  if (props.kind === 'stage') {
    const entry = STAGE_MAP[text]
    if (entry) return entry
    return {
      label: text || '—',
      tone: 'neutral',
    }
  }

  if (props.kind === 'enabled') {
    const enabled = isTruthyFlag(raw)
    return {
      label: enabled ? '启用' : '停用',
      tone: enabled ? 'success' : 'neutral',
    }
  }

  if (props.kind === 'custom') {
    return {
      label: text || '—',
      tone: 'neutral',
    }
  }

  // kind === 'status'
  let label = EXTRA_STATUS_LABELS[upper] || ''
  if (!label) {
    const mapped = upper ? formatStatus(upper) : formatStatus(raw)
    label = mapped !== upper ? mapped : formatStatus(raw)
  }

  return {
    label,
    tone: STATUS_TONE_MAP[upper] || 'neutral',
  }
})

const finalLabel = computed(() => (props.label ? props.label : resolved.value.label))
const finalTone = computed(() => (props.tone !== undefined ? props.tone : resolved.value.tone))
</script>

<template>
  <Badge
    variant="outline"
    data-slot="ws-status-badge"
    :data-tone="finalTone"
    :class="cn('font-medium', TONE_CLASSES[finalTone], props.class)"
  >
    {{ finalLabel }}
  </Badge>
</template>
