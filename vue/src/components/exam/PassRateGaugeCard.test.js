import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PassRateGaugeCard from './PassRateGaugeCard.vue'

const insuranceApi = vi.hoisted(() => ({
  fetchMyPrediction: vi.fn(),
  fetchStudentPrediction: vi.fn(),
}))

vi.mock('@/api/insurance', () => insuranceApi)

enableAutoUnmount(afterEach)

describe('PassRateGaugeCard.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders cold-start banner with explicit notice and zero misleading percentage when < 3 mock exams', async () => {
    insuranceApi.fetchMyPrediction.mockResolvedValue({
      studentId: 10,
      subject: 'SUBJECT1',
      subjectLabel: '科目一',
      coldStart: true,
      sampleCount: 1,
      requiredSampleCount: 3,
      predictedPassRate: null,
      confidenceLevel: 'INSUFFICIENT_DATA',
      dataCompleteness: 33,
      riskLevel: 'UNKNOWN',
      notice: '数据积累中，完成 3 次模拟考试后解锁预测',
      disclaimer: '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺',
      factors: [{ code: 'MOCK_SAMPLES', label: '模拟考试次数', contribution: 0, scoreText: '1 / 3 次', impact: 'NEUTRAL' }],
      tips: ['再完成 2 次全真模拟考试即可解锁预测', '刷清错题本', '稳定 92 分后再约考'],
    })

    const wrapper = mount(PassRateGaugeCard, {
      props: { subject: 'SUBJECT1' },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="pass-rate-cold-start"]').text()).toContain('数据积累中，完成 3 次模拟考试后解锁预测')
    expect(wrapper.get('[data-testid="pass-rate-svg-gauge"]').text()).toContain('待解锁')
    expect(wrapper.get('[data-testid="pass-rate-disclaimer"]').text()).toContain('仅供参考，不构成官方考试通过承诺')
    expect(wrapper.findAll('[data-testid="pass-rate-tips"] li')).toHaveLength(3)
  })

  it('renders pure SVG semicircle gauge, CI range, factor bars, and switches subject on click', async () => {
    insuranceApi.fetchMyPrediction
      .mockResolvedValueOnce({
        studentId: 10,
        subject: 'SUBJECT1',
        subjectLabel: '科目一',
        coldStart: false,
        sampleCount: 5,
        requiredSampleCount: 3,
        predictedPassRate: 88.5,
        ciLow: 81.0,
        ciHigh: 96.0,
        confidenceLevel: 'MEDIUM',
        dataCompleteness: 85,
        riskLevel: 'LOW',
        disclaimer: '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺',
        factors: [
          { code: 'WEIGHTED_MOCK_AVG', label: '近期模考加权均分', contribution: 12.4, scoreText: '93.2 分', impact: 'POSITIVE' },
        ],
        tips: ['优先攻克高速公路错题', '保持每日练习', '按时参加考场模拟'],
      })
      .mockResolvedValueOnce({
        studentId: 10,
        subject: 'SUBJECT2',
        subjectLabel: '科目二',
        coldStart: false,
        sampleCount: 4,
        requiredSampleCount: 3,
        predictedPassRate: 79.0,
        ciLow: 70.5,
        ciHigh: 87.5,
        confidenceLevel: 'MEDIUM',
        dataCompleteness: 78,
        riskLevel: 'MEDIUM',
        disclaimer: '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺',
        factors: [],
        tips: ['强化倒车入库练习', '补足 16 学时', '注意坡道起步半联动'],
      })

    const wrapper = mount(PassRateGaugeCard, {
      props: { subject: 'SUBJECT1' },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="pass-rate-svg-gauge"]').text()).toContain('88.5%')
    expect(wrapper.get('[data-testid="pass-rate-ci-range"]').text()).toContain('81.0% ~ 96.0%')
    expect(wrapper.get('[data-testid="pass-rate-factors"]').text()).toContain('近期模考加权均分')

    await wrapper.get('[data-testid="pass-rate-subject-SUBJECT2"]').trigger('click')
    await flushPromises()
    expect(insuranceApi.fetchMyPrediction).toHaveBeenLastCalledWith({ subject: 'SUBJECT2' }, { silentError: true })
    expect(wrapper.get('[data-testid="pass-rate-svg-gauge"]').text()).toContain('79.0%')
  })

  it('stays on-demand when autoLoad is false and queries studentId endpoint for coach', async () => {
    insuranceApi.fetchStudentPrediction.mockResolvedValue({
      studentId: 101,
      subject: 'SUBJECT2',
      subjectLabel: '科目二',
      coldStart: false,
      sampleCount: 3,
      requiredSampleCount: 3,
      predictedPassRate: 83.2,
      ciLow: 74.0,
      ciHigh: 92.4,
      confidenceLevel: 'MEDIUM',
      dataCompleteness: 80,
      riskLevel: 'MEDIUM',
      disclaimer: '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺',
      factors: [],
      tips: ['巩固倒库', '加强曲线行驶', '保持平稳心态'],
    })

    const wrapper = mount(PassRateGaugeCard, {
      props: { studentId: 101, subject: 'SUBJECT2', autoLoad: false },
    })
    await flushPromises()
    expect(insuranceApi.fetchStudentPrediction).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="pass-rate-idle"]').exists()).toBe(true)

    await wrapper.get('[data-testid="pass-rate-evaluate-btn"]').trigger('click')
    await flushPromises()
    expect(insuranceApi.fetchStudentPrediction).toHaveBeenCalledWith(101, { subject: 'SUBJECT2' }, { silentError: true })
    expect(wrapper.get('[data-testid="pass-rate-svg-gauge"]').text()).toContain('83.2%')
  })
})
