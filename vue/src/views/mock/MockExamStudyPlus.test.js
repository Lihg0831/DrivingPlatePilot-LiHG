import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MockExam from './MockExam.vue'
import MockExamSetup from '@/components/mock/MockExamSetup.vue'
import ExamQuestion from '@/components/mock/ExamQuestion.vue'

const { routerMock, bizMock, studyPlusMock } = vi.hoisted(() => ({
  routerMock: { push: vi.fn(), replace: vi.fn() },
  bizMock: {
    mockExamChapters: vi.fn().mockResolvedValue(['交通标志', '灯光使用']),
    mockStart: vi.fn(),
    mockPublicStart: vi.fn(),
  },
  studyPlusMock: {
    fetchStudyCatalog: vi.fn(),
    fetchStudyQuestions: vi.fn(),
    fetchQuestionMnemonic: vi.fn(),
    fetchPracticeProgress: vi.fn(),
    savePracticeProgress: vi.fn(),
    submitStudyCheckin: vi.fn(),
    fetchStudyHeatmap: vi.fn(),
    downloadOfflinePack: vi.fn(),
    syncOfflineProgress: vi.fn(),
  },
}))

const routeMock = reactive({ path: '/app/mock-exam', query: {} })
const store = reactive({
  token: 'tok-student',
  user: { id: 10, username: 'stu01', roleCode: 'STUDENT' },
})

vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/api/biz', () => bizMock)
vi.mock('@/api/studyPlus', () => studyPlusMock)
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => routeMock,
  useRouter: () => routerMock,
}))

enableAutoUnmount(afterEach)

afterEach(() => {
  document.body.innerHTML = ''
})

