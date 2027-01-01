<template>
  <section ref="sectionRef" id="exam" class="home-section" aria-labelledby="exam-title">
    <div ref="examContentRef" data-testid="exam-content" class="exam-shell" :inert="undefined">
      <div class="exam-header-row">
        <div class="section-heading">
          <p class="eyebrow">
            <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
              <rect x="5" y="4" width="14" height="17" rx="2" />
              <path d="M9 4V2h6v2M9 11h6M9 15h4" />
            </svg>
            <span>全真理论考场</span>
          </p>
          <h2 id="exam-title">模拟考试</h2>
          <p>练习用于即时反馈，实战模拟保留完整考试节奏。</p>
        </div>
        <span class="exam-mode-pill" aria-hidden="true">{{ guest ? '免登录即刻试刷' : '学员自动记错题' }}</span>
      </div>

      <p v-if="guest" class="guest-note">公开练习模式：成绩仅在本次浏览中展示，登录学员后可保存错题和记录。</p>

      <div class="exam-grid">
        <article
          v-for="exam in exams"
          :key="exam.subject"
          :class="['exam-entry', `exam-entry--s${exam.subject}`]"
        >
          <header class="exam-entry-head">
            <span class="subject-label">{{ exam.label }}</span>
            <div class="exam-meta">
              <span class="meta-chip">{{ exam.questions }} 题</span>
              <span class="meta-chip">45 分钟</span>
            </div>
          </header>

          <div class="exam-entry-body">
            <h3>{{ exam.title }}</h3>
            <p>{{ exam.description }}</p>
          </div>

          <footer class="exam-actions">
            <button
              type="button"
              class="primary-action"
              :data-testid="`open-practice-${exam.subject}`"
              @click="openPractice(exam.subject)"
            >开始{{ exam.title }}练习</button>
            <button
              type="button"
              class="secondary-action"
              :data-testid="`open-simulation-${exam.subject}`"
              @click="openSimulation(exam.subject)"
            >{{ exam.title }}实战模拟</button>
          </footer>
        </article>
      </div>

      <aside class="lighting-prewarm-card" aria-label="科目三模拟灯光预热">
        <div class="lighting-prewarm-copy">
          <span class="lighting-prewarm-badge">实操预热 · 162 号令</span>
          <div class="lighting-prewarm-text">
            <h3>科三语音考官模拟灯光盲测</h3>
            <p>免费支持 5 题全真随机盲测与 12 题专项强化，语音播报 / 静音文字双模式，5 秒限时判分。</p>
          </div>
        </div>
        <button
          type="button"
          class="lighting-prewarm-action"
          data-testid="open-home-lighting-sim"
          @click="openLightingSimulator"
        >🔊 开始模拟灯光盲测</button>
      </aside>

      <div data-testid="exam-hub-plus-entries" class="plus-entries-grid">
        <button
          type="button"
          data-testid="exam-hub-study-plus"
          class="plus-entry-card"
          @click="openStudyPlusEntry"
        >
          <span class="plus-entry-badge">R1 · 多车型/地区</span>
          <strong>多车型与专项刷题</strong>
          <small>支持 C1/C2/A/B/D/E/F、地方题与标志手势专项</small>
        </button>

        <button
          type="button"
          data-testid="exam-hub-audio-entry"
          class="plus-entry-card"
          @click="openAudioEntry"
        >
          <span class="plus-entry-badge">R2 · 通勤听题</span>
          <strong>通勤语音听题</strong>
          <small>读题+口诀连播，静音自动切换随行文字</small>
        </button>

        <button
          type="button"
          data-testid="exam-hub-subject2-sim"
          class="plus-entry-card"
          @click="openSubject2Simulator"
        >
          <span class="plus-entry-badge">R3 · 纯 SVG 模拟</span>
          <strong>科二点位模拟</strong>
          <small>倒库/侧方/直角/S弯 2D 点位操控与压线判定</small>
        </button>
      </div>
    </div>

    <Subject3LightingSimulatorDialog ref="lightingSimRef" v-model:open="lightingSimOpen" />

    <Teleport v-if="audioDialogOpen && canTeleport" to="body">
      <div class="focused-exam" role="dialog" aria-modal="true" aria-label="通勤语音听题">
        <div class="focused-exam-backdrop" aria-hidden="true" @click="audioDialogOpen = false" />
        <div class="focused-exam-panel focused-exam-panel--setup" @click.stop>
          <header class="focused-exam-header">
            <div>
              <p class="eyebrow">R2 · Web Speech 语音听题</p>
              <h2>通勤语音听题 · 口诀连播</h2>
            </div>
            <button
              type="button"
              class="close-button"
              data-testid="close-home-audio-dialog"
              aria-label="关闭通勤语音听题"
              @click="audioDialogOpen = false"
            >×</button>
          </header>
          <div v-if="audioLoading" class="py-8 text-center text-xs text-slate-500">正在加载听题题库…</div>
          <CommuterAudioPlayer
            v-else
            :questions="audioQuestions"
            v-model:current-index="audioIndex"
          />
        </div>
      </div>
    </Teleport>

    <Teleport v-if="focusedExam && canTeleport" to="body">
      <div ref="dialogRef" tabindex="-1" class="focused-exam" role="dialog" aria-modal="true" :aria-labelledby="dialogTitleId" :aria-label="dialogTitle" @keydown="handleDialogKeydown">
        <div data-testid="focused-exam-backdrop" class="focused-exam-backdrop" aria-hidden="true" @click="closeExam"></div>
        <div :class="['focused-exam-panel', `focused-exam-panel--${panelPhase.toLowerCase()}`]" @click.stop>
          <header class="focused-exam-header">
            <div>
              <p class="eyebrow">专注答题模式</p>
              <h2 :id="dialogTitleId">{{ dialogTitle }}</h2>
            </div>
            <button type="button" class="close-button" data-testid="close-focused-exam" :aria-label="`关闭${dialogTitle}`" @click="closeExam">×</button>
          </header>
          <MockExamPanel
            :key="panelKey"
            ref="panelRef"
            :guest="guest"
            :identity-key="identityKey"
            :subject="focusedExam.subject"
            :focus-mode="true"
            :start-config="focusedExam.startConfig"
            @start="handlePanelStart"
            @phase-change="handlePanelPhaseChange"
            @mode-change="handlePanelModeChange"
            @close="closeExam"
          />
        </div>
      </div>
    </Teleport>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { fetchStudyQuestions } from '@/api/studyPlus'
