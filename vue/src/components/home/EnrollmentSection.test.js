import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import EnrollmentSection from './EnrollmentSection.vue'

const schools = [{ id: 1, name: '安心驾校' }]

function makeSchools(count) {
  return Array.from({ length: count }, (_, index) => ({ id: index + 1, name: `驾校${index + 1}` }))
}
const inputStubs = {
  ElInput: {
    template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
    props: ['modelValue'],
  },
  ElSelect: {
    template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
    props: ['modelValue'],
  },
  ElOption: { template: '<option :value="value"><slot /></option>', props: ['value'] },
  ElRate: {
    template: '<button data-testid="rate" @click="$emit(\'change\', 4)">rate</button>',
    props: ['modelValue'],
  },
}

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}

async function fillValidEnrollmentForm(wrapper) {
  await wrapper.findAll('select')[0].setValue('1')
  await wrapper.findAll('select')[1].setValue('2')
  await wrapper.findAll('input')[0].setValue('13800138000')
  await wrapper.findAll('input')[1].setValue('student@example.com')
}

describe('EnrollmentSection', () => {
  it('renders the guest enrollment value proposition without private fields', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools },
      global: { stubs: inputStubs },
    })

    await wrapper.get('button.primary-action').trigger('click')
    await wrapper.get('button.secondary-action').trigger('click')
    expect(wrapper.get('#enroll').exists()).toBe(true)
    expect(wrapper.emitted('login')).toHaveLength(1)
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    expect(wrapper.text()).toContain('注册保存学习记录')
    expect(wrapper.text()).not.toContain('手机号')
    expect(wrapper.text()).not.toContain('邮箱')
  })

  it('keeps the guest enrollment actions while public schools are loading', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: { items: [], loading: true } },
      global: { stubs: inputStubs },
    })

    await wrapper.get('button.primary-action').trigger('click')
    await wrapper.get('button.secondary-action').trigger('click')
    expect(wrapper.text()).toContain('注册保存学习记录')
    expect(wrapper.emitted('login')).toHaveLength(1)
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    expect(wrapper.find('[data-testid="public-school-loading"]').exists()).toBe(true)
  })

  it('keeps the OTHER public enrollment action while public schools are empty', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'OTHER' }, schools: { items: [], loading: false } },
      global: { stubs: inputStubs },
    })

    await wrapper.get('button.secondary-action').trigger('click')
    expect(wrapper.text()).toContain('报名驾校')
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    expect(wrapper.find('[data-testid="public-school-empty"]').exists()).toBe(true)
  })

  it('renders the public school list when schools prop contains schools', () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools },
      global: { stubs: inputStubs },
    })

    expect(wrapper.get('[data-testid="public-school-list"]').exists()).toBe(true)
    const card = wrapper.get('[data-testid="public-school-list"] li')
    expect(card.text()).toContain('安心驾校')
    expect(card.get('.school-badge').text()).toBe('安')
    expect(wrapper.text()).toContain('已入驻驾校')
  })

  it('renders public school cards with city, address, price and phone facts', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'GUEST' },
        schools: [{
          id: 7,
          name: '安心驾校',
          shortName: '安心',
          city: '武汉',
          address: '洪山区珞喻路 100 号',
          workHours: '08:00-18:00',
          contactPhone: '13800138000',
          priceC1: 3200,
          priceC2: 3600,
        }],
      },
      global: { stubs: inputStubs },
    })

    const card = wrapper.get('[data-testid="public-school-list"] li')
    expect(card.get('.school-name').text()).toBe('安心驾校')
    expect(card.get('.public-school-meta').text()).toBe('安心 · 武汉 · 08:00-18:00')
    expect(card.get('.public-school-address').text()).toBe('洪山区珞喻路 100 号')

    await card.get('.school-facts-toggle').trigger('click')

    expect(card.get('.school-facts-toggle').attributes('aria-expanded')).toBe('true')
    expect(card.findAll('.school-tag').map((tag) => tag.text())).toEqual(['C1 ¥3200', 'C2 ¥3600', '电话 13800138000'])
  })

  it('omits blank public school facts instead of rendering empty placeholders', () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: [{ id: 1, name: '安心驾校' }] },
      global: { stubs: inputStubs },
    })

    const card = wrapper.get('[data-testid="public-school-list"] li')
    expect(card.find('.public-school-meta').exists()).toBe(false)
    expect(card.find('.public-school-address').exists()).toBe(false)
    expect(card.findAll('.school-tag')).toHaveLength(0)
    expect(card.find('.school-facts-toggle').exists()).toBe(false)
    expect(card.text()).not.toContain('·')
  })

  it('falls back to a neutral badge and label for an unnamed public school', () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: [{ id: 3, name: '   ' }] },
      global: { stubs: inputStubs },
    })

    const card = wrapper.get('[data-testid="public-school-list"] li')
    expect(card.get('.school-badge').text()).toBe('驾')
    expect(card.get('.school-name').text()).toBe('未命名驾校')
  })

  it('keeps price and phone facts collapsed until the card toggle is clicked', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'GUEST' },
        schools: [
          { id: 7, name: '安心驾校', priceC1: 3200, contactPhone: '13800138000' },
          { id: 8, name: '鑫达驾校', priceC1: 2980 },
        ],
      },
      global: { stubs: inputStubs },
    })

    const cards = () => wrapper.findAll('[data-testid="public-school-list"] li')
    const toggle = (index) => cards()[index].get('.school-facts-toggle')

    expect(toggle(0).attributes('aria-expanded')).toBe('false')
    expect(cards()[0].find('.school-tags').exists()).toBe(false)
    expect(toggle(0).text()).toContain('查看价格与电话')

    await toggle(0).trigger('click')

    expect(toggle(0).attributes('aria-expanded')).toBe('true')
    expect(cards()[0].get('.school-tags').text()).toContain('C1 ¥3200')
    expect(cards()[0].get('.school-tags').text()).toContain('电话 13800138000')
    expect(toggle(0).text()).toContain('收起价格与电话')
    expect(cards()[1].get('.school-facts-toggle').attributes('aria-expanded')).toBe('false')
    expect(cards()[1].find('.school-tags').exists()).toBe(false)

    await toggle(0).trigger('click')

    expect(toggle(0).attributes('aria-expanded')).toBe('false')
    expect(cards()[0].find('.school-tags').exists()).toBe(false)
  })

  it('re-collapses the school facts after changing page and coming back', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'GUEST' },
        schools: makeSchools(8).map((school) => ({ ...school, priceC1: 3000 })),
      },
      global: { stubs: inputStubs },
    })

    await wrapper.get('.school-facts-toggle').trigger('click')
    expect(wrapper.get('.school-facts-toggle').attributes('aria-expanded')).toBe('true')

    await wrapper.get('[data-testid="public-school-page-2"]').trigger('click')
    await wrapper.get('[data-testid="public-school-page-1"]').trigger('click')

    expect(wrapper.get('.school-facts-toggle').attributes('aria-expanded')).toBe('false')
    expect(wrapper.find('[data-testid="public-school-list"] .school-tags').exists()).toBe(false)
  })

  it('paginates the public school cards six per page', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: makeSchools(8) },
      global: { stubs: inputStubs },
    })

    const cards = () => wrapper.findAll('[data-testid="public-school-list"] li')
    expect(cards()).toHaveLength(6)
    expect(cards()[0].text()).toContain('驾校1')
    expect(cards()[5].text()).toContain('驾校6')
    expect(wrapper.text()).toContain('已入驻驾校 8 家')
    expect(wrapper.find('[data-testid="public-school-pagination"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="public-school-page-1"]').attributes('aria-current')).toBe('page')

    await wrapper.get('[data-testid="public-school-page-2"]').trigger('click')

    expect(cards()).toHaveLength(2)
    expect(cards()[0].text()).toContain('驾校7')
    expect(cards()[1].text()).toContain('驾校8')
    expect(wrapper.get('[data-testid="public-school-page-2"]').attributes('aria-current')).toBe('page')
    expect(wrapper.get('[data-testid="public-school-page-1"]').attributes('aria-current')).toBeUndefined()
  })

  it('hides the public school pagination when six or fewer schools exist', () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: makeSchools(6) },
      global: { stubs: inputStubs },
    })

    expect(wrapper.findAll('[data-testid="public-school-list"] li')).toHaveLength(6)
    expect(wrapper.find('[data-testid="public-school-pagination"]').exists()).toBe(false)
  })

  it('clamps the public school page when the school list shrinks', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: makeSchools(13) },
      global: { stubs: inputStubs },
    })

    await wrapper.get('[data-testid="public-school-page-3"]').trigger('click')
    expect(wrapper.findAll('[data-testid="public-school-list"] li')).toHaveLength(1)
    expect(wrapper.get('[data-testid="public-school-list"] li').text()).toContain('驾校13')

    await wrapper.setProps({ schools: makeSchools(7) })

    const cards = wrapper.findAll('[data-testid="public-school-list"] li')
    expect(cards).toHaveLength(1)
    expect(cards[0].text()).toContain('驾校7')
    expect(wrapper.get('[data-testid="public-school-page-2"]').attributes('aria-current')).toBe('page')
  })

  it('keeps the public school pagination window at five pages', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools: makeSchools(48) },
      global: { stubs: inputStubs },
    })

    const pageLabels = () => wrapper.findAll('[data-testid="public-school-pagination"] button').map((button) => button.text())
    expect(pageLabels()).toEqual(['1', '2', '3', '4', '5'])

    await wrapper.get('[data-testid="public-school-page-5"]').trigger('click')
    expect(pageLabels()).toEqual(['3', '4', '5', '6', '7'])
  })

  it.each([
    ['GUEST', ['注册保存学习记录', '登录 / 注册', '找驾校']],
    ['OTHER', ['报名驾校', '浏览驾校榜单']],
  ])('keeps the %s enrollment action with a retryable public school error', async (kind, ctaTexts) => {
    const retrySchools = vi.fn()
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind },
        schools: { items: [], loading: false, error: '学校服务离线' },
        retrySchools,
      },
      global: { stubs: inputStubs },
    })

    ctaTexts.forEach((ctaText) => expect(wrapper.text()).toContain(ctaText))
    expect(wrapper.find('[data-testid="public-school-error"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="public-school-error"]').text()).toContain('学校服务离线')
    expect(wrapper.find('[data-testid="retry-public-schools"]').exists()).toBe(true)
    if (kind === 'GUEST') {
      await wrapper.get('button.primary-action').trigger('click')
      expect(wrapper.emitted('login')).toHaveLength(1)
    }
    await wrapper.get('button.secondary-action').trigger('click')
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    await wrapper.get('[data-testid="retry-public-schools"]').trigger('click')
    expect(retrySchools).toHaveBeenCalledOnce()
  })

  it('renders the un-enrolled student form and validates required contact fields', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: false }, schools, submitEnrollment: vi.fn() },
      global: { stubs: inputStubs },
    })

    expect(wrapper.text()).toContain('选择驾校')
    expect(wrapper.text()).toContain('手机号')
    expect(wrapper.text()).toContain('邮箱')
    await wrapper.get('[data-testid="submit-enrollment"]').trigger('click')

    expect(wrapper.text()).toContain('请完整填写报名信息')
    expect(wrapper.props('submitEnrollment')).not.toHaveBeenCalled()
  })

  it('submits enrollment once during a rapid double click and does not emit a duplicate event', async () => {
    const submission = deferred()
    const submitEnrollment = vi.fn(() => submission.promise)
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: false }, schools, coaches: [{ id: 2, name: '李教练' }], submitEnrollment },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await Promise.all([button.trigger('click'), button.trigger('click')])

    expect(submitEnrollment).toHaveBeenCalledOnce()
    expect(wrapper.emitted('submit-enrollment')).toBeUndefined()
    expect(button.element.disabled).toBe(true)
    expect(button.text()).toContain('提交中')

    submission.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(false)
  })

  it('allows enrollment retry after a failed submission', async () => {
    const submitEnrollment = vi.fn()
      .mockRejectedValueOnce(new Error('报名服务离线'))
      .mockResolvedValueOnce(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: false }, schools, coaches: [{ id: 2, name: '李教练' }], submitEnrollment },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await button.trigger('click')
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.get('.form-error').text()).toContain('报名服务离线')
    expect(button.element.disabled).toBe(false)

    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('submit-enrollment')).toBeUndefined()
  })

  it('resets the local enrollment guard when the identity reset key changes', async () => {
    const first = deferred()
    const submitEnrollment = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockResolvedValueOnce(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: false },
        schools,
        coaches: [{ id: 2, name: '李教练' }],
        submitEnrollment,
        identityResetKey: 0,
      },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledOnce()
    expect(button.element.disabled).toBe(true)

    await wrapper.setProps({ identityResetKey: 1 })
    expect(button.element.disabled).toBe(false)
    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledTimes(2)

    first.resolve(undefined)
    await Promise.resolve()
  })

  it('does not let a stale enrollment rejection overwrite or release the new submission', async () => {
    const first = deferred()
    const second = deferred()
    const submitEnrollment = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: false },
        schools,
        coaches: [{ id: 2, name: '李教练' }],
        submitEnrollment,
        identityResetKey: 0,
      },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await button.trigger('click')
    await wrapper.setProps({ identityResetKey: 1 })
    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(true)

    first.reject(new Error('旧身份报名失败'))
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).not.toContain('旧身份报名失败')
    expect(button.element.disabled).toBe(true)

    second.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(false)
  })

  it('does not let a stale enrollment resolution release the new submission', async () => {
    const first = deferred()
    const second = deferred()
    const submitEnrollment = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: false },
        schools,
        coaches: [{ id: 2, name: '李教练' }],
        submitEnrollment,
        identityResetKey: 0,
      },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await button.trigger('click')
    await wrapper.setProps({ identityResetKey: 1 })
    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(true)

    first.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(true)

    second.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(false)
  })

  it('shows a synchronous enrollment submission error and allows retry', async () => {
    const submitEnrollment = vi.fn()
      .mockImplementationOnce(() => { throw new Error('报名服务立即失败') })
      .mockResolvedValueOnce(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: false }, schools, coaches: [{ id: 2, name: '李教练' }], submitEnrollment },
      global: { stubs: inputStubs },
    })
    await fillValidEnrollmentForm(wrapper)

    const button = wrapper.get('[data-testid="submit-enrollment"]')
    await button.trigger('click')
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.get('.form-error').text()).toContain('报名服务立即失败')
    expect(button.element.disabled).toBe(false)

    await button.trigger('click')
    expect(submitEnrollment).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(false)
  })

  it('renders review controls only while a submitted student can review', async () => {
    const submitReview = vi.fn().mockResolvedValue(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: true, schoolName: '安心驾校', coachName: '李教练', canSubmitReview: true },
        submitReview,
      },
      global: { stubs: inputStubs },
    })

    expect(wrapper.text()).toContain('安心驾校')
    expect(wrapper.text()).toContain('评价驾校与教练')
    expect(wrapper.findAll('[data-testid="rate"]')).toHaveLength(2)
    await wrapper.findAll('[data-testid="rate"]')[0].trigger('click')
    await wrapper.findAll('[data-testid="rate"]')[1].trigger('click')
    await wrapper.get('[data-testid="submit-review"]').trigger('click')
    expect(submitReview).toHaveBeenCalled()

    await wrapper.setProps({ enrollment: { enrolled: true, reviewSubmitted: true } })
    expect(wrapper.text()).toContain('评价已完成')
    expect(wrapper.find('[data-testid="submit-review"]').exists()).toBe(false)
  })

  it('submits review once during a rapid double click and allows retry after failure', async () => {
    const submission = deferred()
    const submitReview = vi.fn()
      .mockImplementationOnce(() => submission.promise)
      .mockResolvedValueOnce(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: true, canSubmitReview: true },
        submitReview,
      },
      global: { stubs: inputStubs },
    })

    await wrapper.findAll('[data-testid="rate"]')[0].trigger('click')
    await wrapper.findAll('[data-testid="rate"]')[1].trigger('click')
    const button = wrapper.get('[data-testid="submit-review"]')
    await Promise.all([button.trigger('click'), button.trigger('click')])

    expect(submitReview).toHaveBeenCalledOnce()
    expect(wrapper.emitted('submit-review')).toBeUndefined()
    expect(button.element.disabled).toBe(true)

    submission.reject(new Error('评价服务离线'))
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.get('.form-error').text()).toContain('评价服务离线')
    expect(button.element.disabled).toBe(false)

    await button.trigger('click')
    expect(submitReview).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('submit-review')).toBeUndefined()
  })

  it('does not let a stale review rejection overwrite or release the new submission', async () => {
    const first = deferred()
    const second = deferred()
    const submitReview = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: true, canSubmitReview: true },
        submitReview,
        identityResetKey: 0,
      },
      global: { stubs: inputStubs },
    })

    await wrapper.findAll('[data-testid="rate"]')[0].trigger('click')
    await wrapper.findAll('[data-testid="rate"]')[1].trigger('click')
    const button = wrapper.get('[data-testid="submit-review"]')
    await button.trigger('click')
    await wrapper.setProps({ identityResetKey: 1 })
    await button.trigger('click')
    expect(submitReview).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(true)

    first.reject(new Error('旧身份评价失败'))
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).not.toContain('旧身份评价失败')
    expect(button.element.disabled).toBe(true)

    second.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(false)
  })

  it('does not let a stale review resolution release the new submission', async () => {
    const first = deferred()
    const second = deferred()
    const submitReview = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: true, canSubmitReview: true },
        submitReview,
        identityResetKey: 0,
      },
      global: { stubs: inputStubs },
    })

    await wrapper.findAll('[data-testid="rate"]')[0].trigger('click')
    await wrapper.findAll('[data-testid="rate"]')[1].trigger('click')
    const button = wrapper.get('[data-testid="submit-review"]')
    await button.trigger('click')
    await wrapper.setProps({ identityResetKey: 1 })
    await button.trigger('click')
    expect(submitReview).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(true)

    first.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(true)

    second.resolve(undefined)
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(button.element.disabled).toBe(false)
  })

  it('shows a synchronous review submission error and allows retry', async () => {
    const submitReview = vi.fn()
      .mockImplementationOnce(() => { throw new Error('评价服务立即失败') })
      .mockResolvedValueOnce(undefined)
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: true, canSubmitReview: true },
        submitReview,
      },
      global: { stubs: inputStubs },
    })

    await wrapper.findAll('[data-testid="rate"]')[0].trigger('click')
    await wrapper.findAll('[data-testid="rate"]')[1].trigger('click')
    const button = wrapper.get('[data-testid="submit-review"]')
    await button.trigger('click')
    await Promise.resolve()
    await wrapper.vm.$nextTick()
    expect(wrapper.get('.form-error').text()).toContain('评价服务立即失败')
    expect(button.element.disabled).toBe(false)

    await button.trigger('click')
    expect(submitReview).toHaveBeenCalledTimes(2)
    expect(button.element.disabled).toBe(false)
  })

  it('keeps other authenticated roles on the public explanation', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'OTHER' }, schools },
      global: { stubs: inputStubs },
    })

    await wrapper.get('button.secondary-action').trigger('click')
    expect(wrapper.text()).toContain('报名驾校')
    expect(wrapper.emitted('find-school')).toHaveLength(1)
    expect(wrapper.text()).not.toContain('手机号')
  })

  it('shows a local school-list loading error and retry instead of an empty form', async () => {
    const retrySchools = vi.fn()
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: false },
        schools: { items: [], loading: false, error: '学校列表离线', retry: retrySchools },
        retrySchools,
      },
      global: { stubs: inputStubs },
    })

    expect(wrapper.text()).toContain('加载失败')
    expect(wrapper.text()).toContain('重试')
    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(false)
    await wrapper.get('[data-testid="retry-schools"]').trigger('click')
    expect(retrySchools).toHaveBeenCalledOnce()
  })

  it('does not render the student form while private state is loading or unavailable', async () => {
    const retryStudent = vi.fn()
    const loading = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: null, studentLoading: true, schools },
      global: { stubs: inputStubs },
    })
    expect(loading.text()).toContain('正在加载你的学习状态')
    expect(loading.find('[data-testid="submit-enrollment"]').exists()).toBe(false)

    const failed = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: null, studentError: '学习状态离线', retryStudent, schools },
      global: { stubs: inputStubs },
    })
    expect(failed.text()).toContain('加载失败')
    expect(failed.find('[data-testid="submit-enrollment"]').exists()).toBe(false)
    await failed.get('[data-testid="retry-student"]').trigger('click')
    expect(retryStudent).toHaveBeenCalledOnce()
  })

  it('renders visible skeleton blocks for private and school loading states', () => {
    const privateLoading = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: null, studentLoading: true, schools },
      global: { stubs: inputStubs },
    })
    expect(privateLoading.findAll('.state-skeleton > span').length).toBeGreaterThan(0)
    expect(privateLoading.text()).toContain('正在加载你的学习状态')

    const schoolLoading = mount(EnrollmentSection, {
      props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: false }, schools: { items: [], loading: true } },
      global: { stubs: inputStubs },
    })
    expect(schoolLoading.findAll('.state-skeleton > span').length).toBeGreaterThan(0)
    expect(schoolLoading.text()).toContain('正在加载驾校列表')
  })

  it('emits partner conversion events from the school and coach conversion wing', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: { persona: { kind: 'GUEST' }, schools },
      global: { stubs: inputStubs },
    })

    await wrapper.get('[data-testid="partner-school-cta"]').trigger('click')
    await wrapper.get('[data-testid="partner-coach-cta"]').trigger('click')

    expect(wrapper.emitted('register-school')).toHaveLength(1)
    expect(wrapper.emitted('register-coach')).toHaveLength(1)
  })

  it('shows guest prefill banner with selected school name and emits register when clicked', async () => {
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'GUEST' },
        schools: [{ id: 1, name: '光谷星辰驾校' }],
        initialSchoolId: 1,
        prefillSchoolName: '光谷星辰驾校',
      },
      global: { stubs: inputStubs },
    })

    const banner = wrapper.get('[data-testid="guest-prefill-banner"]')
    expect(banner.text()).toContain('已预选【光谷星辰驾校】，登录/注册学员后自动填充')
    await wrapper.get('[data-testid="guest-prefill-register-btn"]').trigger('click')
    expect(wrapper.emitted('register')).toHaveLength(1)
  })

  it('force-overwrites selected school and reloads coaches when prefillSeq increments for an unenrolled student', async () => {
    const loadCoaches = vi.fn().mockResolvedValue(undefined)
    const twoSchools = [
      { id: 1, name: '光谷星辰驾校' },
      { id: 2, name: '江夏阳光驾校' },
    ]
    const wrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'STUDENT' },
        enrollment: { enrolled: false },
        schools: twoSchools,
        coaches: [{ id: 11, name: '张教练' }],
        initialSchoolId: 1,
        prefillSeq: 1,
        loadCoaches,
      },
      global: { stubs: inputStubs },
    })

    expect(loadCoaches).toHaveBeenCalledWith(1)
    expect(wrapper.findAll('select')[0].element.value).toBe('1')

    await wrapper.setProps({ initialSchoolId: 2, prefillSeq: 2 })
    expect(loadCoaches).toHaveBeenCalledWith(2)
    expect(wrapper.findAll('select')[0].element.value).toBe('2')
  })
})