describe('MockExam Pkg 4 StudyPlus Integration', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeMock.path = '/app/mock-exam'
    routeMock.query = {}
    studyPlusMock.fetchPracticeProgress.mockResolvedValue({ lastIndex: 0 })
    studyPlusMock.fetchStudyQuestions.mockResolvedValue({
      total: 2,
      items: [
        {
          id: 9101,
          subject: 1,
          qType: 1,
          title: '图中标志表示什么含义？',
          optionA: '最高限速 40km/h',
          optionB: '最低限速 40km/h',
          answer: 'A',
          analysis: '红圈白底黑字表示最高限速 40 公里/小时。',
          imageUrl: '/signs/speed-limit-40.svg',
          chapter: '交通标志',
          licenseTypes: 'C1,C2',
        },
        {
          id: 9102,
          subject: 1,
          qType: 1,
          title: 'A2 牵引车牵引挂车倒车时应当注意什么？',
          optionA: '观察后视镜控制甩尾',
          optionB: '猛打方向加速倒车',
          answer: 'A',
          analysis: '重型牵引挂车倒车转向与小车相反，需缓打慢回。',
          chapter: '货车专有',
          licenseTypes: 'A',
        },
      ],
    })
    studyPlusMock.fetchQuestionMnemonic.mockResolvedValue({
      questionId: 9101,
      mnemonic: '红圈白底限最高，蓝底白字限最低',
      source: 'RULE',
    })
    studyPlusMock.savePracticeProgress.mockResolvedValue({ lastIndex: 1 })
    studyPlusMock.submitStudyCheckin.mockResolvedValue({
      currentStreak: 3,
      longestStreak: 5,
      totalQuestions: 20,
      totalStudyMinutes: 30,
      activeDays: 3,
      todayCheckedIn: true,
      cells: [],
    })
    studyPlusMock.fetchStudyHeatmap.mockResolvedValue({
      currentStreak: 2,
      longestStreak: 5,
      totalQuestions: 19,
      totalStudyMinutes: 25,
      activeDays: 2,
      todayCheckedIn: false,
      cells: [],
    })
  })

  it('switches to sequential/recite mode, loads cursor, renders TrafficSignVisual, fetches AI mnemonic, and saves breakpoint', async () => {
    const wrapper = mount(MockExam, {
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: { template: '<div data-testid="stub-panel" />' },
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="mock-exam-go-subject2"]').trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith('/app/subject2-sim')

    await wrapper.get('[data-testid="study-mode-tab-recite"]').trigger('click')
    await flushPromises()

    expect(studyPlusMock.fetchPracticeProgress).toHaveBeenCalled()
    expect(studyPlusMock.fetchStudyQuestions).toHaveBeenCalled()
    expect(wrapper.find('[data-testid="traffic-sign-visual"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="recite-answer-panel"]').text()).toContain('红圈白底黑字表示最高限速')

    await wrapper.get('[data-testid="recite-fetch-mnemonic-btn"]').trigger('click')
    await flushPromises()
    expect(studyPlusMock.fetchQuestionMnemonic).toHaveBeenCalledWith({ questionId: 9101 })
    expect(wrapper.get('[data-testid="recite-mnemonic-text"]').text()).toContain('红圈白底限最高')

    await wrapper.get('[data-testid="recite-next-btn"]').trigger('click')
    await flushPromises()
    expect(studyPlusMock.savePracticeProgress).toHaveBeenCalledWith(expect.objectContaining({
      lastQuestionId: 9102,
      lastIndex: 1,
    }))
  })

  it('switches to commuter audio mode and heatmap/offline mode cleanly', async () => {
    const wrapper = mount(MockExam, {
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: { template: '<div data-testid="stub-panel" />' },
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="study-mode-tab-audio"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="commuter-audio-player"]').exists()).toBe(true)

    await wrapper.get('[data-testid="study-mode-tab-offline"]').trigger('click')
    await flushPromises()
    expect(studyPlusMock.fetchStudyHeatmap).toHaveBeenCalledWith({ days: 180 })
    expect(wrapper.find('[data-testid="study-heatmap-card"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="offline-pack-panel"]').exists()).toBe(true)

    await wrapper.get('[data-testid="study-checkin-btn"]').trigger('click')
    await flushPromises()
    expect(studyPlusMock.submitStudyCheckin).toHaveBeenCalled()
    expect(wrapper.get('[data-testid="heatmap-today-badge"]').text()).toContain('今日已打卡')
  })

  it('emits licenseType/regionCode/specialTopic from MockExamSetup only when non-ALL and renders /signs/*.svg via TrafficSignVisual in ExamQuestion', async () => {
    const setupStubs = {
      'el-form': { template: '<form @submit.prevent="$emit(\'submit\')"><slot /></form>', emits: ['submit'] },
      'el-form-item': { template: '<div><slot /></div>' },
      'el-select': { template: '<div><slot /></div>' },
      'el-option': { template: '<option><slot /></option>' },
      'el-radio-group': { template: '<div><slot /></div>' },
      'el-radio-button': { template: '<button type="button"><slot /></button>' },
      'el-input-number': { template: '<input type="number" />' },
      'el-alert': { template: '<div />' },
      'el-button': { template: '<button type="submit"><slot /></button>' },
    }
    const setup = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', questionCount: 10 },
      global: { stubs: setupStubs },
    })

    await setup.get('[data-testid="setup-license-type-select"]').setValue('A')
    await setup.get('[data-testid="setup-region-code-select"]').setValue('HB')
    await setup.get('[data-testid="setup-special-topic-select"]').setValue('TRAFFIC_SIGN')
    await setup.get('form').trigger('submit')

    expect(setup.emitted('start')[0][0]).toEqual({
      subject: 1,
      mode: 'RANDOM',
      questionCount: 10,
      startQuestionNo: 1,
      licenseType: 'A',
      regionCode: 'HB',
      specialTopic: 'TRAFFIC_SIGN',
    })

    const eq = mount(ExamQuestion, {
      props: {
        question: {
          id: 1,
          qType: 1,
          title: '标志含义',
          optionA: '限速40',
          optionB: '禁止通行',
          imageUrl: '/signs/speed-limit-40.svg',
        },
        feedback: { correct: true, correctAnswer: 'A', analysis: '限速40' },
      },
    })
    await nextTick()
    expect(eq.find('[data-testid="traffic-sign-visual"]').exists()).toBe(true)
    expect(eq.find('img').attributes('src')).toBe('/signs/speed-limit-40.svg')
  })
})