import MockExamPanel from '@/components/MockExamPanel.vue'
import CommuterAudioPlayer from '@/components/exam/CommuterAudioPlayer.vue'
import Subject3LightingSimulatorDialog from '@/components/exam/Subject3LightingSimulatorDialog.vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
  identityKey: { type: [String, Number], default: '' },
})
const emit = defineEmits(['open-practice', 'start-practice', 'open-simulation', 'start-simulation'])
const exams = [
  { subject: 1, label: '理论 · 01', title: '科目一', questions: 100, description: '道路交通安全法律、法规和相关知识' },
  { subject: 4, label: '理论 · 04', title: '科目四', questions: 50, description: '安全文明驾驶常识与应急处置' },
]
const focusedExam = ref(null)
const lightingSimOpen = ref(false)
const lightingSimRef = ref(null)
const audioDialogOpen = ref(false)
const audioLoading = ref(false)
const audioQuestions = ref([])
const audioIndex = ref(0)
let router = null
try {
  router = useRouter()
} catch {
  router = null
}
const sectionRef = ref(null)
const examContentRef = ref(null)
const dialogRef = ref(null)
const panelRef = ref(null)
const panelKey = ref(0)
const panelPhase = ref('SETUP')
const activePanelMode = ref(null)
let openerElement = null
let inertTarget = null
let originalInert = null
let originalBodyOverflow = ''
let bodyOverflowLocked = false
let panelStarted = false
let operationSequence = 0
let operationQueue = Promise.resolve()
let operationQueueBusy = false
let pendingAbandon = null
let abandonDecision = null
let disposed = false
const canTeleport = typeof document !== 'undefined' && !!document.body
const guest = computed(() => props.persona?.kind !== 'STUDENT')
const subjectName = computed(() => exams.find((exam) => exam.subject === focusedExam.value?.subject)?.title || '科目一')
const dialogTitle = computed(() => {
  const effectiveMode = activePanelMode.value || focusedExam.value?.mode
  if (effectiveMode === 'SMART_DRILL') return `${subjectName.value} AI 靶向巩固`
  if (effectiveMode === 'SIMULATION') return `${subjectName.value}实战模拟`
  return `${subjectName.value}练习`
})
const dialogTitleId = 'focused-exam-title'

