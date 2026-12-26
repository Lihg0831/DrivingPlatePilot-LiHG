import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'
import GuestInquiryWidget from '@/components/chat/GuestInquiryWidget.vue'
import AppointmentList from '@/views/teaching/AppointmentList.vue'
import WrongBook from '@/views/mock/WrongBook.vue'
import AlertCenterDrawer from '@/components/workspace/AlertCenterDrawer.vue'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'

const { bizApi, chatApi, alertApi, message, routerMock, routeMock, userStoreState } = vi.hoisted(() => ({
  bizApi: {
    appointmentsPage: vi.fn(),
    appointmentCreate: vi.fn(),
    appointmentStatus: vi.fn(),
    coachOptions: vi.fn(),
    reportExportAppointments: vi.fn(),
    wrongBookPage: vi.fn(),
    wrongBookDelete: vi.fn(),
  },
  chatApi: {
    chatCreateOrRenewGuest: vi.fn(),
    chatClaimGuest: vi.fn(),
    chatIssueWsTicket: vi.fn(),
    chatListContacts: vi.fn(),
    chatListConversations: vi.fn(),
    chatOpenDirect: vi.fn(),
    chatOpenGuestInquiry: vi.fn(),
    chatListMessages: vi.fn(),
    chatListMessagesAround: vi.fn(),
    chatSendMessage: vi.fn(),
    chatRecallMessage: vi.fn(),
    chatToggleReaction: vi.fn(),
    chatMarkRead: vi.fn(),
    chatGroupReadDetails: vi.fn(),
    chatForwardMessage: vi.fn(),
    chatSearchMessages: vi.fn(),
    chatUpdateSettings: vi.fn(),
    chatUpdateAnnouncement: vi.fn(),
    chatToggleEssence: vi.fn(),
    chatListEssences: vi.fn(),
    chatListMembers: vi.fn(),
    chatGetSuggestions: vi.fn(),
  },
  alertApi: {
    alertsPage: vi.fn(),
    alertsUnreadCount: vi.fn(),
    alertMarkRead: vi.fn(),
    alertMarkAllRead: vi.fn(),
    alertSendRemind: vi.fn(),
    alertGetPreferences: vi.fn(),
    alertUpdatePreferences: vi.fn(),
    streamAlerts: vi.fn(() => new Promise(() => {})),
  },
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  routerMock: { push: vi.fn(), replace: vi.fn() },
  routeMock: { path: '/app/wrong-book', query: {} },
  userStoreState: {
    token: 'stu-token',
    user: { id: 10, nickname: '林同学', roleCode: 'STUDENT' },
    isStudent: true,
    isCoach: false,
    isSchool: false,
    isAdmin: false,
  },
}))

const reactiveUserStore = reactive(userStoreState)
const reactiveRoute = reactive(routeMock)

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/alerts', () => alertApi)
vi.mock('@/api/feedback', () => ({
  feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0 }),
  feedbackListMine: vi.fn().mockResolvedValue({ records: [], total: 0 }),
  feedbackAdminInbox: vi.fn().mockResolvedValue({ records: [], total: 0 }),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactiveUserStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => reactiveRoute,
  useRouter: () => routerMock,
}))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))

const dialogStub = {
  template: '<div v-if="modelValue" role="dialog"><slot /></div>',
  props: { modelValue: Boolean, appendToBody: Boolean },
}

