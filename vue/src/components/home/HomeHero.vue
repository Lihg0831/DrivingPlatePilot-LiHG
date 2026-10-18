<template>
  <section class="hero-section" aria-labelledby="home-hero-title">
    <div class="hero-copy">
      <p class="eyebrow">驾培服务平台 · 从第一道题开始</p>
      <h1 id="home-hero-title">学车有路径</h1>
      <h1 id="home-hero-title">练习有反馈</h1>
      <p class="hero-description">
        {{ isStudent ? '把今天的学习任务集中在这里，按阶段稳步通过每一科。' : '先练习、再了解流程，也可以从公开驾校榜单开始选择。' }}
      </p>

      <div class="hero-actions">
        <button class="primary-action start-practice" data-testid="start-practice" type="button" @click="startPractice">
          {{ practiceLabel }}
        </button>
        <button class="secondary-action find-school" data-testid="find-school" type="button" @click="emit('find-school')">
          找驾校
        </button>
      </div>

      <div class="hero-support-actions">
        <button type="button" class="text-action" data-testid="open-workspace" @click="emit('open-workspace')">
          {{ isStudent ? '进入学习工作台' : '登录 / 注册' }}
        </button>
        <button type="button" class="text-action" @click="emit('open-ai')">咨询 AI 学车助手</button>
      </div>

      <div v-if="isStudent" class="student-snapshot" aria-label="学习状态">
        <div><span>当前阶段</span><strong>{{ stageLabel }}</strong></div>
        <div><span>错题待巩固</span><strong>{{ wrongBookLabel }}</strong></div>
        <div><span>最近成绩</span><strong>{{ recordsLabel }}</strong></div>
        <div><span>报名状态</span><strong>{{ enrollmentStatusLabel }}</strong></div>
      </div>
      <div v-if="isStudent" class="student-data-status" aria-live="polite">
        <div v-if="studentWrongBookLoading" class="state-skeleton" data-testid="student-wrong-book-loading"><span></span><span></span></div>
        <div v-else-if="studentWrongBookError" class="state-error" data-testid="student-wrong-book-error">错题不可用：{{ studentWrongBookError }}<button type="button" class="text-action" data-testid="retry-wrong-book" @click="retryWrongBook?.()">重试</button></div>
        <div v-if="studentRecordsLoading" class="state-skeleton" data-testid="student-records-loading"><span></span><span></span></div>
        <div v-else-if="studentRecordsError" class="state-error" data-testid="student-records-error">成绩不可用：{{ studentRecordsError }}<button type="button" class="text-action" data-testid="retry-records" @click="retryRecords?.()">重试</button></div>
      </div>
      <div v-else-if="statsLoading" class="public-stats skeleton-stats" aria-label="公开平台统计加载中">
        <div v-for="label in ['驾校', '教练', '评价']" :key="label"><strong class="skeleton-bar" data-testid="stat-skeleton-bar" aria-hidden="true"></strong><span>{{ label }}</span></div>
      </div>
      <div v-else class="public-stats" aria-label="公开平台统计">
        <div><strong>{{ stats.schools ?? 0 }}</strong><span>家驾校</span></div>
        <div><strong>{{ stats.coaches ?? 0 }}</strong><span>位教练</span></div>
        <div><strong>{{ stats.reviews ?? 0 }}</strong><span>条评价</span></div>
      </div>
    </div>

    <div class="hero-media">
      <img
        v-if="!imageError"
        :src="heroImage"
        loading="eager"
        alt="学员在教练陪同下进行车内驾驶练习"
        @error="imageError = true"
      />
      <div v-else class="hero-fallback" role="img" aria-label="车内驾驶练习图片暂时无法加载">
        <span>安全陪练，从第一步开始</span>
        <small>车内驾驶练习场景</small>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import heroImage from '@/assets/imgs/home-hero.jpg'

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
const imageError = ref(false)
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
  return ({ 1: '科目一阶段', 2: '科目二阶段', 3: '科目三阶段', 4: '科目四阶段', 5: '已结业（可评价）' })[stage] || '科目一阶段'
})
</script>

