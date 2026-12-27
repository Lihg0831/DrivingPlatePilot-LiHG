<template>
  <section class="hero-bar" aria-labelledby="home-hero-title">
    <div class="hero-main-row">
      <div class="hero-lead">
        <h1 id="home-hero-title" class="hero-title">驾考直通车 · AI 学车顾问</h1>
        <button type="button" class="ai-pill-trigger" @click="emit('open-ai')">
          <span>全角色 AI 智能问答</span>
        </button>
      </div>

      <div class="hero-telemetry">
        <div v-if="isStudent" class="student-snapshot" aria-label="学习状态">
          <div class="stat-cell"><span>当前阶段</span><strong>{{ stageLabel }}</strong></div>
          <div class="stat-cell"><span>错题待巩固</span><strong>{{ wrongBookLabel }}</strong></div>
          <div class="stat-cell"><span>最近成绩</span><strong>{{ recordsLabel }}</strong></div>
          <div class="stat-cell"><span>报名状态</span><strong>{{ enrollmentStatusLabel }}</strong></div>
        </div>
        <div v-else-if="statsLoading" class="public-stats skeleton-stats" aria-label="公开平台统计加载中">
          <div v-for="label in ['驾校', '教练', '评价']" :key="label" class="stat-cell">
            <strong class="skeleton-bar" data-testid="stat-skeleton-bar" aria-hidden="true"></strong>
            <span>{{ label }}</span>
          </div>
        </div>
        <div v-else class="public-stats" aria-label="公开平台统计">
          <div class="stat-cell"><strong>{{ stats.schools ?? 0 }}</strong><span>家驾校</span></div>
          <div class="stat-cell"><strong>{{ stats.coaches ?? 0 }}</strong><span>位教练</span></div>
          <div class="stat-cell"><strong>{{ stats.reviews ?? 0 }}</strong><span>条评价</span></div>
        </div>
      </div>

      <div class="hero-actions">
        <button class="primary-action start-practice" data-testid="start-practice" type="button" @click="startPractice">
          <span>{{ practiceLabel }}</span>
          <ArrowRight class="btn-arrow" aria-hidden="true" />
        </button>
        <button class="secondary-action find-school" data-testid="find-school" type="button" @click="emit('find-school')">
          <span>找驾校</span>
        </button>
        <button type="button" class="text-action" data-testid="open-workspace" @click="emit('open-workspace', $event)">
          {{ workspaceActionLabel }}
        </button>
      </div>
    </div>

    <div
      v-if="isStudent && (studentWrongBookLoading || studentWrongBookError || studentRecordsLoading || studentRecordsError)"
      class="student-data-status"
      aria-live="polite"
    >
      <div v-if="studentWrongBookLoading" class="state-skeleton" data-testid="student-wrong-book-loading"><span></span><span></span></div>
      <div v-else-if="studentWrongBookError" class="state-error" data-testid="student-wrong-book-error">
        错题不可用：{{ studentWrongBookError }}
        <button type="button" class="retry-link" data-testid="retry-wrong-book" @click="retryWrongBook?.()">重试</button>
      </div>
      <div v-if="studentRecordsLoading" class="state-skeleton" data-testid="student-records-loading"><span></span><span></span></div>
      <div v-else-if="studentRecordsError" class="state-error" data-testid="student-records-error">
        成绩不可用：{{ studentRecordsError }}
        <button type="button" class="retry-link" data-testid="retry-records" @click="retryRecords?.()">重试</button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { ArrowRight } from 'lucide-vue-next'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
  stats: { type: Object, default: () => ({ schools: 0, coaches: 0, reviews: 0 }) },
  statsLoading: { type: Boolean, default: false },
  studentEnrollmentLoading: Boolean,
  studentEnrollmentError: { type: String, default: '' },
  studentWrongBookLoading: Boolean,
  studentWrongBookError: { type: String, default: '' },
  retryWrongBook: { type: Function, default: null },
  studentRecordsLoading: Boolean,
  studentRecordsError: { type: String, default: '' },
  retryRecords: { type: Function, default: null },
})
const emit = defineEmits(['start-practice', 'find-school', 'open-workspace', 'open-ai'])

const isStudent = computed(() => props.persona?.kind === 'STUDENT')
const wrongBookKnown = computed(() => !props.studentWrongBookLoading && !props.studentWrongBookError)
const practiceLabel = computed(() => {
  const wrongCount = Number(props.persona?.wrongCount || 0)
  return isStudent.value && wrongBookKnown.value && wrongCount > 0 ? `巩固 ${wrongCount} 道错题` : '开始科目一练习'
})

function startPractice() {
  const wrongCount = Number(props.persona?.wrongCount || 0)
  emit('start-practice', isStudent.value && wrongBookKnown.value && wrongCount > 0
    ? { subject: 1, mode: 'WRONG_BOOK', wrongCount }
    : { subject: 1, mode: 'PRACTICE' })
}

const wrongBookLabel = computed(() => {
  if (props.studentWrongBookLoading) return '加载中'
  if (props.studentWrongBookError) return '暂不可用'
  return props.persona?.wrongCount == null || Number(props.persona.wrongCount) === 0
    ? '暂无'
    : `${props.persona.wrongCount} 道`
})

