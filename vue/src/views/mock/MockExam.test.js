import { readFileSync } from 'node:fs'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MockExam from './MockExam.vue'

const routerMock = vi.hoisted(() => ({ push: vi.fn() }))
const routeMock = reactive({ path: '/app/mock-exam', query: {} })
const store = reactive({
  token: 'tok-student',
  user: { id: 10, username: 'stu01', roleCode: 'STUDENT' },
})

vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => routeMock,
  useRouter: () => routerMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

let mountCountBySubject = { 1: 0, 4: 0 }

const MockExamPanelStub = defineComponent({
  name: 'MockExamPanel',
  props: {
    guest: Boolean,
    identityKey: [String, Number],
    subject: Number,
    startConfig: { type: Object, default: null },
  },
  setup(props) {
    mountCountBySubject[props.subject] = (mountCountBySubject[props.subject] || 0) + 1
    const localClicks = ref(0)
    return () =>
      h(
        'div',
        {
          'data-testid': `mock-panel-subject-${props.subject}`,
          'data-subject': String(props.subject),
          'data-guest': String(props.guest),
          'data-identity': String(props.identityKey),
          'data-start-config': props.startConfig ? JSON.stringify(props.startConfig) : '',
          class: 'mock-exam-panel phase-SETUP',
        },
        [
          h(
            'button',
            {
              type: 'button',
              'data-testid': `panel-bump-${props.subject}`,
              onClick: () => { localClicks.value += 1 },
            },
            `subject-${props.subject}-clicks-${localClicks.value}`,
          ),
        ],
      )
  },
})

function mountPage() {
  return mount(MockExam, {
    attachTo: document.body,
    global: {
      stubs: {
        MockExamPanel: MockExamPanelStub,
      },
    },
  })
}

