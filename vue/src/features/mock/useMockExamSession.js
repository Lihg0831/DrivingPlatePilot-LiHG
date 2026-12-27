import { getCurrentInstance, onBeforeUnmount, reactive, unref, watch } from 'vue'
import {
  mockCheck,
  mockPublicCheck,
  mockPublicStart,
  mockPublicSubmit,
  mockQuestionAction,
  mockProgress,
  mockPublicProgress,
  mockStart,
  mockSubmit,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import { createGuestActions } from './questionActions'

const SIMULATION_LIMIT_SEC = 45 * 60
const MODES = new Set(['RANDOM', 'SEQUENTIAL', 'SIMULATION', 'SMART_DRILL'])
const SESSION_ERROR_PATTERN = /考试会话(?:不存在|已失效|已提交|已过期|不属于当前用户)|不能重复交卷|session.*(?:not found|invalid|expired|submitted|belong)|already submitted/i

function stripErrorCodePrefix(msg) {
  if (typeof msg !== 'string') return ''
  return msg.replace(/^[A-Z][A-Z0-9_]{2,}:\s*/, '').trim()
}

function errorMessage(error, fallback) {
  const data = error?.response?.data
  const raw = (typeof data === 'string' ? data : data?.message || data?.msg) || error?.message || fallback
  return stripErrorCodePrefix(raw) || fallback
}

function isSessionError(error) {
  const status = Number(error?.response?.status)
  return [404, 409, 410].includes(status) || SESSION_ERROR_PATTERN.test(errorMessage(error, ''))
}

export function useMockExamSession(options = {}) {
  const isGuest = () => Boolean(unref(options.guest))
  const currentIdentityKey = () => {
    const value = unref(options.identityKey)
    if (value !== undefined && value !== null && String(value).length > 0) return String(value)
    return isGuest() ? 'GUEST' : 'AUTHENTICATED'
  }
  const subjectDefault = unref(options.subject) || 1
  const api = options.api || {}
  const state = reactive({
    phase: 'SETUP', sessionId: '', subject: subjectDefault, mode: 'RANDOM', startedMode: 'RANDOM', boundaryMode: null, wrongBook: false, wrongCount: null,
    questionCount: null, startQuestionNo: 1, chapter: '', seedQuestionIds: [], drillPlan: null,
    questions: [], currentIndex: 0, answers: {}, confirmed: {}, feedbackByQuestion: {},
    favoriteByQuestion: {}, markedByQuestion: {}, remainingSec: 0, result: null,
    submitting: false, checking: false, submissionFailed: false, error: null, errorHandled: false,
    resultDetailIndex: null, selectedResultIndex: null,
  })

  let timerId = null
  let startedAt = 0
  let sessionGeneration = 0
  let sessionGuest = null
  let sessionIdentityKey = null
  let checkToken = 0
  let submitToken = 0
  let progressPromise = null
  let operationPromise = null
  let activeSubmitRequest = null
  let activeProgressRequest = null
  const activeRequestControllers = new Set()
  const answerVersions = {}
  const actionVersions = new Map()
  const actionQueues = new Map()
  const confirmedActionSnapshots = new Map()
  const guestActions = createGuestActions()

  const actionApi = api.action || ((payload, config) => mockQuestionAction(payload, config))
  let simulationProgressChecked = false

  function clearTimer() {
    if (timerId !== null) {
      clearInterval(timerId)
      timerId = null
    }
  }

  function beginRequest() {
    if (typeof AbortController !== 'function') return null
    const controller = new AbortController()
    activeRequestControllers.add(controller)
    return controller
  }

  function finishRequest(controller) {
    if (controller) activeRequestControllers.delete(controller)
  }

  function callWithSignal(request, payload, controller) {
    return controller ? request(payload, { signal: controller.signal }) : request(payload)
  }

  function abortActiveRequests() {
    activeRequestControllers.forEach((controller) => controller.abort())
    activeRequestControllers.clear()
  }

  function cancelActiveProgressRequest() {
    const controller = activeProgressRequest
    activeProgressRequest = null
    controller?.abort()
  }

  function currentQuestion() {
    return state.questions[state.currentIndex]
  }

  function actionMaps(actions = {}) {
    const favorites = {}
    const marked = {}
    Object.entries(actions || {}).forEach(([id, value]) => {
      if (value?.favorite === true) favorites[id] = true
      if (value?.marked === true) marked[id] = true
    })
    state.favoriteByQuestion = favorites
    state.markedByQuestion = marked
  }

  function syncGuestMaps() {
    const actions = guestActions.snapshot()
    actionMaps(actions)
  }

  function captureConfirmedActionSnapshots() {
    confirmedActionSnapshots.clear()
    state.questions.forEach((question) => {
      const id = String(question.id)
      confirmedActionSnapshots.set(id, {
        favorite: state.favoriteByQuestion[id] === true,
        marked: state.markedByQuestion[id] === true,
      })
    })
  }

  function restoreActionSnapshot(id, snapshot) {
    const favoriteMap = state.favoriteByQuestion
    const markedMap = state.markedByQuestion
    if (snapshot.favorite) favoriteMap[id] = true
    else delete favoriteMap[id]
    if (snapshot.marked) markedMap[id] = true
    else delete markedMap[id]
  }

  async function start(config = {}) {
    const guest = isGuest()
    const identityKey = currentIdentityKey()
    sessionGuest = guest
    sessionIdentityKey = identityKey
    const reuseSetup = state.submissionFailed
    const subject = config.subject ?? (reuseSetup ? state.subject : subjectDefault)
    const mode = MODES.has(config.mode) ? config.mode : (reuseSetup ? state.mode : 'RANDOM')
    const isSmartDrill = mode === 'SMART_DRILL'
    const questionCount = config.questionCount ?? (reuseSetup ? state.questionCount : null)
      ?? (mode === 'SIMULATION' ? (subject === 1 ? 100 : 50) : (isSmartDrill ? 15 : 10))
    const startQuestionNo = config.startQuestionNo ?? (reuseSetup ? state.startQuestionNo : 1)
    const rawBoundaryMode = config.boundaryMode ?? (reuseSetup ? state.boundaryMode : null)
    const boundaryMode = isSmartDrill ? null : rawBoundaryMode
    const wrongBook = isSmartDrill
      ? false
      : (config.wrongBook === true || (reuseSetup && state.wrongBook) || boundaryMode === 'WRONG_BOOK')
    const wrongCount = isSmartDrill ? null : (config.wrongCount ?? (reuseSetup ? state.wrongCount : null))
    const rawChapter = config.chapter !== undefined ? config.chapter : (reuseSetup ? state.chapter : '')
    const chapter = isSmartDrill && typeof rawChapter === 'string' && rawChapter.trim() ? rawChapter.trim() : ''
    const rawSeeds = config.seedQuestionIds !== undefined
      ? config.seedQuestionIds
      : (reuseSetup ? state.seedQuestionIds : [])
    const seedQuestionIds = isSmartDrill && Array.isArray(rawSeeds)
      ? rawSeeds.map((id) => Number(id)).filter((id) => Number.isFinite(id) && id > 0)
      : []
    const generation = ++sessionGeneration
    submitToken += 1
    abortActiveRequests()
    clearTimer()
    const preserveWideResult = isSmartDrill && state.phase === 'RESULT'
    state.error = null
    state.errorHandled = false
    state.result = preserveWideResult ? state.result : null
    state.drillPlan = null
    if (!preserveWideResult) {
      state.phase = 'SETUP'
    }
    state.sessionId = ''
    state.questions = []
    state.currentIndex = 0
    state.answers = {}
    state.confirmed = {}
    state.feedbackByQuestion = {}
    state.favoriteByQuestion = {}
    state.markedByQuestion = {}
    state.remainingSec = 0
    state.submitting = false
    state.checking = false
    state.submissionFailed = false
    simulationProgressChecked = false
    progressPromise = null
    operationPromise = null
    activeSubmitRequest = null
    checkToken += 1
    Object.keys(answerVersions).forEach((id) => delete answerVersions[id])
    actionVersions.clear()
    actionQueues.clear()
    state.subject = subject
    state.mode = mode
    state.boundaryMode = isSmartDrill ? null : (boundaryMode || (wrongBook ? 'WRONG_BOOK' : null))
    state.wrongBook = isSmartDrill ? false : (wrongBook || state.boundaryMode === 'WRONG_BOOK')
    state.wrongCount = wrongCount
    state.questionCount = questionCount
    state.startQuestionNo = startQuestionNo
    state.chapter = chapter
    state.seedQuestionIds = seedQuestionIds
    const payload = {
      subject: state.subject,
      mode: state.mode,
      questionCount: state.questionCount,
      startQuestionNo: state.startQuestionNo,
      ...(state.wrongBook ? { wrongBook: true } : {}),
      ...(chapter ? { chapter } : {}),
      ...(seedQuestionIds.length ? { seedQuestionIds } : {}),
    }
    const controller = beginRequest()
    try {
      const requestStartApi = api.start || (guest ? mockPublicStart : mockStart)
      const response = await callWithSignal(requestStartApi, payload, controller)
      if (generation !== sessionGeneration) return false
      state.sessionId = response?.sessionId || ''
      state.questions = Array.isArray(response?.questions) ? response.questions : []
      state.drillPlan = state.mode === 'SMART_DRILL' ? (response?.drillPlan || null) : null
      if (!state.sessionId || !state.questions.length) throw new Error('未获取到可用考试题目')
      state.result = null
      state.startedMode = state.mode
      state.currentIndex = 0
      state.answers = {}
      state.confirmed = {}
      state.feedbackByQuestion = {}
      state.remainingSec = state.startedMode === 'SIMULATION' ? SIMULATION_LIMIT_SEC : 0
      if (guest) syncGuestMaps()
      else actionMaps(response.actions || {})
      if (isSmartDrill) {
        state.markedByQuestion = {}
      }
      captureConfirmedActionSnapshots()
      state.phase = 'ACTIVE'
      startedAt = Date.now()
      if (state.startedMode === 'SIMULATION') startTimer(generation)
      return response
    } catch (error) {
      if (generation !== sessionGeneration) return false
      state.error = errorMessage(error, '考试开始失败')
      state.errorHandled = isHandledApiError(error)
      state.phase = 'SETUP'
      return false
    } finally {
      finishRequest(controller)
    }
  }

  function startTimer(generation) {
    timerId = setInterval(() => {
      if (generation !== sessionGeneration || state.phase !== 'ACTIVE') {
        clearTimer()
        return
      }
      state.remainingSec = Math.max(0, state.remainingSec - 1)
      if (state.remainingSec === 0) {
        clearTimer()
        if (state.submitting && activeSubmitRequest) {
          activeSubmitRequest.byTimeout = true
          return
        }
        if (state.submitting) state.submitting = false
        operationPromise = null
        sessionGeneration += 1
        submitToken += 1
        checkToken += 1
        cancelActiveProgressRequest()
        progressPromise = null
        submit({ byTimeout: true }).catch(() => {})
      }
    }, 1000)
  }

  function normalizeAnswer(question, value) {
    if (Number(question?.qType ?? question?.qtype) === 3) {
      const values = Array.isArray(value) ? value : [value]
      return [...new Set(values
        .flatMap((item) => String(item ?? '').trim().toUpperCase().split(''))
        .filter((item) => /^[A-D]$/.test(item)))]
        .sort()
        .join('')
    }
    return String(Array.isArray(value) ? (value[0] ?? '') : (value ?? '')).trim().toUpperCase()
  }

  function invalidateChecking() {
    checkToken += 1
    state.checking = false
  }

  function resetInvalidSession(message) {
    sessionGeneration += 1
    submitToken += 1
    clearTimer()
    abortActiveRequests()
    checkToken += 1
    progressPromise = null
    operationPromise = null
    activeSubmitRequest = null
    sessionGuest = null
    sessionIdentityKey = null
    actionVersions.clear()
    actionQueues.clear()
    confirmedActionSnapshots.clear()
    state.phase = 'SETUP'
    state.sessionId = ''
    state.questions = []
    state.currentIndex = 0
    state.answers = {}
    state.confirmed = {}
    state.feedbackByQuestion = {}
    state.favoriteByQuestion = {}
    state.markedByQuestion = {}
    state.remainingSec = 0
    state.result = null
    state.drillPlan = null
    state.submitting = false
    state.checking = false
    state.submissionFailed = true
    state.error = message
    state.errorHandled = false
  }

  function handleIdentityChange(guest, identityKey) {
    if (sessionGuest === null || (guest === sessionGuest && identityKey === sessionIdentityKey)) return
    sessionGuest = null
    sessionIdentityKey = null
    resetInvalidSession('登录状态已变化，请重新开始考试')
  }

  function selectAnswer(value) {
    const question = currentQuestion()
    if (!question) return ''
    const id = String(question.id)
    const answer = normalizeAnswer(question, value)
    if (state.answers[id] !== answer) {
      state.answers[id] = answer
      answerVersions[id] = (answerVersions[id] || 0) + 1
      invalidateChecking()
      state.confirmed[id] = false
      delete state.feedbackByQuestion[id]
    }
    return answer
  }

  function saveCurrent() {
    const question = currentQuestion()
    if (!question) return ''
    return state.answers[String(question.id)] || ''
  }

  async function confirmAnswer() {
    const question = currentQuestion()
    if (!question) return false
    const id = String(question.id)
    const userAnswer = state.answers[id]
    if (!userAnswer) {
      state.error = '请选择答案后再确认'
      return false
    }
    state.error = null
    state.errorHandled = false
    if (state.startedMode === 'SIMULATION') {
      state.confirmed[id] = true
      return true
    }
    const generation = sessionGeneration
    const sessionId = state.sessionId
    const index = state.currentIndex
    const answerVersion = answerVersions[id] || 0
    const requestToken = ++checkToken
    const isCurrentRequest = () => generation === sessionGeneration
      && state.sessionId === sessionId
      && state.currentIndex === index
      && currentQuestion()?.id === question.id
      && state.answers[id] === userAnswer
      && (answerVersions[id] || 0) === answerVersion
      && checkToken === requestToken
    state.checking = true
    const controller = beginRequest()
    try {
      const requestCheckApi = api.check || (sessionGuest ? mockPublicCheck : mockCheck)
      const feedback = await callWithSignal(requestCheckApi, { sessionId: state.sessionId, subject: state.subject, questionId: question.id, userAnswer }, controller)
      if (!isCurrentRequest()) return false
      state.feedbackByQuestion[id] = feedback
      state.confirmed[id] = true
      return feedback
    } catch (error) {
      if (!isCurrentRequest()) return false
      const message = errorMessage(error, '判题失败，请重试')
      if (isSessionError(error)) resetInvalidSession(message)
      else {
        state.error = message
        state.errorHandled = isHandledApiError(error)
      }
      if (isSessionError(error)) throw error
      return false
    } finally {
      finishRequest(controller)
      if (isCurrentRequest()) state.checking = false
    }
  }

  function retryCurrent() {
    const id = currentQuestion()?.id
    if (id == null) return
    answerVersions[String(id)] = (answerVersions[String(id)] || 0) + 1
    invalidateChecking()
    state.confirmed[String(id)] = false
    delete state.feedbackByQuestion[String(id)]
    state.error = null
    state.errorHandled = false
  }

  function previous() {
    saveCurrent()
    if (state.currentIndex > 0) {
      invalidateChecking()
      state.currentIndex -= 1
    }
    return currentQuestion()
  }

  async function checkSimulationProgress() {
    const shouldCheck = state.startedMode === 'SIMULATION'
      && [1, 4].includes(Number(state.subject))
      && Object.values(state.answers).some(Boolean)
      && !simulationProgressChecked
    if (!shouldCheck) return true
    if (progressPromise) return progressPromise
    const generation = sessionGeneration
    const sessionId = state.sessionId
    const guest = sessionGuest === true
    const controller = beginRequest()
    activeProgressRequest = controller
    progressPromise = (async () => {
      try {
        let progress
        try {
          const requestProgressApi = api.progress || (guest ? mockPublicProgress : mockProgress)
          progress = await callWithSignal(requestProgressApi, {
          sessionId,
          subject: state.subject,
          answers: state.questions
            .filter((question) => state.answers[String(question.id)])
            .map((question) => ({ questionId: question.id, userAnswer: state.answers[String(question.id)] })),
          }, controller)
      } catch (error) {
        const isCurrentProgress = generation === sessionGeneration && state.sessionId === sessionId
        if (!isCurrentProgress) return false
        const message = errorMessage(error, '考试进度检查失败')
        if (isSessionError(error)) resetInvalidSession(message)
        else state.error = message
        throw error
      }
      if (generation !== sessionGeneration || state.sessionId !== sessionId) return false
      if (progress?.failed) {
        let outcome
        try {
          outcome = await (options.onSimulationFail || (() => 'continue'))({ progress, state })
        } catch (error) {
          const isCurrentProgress = generation === sessionGeneration && state.sessionId === sessionId
          if (!isCurrentProgress) return false
          state.error = error?.message || '实战判负确认失败'
          throw error
        }
        if (generation !== sessionGeneration || state.sessionId !== sessionId) return false
        if (outcome === 'terminate') {
          abandon()
          return false
        }
      }
      simulationProgressChecked = true
      return true
      } finally {
        finishRequest(controller)
        if (activeProgressRequest === controller) activeProgressRequest = null
      }
    })()
    const currentProgressPromise = progressPromise
    currentProgressPromise.catch(() => {}).finally(() => {
      if (progressPromise === currentProgressPromise && !simulationProgressChecked) progressPromise = null
    })
    return progressPromise
  }

  function next() {
    if (state.phase !== 'ACTIVE') return Promise.resolve(false)
    if (operationPromise) return operationPromise
    operationPromise = (async () => {
      saveCurrent()
      if (!await checkSimulationProgress()) return false
      if (state.currentIndex < state.questions.length - 1) {
        invalidateChecking()
        state.currentIndex += 1
        state.error = null
        state.errorHandled = false
        return currentQuestion()
      }
      const id = String(currentQuestion()?.id)
      if (state.startedMode !== 'SIMULATION' && !state.confirmed[id]) {
        state.error = '请先确认当前答案'
        return false
      }
      return submitInternal()
    })()
    const currentOperationPromise = operationPromise
    currentOperationPromise.then(
      () => { if (operationPromise === currentOperationPromise) operationPromise = null },
      () => { if (operationPromise === currentOperationPromise) operationPromise = null },
    )
    return operationPromise
  }

  function jumpTo(index) {
    const nextIndex = Number(index)
    if (Number.isInteger(nextIndex) && nextIndex >= 0 && nextIndex < state.questions.length
      && nextIndex !== state.currentIndex) {
      invalidateChecking()
      state.currentIndex = nextIndex
    }
    return currentQuestion()
  }

  async function toggleAction(field) {
    const question = currentQuestion()
    if (!question || !['favorite', 'marked'].includes(field)) return false
    const id = String(question.id)
    const target = field === 'favorite' ? state.favoriteByQuestion : state.markedByQuestion
    const previousValue = target[id] === true
    target[id] = !previousValue
    if (sessionGuest === true) {
      guestActions.set(id, { favorite: state.favoriteByQuestion[id] === true, marked: state.markedByQuestion[id] === true })
      return target[id]
    }
    const generation = sessionGeneration
    const sessionId = state.sessionId
    const version = (actionVersions.get(id) || 0) + 1
    actionVersions.set(id, version)
    const snapshot = () => ({
      favorite: state.favoriteByQuestion[id] === true,
      marked: state.markedByQuestion[id] === true,
    })
    const requestedSnapshot = snapshot()
    const queued = (actionQueues.get(id) || Promise.resolve()).catch(() => {}).then(async () => {
      if (generation !== sessionGeneration || state.sessionId !== sessionId) return false
      try {
        const controller = beginRequest()
        try {
          await callWithSignal(actionApi, { sessionId, subject: state.subject, questionId: question.id, ...requestedSnapshot }, controller)
        } finally {
          finishRequest(controller)
        }
        if (generation !== sessionGeneration || state.sessionId !== sessionId) return false
        confirmedActionSnapshots.set(id, { ...requestedSnapshot })
        if (actionVersions.get(id) === version) state.error = null
        return requestedSnapshot[field]
      } catch (error) {
        const isCurrent = generation === sessionGeneration && state.sessionId === sessionId
          && actionVersions.get(id) === version
        if (isCurrent) {
          const message = errorMessage(error, '保存题目动作失败')
          if (isSessionError(error)) {
            resetInvalidSession(message)
          } else {
            restoreActionSnapshot(id, confirmedActionSnapshots.get(id) || { favorite: false, marked: false })
            state.error = message
          }
        }
        return false
      }
    })
    actionQueues.set(id, queued)
    queued.finally(() => {
      if (actionQueues.get(id) === queued) actionQueues.delete(id)
    })
    return queued
  }

  const toggleFavorite = () => toggleAction('favorite')
  const toggleMarked = () => toggleAction('marked')

  async function submitInternal({ byTimeout = false } = {}) {
    if (state.phase === 'RESULT') return state.result || false
    if (state.phase !== 'ACTIVE') return false
    if (state.submitting) return false
    const answers = state.questions.map((question) => ({ questionId: question.id, userAnswer: state.answers[String(question.id)] || '' }))
    if (!byTimeout && answers.some((answer) => !answer.userAnswer)) {
      state.error = '还有未完成的题目，请先作答'
      throw new Error(state.error)
    }
    const generation = sessionGeneration
    const sessionId = state.sessionId
    const requestToken = ++submitToken
    const submission = { generation, sessionId, requestToken, byTimeout }
    const answerVersionSnapshot = Object.fromEntries(
      state.questions.map((question) => [String(question.id), answerVersions[String(question.id)] || 0]),
    )
    const isCurrentSubmit = () => submission.generation === sessionGeneration
      && state.sessionId === sessionId
      && submitToken === requestToken
      && (submission.byTimeout || state.questions.every((question) => {
        const id = String(question.id)
        return (answerVersions[id] || 0) === answerVersionSnapshot[id]
      }))
    invalidateChecking()
    state.submitting = true
    state.error = null
    state.errorHandled = false
    state.submissionFailed = false
    if (!submission.byTimeout) {
      try {
        if (!await checkSimulationProgress()) {
          if (isCurrentSubmit()) state.submitting = false
          return false
        }
      } catch (error) {
        if (isCurrentSubmit()) state.submitting = false
        throw error
      }
    }
    let controller = null
    try {
      controller = beginRequest()
      const requestSubmitApi = api.submit || (sessionGuest ? mockPublicSubmit : mockSubmit)
      const submitRequest = callWithSignal(requestSubmitApi, {
        sessionId,
        subject: state.subject,
        durationSec: Math.max(0, Math.round((Date.now() - startedAt) / 1000)),
        answers,
      }, controller)
      activeSubmitRequest = submission
      const result = await submitRequest
      if (!isCurrentSubmit()) return false
      state.result = result
      state.phase = 'RESULT'
      clearTimer()
      return state.result
    } catch (error) {
      if (!isCurrentSubmit()) return false
      const message = errorMessage(error, '交卷失败，请重试')
      if (isSessionError(error)) {
        resetInvalidSession(message)
      } else {
        state.error = message
        state.errorHandled = isHandledApiError(error)
      }
      throw error
    } finally {
      finishRequest(controller)
      if (activeSubmitRequest === submission) activeSubmitRequest = null
      if (generation === sessionGeneration && state.sessionId === sessionId) state.submitting = false
    }
  }

  function submit(options = {}) {
    if (state.phase === 'RESULT') return Promise.resolve(state.result || false)
    if (state.phase !== 'ACTIVE') return Promise.resolve(false)
    if (operationPromise) return operationPromise
    operationPromise = submitInternal(options)
    const currentOperationPromise = operationPromise
    currentOperationPromise.then(
      () => { if (operationPromise === currentOperationPromise) operationPromise = null },
      () => { if (operationPromise === currentOperationPromise) operationPromise = null },
    )
    return operationPromise
  }

  function abandon() {
    sessionGeneration += 1
    submitToken += 1
    abortActiveRequests()
    sessionGuest = null
    sessionIdentityKey = null
    clearTimer()
    checkToken += 1
    actionVersions.clear()
    actionQueues.clear()
    confirmedActionSnapshots.clear()
    invalidateChecking()
    state.phase = 'SETUP'
    state.sessionId = ''
    state.questions = []
    state.currentIndex = 0
    state.answers = {}
    state.confirmed = {}
    state.feedbackByQuestion = {}
    state.favoriteByQuestion = {}
    state.markedByQuestion = {}
    state.remainingSec = 0
    state.result = null
    state.drillPlan = null
    state.submitting = false
    state.checking = false
    state.submissionFailed = false
    state.error = null
    state.errorHandled = false
  }

  function openResultDetail(index) {
    state.resultDetailIndex = index
    state.selectedResultIndex = index
    return index
  }

  const stopIdentityWatch = watch(
    () => [isGuest(), currentIdentityKey()],
    ([guest, identityKey]) => handleIdentityChange(guest, identityKey),
    { flush: 'sync' },
  )

  if (getCurrentInstance()) onBeforeUnmount(() => {
    sessionGeneration += 1
    abortActiveRequests()
    clearTimer()
    stopIdentityWatch()
  })

  return {
    state, start, selectAnswer, saveCurrent, confirmAnswer, retryCurrent, previous, next, jumpTo,
    toggleFavorite, toggleMarked, submit, abandon, openResultDetail,
  }
}
