import { readFileSync } from 'node:fs'
import { flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  streamExamQuestionTutor: vi.fn(),
}))

vi.mock('@/api/ai', () => ({
  streamExamQuestionTutor: mocks.streamExamQuestionTutor,
}))

import QuestionAiTutorDrawer from './QuestionAiTutorDrawer.vue'

const sampleQuestion = {
  id: 1024,
  subject: 1,
  chapter: '道路交通安全违法行为及处罚',
  title: '驾驶机动车在高速公路违法占用应急车道行驶一次记几分？',
  optionA: '3分',
  optionB: '6分',
  optionC: '9分',
  optionD: '12分',
}

const sampleMeta = {
  questionId: 1024,
  subject: 1,
  chapter: '道路交通安全违法行为及处罚',
  correctAnswer: 'B',
  userAnswer: 'C',
  isCorrect: false,
  cacheHit: false,
  ragEvidence: [
    {
      title: '道路交通安全违法行为记分管理办法（162号令）',
      snippet: '驾驶机动车在高速公路或者城市快速路上违法占用应急车道行驶的，一次记6分。',
      sourceType: 'DOCUMENT',
    },
  ],
  similarQuestions: [
    {
      id: 1088,
      title: '驾驶机动车在城市快速路上违法占用应急车道行驶一次记几分？',
      chapter: '道路交通安全违法行为及处罚',
      subject: 1,
      matchSource: 'VECTOR',
    },
    {
      id: 1099,
      title: '高速公路遇拥堵时能否借用应急车道超车？',
      chapter: '道路交通安全违法行为及处罚',
      subject: 1,
      matchSource: 'CHAPTER_LEXICAL',
    },
  ],
  remainingFollowUps: 3,
}