function normalizeMode(mode) {
  return mode === 'SEQUENTIAL' || mode === 'SIMULATION' || mode === 'SMART_DRILL' ? mode : 'RANDOM'
}
function buildStartConfig(subject, options = {}) {
  const wrongBook = options.wrongBook === true || options.mode === 'WRONG_BOOK'
  const rawMode = normalizeMode(options.mode)
  const mode = wrongBook && rawMode === 'SIMULATION' ? 'RANDOM' : rawMode
  const defaultWrongCount = wrongBook && Number(options.wrongCount) > 0
    ? Math.min(Math.max(1, Number(options.wrongCount)), 100)
    : null
  const config = {
    subject,
    mode,
    questionCount: options.questionCount ?? defaultWrongCount ?? (mode === 'SIMULATION' ? (subject === 1 ? 100 : 50) : 10),
    startQuestionNo: options.startQuestionNo ?? 1,
  }
  if (wrongBook) {
    config.boundaryMode = 'WRONG_BOOK'
    config.wrongBook = true
    if (options.wrongCount != null) config.wrongCount = options.wrongCount
  }
  return config
}

function isPromiseLike(value) {
  return value != null && typeof value.then === 'function'
}

function enqueueOperation(operation) {
  const token = ++operationSequence
  let run
  if (operationQueueBusy) {
    run = operationQueue.then(() => operation(token))
  } else {
    operationQueueBusy = true
    try {
      run = operation(token)
    } catch (error) {
      run = Promise.reject(error)
    }
  }
  if (!isPromiseLike(run)) {
    operationQueue = Promise.resolve()
    operationQueueBusy = false
    return Promise.resolve(run)
  }
  const settled = Promise.resolve(run).catch((error) => {
    console.error('考试入口操作失败', error)
    return false
  })
  operationQueue = settled
  settled.then(() => {
    if (operationQueue === settled) operationQueueBusy = false
  })
  return settled
}

function isCurrentOperation(token) {
  return !disposed && token === operationSequence
}

function replaceFocusedExam(nextExam, token) {
  if (!isCurrentOperation(token)) return false
  const apply = (abandoned) => {
    if (abandoned === false || !isCurrentOperation(token)) return false
    panelStarted = false
    panelPhase.value = 'SETUP'
    activePanelMode.value = null
    panelKey.value += 1
    focusedExam.value = nextExam
    return true
  }
  if (!focusedExam.value) return apply(true)
  const abandoned = requestPanelAbandon(token)
  return isPromiseLike(abandoned) ? abandoned.then(apply) : apply(abandoned)
}

function closeLightingSimulatorSilently() {
  if (!lightingSimOpen.value) return
  lightingSimRef.value?.stopAndCleanup?.({ restoreFocus: false })
  lightingSimOpen.value = false
}

function openLightingSimulator() {
  if (focusedExam.value) return
  lightingSimOpen.value = true
}

function navigateSafely(path) {
  if (router?.push) {
    void router.push(path)
  } else if (typeof window !== 'undefined') {
    window.location.assign(path)
  }
}

function openStudyPlusEntry() {
  if (!guest.value) {
    navigateSafely('/app/mock-exam?tab=recite')
    return
  }
  void openPractice(1, { mode: 'SEQUENTIAL' })
}

async function openAudioEntry() {
  if (!guest.value) {
    navigateSafely('/app/mock-exam?tab=audio')
    return
  }
  audioDialogOpen.value = true
  if (audioQuestions.value.length > 0 || typeof fetchStudyQuestions !== 'function') return
  audioLoading.value = true
  try {
    const res = await fetchStudyQuestions({ subject: 1, mode: 'AUDIO', limit: 20 })
    const items = Array.isArray(res?.items) ? res.items : []
    audioQuestions.value = items.length ? items : [
      {
        id: 1,
        title: '机动车在道路上发生故障，难以移动的，首先应当持续开启什么灯？',
        optionA: '危险报警闪光灯',
        optionB: '远光灯',
        optionC: '示廓灯',
        optionD: '转向灯',
        answer: 'A',
        mnemonicHint: '车坏难移动，双闪先开启，车后设警告',
      },
    ]
  } catch {
    audioQuestions.value = [
      {
        id: 1,
        title: '机动车在道路上发生故障，难以移动的，首先应当持续开启什么灯？',
        optionA: '危险报警闪光灯',
        optionB: '远光灯',
        optionC: '示廓灯',
        optionD: '转向灯',
        answer: 'A',
        mnemonicHint: '车坏难移动，双闪先开启，车后设警告',
      },
    ]
  } finally {
    audioLoading.value = false
  }
}