describe('MockExam Precision Zinc Studio workspace (WsMockExam)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeMock.path = '/app/mock-exam'
    routeMock.query = {}
    mountCountBySubject = { 1: 0, 4: 0 }
  })

  it('declares WsMockExam name and mounts Subject 4 lazily on demand without mounting inactive tabs eagerly', async () => {
    expect(MockExam.name).toBe('WsMockExam')

    const wrapper = mountPage()
    await nextTick()

    expect(wrapper.text()).toContain('模拟考试')
    expect(wrapper.find('[data-testid="mock-panel-subject-1"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="mock-panel-subject-4"]').exists()).toBe(false)
    expect(mountCountBySubject).toEqual({ 1: 1, 4: 0 })

    // Interact with Subject 1 state, then switch to Subject 4
    await wrapper.get('[data-testid="panel-bump-1"]').trigger('click')
    expect(wrapper.get('[data-testid="panel-bump-1"]').text()).toBe('subject-1-clicks-1')

    await wrapper.get('[data-testid="mock-exam-tab-4"]').trigger('click')
    await nextTick()

    expect(wrapper.find('[data-testid="mock-panel-subject-4"]').exists()).toBe(true)
    expect(mountCountBySubject).toEqual({ 1: 1, 4: 1 })

    // Switch back to Subject 1: preserved without remounting
    await wrapper.get('[data-testid="mock-exam-tab-1"]').trigger('click')
    await nextTick()

    expect(mountCountBySubject).toEqual({ 1: 1, 4: 1 })
    expect(wrapper.get('[data-testid="panel-bump-1"]').text()).toBe('subject-1-clicks-1')
  })

  it('navigates to records and wrong book from header shortcuts', async () => {
    const wrapper = mountPage()
    await nextTick()

    await wrapper.get('[data-testid="mock-exam-go-records"]').trigger('click')
    await wrapper.get('[data-testid="mock-exam-go-wrong-book"]').trigger('click')

    expect(routerMock.push).toHaveBeenCalledWith('/app/mock-records')
    expect(routerMock.push).toHaveBeenCalledWith('/app/wrong-book')
  })

  it('preserves active subject panel state across KeepAlive route switches', async () => {
    const activeView = ref('mock-exam')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, { include: ['WsMockExam'] }, {
            default: () =>
              activeView.value === 'mock-exam'
                ? h(MockExam, { key: 'mock-exam' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const wrapper = mount(Host, {
      attachTo: document.body,
      global: { stubs: { MockExamPanel: MockExamPanelStub } },
    })
    await nextTick()

    await wrapper.get('[data-testid="panel-bump-1"]').trigger('click')
    expect(wrapper.get('[data-testid="panel-bump-1"]').text()).toBe('subject-1-clicks-1')

    activeView.value = 'other'
    await nextTick()
    expect(wrapper.text()).toContain('other')

    activeView.value = 'mock-exam'
    await nextTick()
    expect(mountCountBySubject[1]).toBe(1)
    expect(wrapper.get('[data-testid="panel-bump-1"]').text()).toBe('subject-1-clicks-1')
  })

  it('uses overflow-x-clip (not overflow-hidden), renders TabsContent tabpanels with data-active, and scopes :has(.phase-SETUP) to active pane', async () => {
    const source = readFileSync('src/views/mock/MockExam.vue', 'utf8')
    expect(source).toContain('overflow-x-clip')
    expect(source).not.toContain('overflow-hidden')
    expect(source).toContain('.exam-shell:has([data-active="true"] .phase-SETUP)')

    const wrapper = mountPage()
    await nextTick()

    const pane1 = wrapper.get('[data-testid="mock-exam-pane-1"]')
    expect(pane1.attributes('role')).toBe('tabpanel')
    expect(pane1.attributes('data-active')).toBe('true')

    await wrapper.get('[data-testid="mock-exam-tab-4"]').trigger('click')
    await nextTick()

    const pane4 = wrapper.get('[data-testid="mock-exam-pane-4"]')
    expect(pane4.attributes('role')).toBe('tabpanel')
    expect(pane4.attributes('data-active')).toBe('true')
    expect(wrapper.get('[data-testid="mock-exam-pane-1"]').attributes('data-active')).toBeUndefined()
  })

  it('preselects SIMULATION startConfig when route.query.mode=simulation and preserves wrong-book mode', async () => {
    routeMock.query = { subject: '1', mode: 'simulation' }
    const simWrapper = mountPage()
    await nextTick()

    const simPanel = simWrapper.get('[data-testid="mock-panel-subject-1"]')
    expect(JSON.parse(simPanel.attributes('data-start-config'))).toEqual({
      subject: 1,
      mode: 'SIMULATION',
      wrongBook: false,
      boundaryMode: null,
    })

    simWrapper.unmount()

    routeMock.query = { subject: '4', mode: 'wrong-book' }
    const wbWrapper = mountPage()
    await nextTick()

    const wbPanel = wbWrapper.get('[data-testid="mock-panel-subject-4"]')
    expect(JSON.parse(wbPanel.attributes('data-start-config'))).toEqual({
      subject: 4,
      mode: 'RANDOM',
      wrongBook: true,
      boundaryMode: 'WRONG_BOOK',
    })
  })

  it('ignores non-mock-exam route query changes while KeepAlive-cached and syncs when returning', async () => {
    routeMock.path = '/app/mock-exam'
    routeMock.query = { subject: '1', mode: 'wrong-book' }
    const wrapper = mountPage()
    await nextTick()

    expect(wrapper.get('[data-testid="mock-exam-pane-1"]').attributes('data-active')).toBe('true')

    // Navigating to /app/wrong-book?subject=4 must not mutate cached MockExam's activeSubject
    routeMock.path = '/app/wrong-book'
    routeMock.query = { subject: '4', chapter: '灯光使用' }
    await nextTick()

    expect(wrapper.get('[data-testid="mock-exam-pane-1"]').attributes('data-active')).toBe('true')
    expect(wrapper.find('[data-testid="mock-panel-subject-4"]').exists()).toBe(false)

    // Returning to /app/mock-exam?subject=4&mode=simulation syncs both subject and SIMULATION config
    routeMock.path = '/app/mock-exam'
    routeMock.query = { subject: '4', mode: 'simulation' }
    await nextTick()

    expect(wrapper.get('[data-testid="mock-exam-pane-4"]').attributes('data-active')).toBe('true')
    const simPanel = wrapper.get('[data-testid="mock-panel-subject-4"]')
    expect(JSON.parse(simPanel.attributes('data-start-config'))).toEqual({
      subject: 4,
      mode: 'SIMULATION',
      wrongBook: false,
      boundaryMode: null,
    })
  })
})
