<template>
  <section ref="sectionRef" id="exam" class="home-section" aria-labelledby="exam-title">
    <div ref="examContentRef" data-testid="exam-content" :inert="undefined">
      <div class="section-heading"><p class="eyebrow">PRACTICE HUB</p><h2 id="exam-title">模拟考试</h2><p>练习用于即时反馈，实战模拟保留完整考试节奏。</p></div>
      <p v-if="guest" class="guest-note">公开练习模式：成绩仅在本次浏览中展示，登录学员后可保存错题和记录。</p>
      <div class="exam-grid">
        <article v-for="exam in exams" :key="exam.subject" class="exam-entry">
          <div><span class="subject-label">{{ exam.label }}</span><h3>{{ exam.title }}</h3><p>{{ exam.description }}</p></div>
          <div class="exam-meta"><span>{{ exam.questions }} 题</span><span>45 分钟</span></div>
          <div class="exam-actions">
            <button type="button" class="primary-action" :data-testid="`open-practice-${exam.subject}`" @click="openPractice(exam.subject)">开始{{ exam.title }}练习</button>
            <button type="button" class="secondary-action" :data-testid="`open-simulation-${exam.subject}`" @click="openSimulation(exam.subject)">{{ exam.title }}实战模拟</button>
          </div>
        </article>
      </div>
    </div>
    <Teleport v-if="focusedExam && canTeleport" to="body">
      <div ref="dialogRef" class="focused-exam" role="dialog" aria-modal="true" :aria-labelledby="dialogTitleId" :aria-label="dialogTitle" @keydown="handleDialogKeydown">
        <div data-testid="focused-exam-backdrop" class="focused-exam-backdrop" aria-hidden="true" @click="closeExam"></div>
        <div class="focused-exam-panel" @click.stop>
          <header class="focused-exam-header">
            <div><p class="eyebrow">FOCUSED EXAM</p><h2 :id="dialogTitleId">{{ dialogTitle }}</h2></div>
            <button type="button" class="close-button" data-testid="close-focused-exam" :aria-label="`关闭${dialogTitle}`" @click="closeExam">×</button>
          </header>
          <MockExamPanel :key="panelKey" ref="panelRef" :guest="guest" :identity-key="identityKey" :subject="focusedExam.subject" :focus-mode="true" :start-config="focusedExam.startConfig" @start="handlePanelStart" @close="closeExam" />
        </div>
      </div>
    </Teleport>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import MockExamPanel from '@/components/MockExamPanel.vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
  identityKey: { type: [String, Number], default: '' },
})
const emit = defineEmits(['open-practice', 'start-practice', 'open-simulation', 'start-simulation'])
const exams = [
  { subject: 1, label: 'SUBJECT 01', title: '科目一', questions: 100, description: '道路交通安全法律、法规和相关知识' },
  { subject: 4, label: 'SUBJECT 04', title: '科目四', questions: 50, description: '安全文明驾驶常识与应急处置' },
]
const focusedExam = ref(null)
const sectionRef = ref(null)
const examContentRef = ref(null)
const dialogRef = ref(null)
const panelRef = ref(null)
const panelKey = ref(0)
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
const dialogTitle = computed(() => focusedExam.value?.mode === 'SIMULATION' ? `${subjectName.value}实战模拟` : `${subjectName.value}练习`)
const dialogTitleId = 'focused-exam-title'

function normalizeMode(mode) { return mode === 'SEQUENTIAL' || mode === 'SIMULATION' ? mode : 'RANDOM' }
function buildStartConfig(subject, options = {}) {
  const mode = normalizeMode(options.mode)
  const wrongBook = options.wrongBook === true || options.mode === 'WRONG_BOOK'
  const config = {
    subject,
    mode,
    questionCount: options.questionCount ?? (mode === 'SIMULATION' ? (subject === 1 ? 100 : 50) : 10),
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
    panelKey.value += 1
    focusedExam.value = nextExam
    return true
  }
  if (!focusedExam.value) return apply(true)
  const abandoned = requestPanelAbandon(token)
  return isPromiseLike(abandoned) ? abandoned.then(apply) : apply(abandoned)
}

function openPractice(subject, options = {}) {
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
function handlePanelStart(actualPayload = {}) {
  if (!focusedExam.value || panelStarted) return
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
}
defineExpose({ openPractice, closeExam })

watch(focusedExam, (exam) => {
  if (typeof window === 'undefined') return
  if (exam) {
    isolateBackground()
    nextTick(() => {
      if (focusedExam.value === exam) dialogRef.value?.querySelector('button')?.focus?.()
    })
  } else {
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
  operationSequence += 1
  pendingAbandon = null
  abandonDecision = null
  panelRef.value?.abandon?.()
  restoreBackground()
  openerElement = null
})
</script>

<style scoped>
.home-section { position: relative; padding: 76px 0; }
.section-heading { max-width: 620px; }.eyebrow { margin: 0 0 8px; color: var(--ydt-blue); font-size: 12px; font-weight: 800; letter-spacing: .08em; } h2 { margin: 0; color: var(--ydt-navy); font-size: 32px; }.section-heading p:last-child { margin: 10px 0 0; color: var(--ydt-muted); }
.guest-note { margin: 22px 0 0; padding: 12px 14px; border-left: 3px solid var(--ydt-orange); color: var(--ydt-text-secondary); background: #fffaf2; }
.exam-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; margin-top: 26px; }.exam-entry { display: grid; gap: 20px; min-width: 0; padding: 24px; border: 1px solid var(--ydt-border); border-radius: 8px; background: var(--ydt-surface); }.subject-label { color: var(--ydt-blue); font-size: 11px; font-weight: 800; letter-spacing: .08em; }.exam-entry h3 { margin: 8px 0 0; color: var(--ydt-ink); font-size: 25px; }.exam-entry p { margin: 8px 0 0; color: var(--ydt-muted); }.exam-meta { display: flex; gap: 20px; color: var(--ydt-text-secondary); font-weight: 700; }.exam-actions { display: flex; flex-wrap: wrap; gap: 10px; } button { min-height: 40px; padding: 0 16px; border-radius: 6px; cursor: pointer; font: inherit; font-weight: 700; } button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 3px; }.primary-action { border: 1px solid var(--ydt-navy); background: var(--ydt-navy); color: #fff; }.secondary-action { border: 1px solid var(--ydt-blue); background: #fff; color: var(--ydt-blue); }
.focused-exam { position: fixed; z-index: 1000; inset: 0; display: grid; place-items: center; padding: 16px; }.focused-exam-backdrop { position: absolute; inset: 0; background: rgba(15, 23, 42, .52); }.focused-exam-panel { position: relative; width: min(100%, 1080px); max-height: min(94vh, 900px); overflow: auto; padding: 28px; border: 1px solid var(--ydt-border); border-radius: 8px; background: #fff; box-shadow: 0 18px 48px rgba(15, 23, 42, .2); }.focused-exam-header { display: flex; justify-content: space-between; gap: 18px; margin-bottom: 22px; }.focused-exam-header h2 { font-size: 26px; }.close-button { min-height: 30px; align-self: flex-start; padding: 0 8px; border: 0; background: transparent; color: var(--ydt-muted); font-size: 24px; }
@media (max-width: 640px) { .exam-grid { grid-template-columns: 1fr; } }
</style>