describe('QuestionAiTutorDrawer', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('auto-streams on open, renders meta (RAG + similar previews), safe Markdown deltas, and cache badge', async () => {
    mocks.streamExamQuestionTutor.mockImplementation(async (payload, { onEvent }) => {
      onEvent({ event: 'meta', data: { ...sampleMeta, cacheHit: true } })
      onEvent({ event: 'delta', data: { content: '**错因纠偏**\n\n占用应急车道记 **6分**，不是 9 分。\n\n' } })
      onEvent({ event: 'delta', data: { content: '**速记口诀**\n\n高速应急占道走，一次扣掉整六分。<img src="x" onerror="alert(1)"><script></script>' } })
      const done = { cached: true, degraded: false, remainingFollowUps: 3 }
      onEvent({ event: 'done', data: done })
      return done
    })

    const wrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'EXAM_RESULT',
        examId: 88,
        guest: false,
        identityKey: 'stu-1',
        open: true,
      },
    })

    await flushPromises()

    expect(mocks.streamExamQuestionTutor).toHaveBeenCalledTimes(1)
    expect(mocks.streamExamQuestionTutor).toHaveBeenCalledWith(
      expect.objectContaining({
        questionId: 1024,
        sourceContext: 'EXAM_RESULT',
        examId: 88,
        userAnswer: 'C',
        followUpQuestion: null,
        history: [],
        refresh: false,
      }),
      expect.objectContaining({
        guest: false,
        signal: expect.any(AbortSignal),
        onEvent: expect.any(Function),
      }),
    )

    expect(wrapper.get('[data-testid="tutor-cache-badge"]').text()).toContain('秒开')
    const markdownHtml = wrapper.get('[data-testid="tutor-initial-answer"]').html()
    expect(markdownHtml).toContain('<strong>错因纠偏</strong>')
    expect(markdownHtml).toContain('高速应急占道走')
    expect(markdownHtml).not.toContain('<script>')
    expect(markdownHtml).not.toContain('<img')
    expect(markdownHtml).not.toContain('onerror')

    expect(wrapper.get('[data-testid="tutor-rag-evidence"]').text()).toContain('162号令')
    expect(wrapper.findAll('[data-testid="tutor-similar-chip"]')).toHaveLength(2)

    const practiceBtn = wrapper.get('[data-testid="tutor-practice-similar-btn"]')
    await practiceBtn.trigger('click')
    expect(wrapper.emitted('practice-similar')).toEqual([[
      { subject: 1, seedQuestionIds: [1024], questionCount: 10 },
    ]])
  })

  it('hides the practice-similar jump CTA in PRACTICE_FEEDBACK while still showing similar question preview chips', async () => {
    mocks.streamExamQuestionTutor.mockImplementation(async (_payload, { onEvent }) => {
      onEvent({ event: 'meta', data: sampleMeta })
      onEvent({ event: 'delta', data: { content: '**错因纠偏**\n解析正文' } })
      const done = { cached: false, degraded: false, remainingFollowUps: 3 }
      onEvent({ event: 'done', data: done })
      return done
    })

    const wrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'PRACTICE_FEEDBACK',
        sessionId: 'sess-1',
        guest: true,
        open: true,
      },
    })
    await flushPromises()

    expect(mocks.streamExamQuestionTutor).toHaveBeenCalledWith(
      expect.objectContaining({ sourceContext: 'PRACTICE_FEEDBACK', sessionId: 'sess-1' }),
      expect.objectContaining({ guest: true }),
    )
    expect(wrapper.findAll('[data-testid="tutor-similar-chip"]')).toHaveLength(2)
    expect(wrapper.find('[data-testid="tutor-practice-similar-btn"]').exists()).toBe(false)
  })

  it('supports up to 3 follow-up turns and disables input once remainingFollowUps reaches 0', async () => {
    let callIdx = 0
    mocks.streamExamQuestionTutor.mockImplementation(async (payload, { onEvent }) => {
      callIdx += 1
      if (callIdx === 1) {
        onEvent({ event: 'meta', data: { ...sampleMeta, remainingFollowUps: 3 } })
        onEvent({ event: 'delta', data: { content: '首轮讲题内容' } })
        const done = { cached: false, degraded: false, remainingFollowUps: 3 }
        onEvent({ event: 'done', data: done })
        return done
      }
      const remaining = Math.max(0, 4 - callIdx)
      onEvent({ event: 'delta', data: { content: `第 ${callIdx - 1} 轮追问回复：${payload.followUpQuestion}` } })
      const done = { cached: false, degraded: false, remainingFollowUps: remaining }
      onEvent({ event: 'done', data: done })
      return done
    })

    const wrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'WRONG_BOOK',
        guest: false,
        open: true,
      },
    })
    await flushPromises()

    for (let turn = 1; turn <= 3; turn += 1) {
      const input = wrapper.get('[data-testid="tutor-followup-input"]')
      await input.setValue(`追问问题 ${turn}`)
      await wrapper.get('[data-testid="tutor-followup-form"]').trigger('submit')
      await flushPromises()
      expect(wrapper.text()).toContain(`第 ${turn} 轮追问回复：追问问题 ${turn}`)
    }

    expect(mocks.streamExamQuestionTutor).toHaveBeenCalledTimes(4)
    expect(mocks.streamExamQuestionTutor.mock.calls[3][0].history.length).toBeLessThanOrEqual(6)

    expect(wrapper.get('[data-testid="tutor-followup-input"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="tutor-followup-submit"]').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('3 轮')
  })

  it('aborts active stream immediately on question change, close, KeepAlive deactivation, and unmount', async () => {
    const capturedSignals = []
    mocks.streamExamQuestionTutor.mockImplementation((_payload, { signal }) => {
      capturedSignals.push(signal)
      return new Promise(() => {})
    })

    const activeView = ref('drawer')
    const currentQuestion = ref(sampleQuestion)
    const openState = ref(true)
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'drawer'
                ? h(QuestionAiTutorDrawer, {
                    key: 'drawer',
                    question: currentQuestion.value,
                    userAnswer: 'C',
                    sourceContext: 'PRACTICE_FEEDBACK',
                    sessionId: 'sess-1',
                    open: openState.value,
                  })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const wrapper = mount(Host)
    await nextTick()
    expect(capturedSignals).toHaveLength(1)
    expect(capturedSignals[0].aborted).toBe(false)

    // Switch question -> aborts #1 and starts #2
    currentQuestion.value = { ...sampleQuestion, id: 2048, title: '新题' }
    await nextTick()
    expect(capturedSignals[0].aborted).toBe(true)
    expect(capturedSignals).toHaveLength(2)
    expect(capturedSignals[1].aborted).toBe(false)

    // KeepAlive deactivate -> aborts #2
    activeView.value = 'other'
    await nextTick()
    expect(capturedSignals[1].aborted).toBe(true)

    // Reactivate -> close and reopen to verify unmount abort
    activeView.value = 'drawer'
    await nextTick()
    openState.value = false
    await nextTick()
    openState.value = true
    await nextTick()
    const lastSignal = capturedSignals.at(-1)
    expect(lastSignal.aborted).toBe(false)

    wrapper.unmount()
    expect(lastSignal.aborted).toBe(true)
  })

  it('displays SSE error message cleanly and uses --exam-* semantic theme tokens', async () => {
    const err = Object.assign(new Error('实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘'), {
      code: 400,
      errorCode: 'EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION',
    })
    mocks.streamExamQuestionTutor.mockRejectedValueOnce(err)

    const wrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'PRACTICE_FEEDBACK',
        sessionId: 'sim-1',
        open: true,
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-error"]').text()).toContain('实战模拟交卷前暂不支持 AI 讲题')

    const source = readFileSync('src/components/mock/QuestionAiTutorDrawer.vue', 'utf8')
    expect(source).toContain('var(--exam-')
  })

  it('excludes failed follow-up turns from subsequent history and keeps a restart button when stopped before first frame', async () => {
    // 1. Stop before first frame -> drawer still shows Start button instead of dead blank panel
    mocks.streamExamQuestionTutor.mockImplementationOnce(() => new Promise(() => {}))
    const stopWrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'WRONG_BOOK',
        guest: false,
        open: true,
      },
    })
    await nextTick()
    await stopWrapper.get('[data-testid="tutor-stop-btn"]').trigger('click')
    await nextTick()
    const restartBtn = stopWrapper.get('[data-testid="tutor-refresh-btn"]')
    expect(restartBtn.text()).toContain('开始解析')
    stopWrapper.unmount()

    // 2. Failed follow-up must NOT pollute next follow-up's history
    let callNum = 0
    mocks.streamExamQuestionTutor.mockImplementation(async (payload, { onEvent }) => {
      callNum += 1
      if (callNum === 1) {
        onEvent({ event: 'meta', data: { ...sampleMeta, remainingFollowUps: 3 } })
        onEvent({ event: 'delta', data: { content: '首轮解析' } })
        onEvent({ event: 'done', data: { cached: false, degraded: false, remainingFollowUps: 3 } })
        return { cached: false, degraded: false, remainingFollowUps: 3 }
      }
      if (callNum === 2) {
        throw new Error('网络闪断')
      }
      onEvent({ event: 'delta', data: { content: '第二次追问成功' } })
      onEvent({ event: 'done', data: { cached: false, degraded: false, remainingFollowUps: 2 } })
      return { cached: false, degraded: false, remainingFollowUps: 2 }
    })

    const wrapper = mount(QuestionAiTutorDrawer, {
      props: {
        question: sampleQuestion,
        userAnswer: 'C',
        sourceContext: 'WRONG_BOOK',
        guest: false,
        open: true,
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="tutor-followup-input"]').setValue('失败的追问')
    await wrapper.get('[data-testid="tutor-followup-form"]').trigger('submit')
    await flushPromises()

    await wrapper.get('[data-testid="tutor-followup-input"]').setValue('有效的追问')
    await wrapper.get('[data-testid="tutor-followup-form"]').trigger('submit')
    await flushPromises()

    const thirdCallPayload = mocks.streamExamQuestionTutor.mock.calls[2][0]
    expect(thirdCallPayload.history).toEqual([{ role: 'assistant', content: '首轮解析' }])
  })
})
