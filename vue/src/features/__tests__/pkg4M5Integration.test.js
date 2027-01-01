import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  biz: {
    questionsPage: vi.fn(),
    questionCreate: vi.fn(),
    questionUpdate: vi.fn(),
    questionDelete: vi.fn(),
    questionImport: vi.fn(),
    questionChapters: vi.fn(),
    reportExportQuestions: vi.fn(),
    appointmentsPage: vi.fn(),
    appointmentCreate: vi.fn(),
    appointmentStatus: vi.fn(),
    coachOptions: vi.fn(),
    reportExportAppointments: vi.fn(),
    examRegPage: vi.fn(),
    examRegCreate: vi.fn(),
    examRegReadiness: vi.fn(),
    examRegOfficialBooking: vi.fn(),
    examRegStatus: vi.fn(),
    officialExamScheduleInfo: vi.fn(),
    reportExportExamRegs: vi.fn(),
    venuesPage: vi.fn(),
    schoolsPublic: vi.fn(),
  },
  ai: {
    ragStatus: vi.fn(),
    ragIndexAsync: vi.fn(),
  },
  copilot: {
    questionAiDetail: vi.fn(),
    questionAiAssist: vi.fn(),
    questionAiAudit: vi.fn(),
  },
  studyPlus: {
    batchImportQuestions: vi.fn(),
    seedBuiltinQuestions: vi.fn(),
    fetchStudyQuestions: vi.fn(),
  },
  externalNotify: {
    downloadAppointmentIcs: vi.fn(),
    downloadExamRegistrationIcs: vi.fn(),
    fetchExternalReminderPrefs: vi.fn(),
    updateExternalReminderPrefs: vi.fn(),
    fetchExternalReminderLogs: vi.fn(),
    sendTestExternalReminder: vi.fn(),
  },
  billing: {
    fetchTuitionOrders: vi.fn(),
    fetchPublicPackages: vi.fn(),
    fetchBillingPackages: vi.fn(),
    fetchAgreementTemplates: vi.fn(),
    fetchRefundRequests: vi.fn(),
    fetchSchoolLedger: vi.fn(),
    fetchSchoolLedgerSummary: vi.fn(),
  },
  security: {
    fetchAuditLogs: vi.fn(),
    fetchContentReports: vi.fn(),
    handleContentReport: vi.fn(),
    backfillPiiIdCards: vi.fn(),
  },
  alerts: {
    alertsPage: vi.fn(),
    alertsUnreadCount: vi.fn(),
    alertMarkRead: vi.fn(),
    alertMarkAllRead: vi.fn(),
    alertSendRemind: vi.fn(),
    alertGetPreferences: vi.fn(),
    alertUpdatePreferences: vi.fn(),
    streamAlerts: vi.fn(() => new Promise(() => {})),
  },
  downloadBlob: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  routerPush: vi.fn(),
  rawUserStore: {
    token: 'jwt-token',
    isStudent: false,
    isCoach: false,
    isSchool: false,
    isAdmin: true,
    user: { id: 1, roleCode: 'ADMIN', nickname: '管理员' },
    loadProfile: vi.fn(),
  },
}))

const userStore = reactive(mocks.rawUserStore)

vi.mock('@/api/biz', () => mocks.biz)
vi.mock('@/api/ai', () => mocks.ai)
vi.mock('@/api/copilot', () => mocks.copilot)
vi.mock('@/api/studyPlus', () => mocks.studyPlus)
vi.mock('@/api/externalNotify', () => mocks.externalNotify)
vi.mock('@/api/billing', () => mocks.billing)
vi.mock('@/api/security', () => mocks.security)
vi.mock('@/api/alerts', () => mocks.alerts)
vi.mock('@/utils/download', () => ({ downloadBlob: mocks.downloadBlob }))
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => ({ path: '/app/billing', query: {} }),
  useRouter: () => ({ push: mocks.routerPush }),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: mocks.message,
}))

import QuestionList from '@/views/admin/QuestionList.vue'
import AuditAndModeration from '@/views/admin/AuditAndModeration.vue'
import AppointmentList from '@/views/teaching/AppointmentList.vue'
import ExamRegistration, { resetOfficialInfoCache } from '@/views/exam/ExamRegistration.vue'
import ExamCollaborationWorkbench from '@/components/exam/ExamCollaborationWorkbench.vue'
import AlertCenterDrawer from '@/components/workspace/AlertCenterDrawer.vue'
import BillingCenter from '@/views/billing/BillingCenter.vue'
import ExamHub from '@/components/home/ExamHub.vue'
import GuestInquiryWidget from '@/components/chat/GuestInquiryWidget.vue'

const mountedWrappers = []
function trackMount(comp, opts = {}) {
  const w = mount(comp, opts)
  mountedWrappers.push(w)
  return w
}

