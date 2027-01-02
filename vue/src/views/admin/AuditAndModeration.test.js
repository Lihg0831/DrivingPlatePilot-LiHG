import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AuditAndModeration from './AuditAndModeration.vue'

const api = vi.hoisted(() => ({
  fetchAuditLogs: vi.fn(),
  fetchContentReports: vi.fn(),
  handleContentReport: vi.fn(),
  backfillPiiIdCards: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

const store = reactive({
  isAdmin: true,
  isSchool: false,
  user: { id: 1, roleCode: 'ADMIN', schoolId: null },
})

vi.mock('@/api/security', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function mountPage() {
  return mount(AuditAndModeration, { attachTo: document.body })
}

describe('AuditAndModeration governance console (AC-S1-09 / AC-S1-10)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.isAdmin = true
    store.isSchool = false
    store.user = { id: 1, roleCode: 'ADMIN', schoolId: null }

    api.fetchAuditLogs.mockResolvedValue({
      records: [
        {
          id: 101,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'SCHOOL',
          action: 'SCHOOL_AUDIT_APPROVE',
          resourceType: 'SCHOOL',
          resourceId: '12',
          summary: '审核通过驾校 #12',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2026-12-28 21:00:00',
        },
      ],
      total: 1,
    })

    api.fetchContentReports.mockResolvedValue({
      records: [
        {
          id: 501,
          reporterUserId: 88,
          reporterName: '王同学',
          targetType: 'REVIEW',
          targetId: 33,
          targetSchoolId: 9,
          schoolName: '南湖驾校',
          reasonCode: 'FRAUD_SOLICITATION',
          detail: '引导私下加微信交包过费',
          contentSnapshot: '加微信私下转账包过科二',
          status: 'PENDING',
          createTime: '2026-12-28 21:10:00',
        },
      ],
      total: 1,
    })

    api.handleContentReport.mockResolvedValue({ id: 501, status: 'RESOLVED_HIDDEN' })
    api.backfillPiiIdCards.mockResolvedValue({
      studentsScanned: 20,
      studentsMigrated: 12,
      enrollmentsScanned: 15,
      enrollmentsMigrated: 8,
      totalMigrated: 20,
      hasMore: false,
    })
  })

  it('loads audit logs on mount, supports filters, and exposes PII backfill for ADMIN', async () => {
    const wrapper = mountPage()
    await flushPromises()

    expect(AuditAndModeration.name).toBe('WsAuditAndModeration')
    expect(api.fetchAuditLogs).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('操作审计日志')
    expect(wrapper.text()).toContain('内容举报处理')
    expect(wrapper.text()).toContain('审核通过驾校')
    expect(wrapper.find('[data-testid="pii-backfill-btn"]').exists()).toBe(true)

    await wrapper.get('[data-testid="audit-result-FAILED"]').trigger('click')
    await flushPromises()
    expect(api.fetchAuditLogs).toHaveBeenLastCalledWith({ current: 1, size: 10, result: 'FAILED' })

    await wrapper.get('[data-testid="audit-operator-input"]').setValue('admin')
    await wrapper.get('[data-testid="audit-search-btn"]').trigger('click')
    await flushPromises()
    expect(api.fetchAuditLogs).toHaveBeenLastCalledWith({
      current: 1,
      size: 10,
      result: 'FAILED',
      operatorUsername: 'admin',
    })

    await wrapper.vm.runPiiBackfill()
    await flushPromises()
    expect(api.backfillPiiIdCards).toHaveBeenCalledWith({ limit: 500 })
    expect(wrapper.get('[data-testid="pii-backfill-summary"]').text()).toContain('20')
  })

  it('lets ADMIN inspect reports and resolve (hide) or reject pending content reports', async () => {
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.activeTab = 'reports'
    await flushPromises()
    await nextTick()

    expect(api.fetchContentReports).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('加微信私下转账包过科二')
    expect(wrapper.find('[data-testid="report-hide-btn-501"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="report-reject-btn-501"]').exists()).toBe(true)

    await wrapper.get('[data-testid="report-hide-btn-501"]').trigger('click')
    await flushPromises()
    await nextTick()

    wrapper.vm.handleForm.handleRemark = '核实存在违规引流，已屏蔽'
    await wrapper.vm.submitHandleReport()
    await flushPromises()

    expect(api.handleContentReport).toHaveBeenCalledWith(501, {
      decision: 'RESOLVED_HIDDEN',
      handleRemark: '核实存在违规引流，已屏蔽',
    })
    expect(message.success).toHaveBeenCalled()
  })

  it('renders read-only own-school tabs for SCHOOL with ZERO hide/reject buttons and no PII backfill button', async () => {
    store.isAdmin = false
    store.isSchool = true
    store.user = { id: 2, roleCode: 'SCHOOL', schoolId: 9 }

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('操作审计日志（本校）')
    expect(wrapper.text()).toContain('本校内容举报')
    expect(wrapper.find('[data-testid="pii-backfill-btn"]').exists()).toBe(false)

    wrapper.vm.activeTab = 'reports'
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-testid="school-report-readonly-notice"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('加微信私下转账包过科二')
    expect(wrapper.find('[data-testid="report-hide-btn-501"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="report-reject-btn-501"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('通过并屏蔽')
    expect(wrapper.text()).not.toContain('驳回举报')
  })

  it('displays Chinese labels for Pkg 5 AI_FINOPS and EVAL_ARENA audit modules & actions', async () => {
    api.fetchAuditLogs.mockResolvedValueOnce({
      records: [
        {
          id: 201,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'AI_FINOPS',
          action: 'FINOPS_CONFIG_UPDATE',
          resourceType: 'FINOPS_CONFIG',
          resourceId: 'GLOBAL',
          summary: '开启自动分级路由',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2027-01-01 10:00:00',
        },
        {
          id: 202,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'AI_FINOPS',
          action: 'FINOPS_PRICING_UPSERT',
          resourceType: 'MODEL_PRICING',
          resourceId: 'gemini-2.5-flash',
          summary: '保存模型单价',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2027-01-01 10:01:00',
        },
        {
          id: 203,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'AI_FINOPS',
          action: 'FINOPS_PRICING_DELETE',
          resourceType: 'MODEL_PRICING',
          resourceId: '9',
          summary: '删除自定义单价',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2027-01-01 10:02:00',
        },
        {
          id: 204,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'EVAL_ARENA',
          action: 'EVAL_ARENA_START',
          resourceType: 'EVAL_RUN',
          resourceId: '18',
          summary: '发起全量评测',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2027-01-01 10:03:00',
        },
        {
          id: 205,
          operatorUsername: 'admin',
          operatorRole: 'ADMIN',
          module: 'LIFECYCLE',
          action: 'TABLE_LIFECYCLE_RUN',
          resourceType: 'SYSTEM',
          resourceId: 'ALL',
          summary: '管理员手动触发高频表归档清理',
          result: 'SUCCESS',
          clientIp: '127.0.0.1',
          createTime: '2027-01-01 10:04:00',
        },
      ],
      total: 5,
    })

    const wrapper = mountPage()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('AI 成本路由')
    expect(text).toContain('黄金评测竞技场')
    expect(text).toContain('数据生命周期')
    expect(text).toContain('更新 AI 成本路由策略')
    expect(text).toContain('保存模型 Token 单价')
    expect(text).toContain('删除模型自定义单价')
    expect(text).toContain('发起黄金评测竞技场任务')
    expect(text).toContain('执行高频表归档清理')
  })
})