function openSubject2Simulator() {
  navigateSafely(guest.value ? '/subject2-sim' : '/app/subject2-sim')
}

function openPractice(subject, options = {}) {
  closeLightingSimulatorSilently()
  return enqueueOperation((token) => {
    if (focusedExam.value == null && typeof document !== 'undefined') openerElement = document.activeElement
    const wrongBook = options.wrongBook === true || options.mode === 'WRONG_BOOK'
    const boundaryMode = options.boundaryMode || (wrongBook ? 'WRONG_BOOK' : options.mode || 'PRACTICE')
    const payload = { subject, guest: guest.value, mode: boundaryMode, ...(options.wrongCount == null ? {} : { wrongCount: options.wrongCount }) }
    if (wrongBook) Object.assign(payload, { boundaryMode: 'WRONG_BOOK', wrongBook: true })
    const finish = (replaced) => {
      if (!replaced || !isCurrentOperation(token)) return false
      emit('open-practice', payload)
      return true
    }
    const replaced = replaceFocusedExam({ subject, mode: 'PRACTICE', boundaryPayload: payload, startConfig: buildStartConfig(subject, options) }, token)
    return isPromiseLike(replaced) ? replaced.then(finish) : finish(replaced)
  })
}
function openSimulation(subject) {
  closeLightingSimulatorSilently()
  return enqueueOperation((token) => {
    if (focusedExam.value == null && typeof document !== 'undefined') openerElement = document.activeElement
    const payload = { subject, guest: guest.value, mode: 'SIMULATION' }
    const finish = (replaced) => {
      if (!replaced || !isCurrentOperation(token)) return false
      emit('open-simulation', payload)
      return true
    }
    const replaced = replaceFocusedExam({ subject, mode: 'SIMULATION', boundaryPayload: payload, startConfig: buildStartConfig(subject, payload) }, token)
    return isPromiseLike(replaced) ? replaced.then(finish) : finish(replaced)
  })
}
function closeExam() {
  return enqueueOperation((token) => {
    if (!focusedExam.value) return true
    const finish = (abandoned) => {
      if (abandoned === false || !isCurrentOperation(token)) return false
      focusedExam.value = null
      panelPhase.value = 'SETUP'
      activePanelMode.value = null
      const opener = openerElement
      openerElement = null
      panelStarted = false
      if (opener?.focus) nextTick(() => opener.focus())
      return true
    }
    const abandoned = requestPanelAbandon(token)
    return isPromiseLike(abandoned) ? abandoned.then(finish) : finish(abandoned)
  })
}
function requestPanelAbandon(token) {
  const target = focusedExam.value
  if (!target) return true
  if (abandonDecision?.target === target) {
    const result = abandonDecision.result
    abandonDecision = null
    return result
  }
  if (pendingAbandon?.target === target) return pendingAbandon.promise
  let result
  if (typeof panelRef.value?.requestAbandon === 'function') result = panelRef.value.requestAbandon()
  else {
    panelRef.value?.abandon?.()
    result = true
  }
  if (!isPromiseLike(result)) {
    if (isCurrentOperation(token)) abandonDecision = null
    else if (!disposed) abandonDecision = { target, result }
    return result
  }
  const promise = Promise.resolve(result)
  pendingAbandon = { target, promise }
  return promise.then((value) => {
    if (pendingAbandon?.promise === promise) pendingAbandon = null
    if (isCurrentOperation(token)) abandonDecision = null
    else if (!disposed) abandonDecision = { target, result: value }
    return value
  }, (error) => {
    if (pendingAbandon?.promise === promise) pendingAbandon = null
    throw error
  })
}
function handlePanelPhaseChange(phase) {
  panelPhase.value = phase === 'ACTIVE' || phase === 'RESULT' ? phase : 'SETUP'
  if (panelPhase.value === 'SETUP') {
    activePanelMode.value = null
  }
}
function handlePanelModeChange(mode) {
  if (focusedExam.value && mode) {
    activePanelMode.value = mode
  }
}
function handlePanelStart(actualPayload = {}) {
  if (!focusedExam.value) return
  if (actualPayload.mode) {
    activePanelMode.value = actualPayload.mode
  }
  if (panelStarted) return
  const boundaryPayload = focusedExam.value.boundaryPayload
  const payload = { ...boundaryPayload, ...actualPayload }
  if (boundaryPayload.mode && boundaryPayload.mode !== actualPayload.mode) payload.boundaryMode = boundaryPayload.mode
  if (actualPayload.mode) payload.mode = actualPayload.mode
  if (focusedExam.value.mode === 'SIMULATION') {
    panelStarted = true
    emit('start-simulation', payload)
  } else if (focusedExam.value.mode === 'PRACTICE') {
    panelStarted = true
    emit('start-practice', payload)
  }
  nextTick(() => {
    const dialog = dialogRef.value
    if (dialog && typeof document !== 'undefined' && !dialog.contains(document.activeElement)) {
      dialog.focus?.()
    }
  })
}
defineExpose({ openPractice, openLightingSimulator, closeExam })