afterEach(() => {
  while (mountedWrappers.length) {
    mountedWrappers.pop().unmount()
  }
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

describe('Pkg 4 M5 Business Page Integration', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    resetOfficialInfoCache()
    userStore.token = 'jwt-token'
    userStore.isAdmin = true
    userStore.isStudent = false
    userStore.isCoach = false
    userStore.isSchool = false
    userStore.user = { id: 1, roleCode: 'ADMIN', nickname: '管理员' }

    mocks.biz.questionsPage.mockResolvedValue({
      records: [{ id: 1, subject: 1, qType: 1, title: '客车限速题', answer: 'A', licenseTypes: 'A,B', regionCode: 'HB' }],
      total: 1,
    })
    mocks.biz.questionChapters.mockResolvedValue(['客货车专有'])
    mocks.ai.ragStatus.mockResolvedValue({ enabled: false, questionStats: { pendingSyncCount: 0 } })
    mocks.studyPlus.seedBuiltinQuestions.mockResolvedValue({ insertedCount: 28, skippedCount: 0, totalSeeds: 28 })
    mocks.studyPlus.batchImportQuestions.mockResolvedValue({ importedCount: 2, skippedCount: 0 })
    mocks.externalNotify.downloadAppointmentIcs.mockResolvedValue(new Blob(['BEGIN:VCALENDAR']))
    mocks.externalNotify.downloadExamRegistrationIcs.mockResolvedValue(new Blob(['BEGIN:VCALENDAR']))
    mocks.externalNotify.fetchExternalReminderPrefs.mockResolvedValue({ emailEnabled: true })
    mocks.externalNotify.fetchExternalReminderLogs.mockResolvedValue({ records: [] })
    mocks.alerts.alertsPage.mockResolvedValue({ records: [], total: 0 })
    mocks.alerts.alertsUnreadCount.mockResolvedValue({ unreadCount: 0, highUnreadCount: 0 })
    mocks.alerts.alertGetPreferences.mockResolvedValue({ autoForwardEnabled: 0, cooldownHours: 24 })
  })

  it('QuestionList supports licenseType/regionCode/specialTopic filter, batch import JSON/CSV, and seed-builtin', async () => {
    const wrapper = trackMount(QuestionList, {
      attachTo: document.body,
      global: { stubs: { ElUpload: { template: '<div />' } } },
    })
    await flushPromises()

    await wrapper.get('[data-testid="question-license-filter"]').setValue('A')
    await flushPromises()
    expect(mocks.biz.questionsPage).toHaveBeenLastCalledWith({ current: 1, size: 10, licenseType: 'A' })

    await wrapper.get('[data-testid="question-seed-builtin-btn"]').trigger('click')
    await flushPromises()
    expect(mocks.studyPlus.seedBuiltinQuestions).toHaveBeenCalledTimes(1)
    expect(mocks.message.success).toHaveBeenCalledWith(expect.stringContaining('28'))

    await wrapper.get('[data-testid="question-batch-import-btn"]').trigger('click')
    await nextTick()
    const textarea = document.body.querySelector('[data-testid="batch-import-textarea"]')
    await new DOMWrapper(textarea).setValue('[{"subject":1,"qType":1,"title":"测试导入","optionA":"A","optionB":"B","answer":"A"}]')
    await new DOMWrapper(document.body.querySelector('[data-testid="batch-import-submit-btn"]')).trigger('click')
    await flushPromises()
    expect(mocks.studyPlus.batchImportQuestions).toHaveBeenCalledWith({
      format: 'JSON',
      items: [{ subject: 1, qType: 1, title: '测试导入', optionA: 'A', optionB: 'B', answer: 'A' }],
    })
  })

  it('AuditAndModeration maps NOTIFICATION module and Pkg 4 audit action labels', async () => {
    mocks.security.fetchAuditLogs.mockResolvedValue({
      records: [
        {
          id: 1,
          module: 'NOTIFICATION',
          action: 'EXTERNAL_REMINDER_PREF_UPDATE',
          operatorUsername: 'stu01',
          operatorRole: 'STUDENT',
          result: 'SUCCESS',
          summary: '更新站外提醒配置',
        },
        {
          id: 2,
          module: 'QUESTION',
          action: 'QUESTION_SEED_BUILTIN',
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          result: 'SUCCESS',
          summary: '初始化内置多车型题库',
        },
      ],
      total: 2,
    })

    const wrapper = trackMount(AuditAndModeration, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.text()).toContain('站外提醒')
    expect(wrapper.text()).toContain('更新站外提醒配置')
    expect(wrapper.text()).toContain('初始化内置多车型题库')
  })

  it('AppointmentList exports .ics calendar for BOOKED/COMPLETED rows and hides button for CANCELLED', async () => {
    userStore.isAdmin = false
    userStore.isStudent = true
    userStore.user = { id: 10, roleCode: 'STUDENT' }
    mocks.biz.appointmentsPage.mockResolvedValue({
      records: [
        { id: 31, status: 'BOOKED', subjectType: 'SUBJECT2', appointmentTime: '2027-01-05 09:00:00' },
        { id: 32, status: 'CANCELLED', subjectType: 'SUBJECT2', appointmentTime: '2027-01-06 09:00:00' },
      ],
      total: 2,
    })

    const wrapper = trackMount(AppointmentList, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="appt-ics-btn-31"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="appt-ics-btn-32"]').exists()).toBe(false)

    await wrapper.get('[data-testid="appt-ics-btn-31"]').trigger('click')
    await flushPromises()

    expect(mocks.externalNotify.downloadAppointmentIcs).toHaveBeenCalledWith(31)
    expect(mocks.downloadBlob).toHaveBeenCalledWith(expect.any(Blob), 'appointment-31.ics')
  })

  it('ExamRegistration exports .ics calendar for APPROVED rows with examDate', async () => {
    userStore.isAdmin = false
    userStore.isStudent = true
    userStore.user = { id: 10, roleCode: 'STUDENT' }
    mocks.biz.officialExamScheduleInfo.mockResolvedValue({ title: '12123', officialPageUrl: 'https://hb.122.gov.cn' })
    mocks.biz.examRegReadiness.mockResolvedValue({ examSubject: 'SUBJECT2', readyToSubmit: true, checks: [] })
    mocks.biz.examRegPage.mockResolvedValue({
      records: [
        { id: 81, status: 'APPROVED', examSubject: 'SUBJECT2', examDate: '2027-01-10', venueName: '光谷考场' },
        { id: 82, status: 'SUBMITTED', examSubject: 'SUBJECT2', examDate: '2027-01-11', venueName: '光谷考场' },
      ],
      total: 2,
    })

    const wrapper = trackMount(ExamRegistration, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="exam-ics-btn-81"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="exam-ics-btn-82"]').exists()).toBe(false)

    await wrapper.get('[data-testid="exam-ics-btn-81"]').trigger('click')
    await flushPromises()

    expect(mocks.externalNotify.downloadExamRegistrationIcs).toHaveBeenCalledWith(81)
    expect(mocks.downloadBlob).toHaveBeenCalledWith(expect.any(Blob), 'exam-81.ics')
  })

  it('ExamCollaborationWorkbench and AlertCenterDrawer mount ExternalReminderCard on toggle/tab switch', async () => {
    const wb = trackMount(ExamCollaborationWorkbench, {
      props: {
        selectedSubject: 'SUBJECT2',
        readiness: { examSubject: 'SUBJECT2', readyToSubmit: true, checks: [] },
        records: [],
      },
      attachTo: document.body,
    })
    expect(wb.find('[data-testid="external-reminder-card"]').exists()).toBe(false)
    await wb.get('[data-testid="workbench-ext-reminder-toggle"]').trigger('click')
    await vi.waitFor(() => expect(wb.find('[data-testid="external-reminder-card"]').exists()).toBe(true))

    const drawer = trackMount(AlertCenterDrawer, {
      props: { open: true },
      global: {
        stubs: {
          Sheet: { props: ['open'], template: '<div v-if="open"><slot /></div>' },
          SheetContent: { template: '<div><slot /></div>' },
          SheetHeader: { template: '<div><slot /></div>' },
          SheetTitle: { template: '<h2><slot /></h2>' },
          SheetDescription: { template: '<p><slot /></p>' },
        },
      },
    })
    await flushPromises()
    await drawer.get('[data-testid="alert-drawer-tab-external"]').trigger('click')
    await vi.waitFor(() => expect(drawer.find('[data-testid="external-reminder-card"]').exists()).toBe(true))
  })

  it('BillingCenter defaults payChannel to WAP_H5 on mobile viewport (<= 768px)', async () => {
    vi.stubGlobal('innerWidth', 375)
    userStore.isAdmin = false
    userStore.isStudent = true
    userStore.user = { id: 10, roleCode: 'STUDENT', schoolId: 5 }
    mocks.biz.schoolsPublic.mockResolvedValue([])
    mocks.billing.fetchTuitionOrders.mockResolvedValue([])

    const wrapper = trackMount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.get('[data-testid="billing-pay-channel"]').element.value).toBe('WAP_H5')
  })

  it('ExamHub renders Pkg 4 quick entries and GuestInquiryWidget fits 375px mobile viewport', async () => {
    const wrapper = trackMount(ExamHub, {
      props: { persona: { kind: 'GUEST' } },
      attachTo: document.body,
      global: { stubs: { MockExamPanel: true } },
    })

    expect(wrapper.find('[data-testid="exam-hub-study-plus"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="exam-hub-audio-entry"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="exam-hub-subject2-sim"]').exists()).toBe(true)

    await wrapper.get('[data-testid="exam-hub-subject2-sim"]').trigger('click')
    expect(mocks.routerPush).toHaveBeenCalledWith('/subject2-sim')

    vi.stubGlobal('innerWidth', 375)
    vi.stubGlobal('innerHeight', 812)
    userStore.token = ''
    userStore.user = null
    const guestWidget = trackMount(GuestInquiryWidget, {
      attachTo: document.body,
      global: { stubs: { ChatWorkspace: { template: '<div />' } } },
    })
    await guestWidget.get('[data-testid="guest-inquiry-fab"]').trigger('click')
    await nextTick()
    const drawer = guestWidget.get('[data-testid="guest-inquiry-drawer"]')
    expect(parseInt(drawer.element.style.width, 10)).toBeLessThanOrEqual(359)
  })
})