const sheetStubs = {
  Sheet: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open" data-stub-sheet><slot /></div>',
  },
  SheetContent: { template: '<div data-testid="alert-center-drawer"><slot /></div>' },
  SheetHeader: { template: '<div><slot /></div>' },
  SheetTitle: { template: '<h2><slot /></h2>' },
  SheetDescription: { template: '<p><slot /></p>' },
  RemindDialog: true,
  Switch: true,
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  resetAlertCenterState()
  setActivePinia(createPinia())
  Object.assign(reactiveUserStore, {
    token: 'stu-token',
    user: { id: 10, nickname: '林同学', roleCode: 'STUDENT' },
    isStudent: true,
    isCoach: false,
    isSchool: false,
    isAdmin: false,
  })
  reactiveRoute.path = '/app/wrong-book'
  reactiveRoute.query = {}
  chatApi.chatCreateOrRenewGuest.mockResolvedValue({
    guestId: 'g-1',
    guestToken: 'guest-tok-1',
    displayName: '游客1234',
  })
  chatApi.chatIssueWsTicket.mockRejectedValue(new Error('offline in test'))
  chatApi.chatListConversations.mockResolvedValue([])
  chatApi.chatListMessages.mockResolvedValue([])
  chatApi.chatGetSuggestions.mockResolvedValue({ perspective: 'ASKER', source: 'COLD_START', suggestions: [] })
  chatApi.chatMarkRead.mockResolvedValue(null)
})

afterEach(() => {
  resetAlertCenterState()
})

enableAutoUnmount(afterEach)

