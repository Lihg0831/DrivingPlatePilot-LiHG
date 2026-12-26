import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import TrainingList from './TrainingList.vue'

const { api, chatApi, copilotApi, message, store } = vi.hoisted(() => ({
  api: {
    trainingsPage: vi.fn(),
    trainingCreate: vi.fn(),
    reportExportTrainings: vi.fn(),
    studentsOptions: vi.fn(),
    coachOptions: vi.fn(),
  },
  chatApi: {
    chatOpenDirect: vi.fn(),
    chatSendMessage: vi.fn(),
  },
  copilotApi: {
    coachTrainingCommentExpand: vi.fn(),
  },
  message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() },
  store: { isStudent: false, isCoach: true, isSchool: false, isAdmin: false },
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

vi.mock('@/api/biz', () => api)
vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(store) }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

const stubs = {
  RoleAgentShortcut: {
    props: ['suggestion'],
    template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
  },
}

beforeEach(() => {
  vi.clearAllMocks()
  Object.assign(store, { isStudent: false, isCoach: true, isSchool: false, isAdmin: false })
  api.trainingsPage.mockResolvedValue({ records: [{ id: 1 }], total: 1 })
  api.studentsOptions.mockResolvedValue([{ id: 4, nickname: '学员' }])
  api.coachOptions.mockResolvedValue([])
  api.trainingCreate.mockResolvedValue({})
})

describe('TrainingList', () => {
  it('keeps the table and retries a failed page load', async () => {
    api.trainingsPage.mockRejectedValueOnce(new Error('培训加载失败'))
    const wrapper = mount(TrainingList, { attachTo: document.body, global: { stubs } })
    await flushPromises()
    expect(wrapper.get('[data-testid="training-table"]')).toBeTruthy()
    await wrapper.get('[data-testid="trainings-retry"]').trigger('click')
    await flushPromises()
    expect(api.trainingsPage).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="trainings-retry"]').exists()).toBe(false)
  })

  it('prevents duplicate training submissions and reports failures', async () => {
    const wrapper = mount(TrainingList, { attachTo: document.body, global: { stubs } })
    await flushPromises()
    wrapper.vm.form.studentId = 4
    wrapper.vm.form.trainingDate = '2026-09-06'
    let resolveCreate
    api.trainingCreate.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const first = wrapper.vm.save()
    const second = wrapper.vm.save()
    expect(api.trainingCreate).toHaveBeenCalledTimes(1)
    resolveCreate({})
    await Promise.all([first, second])

    api.trainingCreate.mockRejectedValueOnce(new Error('保存失败'))
    await wrapper.vm.save()
    expect(message.error).toHaveBeenCalledWith('保存失败')
    expect(wrapper.vm.submitting).toBe(false)
  })
})