function handleDocumentKeydown(event) {
  if (!focusedExam.value || event.key !== 'Escape') return
  const dialog = dialogRef.value
  if (!dialog) return
  // If focus is inside the dialog, handleDialogKeydown already handles Escape
  if (dialog.contains(event.target)) return
  if (event.target?.closest?.('[role="alertdialog"], .el-message-box')) return
  if (typeof document !== 'undefined' && document.querySelector('[role="alertdialog"], .el-message-box__wrapper[style*="display: block"], .el-overlay-message-box')) {
    return
  }
  event.stopPropagation()
  event.preventDefault()
  closeExam()
}

watch(focusedExam, (exam) => {
  if (typeof window === 'undefined') return
  if (exam) {
    isolateBackground()
    document.addEventListener('keydown', handleDocumentKeydown)
    nextTick(() => {
      if (focusedExam.value === exam) dialogRef.value?.querySelector('button')?.focus?.()
    })
  } else {
    document.removeEventListener('keydown', handleDocumentKeydown)
    restoreBackground()
  }
})
function handleDialogKeydown(event) {
  const dialog = dialogRef.value
  if (!dialog?.contains(event.target)) return
  if (event.target?.closest?.('[role="alertdialog"]')) return
  if (event.key === 'Escape') {
    event.stopPropagation()
    event.preventDefault()
    closeExam()
    return
  }
  if (event.key !== 'Tab') return
  const focusables = Array.from(dialog.querySelectorAll(
    'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
  )).filter((element) => isFocusableForTrap(element) && !element.closest?.('[role="alertdialog"]'))
  if (!focusables.length) return
  const first = focusables[0]
  const last = focusables[focusables.length - 1]
  const active = document.activeElement
  if (event.shiftKey && active === first) {
    event.preventDefault()
    last.focus?.()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus?.()
  }
}

function isFocusableForTrap(element) {
  if (!element?.isConnected || element.hidden || element.closest?.('[hidden], [aria-hidden="true"]')
    || element.getAttribute?.('aria-disabled') === 'true' || element.hasAttribute?.('disabled')
    || element.closest?.('fieldset[disabled]') || element.closest?.('[inert], [aria-hidden="true"]')) return false
  return true
}

function isolateBackground() {
  if (inertTarget || typeof document === 'undefined') return
  inertTarget = sectionRef.value?.closest?.('.home-page') || examContentRef.value || null
  if (!inertTarget) return
  originalInert = inertTarget.hasAttribute?.('inert')
    ? { present: true, value: inertTarget.getAttribute('inert') }
    : { present: false, value: null }
  originalBodyOverflow = document.body.style.overflow
  document.body.style.overflow = 'hidden'
  bodyOverflowLocked = true
  if ('inert' in inertTarget) {
    try {
      inertTarget.inert = true
    } catch {
      inertTarget.setAttribute?.('inert', '')
    }
  } else inertTarget.setAttribute?.('inert', '')
}

