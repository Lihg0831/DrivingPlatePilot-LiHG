import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SchoolList from './SchoolList.vue'

const api = vi.hoisted(() => ({
  schoolsPage: vi.fn(),
  schoolCreate: vi.fn(),
  schoolUpdate: vi.fn(),
  schoolAudit: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function mountPage() {
  return mount(SchoolList, { attachTo: document.body })
}

describe('SchoolList resilience', () => {
  beforeEach(() => {
    api.schoolsPage.mockReset()
    api.schoolCreate.mockReset()
    api.schoolUpdate.mockReset()
    api.schoolAudit.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    api.schoolsPage.mockResolvedValue({ records: [{ id: 1, name: '平安驾校' }], total: 1 })
    api.schoolCreate.mockResolvedValue({})
    api.schoolUpdate.mockResolvedValue({})
    api.schoolAudit.mockResolvedValue({})
  })

  it('keeps the table and retries a failed page load without an unhandled rejection', async () => {
    api.schoolsPage.mockRejectedValueOnce(new Error('驾校服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="school-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('驾校服务暂时不可用')
    await wrapper.get('[data-testid="schools-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('驾校服务暂时不可用')
    expect(wrapper.text()).toContain('平安驾校')
  })

  it('keeps the form open after a failed create and prevents duplicate submits', async () => {
    let resolveCreate
    api.schoolCreate.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openAdd()
    wrapper.vm.form.name = '待创建驾校'
    wrapper.vm.form.username = 'school_new'
    wrapper.vm.form.password = '123456'

    const first = wrapper.vm.save()
    const second = wrapper.vm.save()
    expect(api.schoolCreate).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(true)
    resolveCreate()
    await Promise.all([first, second])

    api.schoolCreate.mockRejectedValueOnce(new Error('创建失败'))
    wrapper.vm.openAdd()
    wrapper.vm.form.name = '保留表单'
    wrapper.vm.form.username = 'school_keep'
    wrapper.vm.form.password = '123456'
    await expect(wrapper.vm.save()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('创建失败')
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.name).toBe('保留表单')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('does not let an older page response overwrite a newer refresh', async () => {
    const requests = []
    api.schoolsPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 2, name: '新数据' }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 1, name: '旧数据' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].name).toBe('新数据')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('keeps existing rows visible when a refresh fails', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.schoolsPage.mockRejectedValueOnce(new Error('刷新失败'))
    await wrapper.vm.load()

    expect(wrapper.vm.table.records[0].name).toBe('平安驾校')
    expect(wrapper.get('[data-testid="schools-error"]').exists()).toBe(true)
  })
})

describe('SchoolList Precision Zinc Studio workspace (WsSchoolList)', () => {
  beforeEach(() => {
    api.schoolsPage.mockReset()
    api.schoolCreate.mockReset()
    api.schoolUpdate.mockReset()
    api.schoolAudit.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    api.schoolsPage.mockResolvedValue({
      records: [
        {
          id: 1,
          name: '平安驾校',
          shortName: '平安',
          city: '武汉',
          licenseNo: 'LIC-001',
          address: '光谷大道1号',
          contactName: '王校长',
          contactPhone: '13800138000',
          priceC1: 3800,
          priceC2: 4200,
          status: 1,
        },
        {
          id: 2,
          name: '停业驾校',
          city: '宜昌',
          licenseNo: 'LIC-002',
          address: '沿江大道2号',
          contactPhone: '13900139000',
          priceC1: 3600,
          priceC2: 4000,
          status: 0,
        },
      ],
      total: 12,
    })
    api.schoolCreate.mockResolvedValue({})
    api.schoolUpdate.mockResolvedValue({})
    api.schoolAudit.mockResolvedValue({})
  })

  it('supports editing school details, toggling enabled status with confirmation, and validates empty create form (DEF-05 / ADMIN-UX-03)', async () => {
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openAdd()
    await wrapper.vm.save()
    expect(api.schoolCreate).not.toHaveBeenCalled()
    expect(message.warning).toHaveBeenCalledWith(expect.stringContaining('驾校名称'))
    wrapper.vm.dlg = false
    await nextTick()

    await wrapper.get('[data-testid="school-edit-1"]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(document.body.textContent).toContain('编辑驾校')
    expect(document.body.querySelector('[data-testid="school-field-username"]')).toBeNull()
    wrapper.vm.form.city = '武汉东湖'
    await wrapper.vm.save()
    await flushPromises()
    expect(api.schoolUpdate).toHaveBeenCalledWith(1, expect.objectContaining({
      name: '平安驾校',
      city: '武汉东湖',
    }))

    await wrapper.get('[data-testid="school-toggle-status-1"]').trigger('click')
    await flushPromises()
    await nextTick()
    const confirmBtn = document.body.querySelector('[data-testid="ws-confirm-submit"]')
    expect(confirmBtn).toBeTruthy()
    confirmBtn.click()
    await flushPromises()
    expect(api.schoolUpdate).toHaveBeenCalledWith(1, { status: 0 })
  })

  it('registers WsSchoolList name, renders KPI summary cards, enabled status badge, and tabular-nums pricing', async () => {
    expect(SchoolList.name).toBe('WsSchoolList')

    const wrapper = mountPage()
    await flushPromises()

    expect(api.schoolsPage).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('驾校管理')

    const statCards = wrapper.findAll('[data-slot="ws-stat-card"]')
    expect(statCards).toHaveLength(2)
    expect(statCards[0].text()).toContain('总驾校数')
    expect(statCards[0].text()).toContain('12')
    expect(statCards[1].text()).toContain('本页正常营业')
    expect(statCards[1].text()).toContain('1')

    const badges = wrapper.findAll('[data-slot="ws-status-badge"]')
    expect(badges.map((b) => b.text())).toEqual(['启用', '停用'])
    expect(wrapper.text()).toContain('¥3800')
    expect(wrapper.text()).toContain('¥4200')
    expect(wrapper.findAll('.tabular-nums').length).toBeGreaterThanOrEqual(4)
  })

  it('renders grouped 2-column create Dialog sections matching CreateSchoolBody and suppresses handled errors', async () => {
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="school-add-btn"]').trigger('click')
    await flushPromises()
    await nextTick()
    await flushPromises()

    const portal = document.body.querySelector('[data-ws-portal]')
    expect(portal).toBeTruthy()
    expect(document.body.textContent).toContain('基本信息')
    expect(document.body.textContent).toContain('联系与营业')
    expect(document.body.textContent).toContain('收费标准')
    expect(document.body.textContent).toContain('初始驾校管理员账号')

    for (const field of [
      'name',
      'shortName',
      'city',
      'licenseNo',
      'contactName',
      'contactPhone',
      'contactEmail',
      'workHours',
      'address',
      'priceC1',
      'priceC2',
      'username',
      'password',
    ]) {
      expect(document.body.querySelector(`[data-testid="school-field-${field}"]`)).toBeTruthy()
    }

    const handledError = Object.assign(new Error('用户名已存在'), { __handledByInterceptor: true })
    api.schoolCreate.mockRejectedValueOnce(handledError)
    wrapper.vm.form.name = '新驾校'
    wrapper.vm.form.username = 'admin_new'
    wrapper.vm.form.password = '123456'
    await wrapper.vm.save()

    expect(message.error).not.toHaveBeenCalled()
    expect(wrapper.vm.dlg).toBe(true)
  })

  it('paginates via WsPagination and performs KeepAlive onActivated background refresh without skeleton flicker', async () => {
    api.schoolsPage
      .mockResolvedValueOnce({
        records: [{ id: 1, name: '第一页驾校', status: 1 }],
        total: 25,
      })
      .mockResolvedValueOnce({
        records: [{ id: 11, name: '第二页驾校', status: 1 }],
        total: 25,
      })
      .mockResolvedValueOnce({
        records: [{ id: 12, name: '后台刷新驾校', status: 1 }],
        total: 25,
      })

    const activeView = ref('schools')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'schools'
                ? h(SchoolList, { key: 'schools' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    await flushPromises()
    expect(hostWrapper.text()).toContain('第一页驾校')

    await hostWrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()
    expect(api.schoolsPage).toHaveBeenNthCalledWith(2, { current: 2, size: 10 })
    expect(hostWrapper.text()).toContain('第二页驾校')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'schools'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    expect(hostWrapper.text()).toContain('第二页驾校')

    await flushPromises()
    expect(api.schoolsPage).toHaveBeenCalledTimes(3)
    expect(hostWrapper.text()).toContain('后台刷新驾校')
  })

  it('ignores late responses and errors after unmount (disposed guard)', async () => {
    const pending = deferred()
    api.schoolsPage.mockReturnValueOnce(pending.promise)
    const wrapper = mountPage()
    wrapper.unmount()

    pending.resolve({ records: [{ id: 9, name: '晚到驾校' }], total: 1 })
    await flushPromises()
    expect(wrapper.vm.table.records).toEqual([])
    expect(wrapper.vm.loadError).toBe('')

    const pendingErr = deferred()
    api.schoolsPage.mockReturnValueOnce(pendingErr.promise)
    const wrapper2 = mountPage()
    wrapper2.unmount()

    pendingErr.reject(new Error('卸载后错误'))
    await flushPromises()
    expect(wrapper2.vm.loadError).toBe('')
  })

  it('closes open create Dialog and releases body scroll lock when deactivated inside KeepAlive', async () => {
    const activeView = ref('schools')
    const schoolsRef = ref(null)
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'schools'
                ? h(SchoolList, { key: 'schools', ref: schoolsRef })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    try {
      await flushPromises()
      await hostWrapper.get('[data-testid="school-add-btn"]').trigger('click')
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      const schoolsVm = schoolsRef.value
      expect(schoolsVm.dlg).toBe(true)
      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeTruthy()
      expect(document.body.style.overflow).toBe('hidden')

      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(schoolsVm.dlg).toBe(false)
      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')
    } finally {
      hostWrapper.unmount()
      document.body.removeAttribute('style')
    }
  })

  it('filters schools by auditStatus and submits APPROVE / REJECT audit decisions via schoolAudit (AC-S1-02)', async () => {
    api.schoolsPage.mockResolvedValue({
      records: [
        {
          id: 31,
          name: '新申请驾校',
          city: '武汉',
          licenseNo: '91420100MA4K888888',
          status: 0,
          auditStatus: 'PENDING_REVIEW',
          auditRemark: null,
        },
        {
          id: 32,
          name: '驳回驾校',
          city: '宜昌',
          licenseNo: '91420500MA4K111111',
          status: 0,
          auditStatus: 'REJECTED',
          auditRemark: '证号核验未通过',
        },
      ],
      total: 2,
    })

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="school-audit-badge-31"]').text()).toBe('待审核')
    expect(wrapper.get('[data-testid="school-audit-badge-32"]').text()).toBe('已驳回')
    expect(wrapper.text()).toContain('证号核验未通过')

    await wrapper.get('[data-testid="school-audit-filter-PENDING_REVIEW"]').trigger('click')
    await flushPromises()
    expect(api.schoolsPage).toHaveBeenLastCalledWith({ current: 1, size: 10, auditStatus: 'PENDING_REVIEW' })

    await wrapper.get('[data-testid="school-audit-btn-31"]').trigger('click')
    await flushPromises()
    wrapper.vm.auditForm.decision = 'APPROVE'
    wrapper.vm.auditForm.remark = '资质核验通过'
    await wrapper.vm.submitSchoolAudit()
    await flushPromises()

    expect(api.schoolAudit).toHaveBeenCalledWith(31, {
      decision: 'APPROVE',
      remark: '资质核验通过',
    })
  })
})
