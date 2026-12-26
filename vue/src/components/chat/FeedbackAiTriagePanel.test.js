import { enableAutoUnmount, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import FeedbackAiTriagePanel from './FeedbackAiTriagePanel.vue'

enableAutoUnmount(afterEach)

describe('FeedbackAiTriagePanel', () => {
  it('renders empty state when triage is null and emits retriage on button click', async () => {
    const wrapper = mount(FeedbackAiTriagePanel, {
      props: { triage: null, feedbackId: 101 },
    })

    expect(wrapper.text()).toContain('暂未生成 AI 分诊记录')
    const btn = wrapper.get('[data-testid="feedback-ai-retriage-btn"]')
    expect(btn.text()).toContain('立即分诊')
    await btn.trigger('click')
    expect(wrapper.emitted('retriage')).toHaveLength(1)
  })

  it('displays sentiment, AI urgency, mismatch warning, cluster pill, summary, and emits select-feedback & filter-cluster', async () => {
    const wrapper = mount(FeedbackAiTriagePanel, {
      props: {
        feedbackId: 700,
        triage: {
          sentiment: 'ANGRY',
          aiUrgency: 'CRITICAL',
          urgencyMismatch: true,
          clusterKey: 'EXAM_BOOKING:约考通道异常',
          clusterLabel: '约车/约考异常 · 约考通道异常',
          summary: '学员连续三次预约科二考试失败且无错误提示。',
          source: 'LLM',
          triagedAt: '2026-12-26 14:20:00',
          similarCount: 3,
          similarFeedbacks: [
            {
              id: 688,
              title: '科二约考点击提交无反应',
              status: 'SUBMITTED',
              urgency: 'NORMAL',
              aiUrgency: 'HIGH',
              createTime: '2026-12-25 18:10:00',
            },
          ],
          cooldownRemainingSeconds: 0,
        },
      },
    })

    expect(wrapper.get('[data-testid="triage-source-badge"]').text()).toContain('AI 深度分诊')
    expect(wrapper.get('[data-testid="triage-sentiment-badge"]').text()).toContain('强烈不满')
    expect(wrapper.get('[data-testid="triage-urgency-badge"]').text()).toContain('危急')
    expect(wrapper.get('[data-testid="triage-urgency-mismatch"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="triage-summary"]').text()).toContain('连续三次预约科二考试失败')

    await wrapper.get('[data-testid="triage-cluster-pill"]').trigger('click')
    expect(wrapper.emitted('filter-cluster')?.[0]).toEqual(['EXAM_BOOKING:约考通道异常'])

    await wrapper.get('[data-testid="triage-similar-item-688"]').trigger('click')
    expect(wrapper.emitted('select-feedback')?.[0]).toEqual([688])
  })

  it('shows cooldown notice and error banner, and disables retriage button while cooling down', () => {
    const wrapper = mount(FeedbackAiTriagePanel, {
      props: {
        feedbackId: 700,
        triage: {
          sentiment: 'NEUTRAL',
          aiUrgency: 'LOW',
          urgencyMismatch: false,
          clusterKey: 'PRODUCT_SUGGESTION:其他',
          clusterLabel: '体验建议 · 其他',
          summary: '建议增加夜间模式快捷键。',
          source: 'RULE',
          similarCount: 0,
          similarFeedbacks: [],
        },
        cooldownRemaining: 15,
        error: '服务繁忙，请稍后再试',
      },
    })

    const btn = wrapper.get('[data-testid="feedback-ai-retriage-btn"]')
    expect(btn.attributes('disabled')).toBeDefined()
    expect(btn.text()).toContain('冷却中 (15s)')
    expect(wrapper.get('[data-testid="triage-cooldown-hint"]').text()).toContain('15 秒')
    expect(wrapper.get('[data-testid="feedback-ai-triage-error"]').text()).toContain('服务繁忙')
  })
})