const recordsLabel = computed(() => {
  if (props.studentRecordsLoading) return '加载中'
  if (props.studentRecordsError) return '暂不可用'
  return props.persona?.latestScore ?? '暂无'
})

const enrollmentStatusLabel = computed(() => {
  if (props.studentEnrollmentLoading) return '加载中'
  if (props.studentEnrollmentError) return '暂不可用'
  return props.persona?.enrollmentLabel || '尚未报名驾校'
})

const stageLabel = computed(() => {
  const stage = Number(props.persona?.learningStage || 1)
  if (stage === 5) {
    return props.persona?.reviewSubmitted ? '已结业（已评价）' : '已结业（可评价）'
  }
  return ({ 1: '科目一阶段', 2: '科目二阶段', 3: '科目三阶段', 4: '科目四阶段' })[stage] || '科目一阶段'
})

const workspaceActionLabel = computed(() => {
  if (isStudent.value) return '进入学习工作台'
  const kind = String(props.persona?.kind || 'GUEST').toUpperCase()
  return kind !== 'GUEST' ? '进入工作台' : '登录 / 注册'
})
</script>

<style scoped>
.hero-bar {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 16px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
}

.hero-main-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  min-inline-size: 0;
}

.hero-lead {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-inline-size: 0;
}

.hero-title {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: clamp(17px, 1.3vw, 20px);
  font-weight: 800;
  letter-spacing: -0.02em;
  line-height: 1.25;
}

.ai-pill-trigger {
  display: inline-flex;
  align-items: center;
  min-block-size: 26px;
  padding: 2px 10px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  transition: border-color 160ms ease, background-color 160ms ease;
}

.ai-pill-trigger:hover {
  border-color: var(--hp-primary, #2563eb);
  background: #dbeafe;
}

.hero-telemetry {
  display: flex;
  align-items: center;
  flex: 1 1 auto;
  justify-content: center;
  min-inline-size: 0;
}

.public-stats,
.student-snapshot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 18px;
  padding: 5px 14px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 10px;
  background: var(--hp-surface-soft, #f3f5f8);
}

.stat-cell {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  min-inline-size: 0;
}

.public-stats .stat-cell strong {
  color: var(--hp-ink, #0f172a);
  font-size: 15px;
  font-weight: 800;
  font-variant-numeric: tabular-nums;
}

.public-stats .stat-cell span,
.student-snapshot .stat-cell span {
  color: var(--hp-ink-muted, #526074);
  font-size: 12px;
  white-space: nowrap;
}

.student-snapshot .stat-cell strong {
  color: var(--hp-ink, #0f172a);
  font-size: 13px;
  font-weight: 700;
  overflow-wrap: anywhere;
}

.skeleton-bar {
  display: inline-block;
  inline-size: 28px;
  block-size: 14px;
  border-radius: 4px;
  background: #dbe3ee;
  vertical-align: middle;
}

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  flex: none;
}

button {
  cursor: pointer;
  font: inherit;
}

button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.primary-action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-block-size: 36px;
  padding: 0 14px;
  border: 1px solid var(--hp-ink, #0f172a);
  border-radius: 10px;
  background: var(--hp-ink, #0f172a);
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color 160ms ease, border-color 160ms ease;
}

.primary-action:hover {
  border-color: #1e293b;
  background: #1e293b;
}

.btn-arrow {
  inline-size: 14px;
  block-size: 14px;
  flex: none;
}

.secondary-action {
  min-block-size: 36px;
  padding: 0 13px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 10px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.secondary-action:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.text-action {
  min-block-size: 36px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color 160ms ease, color 160ms ease;
}

.text-action:hover {
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
}

.student-data-status {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-block-start: 8px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.state-skeleton {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: 8px;
  background: var(--hp-surface-soft, #f3f5f8);
}

.state-skeleton span {
  display: block;
  inline-size: 64px;
  block-size: 10px;
  border-radius: 4px;
  background: #dbe3ee;
}

.state-skeleton span:last-child {
  inline-size: 36px;
}

.state-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 5px 10px;
  border: 1px solid var(--hp-danger-line, #fecaca);
  border-radius: 8px;
  background: var(--hp-danger-tint, #fef2f2);
  color: var(--hp-danger, #b91c1c);
  font-size: 12px;
  font-weight: 600;
}

.retry-link {
  padding: 0 4px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  text-decoration: underline;
}

@media (prefers-reduced-motion: no-preference) {
  .skeleton-bar,
  .state-skeleton span {
    animation: hp-hero-pulse 1.5s ease-in-out infinite;
  }
}

@keyframes hp-hero-pulse {
  0%, 100% { opacity: 0.55; }
  50% { opacity: 1; }
}

@media (max-width: 1120px) {
  .hero-telemetry {
    order: 3;
    flex-basis: 100%;
    justify-content: flex-start;
  }
}

@media (max-width: 640px) {
  .hero-bar {
    padding: 12px 14px;
    border-radius: 14px;
  }

  .hero-actions {
    width: 100%;
  }

  .primary-action,
  .secondary-action {
    flex: 1 1 auto;
    justify-content: center;
  }
}
</style>