<style scoped>
.hero-section { display: grid; grid-template-columns: minmax(0, 1.05fr) minmax(320px, .95fr); gap: clamp(28px, 6vw, 88px); align-items: center; min-height: 520px; padding: 56px 0 64px; }
.hero-copy { min-width: 0; }
.eyebrow { margin: 0 0 14px; color: var(--ydt-blue); font-size: 13px; font-weight: 700; letter-spacing: .04em; }
h1 { max-width: 650px; margin: 0; color: var(--ydt-navy); font-size: clamp(38px, 5vw, 68px); line-height: 1.1; letter-spacing: 0; }
.hero-description { max-width: 560px; margin: 22px 0 0; color: var(--ydt-text-secondary); font-size: 17px; line-height: 1.75; }
.hero-actions, .hero-support-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.hero-actions { margin-top: 30px; }
button { min-height: 42px; border: 0; border-radius: 6px; cursor: pointer; font: inherit; font-weight: 700; }
button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 3px; }
.primary-action { padding: 0 22px; background: var(--ydt-navy); color: #fff; }
.secondary-action { padding: 0 22px; border: 1px solid var(--ydt-blue); background: #fff; color: var(--ydt-blue); }
.hero-support-actions { margin-top: 14px; gap: 18px; }
.text-action { min-height: 30px; padding: 0; background: transparent; color: var(--ydt-blue); font-size: 13px; }
.student-snapshot, .public-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-top: 42px; }
.public-stats { grid-template-columns: repeat(3, minmax(0, 1fr)); max-width: 450px; }
.student-snapshot div, .public-stats div { min-width: 0; padding: 12px 14px; border-left: 2px solid var(--ydt-border); }
.student-snapshot span, .public-stats span { display: block; color: var(--ydt-muted); font-size: 12px; }
.student-snapshot strong, .public-stats strong { display: block; margin-top: 4px; overflow-wrap: anywhere; color: var(--ydt-ink); font-size: 16px; }
.skeleton-bar, .state-skeleton span { display: block; border-radius: 4px; background: var(--ydt-surface-muted); animation: ydt-skeleton-pulse 1.4s ease-in-out infinite; }
.skeleton-bar { width: 68px; height: 16px; }
.student-data-status { display: grid; gap: 8px; margin-top: 14px; max-width: 450px; }
.state-skeleton { display: grid; gap: 8px; padding: 10px 14px; border-left: 2px solid var(--ydt-border); }
.state-skeleton span { width: 100%; height: 12px; }
.state-skeleton span:last-child { width: 68%; }
.state-error { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; color: var(--ydt-danger); font-size: 12px; }
.hero-media { min-width: 0; overflow: hidden; aspect-ratio: 4 / 3; border-radius: 8px; background: var(--ydt-navy); box-shadow: 0 18px 44px rgba(21, 43, 66, .16); }
.hero-media img { display: block; width: 100%; height: 100%; object-fit: cover; }
.hero-fallback { display: grid; place-content: center; height: 100%; padding: 32px; background: var(--ydt-navy); color: #fff; text-align: center; }
.hero-fallback span { font-size: 22px; font-weight: 700; }
.hero-fallback small { margin-top: 8px; color: #c8d7e5; }
@media (max-width: 760px) { .hero-section { grid-template-columns: 1fr; min-height: auto; padding: 34px 0 44px; } .hero-media { order: -1; width: min(100%, 520px); } h1 { font-size: 42px; } .student-snapshot { grid-template-columns: repeat(2, minmax(0, 1fr)); margin-top: 30px; } }
@keyframes ydt-skeleton-pulse { 0%, 100% { opacity: .55; } 50% { opacity: 1; } }
@media (prefers-reduced-motion: reduce) { .hero-media { box-shadow: none; } .skeleton-bar, .state-skeleton span { animation: none; } }
</style>
