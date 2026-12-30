import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import TeachingOps from './TeachingOps.vue'
import ExamCollaborationWorkbench from '@/components/exam/ExamCollaborationWorkbench.vue'
import { appChildRoutes } from '@/router/routes'

const { bizApi, opsApi, message, store } = vi.hoisted(() => ({
  bizApi: {
    coachOptions: vi.fn(),
    schoolsPage: vi.fn(),
  },
  opsApi: {
    fetchCoachSchedules: vi.fn(),
    saveCoachSchedules: vi.fn(),
    fetchCoachLeaves: vi.fn(),
    submitCoachLeave: vi.fn(),
    reviewCoachLeave: vi.fn(),
    cancelCoachLeave: vi.fn(),
    fetchVehicles: vi.fn(),
    createVehicle: vi.fn(),
    updateVehicle: vi.fn(),
    updateVehicleStatus: vi.fn(),
    deleteVehicle: vi.fn(),
    fetchSchoolExamPolicy: vi.fn(),
    updateSchoolExamPolicy: vi.fn(),
  },
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  store: { isAdmin: false, isSchool: true, isCoach: false, isStudent: false },
}))

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/teachingOps', () => opsApi)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(store) }))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('TeachingOps (WsTeachingOps) & 162 Decree UI', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    Object.assign(store, { isAdmin: false, isSchool: true, isCoach: false, isStudent: false })
    bizApi.coachOptions.mockResolvedValue([{ coachId: 20, nickname: '李教练' }])
    bizApi.schoolsPage.mockResolvedValue({
      records: [
        { id: 10, name: '阳光驾校' },
        { id: 20, name: '光谷驾校' },
      ],
      total: 2,
    })
    opsApi.fetchCoachSchedules.mockResolvedValue([
      { id: 1, coachId: 20, dayOfWeek: 1, startTime: '08:00:00', endTime: '12:00:00', slotMinutes: 120, enabled: 1 },
    ])
    opsApi.saveCoachSchedules.mockResolvedValue([])
    opsApi.fetchCoachLeaves.mockResolvedValue([
      {
        id: 11,
        coachId: 20,
        leaveStart: '2027-01-05T08:00:00',
        leaveEnd: '2027-01-05T12:00:00',
        reason: '体检调休',
        status: 'PENDING',
      },
    ])
    opsApi.reviewCoachLeave.mockResolvedValue({ leave: { id: 11, status: 'APPROVED' }, affectedAppointmentCount: 2 })
    opsApi.fetchVehicles.mockResolvedValue([
      {
        id: 50,
        plateNo: '鄂A8899学',
        modelName: '大众新桑塔纳',
        transmissionType: 'C1',
        coachId: 20,
        status: 'AVAILABLE',
        inspectionExpireDate: '2027-06-01',
        insuranceExpireDate: '2027-07-01',
      },
    ])
    opsApi.createVehicle.mockResolvedValue({ id: 51, plateNo: '鄂A9900学' })
    opsApi.fetchSchoolExamPolicy.mockResolvedValue({
      schoolId: 10,
      minHoursSubject2: 14.0,
      minHoursSubject3: 22.0,
      platformDefaultMinHoursSubject2: 16.0,
      platformDefaultMinHoursSubject3: 24.0,
      strictHoursEnforcement: false,
      permitValidityYears: 3,
      maxPracticalAttempts: 5,
    })
    opsApi.updateSchoolExamPolicy.mockResolvedValue({})
  })

  it('registers /app/teaching-ops in 教学与招生 directly between trainings and venues', () => {
    const trainingsIdx = appChildRoutes.findIndex((r) => r.path === 'trainings')
    const teachingOpsIdx = appChildRoutes.findIndex((r) => r.path === 'teaching-ops')
    const venuesIdx = appChildRoutes.findIndex((r) => r.path === 'venues')

    expect(teachingOpsIdx).toBe(trainingsIdx + 1)
    expect(venuesIdx).toBe(teachingOpsIdx + 1)
    expect(appChildRoutes[teachingOpsIdx]).toMatchObject({
      path: 'teaching-ops',
      name: 'TeachingOps',
      meta: {
        title: '排班与车队',
        roles: ['ADMIN', 'SCHOOL', 'COACH'],
        group: '教学与招生',
        icon: 'Wrench',
      },
    })
  })

  it('allows SCHOOL to edit schedules, approve leaves with conflict warning, manage vehicles, and save 162 exam policy', async () => {
    expect(TeachingOps.name).toBe('WsTeachingOps')
    const wrapper = mount(TeachingOps, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.find('[data-testid="tab-exam-policy"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-testid="schedule-slot-row"]')).toHaveLength(1)

    await wrapper.get('[data-testid="save-schedules-btn"]').trigger('click')
    await flushPromises()
    expect(opsApi.saveCoachSchedules).toHaveBeenCalledWith(20, [
      { dayOfWeek: 1, startTime: '08:00:00', endTime: '12:00:00', slotMinutes: 120, enabled: 1 },
    ])

    await wrapper.get('[data-testid="approve-leave-11"]').trigger('click')
    await flushPromises()
    expect(opsApi.reviewCoachLeave).toHaveBeenCalledWith(11, {
      decision: 'APPROVE',
      reviewRemark: '已批准调休',
    })
    expect(message.warning).toHaveBeenCalledWith(expect.stringContaining('2 条冲突预约'))

    wrapper.vm.activeTab = 'vehicles'
    await nextTick()
    await flushPromises()
    expect(opsApi.fetchVehicles).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('鄂A8899学')
    expect(wrapper.find('[data-testid="open-vehicle-dlg-btn"]').exists()).toBe(true)

    wrapper.vm.activeTab = 'policy'
    await nextTick()
    await flushPromises()
    expect(opsApi.fetchSchoolExamPolicy).toHaveBeenCalledTimes(1)
    wrapper.vm.policyForm.strictHoursEnforcement = true
    await wrapper.vm.saveExamPolicy()
    await flushPromises()
    expect(opsApi.updateSchoolExamPolicy).toHaveBeenCalledWith(
      { minHoursSubject2: 14, minHoursSubject3: 22, strictHoursEnforcement: true },
      { schoolId: 10 },
    )
  })

  it('keeps COACH read-only on vehicle fleet and hides 162 exam policy tab', async () => {
    Object.assign(store, { isAdmin: false, isSchool: false, isCoach: true, isStudent: false })
    const wrapper = mount(TeachingOps, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.find('[data-testid="tab-exam-policy"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="approve-leave-11"]').exists()).toBe(false)

    wrapper.vm.activeTab = 'vehicles'
    await nextTick()
    await flushPromises()
    expect(wrapper.find('[data-testid="coach-fleet-readonly-notice"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="open-vehicle-dlg-btn"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="delete-vehicle-50"]').exists()).toBe(false)
  })

  it('allows ADMIN to select schoolId when creating vehicles and loading/saving 162 exam policy', async () => {
    Object.assign(store, { isAdmin: true, isSchool: false, isCoach: false, isStudent: false })
    const wrapper = mount(TeachingOps, { attachTo: document.body })
    await flushPromises()

    expect(bizApi.schoolsPage).toHaveBeenCalledWith({ current: 1, size: 200 })
    expect(wrapper.vm.selectedPolicySchoolId).toBe(10)

    // ADMIN creates vehicle with schoolId attached
    wrapper.vm.activeTab = 'vehicles'
    await nextTick()
    await flushPromises()
    wrapper.vm.openVehicleDialog(null)
    await nextTick()
    expect(document.body.querySelector('[data-testid="vehicle-school-select"]')).toBeTruthy()
    wrapper.vm.vehicleForm.schoolId = 20
    wrapper.vm.vehicleForm.plateNo = '鄂A7788学'
    wrapper.vm.vehicleForm.transmissionType = 'C2'
    await wrapper.vm.saveVehicle()
    await flushPromises()
    expect(opsApi.createVehicle).toHaveBeenCalledWith(expect.objectContaining({
      schoolId: 20,
      plateNo: '鄂A7788学',
      transmissionType: 'C2',
    }))

    // ADMIN loads and updates 162 policy with explicit schoolId query param
    wrapper.vm.activeTab = 'policy'
    await nextTick()
    await flushPromises()
    expect(opsApi.fetchSchoolExamPolicy).toHaveBeenCalledWith({ schoolId: 10 })
    expect(wrapper.find('[data-testid="policy-school-select"]').exists()).toBe(true)

    wrapper.vm.selectedPolicySchoolId = 20
    await wrapper.vm.loadExamPolicy()
    await flushPromises()
    expect(opsApi.fetchSchoolExamPolicy).toHaveBeenLastCalledWith({ schoolId: 20 })

    wrapper.vm.policyForm.strictHoursEnforcement = true
    await wrapper.vm.saveExamPolicy()
    await flushPromises()
    expect(opsApi.updateSchoolExamPolicy).toHaveBeenCalledWith(
      { minHoursSubject2: 14, minHoursSubject3: 22, strictHoursEnforcement: true },
      { schoolId: 20 },
    )
  })

  it('renders Decree 162 permit countdown, 5-attempt quota, and hours progress in ExamCollaborationWorkbench', () => {
    const wrapper = mount(ExamCollaborationWorkbench, {
      props: {
        selectedSubject: 'SUBJECT2',
        readiness: {
          examSubject: 'SUBJECT2',
          subjectLabel: '科目二',
          enrolled: true,
          currentLearningStage: 2,
          readyToSubmit: true,
          overallLevel: 'ADVISORY',
          summary: '请留意剩余约考次数与有效期',
          earliestRecommendedDate: '2027-01-02',
          cooldownDaysRemaining: 0,
          hasActiveRegistration: false,
          learningPermitIssueDate: '2024-03-01',
          learningPermitExpireDate: '2027-03-01',
          permitDaysRemaining: 62,
          subjectAttemptsUsed: 4,
          subjectAttemptsLimit: 5,
          subjectAttemptsRemaining: 1,
          requiredHours: 16.0,
          completedHours: 12.0,
          strictHoursEnforced: false,
          checks: [
            { key: 'ENROLLMENT_AND_STAGE', title: '驾校建档与科目进度', status: 'PASS', detail: '已建档' },
            { key: 'PERMIT_VALIDITY', title: '学习驾驶证明 3 年有效期', status: 'WARN', detail: '剩余 62 天' },
            { key: 'FIVE_ATTEMPT_LIMIT', title: '162 号令 5 次约考上限', status: 'WARN', detail: '剩余 1 次' },
            { key: 'RETEST_COOLDOWN', title: '挂科 10 日重约冷却期', status: 'PASS', detail: '无冷却' },
            { key: 'ACTIVE_REGISTRATION', title: '同科目进行中申报去重', status: 'PASS', detail: '无冲突' },
            { key: 'PREPARATION_EVIDENCE', title: '实操培训学时自检', status: 'WARN', detail: '12.0/16.0h' },
          ],
          preparationChecklist: [],
        },
      },
    })

    expect(wrapper.get('[data-testid="decree162-permit-card"]').text()).toContain('剩余 62 天')
    expect(wrapper.get('[data-testid="decree162-permit-card"]').text()).toContain('2027-03-01')
    expect(wrapper.get('[data-testid="decree162-attempts-card"]').text()).toContain('剩余 1 / 5 次')
    expect(wrapper.get('[data-testid="decree162-hours-card"]').text()).toContain('12 / 16 学时')
  })
})
