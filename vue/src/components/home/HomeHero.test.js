import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import HomeHero from './HomeHero.vue'
import LearningFlowSection from './LearningFlowSection.vue'

const publicStats = { schools: 12, coaches: 34, reviews: 56 }

describe('HomeHero', () => {
  it('keeps the guest view public and action oriented', () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: { kind: 'GUEST', displayName: '游客', wrongCount: null, latestScore: null, enrolled: null },
        stats: publicStats,
      },
    })

    expect(wrapper.text()).toContain('开始科目一练习')
    expect(wrapper.text()).toContain('找驾校')
    expect(wrapper.text()).toContain('驾校')
    expect(wrapper.text()).toContain('教练')
    expect(wrapper.text()).toContain('评价')
    expect(wrapper.text()).not.toContain('错题')
    expect(wrapper.text()).not.toContain('报名状态')
    expect(wrapper.find('[data-testid="start-practice"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="find-school"]').exists()).toBe(true)
  })

  it('shows student progress and uses wrong-count practice wording', () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: {
          kind: 'STUDENT',
          displayName: '小林',
          learningStage: 2,
          wrongCount: 7,
          latestScore: 92,
          enrollmentLabel: '安心驾校 · 李教练',
          enrolled: true,
        },
        stats: publicStats,
      },
    })

    expect(wrapper.text()).toContain('巩固 7 道错题')
    expect(wrapper.text()).toContain('科目二阶段')
    expect(wrapper.text()).toContain('92')
    expect(wrapper.text()).toContain('安心驾校')
  })

  it('shows the completed status for a student at learning stage 5', () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: { kind: 'STUDENT', learningStage: 5 },
        stats: publicStats,
      },
    })

    expect(wrapper.text()).toContain('已结业（可评价）')
    expect(wrapper.text()).not.toContain('科目一阶段')
  })

  it('keeps the four-stage track readable for a completed student', () => {
    const wrapper = mount(LearningFlowSection, {
      props: { persona: { kind: 'STUDENT', learningStage: 5 } },
    })

    expect(wrapper.findAll('.flow-step')).toHaveLength(4)
    expect(wrapper.findAll('.flow-step.active')).toHaveLength(1)
    expect(wrapper.find('.flow-step.active').text()).toContain('已结业（可评价）')
    expect(wrapper.findAll('.flow-step')[3].text()).toContain('已完成/结业')
    expect(wrapper.text()).not.toContain('科目一阶段')
  })

  it('marks the primary action as wrong-book practice for students with wrong answers', async () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: { kind: 'STUDENT', wrongCount: 7 },
        stats: publicStats,
      },
    })

    await wrapper.get('[data-testid="start-practice"]').trigger('click')

    expect(wrapper.emitted('start-practice')[0][0]).toMatchObject({
      subject: 1,
      mode: 'WRONG_BOOK',
      wrongCount: 7,
    })
  })

  it('shows loading for each student snapshot source while it is pending', () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: { kind: 'STUDENT', learningStage: 1, wrongCount: 0, latestScore: null, enrollmentLabel: '尚未报名驾校' },
        stats: publicStats,
        studentEnrollmentLoading: true,
        studentWrongBookLoading: true,
        studentRecordsLoading: true,
      },
    })

    expect(wrapper.findAll('.student-snapshot strong').map((item) => item.text())).toEqual([
      '科目一阶段',
      '加载中',
      '加载中',
      '加载中',
    ])
  })

  it('shows unavailable for each student snapshot source after an error', () => {
    const wrapper = mount(HomeHero, {
      props: {
        persona: { kind: 'STUDENT', learningStage: 1, wrongCount: 0, latestScore: null, enrollmentLabel: '尚未报名驾校' },
        stats: publicStats,
        studentEnrollmentError: '报名状态离线',
        studentWrongBookError: '错题服务离线',
        studentRecordsError: '成绩服务离线',
      },
    })

    expect(wrapper.findAll('.student-snapshot strong').map((item) => item.text())).toEqual([
      '科目一阶段',
      '暂不可用',
      '暂不可用',
      '暂不可用',
    ])
  })

  it('keeps the primary action in practice mode while wrong-book data is unknown', async () => {
    const loading = mount(HomeHero, {
      props: { persona: { kind: 'STUDENT', wrongCount: 7 }, stats: publicStats, studentWrongBookLoading: true },
    })
    await loading.get('[data-testid="start-practice"]').trigger('click')
    expect(loading.emitted('start-practice')[0][0]).toMatchObject({ subject: 1, mode: 'PRACTICE' })

    const failed = mount(HomeHero, {
      props: { persona: { kind: 'STUDENT', wrongCount: 7 }, stats: publicStats, studentWrongBookError: '错题服务离线' },
    })
    await failed.get('[data-testid="start-practice"]').trigger('click')
    expect(failed.emitted('start-practice')[0][0]).toMatchObject({ subject: 1, mode: 'PRACTICE' })
  })

  it('uses visible skeleton bars while public statistics load without hiding actions', () => {
    const wrapper = mount(HomeHero, {
      props: { persona: { kind: 'GUEST' }, stats: publicStats, statsLoading: true },
    })

    expect(wrapper.findAll('[data-testid="stat-skeleton-bar"]')).toHaveLength(3)
    expect(wrapper.find('[data-testid="start-practice"]').exists()).toBe(true)
  })

  it('emits the primary actions and exposes the eager hero image contract', async () => {
    const wrapper = mount(HomeHero, { props: { persona: { kind: 'GUEST' }, stats: publicStats } })

    await wrapper.get('[data-testid="start-practice"]').trigger('click')
    await wrapper.get('[data-testid="find-school"]').trigger('click')
    await wrapper.get('[data-testid="open-workspace"]').trigger('click')

    expect(wrapper.emitted('start-practice')).toHaveLength(1)
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    expect(wrapper.emitted('open-workspace')).toHaveLength(1)
    expect(wrapper.get('img').attributes()).toMatchObject({
      loading: 'eager',
      alt: '学员在教练陪同下进行车内驾驶练习',
    })
  })

  it('renders a single semantic h1 heading and exposes the AI highlight trigger', async () => {
    const wrapper = mount(HomeHero, { props: { persona: { kind: 'GUEST' }, stats: publicStats } })

    expect(wrapper.findAll('h1')).toHaveLength(1)
    expect(wrapper.get('h1').attributes('id')).toBe('home-hero-title')

    await wrapper.get('.ai-pill-trigger').trigger('click')
    expect(wrapper.emitted('open-ai')).toHaveLength(1)
  })
})