describe('Chat full-site integration (Task 11)', () => {
  it('routes coach ranking inquiry and school detail inquiry with schoolId/coachId attribution', async () => {
    const wrapper = mount(SchoolDiscoverySection, {
      props: {
        coachRank: [
          { coachId: 42, coachName: '王教练', schoolId: 7, schoolName: '安心驾校', ratingAvg: 4.9, ratingCount: 22 },
        ],
        detailVisible: true,
        schoolDetail: {
          id: 7,
          name: '安心驾校',
          shortName: '安心',
          city: '武汉',
          coaches: [{ coachId: 42, nickname: '王教练', specialty: '科目二', ratingAvg: 4.9, ratingCount: 22 }],
        },
      },
      global: { stubs: { ElDialog: dialogStub } },
    })

    await wrapper.get('[data-testid="coach-rank-inquire-42"]').trigger('click')
    expect(wrapper.emitted('inquire-school')?.[0]).toEqual([{ schoolId: 7, coachId: 42 }])

    await wrapper.get('[data-testid="school-detail-inquire-btn"]').trigger('click')
    expect(wrapper.emitted('inquire-school')?.[1]).toEqual([{ schoolId: 7, coachId: null }])
  })

  it('opens GuestInquiryWidget floating drawer and initiates school inquiry with coach attribution', async () => {
    Object.assign(reactiveUserStore, { token: '', user: null, isStudent: false })
    chatApi.chatOpenGuestInquiry.mockResolvedValue({
      id: 700,
      convType: 'GUEST_INQUIRY',
      title: '安心驾校',
      status: 'ACTIVE',
      membershipStatus: 'ACTIVE',
      schoolId: 7,
    })

    const wrapper = mount(GuestInquiryWidget, {
      global: {
        plugins: [createPinia()],
        stubs: {
          ChatWorkspace: { template: '<div data-testid="guest-chat-workspace" />' },
        },
      },
    })

    expect(wrapper.find('[data-testid="guest-inquiry-fab"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="guest-inquiry-drawer"]').exists()).toBe(false)

    await wrapper.vm.openSchoolInquiry({ schoolId: 7, coachId: 42 })
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-testid="guest-inquiry-drawer"]').exists()).toBe(true)
    expect(chatApi.chatOpenGuestInquiry).toHaveBeenCalledWith({
      schoolId: 7,
      coachId: 42,
      sendContextCard: true,
    })
  })

  it('shows contact button on AppointmentList only for bound coach or active BOOKED/CHECKED_IN rows and sends CARD_APPOINTMENT', async () => {
    bizApi.appointmentsPage.mockResolvedValue({
      records: [
        { id: 101, coachId: 1, coachUserId: 201, coachNickname: '绑定张教练', boundRelation: true, subjectType: 'SUBJECT2', status: 'COMPLETED', appointmentTime: '2026-12-20 09:00:00' },
        { id: 102, coachId: 2, coachUserId: 202, coachNickname: '临时李教练', boundRelation: false, subjectType: 'SUBJECT2', status: 'BOOKED', appointmentTime: '2026-12-21 10:00:00' },
        { id: 103, coachId: 3, coachUserId: 203, coachNickname: '历史王教练', boundRelation: false, subjectType: 'SUBJECT3', status: 'COMPLETED', appointmentTime: '2026-12-10 11:00:00' },
      ],
      total: 3,
    })
    chatApi.chatOpenDirect.mockResolvedValue({ id: 810, title: '临时李教练' })
    chatApi.chatSendMessage.mockResolvedValue({ id: 910, msgType: 'CARD_APPOINTMENT' })

    const wrapper = mount(AppointmentList, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="appt-contact-101"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="appt-contact-102"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="appt-contact-103"]').exists()).toBe(false)

    await wrapper.get('[data-testid="appt-contact-102"]').trigger('click')
    await flushPromises()

    expect(chatApi.chatOpenDirect).toHaveBeenCalledWith(202)
    expect(chatApi.chatSendMessage).toHaveBeenCalledWith(
      810,
      expect.objectContaining({
        msgType: 'CARD_APPOINTMENT',
        payload: { appointmentId: 102 },
      }),
    )
    expect(routerMock.push).toHaveBeenCalledWith({ path: '/app/messages', query: { convId: '810' } })
  })

  it('sends CARD_WRONG_QUESTION from WrongBook «问问教练» to bound coach chat', async () => {
    bizApi.wrongBookPage.mockResolvedValue({
      records: [
        {
          wrong: { id: 21, questionId: 501, wrongTimes: 3, lastWrongAt: '2026-12-20 09:00:00' },
          question: { id: 501, subject: 1, title: '高速公路遇浓雾怎么办？', answer: 'A' },
        },
      ],
      total: 1,
    })
    chatApi.chatListContacts.mockResolvedValue([
      { userId: 301, displayName: '张教练', roleCode: 'COACH', relationTag: '绑定教练' },
    ])
    chatApi.chatOpenDirect.mockResolvedValue({ id: 820, title: '张教练' })
    chatApi.chatSendMessage.mockResolvedValue({ id: 920, msgType: 'CARD_WRONG_QUESTION' })

    const wrapper = mount(WrongBook, { attachTo: document.body })
    await flushPromises()

    await wrapper.get('[data-testid="wrong-book-ask-coach-21"]').trigger('click')
    await flushPromises()

    expect(chatApi.chatOpenDirect).toHaveBeenCalledWith(301)
    expect(chatApi.chatSendMessage).toHaveBeenCalledWith(
      820,
      expect.objectContaining({
        msgType: 'CARD_WRONG_QUESTION',
        payload: { questionId: 501 },
      }),
    )
    expect(routerMock.push).toHaveBeenCalledWith({ path: '/app/messages', query: { convId: '820' } })
  })

  it('renders PLATFORM_FEEDBACK alert in AlertCenterDrawer and navigates to feedback detail', async () => {
    Object.assign(reactiveUserStore, {
      token: 'admin-tok',
      user: { id: 1, nickname: '系统管理员', roleCode: 'ADMIN' },
      isStudent: false,
      isAdmin: true,
    })
    alertApi.alertsUnreadCount.mockResolvedValue({ unreadCount: 1, highUnreadCount: 0 })
    alertApi.alertsPage.mockResolvedValue({
      records: [
        {
          id: 601,
          alertType: 'PLATFORM_FEEDBACK',
          severity: 'MEDIUM',
          title: '新平台反馈：预约功能建议',
          content: '学员提交了个性化反馈',
          actionPath: '/app/messages?tab=feedback&feedbackId=88',
          status: 'UNREAD',
          createTime: '2026-12-25 11:00:00',
        },
      ],
      total: 1,
    })
    alertApi.alertMarkRead.mockResolvedValue(null)

    const wrapper = mount(AlertCenterDrawer, {
      props: { open: false },
      global: { stubs: sheetStubs },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    expect(wrapper.text()).toContain('平台反馈')
    expect(wrapper.get('[data-testid="alert-item"]').text()).toContain('平台反馈通知')

    await wrapper.get('[data-testid="alert-item-goto"]').trigger('click')
    await flushPromises()

    expect(routerMock.push).toHaveBeenCalledWith('/app/messages?tab=feedback&feedbackId=88')
  })
})