describe('TrainingList Precision Zinc Studio workspace (WsTrainingList)', () => {
  const wsStubs = {
    RoleAgentShortcut: {
      props: ['suggestion'],
      template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
    },
  }

  function mountWs() {
    return mount(TrainingList, { attachTo: document.body, global: { stubs: wsStubs } })
  }

  beforeEach(() => {
    vi.clearAllMocks()
    Object.assign(store, { isStudent: false, isCoach: true, isSchool: false, isAdmin: false })
    api.trainingsPage.mockResolvedValue({
      records: [
        {
          id: 1,
          studentNickname: '张学员',
          coachNickname: '李教练',
          subjectType: 'SUBJECT2',
          trainingDate: '2026-12-18',
          checkInTime: '2026-12-18 09:00:00',
          durationHours: 2,
          score: 95,
          content: '倒车入库与坡道定点停车',
        },
        {
          id: 2,
          studentNickname: '王学员',
          coachNickname: '李教练',
          subjectType: 'SUBJECT3',
          trainingDate: '2026-12-19',
          checkInTime: '2026-12-19 14:30:00',
          durationHours: 1.5,
          score: 88,
          content: '直线行驶与变更车道',
        },
      ],
      total: 12,
    })
    api.studentsOptions.mockResolvedValue([
      { id: 4, nickname: '张学员', coachNickname: '李教练' },
      { id: 5, nickname: '王学员', coachNickname: '陈教练' },
    ])
    api.coachOptions.mockResolvedValue([{ coachId: 7, nickname: '李教练', username: 'coach_li' }])
    api.trainingCreate.mockResolvedValue({})
    api.reportExportTrainings.mockResolvedValue(new Blob(['csv']))
  })

  it('registers WsTrainingList name, renders summary strip (count & minutes), WsStatusBadge, duration pill, and WsErrorBanner above table', async () => {
    expect(TrainingList.name).toBe('WsTrainingList')

    const wrapper = mountWs()
    await flushPromises()

    expect(api.trainingsPage).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis-type')).toBe('TEACHING_PLAN')

    const strip = wrapper.get('[data-testid="training-summary-strip"]')
    expect(strip.text()).toContain('2')
    expect(strip.text()).toContain('210 分钟')

    expect(wrapper.findAll('[data-slot="ws-status-badge"]').map((b) => b.text())).toEqual(['科目二', '科目三'])
    expect(wrapper.text()).toContain('120 分钟')
    expect(wrapper.text()).toContain('90 分钟')
    expect(wrapper.findAll('.tabular-nums').length).toBeGreaterThanOrEqual(4)

    api.trainingsPage.mockRejectedValueOnce(new Error('培训服务不可用'))
    await wrapper.vm.load()
    await flushPromises()

    expect(wrapper.find('.inline-error').exists()).toBe(false)
    const errorEl = wrapper.get('[data-testid="trainings-error"]').element
    const tableEl = wrapper.get('[data-testid="training-table"]').element
    expect(Boolean(errorEl.compareDocumentPosition(tableEl) & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true)
  })

  it('guards against out-of-order responses (latestLoadId) and post-unmount writes (disposed)', async () => {
    const requests = []
    api.trainingsPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountWs()
    await flushPromises()

    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 9, studentNickname: '最新培训', durationHours: 1 }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 8, studentNickname: '陈旧培训', durationHours: 2 }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].studentNickname).toBe('最新培训')
    expect(wrapper.vm.loading).toBe(false)

    const lateResolve = deferred()
    api.trainingsPage.mockReturnValueOnce(lateResolve.promise)
    const detached = mountWs()
    detached.unmount()
    lateResolve.resolve({ records: [{ id: 99, studentNickname: '卸载后培训' }], total: 1 })
    await flushPromises()
    expect(detached.vm.table.records).toEqual([])
    expect(detached.vm.loadError).toBe('')

    const lateReject = deferred()
    api.trainingsPage.mockReturnValueOnce(lateReject.promise)
    const detached2 = mountWs()
    detached2.unmount()
    lateReject.reject(new Error('卸载后错误'))
    await flushPromises()
    expect(detached2.vm.loadError).toBe('')
  })

  it('provides searchable student selector inside add-training Dialog, handles coach vs school payload, and supports KeepAlive refresh', async () => {
    const wrapper = mountWs()
    await flushPromises()

    await wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()

    const searchInput = document.body.querySelector('[data-testid="training-student-search"]')
    expect(searchInput).toBeTruthy()
    await new DOMWrapper(searchInput).setValue('王')
    expect(wrapper.vm.filteredStudents.map((s) => s.id)).toEqual([5])

    wrapper.vm.form.studentId = 5
    wrapper.vm.form.coachId = 7
    wrapper.vm.form.trainingDate = '2026-12-20'
    await wrapper.vm.save()
    expect(api.trainingCreate).toHaveBeenCalledWith(expect.not.objectContaining({ coachId: expect.anything() }))

    const handled = Object.assign(new Error('拦截器已提示'), { __handledByInterceptor: true })
    api.trainingCreate.mockRejectedValueOnce(handled)
    await wrapper.vm.save()

    Object.assign(store, { isCoach: false, isSchool: true })
    api.reportExportTrainings.mockRejectedValueOnce(handled)
    await wrapper.vm.exportTrainings()
    expect(message.error).not.toHaveBeenCalled()

    api.trainingsPage
      .mockResolvedValueOnce({ records: [{ id: 1, studentNickname: '首轮培训', subjectType: 'SUBJECT2', durationHours: 1 }], total: 1 })
      .mockResolvedValueOnce({ records: [{ id: 2, studentNickname: '后台培训', subjectType: 'SUBJECT3', durationHours: 2 }], total: 1 })

    const activeView = ref('trainings')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'trainings'
                ? h(TrainingList, { key: 'trainings' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs: wsStubs } })
    await flushPromises()
    expect(hostWrapper.text()).toContain('首轮培训')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'trainings'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台培训')
  })

  it('keeps el-date-picker inside DialogContent, preserves selected student label when filtered out, shows empty dropdown feedback, and guards auto-selection', async () => {
    const wrapper = mountWs()
    await flushPromises()

    await wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()
    await nextTick()

    const dialogContent = document.body.querySelector('[data-slot="dialog-content"]')
    expect(dialogContent).toBeTruthy()
    expect(dialogContent.className).toContain('overflow-visible')
    expect(dialogContent.querySelector('[role="group"][aria-label="培训科目"]')).toBeTruthy()

    const popperHost = dialogContent.querySelector('[data-testid="training-date-popper-host"]')
    expect(popperHost).toBeTruthy()
    const poppers = Array.from(document.body.querySelectorAll('.el-picker__popper'))
    expect(poppers.length).toBeGreaterThanOrEqual(1)
    for (const popper of poppers) {
      expect(dialogContent.contains(popper)).toBe(true)
      expect(popperHost.contains(popper)).toBe(true)
    }

    wrapper.vm.form.studentId = 4
    await nextTick()
    const studentTrigger = dialogContent.querySelector('[data-testid="training-field-studentId"]')
    expect(studentTrigger.textContent).toContain('张学员（李教练）')

    const searchInput = dialogContent.querySelector('[data-testid="training-student-search"]')
    await new DOMWrapper(searchInput).setValue('不存在的关键词')
    await nextTick()
    expect(wrapper.vm.filteredStudents).toEqual([])
    expect(studentTrigger.textContent).toContain('张学员（李教练）')
    expect(studentTrigger.textContent).not.toContain('请选择学员')

    studentTrigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    await nextTick()
    const emptyStudent = document.body.querySelector('[data-testid="training-student-empty"]')
    expect(emptyStudent).toBeTruthy()
    expect(emptyStudent.textContent).toContain('未找到匹配学员')
    studentTrigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await nextTick()

    Object.assign(store, { isCoach: false, isSchool: true })
    api.studentsOptions.mockResolvedValueOnce([])
    api.coachOptions.mockResolvedValueOnce([])
    await wrapper.vm.loadOptions()
    await flushPromises()
    await nextTick()

    const coachTrigger = dialogContent.querySelector('[data-testid="training-field-coachId"]')
    coachTrigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    await nextTick()
    const emptyCoach = document.body.querySelector('[data-testid="training-coach-empty"]')
    expect(emptyCoach).toBeTruthy()
    expect(emptyCoach.textContent).toContain('暂无可选教练')

    wrapper.vm.dlg = false
    await nextTick()

    Object.assign(store, { isCoach: true, isSchool: false })
    api.studentsOptions.mockRejectedValueOnce(new Error('学员加载失败'))
    await wrapper.vm.openDlg()
    await flushPromises()
    expect(wrapper.vm.form.studentId).toBeNull()

    api.studentsOptions.mockResolvedValueOnce([{ id: 42, nickname: '唯一学员' }])
    await wrapper.vm.loadOptions()
    await flushPromises()
    expect(wrapper.vm.form.studentId).toBe(42)

    wrapper.vm.dlg = false
    await nextTick()
    const staleReq = deferred()
    api.studentsOptions.mockReturnValueOnce(staleReq.promise)
    const openPromise = wrapper.vm.openDlg()
    await nextTick()
    wrapper.vm.dlg = false
    await nextTick()
    staleReq.resolve([{ id: 88, nickname: '关闭后到达的学员' }])
    await openPromise
    expect(wrapper.vm.form.studentId).toBeNull()
  })

  it('expands AI training comment into form.content (maxlength=512 + counter), keeps syncImToStudent outside trainingCreate payload, snapshots before save, and gracefully handles IM sync success/failure (#7A)', async () => {
    api.studentsOptions.mockResolvedValue([
      { id: 4, userId: 401, nickname: '张学员', coachNickname: '李教练' },
      { id: 5, nickname: '无账号学员', coachNickname: '李教练' },
    ])
    copilotApi.coachTrainingCommentExpand.mockResolvedValueOnce({
      content: '本次倒库点位精准，下节课强化坡道半联动控制。',
      nextFocus: ['坡道半联动'],
      imMessageDraft: '张学员今天倒库很稳，下节课我们重点巩固半坡起步！',
      source: 'LLM',
    })
    chatApi.chatOpenDirect.mockResolvedValueOnce({ id: 901 })
    chatApi.chatSendMessage.mockResolvedValueOnce({ id: 1001 })

    const wrapper = mountWs()
    await flushPromises()
    await wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()

    const dialog = document.body.querySelector('[data-slot="dialog-content"]')
    const textarea = dialog.querySelector('[data-testid="training-field-content"]')
    expect(textarea.getAttribute('maxlength')).toBe('512')
    expect(textarea.getAttribute('rows')).toBe('3')
    expect(dialog.querySelector('[data-testid="training-content-counter"]').textContent).toContain('0 / 512')

    // Checkbox hidden when student has no userId
    wrapper.vm.form.studentId = 5
    await nextTick()
    expect(dialog.querySelector('[data-testid="training-sync-im-checkbox"]')).toBeNull()

    // Select student with userId -> checkbox appears, default unchecked
    wrapper.vm.form.studentId = 4
    wrapper.vm.form.trainingDate = '2026-12-26'
    await nextTick()
    const checkbox = dialog.querySelector('[data-testid="training-sync-im-checkbox"]')
    expect(checkbox).not.toBeNull()
    expect(checkbox.checked).toBe(false)

    // Use AI helper to expand comment
    dialog.querySelector('[data-testid="ai-comment-tag-倒库点位稳"]').click()
    await nextTick()
    dialog.querySelector('[data-testid="ai-comment-expand-btn"]').click()
    await flushPromises()
    await nextTick()

    expect(wrapper.vm.form.content).toBe('本次倒库点位精准，下节课强化坡道半联动控制。')
    expect(wrapper.vm.aiImDraft).toBe('张学员今天倒库很稳，下节课我们重点巩固半坡起步！')

    // Opt in to IM sync and save -> payload MUST NOT include syncImToStudent or aiImDraft
    wrapper.vm.syncImToStudent = true
    await wrapper.vm.save()
    await flushPromises()

    expect(api.trainingCreate).toHaveBeenCalledTimes(1)
    const sentPayload = api.trainingCreate.mock.calls[0][0]
    expect(sentPayload).not.toHaveProperty('syncImToStudent')
    expect(sentPayload).not.toHaveProperty('aiImDraft')
    expect(chatApi.chatOpenDirect).toHaveBeenCalledWith(401, { silentError: true })
    expect(chatApi.chatSendMessage).toHaveBeenCalledWith(
      901,
      expect.objectContaining({
        clientMsgId: expect.any(String),
        msgType: 'TEXT',
        content: '张学员今天倒库很稳，下节课我们重点巩固半坡起步！',
      }),
      { silentError: true },
    )
    expect(message.success).toHaveBeenCalledTimes(1)
    expect(message.success).toHaveBeenCalledWith('培训已保存，并已同步发送课堂评语给学员')
    expect(wrapper.vm.syncImToStudent).toBe(false)

    // IM failure after trainingCreate succeeds -> single warning toast, training stays saved & dialog closes
    message.success.mockClear()
    message.warning.mockClear()
    chatApi.chatOpenDirect.mockRejectedValueOnce(new Error('IM 离线'))
    await wrapper.vm.openDlg()
    await flushPromises()
    wrapper.vm.form.studentId = 4
    wrapper.vm.form.trainingDate = '2026-12-26'
    wrapper.vm.form.content = '手工录入评语'
    wrapper.vm.syncImToStudent = true
    await wrapper.vm.save()
    await flushPromises()

    expect(api.trainingCreate).toHaveBeenCalledTimes(2)
    expect(message.success).not.toHaveBeenCalled()
    expect(message.warning).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.dlg).toBe(false)
  })
})