function restoreBackground() {
  if (inertTarget) {
    if (originalInert?.present) inertTarget.setAttribute?.('inert', originalInert.value ?? '')
    else inertTarget.removeAttribute?.('inert')
  }
  if (bodyOverflowLocked && typeof document !== 'undefined') document.body.style.overflow = originalBodyOverflow
  inertTarget = null
  originalInert = null
  originalBodyOverflow = ''
  bodyOverflowLocked = false
}

onBeforeUnmount(() => {
  disposed = true
  lightingSimOpen.value = false
  operationSequence += 1
  pendingAbandon = null
  abandonDecision = null
  if (typeof document !== 'undefined') {
    document.removeEventListener('keydown', handleDocumentKeydown)
  }
  panelRef.value?.abandon?.()
  restoreBackground()
  openerElement = null
})
</script>

<style scoped>
.home-section {
  position: relative;
  flex: 1;
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  padding: clamp(22px, 2.8vw, 30px);
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  container-type: inline-size;
  scroll-margin-top: 76px;
}

.exam-shell {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-inline-size: 0;
}

.exam-header-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px 16px;
}

.section-heading {
  max-inline-size: 520px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 8px;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.eyebrow-icon {
  inline-size: 15px;
  block-size: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

h2 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 24px;
  font-weight: 800;
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.section-heading p:last-child {
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13.5px;
  line-height: 1.65;
}

.exam-mode-pill {
  padding: 4px 12px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.guest-note {
  margin: 16px 0 0;
  padding: 10px 14px;
  border: 1px solid var(--hp-warning-line, #fde68a);
  border-inline-start: 3px solid var(--hp-warning-star, #d97706);
  border-radius: 10px;
  background: var(--hp-warning-tint, #fffbeb);
  color: var(--hp-warning, #b45309);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.6;
}

.exam-grid {
  display: grid;
  flex: 1;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  grid-template-rows: auto 1fr auto;
  gap: 16px;
  margin-block-start: 20px;
}

.exam-entry {
  position: relative;
  grid-row: span 3;
  display: grid;
  grid-template-rows: auto 1fr auto;
  grid-template-rows: subgrid;
  row-gap: 14px;
  min-inline-size: 0;
  padding: 20px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 16px;
  background: #f8fafc;
  overflow: clip;
  transition: transform 180ms var(--hp-ease, ease), border-color 180ms var(--hp-ease, ease), box-shadow 180ms var(--hp-ease, ease), background-color 180ms var(--hp-ease, ease);
}

.exam-entry:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-sm, 0 4px 16px rgba(15, 23, 42, 0.05));
  transform: translateY(-2px);
}

.exam-entry-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.subject-label {
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--hp-surface, #ffffff);
  border: 1px solid var(--hp-border, #e5e7eb);
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.exam-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.meta-chip {
  padding: 3px 8px;
  border-radius: 6px;
  background: #edf1f7;
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.exam-entry-body h3 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 22px;
  font-weight: 800;
}

.exam-entry-body p {
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13px;
  line-height: 1.65;
}

.exam-actions {
  display: grid;
  gap: 8px;
  padding-block-start: 14px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

button {
  min-block-size: 40px;
  padding: 0 16px;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  transition: background-color 160ms var(--hp-ease, ease), border-color 160ms var(--hp-ease, ease), color 160ms var(--hp-ease, ease);
}

button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.primary-action {
  border: 1px solid var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.primary-action:hover:not(:disabled) {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
}

.secondary-action {
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
}

.secondary-action:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.lighting-prewarm-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px 20px;
  margin-block-start: 16px;
  padding: 16px 20px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 14px;
  background: linear-gradient(135deg, var(--hp-primary-tint, #eff6ff) 0%, var(--hp-surface, #ffffff) 72%);
}

.lighting-prewarm-copy {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  min-inline-size: 0;
  flex: 1 1 320px;
}

.lighting-prewarm-badge {
  padding: 4px 10px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
}

.lighting-prewarm-text {
  min-inline-size: 0;
  flex: 1 1 220px;
}

.lighting-prewarm-text h3 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 15px;
  font-weight: 700;
  line-height: 1.35;
}

.lighting-prewarm-text p {
  margin: 3px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12.5px;
  line-height: 1.55;
}

.lighting-prewarm-action {
  border: 1px solid var(--hp-primary, #2563eb);
  background: var(--hp-surface, #ffffff);
  color: var(--hp-primary, #2563eb);
  min-block-size: 40px;
  padding: 0 16px;
  white-space: nowrap;
}

.lighting-prewarm-action:hover:not(:disabled) {
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.plus-entries-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-block-start: 14px;
}

.plus-entry-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  min-inline-size: 0;
  min-block-size: auto;
  padding: 12px 14px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 12px;
  background: var(--hp-surface-soft, #f8fafc);
  text-align: left;
}

.plus-entry-card:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
}

.plus-entry-badge {
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 10.5px;
  font-weight: 700;
}

.plus-entry-card strong {
  color: var(--hp-ink, #0f172a);
  font-size: 13.5px;
  font-weight: 700;
}

.plus-entry-card small {
  color: var(--hp-ink-muted, #64748b);
  font-size: 11.5px;
  line-height: 1.45;
  font-weight: 400;
}

.focused-exam {
  position: fixed;
  z-index: 1000;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 16px;
}

.focused-exam-backdrop {
  position: absolute;
  inset: 0;
  background: rgba(15, 23, 42, 0.48);
  backdrop-filter: blur(4px);
}

.focused-exam-panel {
  --exam-surface: #ffffff;
  --exam-surface-soft: #f8fafc;
  --exam-surface-muted: #f3f5f8;
  --exam-border: #e5e7eb;
  --exam-border-strong: #cbd5e1;
  --exam-ink: #0f172a;
  --exam-ink-secondary: #334155;
  --exam-ink-muted: #64748b;
  --exam-primary: #2563eb;
  --exam-primary-hover: #1d4ed8;
  --exam-primary-soft: #eff6ff;
  --exam-primary-border: #bfdbfe;
  --exam-primary-fg: #ffffff;
  --exam-success: #047857;
  --exam-success-soft: #ecfdf5;
  --exam-success-border: #a7f3d0;
  --exam-warning: #b45309;
  --exam-warning-soft: #fffbeb;
  --exam-warning-border: #fde68a;
  --exam-danger: #dc2626;
  --exam-danger-soft: #fef2f2;
  --exam-danger-border: #fecaca;
  --hp-ink: #0f172a;
  --hp-ink-secondary: #334155;
  --hp-ink-muted: #64748b;
  --hp-surface: #ffffff;
  --hp-surface-soft: #f8fafc;
  --hp-border: #e5e7eb;

  position: relative;
  inline-size: min(96vw, 1020px);
  max-block-size: min(94dvh, 900px);
  overflow: auto;
  padding: 24px 28px;
  border: 1px solid #e5e7eb;
  border-radius: 20px;
  background: #ffffff;
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.2);
}

.focused-exam-panel--setup {
  inline-size: min(92vw, 540px);
}

.focused-exam-panel--active,
.focused-exam-panel--result {
  inline-size: min(96vw, 1020px);
}

.focused-exam-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 18px;
  margin-block-end: 20px;
  padding-block-end: 14px;
  border-bottom: 1px solid #e5e7eb;
}

.focused-exam-header h2 {
  font-size: 22px;
  color: #0f172a;
}

.close-button {
  min-block-size: 36px;
  min-inline-size: 36px;
  padding: 0 8px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #f8fafc;
  color: #334155;
  font-size: 22px;
  line-height: 1;
}

.close-button:hover {
  border-color: #2563eb;
  background: #eff6ff;
  color: #2563eb;
}

@container (max-width: 520px) {
  .exam-grid {
    grid-template-columns: 1fr;
    grid-template-rows: auto;
  }

  .exam-entry {
    grid-row: auto;
    grid-template-rows: auto auto auto;
  }
}

@media (max-width: 640px) {
  .home-section {
    padding: 16px 14px;
    border-radius: 16px;
  }

  .exam-grid,
  .plus-entries-grid {
    grid-template-columns: 1fr;
    grid-template-rows: auto;
  }

  .exam-entry {
    grid-row: auto;
    grid-template-rows: auto auto auto;
  }

  .focused-exam {
    padding: 8px;
  }

  .focused-exam-panel {
    inline-size: calc(100vw - 16px);
    max-block-size: calc(100dvh - 16px);
    padding: 14px;
    border-radius: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .exam-entry,
  .focused-exam-panel,
  button {
    transition: none;
  }

  .exam-entry:hover {
    transform: none;
  }

  .focused-exam-backdrop {
    backdrop-filter: none;
  }
}
</style>
