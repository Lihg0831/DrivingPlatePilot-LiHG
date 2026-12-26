import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  fetchExamResultReview: vi.fn(),
}))

vi.mock('@/api/ai', () => ({
  fetchExamResultReview: mocks.fetchExamResultReview,
}))

import ExamResultAiReviewCard from './ExamResultAiReviewCard.vue'

const sampleResult = {
  id: 88,
  score: 80,
  passed: false,
  correctCount: 8,
  totalCount: 10,
  durationSec: 180,
  details: [
    { questionId: 101, chapter: '交通标志', correct: false },
    { questionId: 102, chapter: '交通标志', correct: false },
    { questionId: 103, chapter: '安全行车', correct: true },
  ],
}

const sampleSummary = {
  subject: 1,
  score: 80,
  totalCount: 10,
  correctCount: 8,
  wrongCount: 2,
  durationSec: 180,
  avgSecondsPerQuestion: 18.0,
  paceLabel: '节奏适中',
  chapterBreakdown: [
    { chapter: '交通标志', totalInExam: 4, wrongCount: 2, wrongRate: 50.0 },
    { chapter: '安全行车', totalInExam: 6, wrongCount: 0, wrongRate: 0.0 },
  ],
  qTypeBreakdown: [
    { qType: 1, label: '单选题', totalInExam: 6, wrongCount: 2, wrongRate: 33.3 },
    { qType: 2, label: '判断题', totalInExam: 4, wrongCount: 0, wrongRate: 0.0 },
  ],
  aiSummary: '本场主要丢分集中在「交通标志」章节，建议重点复习禁令与警告标志区分。',
  aiDegraded: false,
  recommendedDrill: {
    subject: 1,
    mode: 'SMART_DRILL',
    questionCount: 10,
    seedQuestionIds: [101, 102],
    focusChapters: ['交通标志'],
  },
}

describe('ExamResultAiReviewCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  afterEach(() => {
    setActivePinia(undefined)
  })

  it('skips network request silently when reviewEnabled is false, subject is missing, or Pinia is inactive', async () => {
    const w1 = mount(ExamResultAiReviewCard, {
      props: { result: sampleResult, subject: 1, guest: false },
    })
    await flushPromises()
    expect(mocks.fetchExamResultReview).not.toHaveBeenCalled()
    expect(w1.find('[data-testid="exam-result-ai-review-card"]').exists()).toBe(false)

    const w2 = mount(ExamResultAiReviewCard, {
      props: { result: sampleResult, subject: null, guest: false, reviewEnabled: true },
    })
    await flushPromises()
    expect(mocks.fetchExamResultReview).not.toHaveBeenCalled()
    expect(w2.find('[data-testid="exam-result-ai-review-card"]').exists()).toBe(false)

    setActivePinia(undefined)
    mount(ExamResultAiReviewCard, {
      props: { result: sampleResult, subject: 1, guest: false, reviewEnabled: true },
    })
    await flushPromises()
    expect(mocks.fetchExamResultReview).not.toHaveBeenCalled()
  })

  it('fetches logged-in review by examId, renders pure SVG chapter bars, pace/qType pills, AI summary, and emits start-targeted-drill', async () => {
    mocks.fetchExamResultReview.mockResolvedValueOnce(sampleSummary)

    const wrapper = mount(ExamResultAiReviewCard, {
      props: {
        result: sampleResult,
        subject: 1,
        guest: false,
        identityKey: 'stu-1',
        reviewEnabled: true,
      },
    })
    await flushPromises()

    expect(mocks.fetchExamResultReview).toHaveBeenCalledWith(
      { examId: 88 },
      expect.objectContaining({ guest: false, signal: expect.any(AbortSignal) }),
    )

    expect(wrapper.get('[data-testid="exam-result-ai-review-card"]').text()).toContain('本场失分归因')
    expect(wrapper.get('[data-testid="review-ai-summary"]').text()).toContain('交通标志')
    expect(wrapper.get('[data-testid="review-meta-pills"]').text()).toContain('节奏适中')
    expect(wrapper.get('[data-testid="review-meta-pills"]').text()).toContain('单选题')

    const svgs = wrapper.findAll('[data-testid="review-chapter-chart"] svg')
    expect(svgs.length).toBeGreaterThanOrEqual(1)
    expect(svgs[0].attributes('role')).toBe('img')

    await wrapper.get('[data-testid="review-start-drill-btn"]').trigger('click')
    expect(wrapper.emitted('start-targeted-drill')).toEqual([[
      {
        subject: 1,
        mode: 'SMART_DRILL',
        questionCount: 10,
        seedQuestionIds: [101, 102],
        focusChapters: ['交通标志'],
      },
    ]])

    const source = readFileSync('src/components/mock/ExamResultAiReviewCard.vue', 'utf8')
    expect(source).toContain('var(--exam-')
    expect(source).not.toMatch(/from\s+['"]echarts['"]/)
  })

  it('fetches guest review with sessionId, durationSec, and wrongQuestionIds when guest=true', async () => {
    mocks.fetchExamResultReview.mockResolvedValueOnce(sampleSummary)

    mount(ExamResultAiReviewCard, {
      props: {
        result: { ...sampleResult, id: null },
        sessionId: 'guest-sess-9',
        subject: 1,
        guest: true,
        reviewEnabled: true,
      },
    })
    await flushPromises()

    expect(mocks.fetchExamResultReview).toHaveBeenCalledWith(
      {
        sessionId: 'guest-sess-9',
        durationSec: 180,
        wrongQuestionIds: [101, 102],
      },
      expect.objectContaining({ guest: true, signal: expect.any(AbortSignal) }),
    )
  })

  it('hides the targeted drill CTA when wrongCount is 0 (perfect score)', async () => {
    mocks.fetchExamResultReview.mockResolvedValueOnce({
      ...sampleSummary,
      score: 100,
      correctCount: 10,
      wrongCount: 0,
      chapterBreakdown: [{ chapter: '交通标志', totalInExam: 10, wrongCount: 0, wrongRate: 0.0 }],
      aiSummary: '本场全部答对，保持这个好状态！',
      recommendedDrill: null,
    })

    const wrapper = mount(ExamResultAiReviewCard, {
      props: {
        result: { ...sampleResult, score: 100, passed: true, correctCount: 10, details: [] },
        subject: 1,
        guest: false,
        reviewEnabled: true,
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="review-ai-summary"]').text()).toContain('全部答对')
    expect(wrapper.find('[data-testid="review-start-drill-btn"]').exists()).toBe(false)
  })

  it('falls back gracefully on network failure without throwing and still offers local targeted drill for wrong questions', async () => {
    mocks.fetchExamResultReview.mockRejectedValueOnce(new Error('服务暂时不可用'))

    const wrapper = mount(ExamResultAiReviewCard, {
      props: {
        result: sampleResult,
        subject: 1,
        guest: false,
        reviewEnabled: true,
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="exam-result-ai-review-card"]').text()).toContain('2')
    const drillBtn = wrapper.get('[data-testid="review-start-drill-btn"]')
    await drillBtn.trigger('click')
    expect(wrapper.emitted('start-targeted-drill')).toEqual([[
      {
        subject: 1,
        mode: 'SMART_DRILL',
        questionCount: 10,
        seedQuestionIds: [101, 102],
        focusChapters: ['交通标志'],
      },
    ]])
  })
})
