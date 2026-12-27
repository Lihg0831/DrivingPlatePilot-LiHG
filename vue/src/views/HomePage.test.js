import { readFileSync } from 'node:fs'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'
import HomePage from './HomePage.vue'
import EnrollmentSection from '@/components/home/EnrollmentSection.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}

const dialogStub = {
  template: '<div v-if="modelValue" role="dialog"><slot /></div>',
  props: ['modelValue'],
}

const api = vi.hoisted(() => ({
  schoolsPublic: vi.fn(),
  schoolsPublicRankings: vi.fn(),
  coachesPublicRankings: vi.fn(),
  reviewsPublicRecent: vi.fn(),
  schoolPublicDetail: vi.fn(),
  coachesPublicBySchool: vi.fn(),
  publicReviewInsight: vi.fn(),
  publicReviewInsightsBatch: vi.fn(),
  studentEnroll: vi.fn(),
  studentReview: vi.fn(),
  studentEnrollment: vi.fn(),
  wrongBookPage: vi.fn(),
  mockRecords: vi.fn(),
}))

const routerPush = vi.hoisted(() => vi.fn())

const storeState = vi.hoisted(() => ({
  token: '',
  user: null,
  isStudent: false,
  loadProfile: vi.fn(),
  clearAuth: vi.fn(),
}))
const store = reactive(storeState)

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('vue-router', () => ({
  useRoute: () => ({ query: {} }),
  useRouter: () => ({ push: routerPush }),
}))
vi.mock('@/router', () => ({ defaultWorkspacePath: () => '/app/appointments' }))

afterEach(() => {
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

describe('HomePage orchestration', () => {
  enableAutoUnmount(afterEach)

  beforeEach(() => {
    Object.assign(store, { token: '', user: null, isStudent: false })
    vi.clearAllMocks()
    Object.values(api).forEach((mock) => mock.mockReset())
    store.loadProfile.mockReset()
    store.clearAuth.mockReset()
    api.schoolsPublic.mockResolvedValue([{ id: 1, name: '安心驾校' }])
    api.schoolsPublicRankings.mockRejectedValue(new Error('offline'))
    api.coachesPublicRankings.mockResolvedValue([])
    api.reviewsPublicRecent.mockResolvedValue([])
    api.coachesPublicBySchool.mockResolvedValue([])
    api.publicReviewInsightsBatch.mockResolvedValue({})
    api.publicReviewInsight.mockResolvedValue(null)
    routerPush.mockReset()
  })

  it('keeps primary action and other sections when one public ranking fails', async () => {
    const wrapper = mount(HomePage, {
      global: {
        stubs: {
          AiChatPanel: { template: '<div>AI 学车助手</div>' },
          MockExamPanel: true,
          RouterLink: true,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('开始科目一练习')
    expect(wrapper.text()).toContain('AI 学车助手')
    expect(wrapper.text()).toContain('加载失败')
    expect(wrapper.text()).toContain('重试')
  })

  it('keeps the guest enrollment CTA when the public school request fails', async () => {
    api.schoolsPublic.mockRejectedValueOnce(new Error('公开驾校服务离线'))
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    const enrollment = wrapper.get('#enroll')
    expect(enrollment.text()).toContain('注册保存学习记录')
    expect(enrollment.text()).toContain('找驾校')
    expect(enrollment.find('[data-testid="public-school-error"]').exists()).toBe(true)
    expect(enrollment.find('[data-testid="public-school-error"]').text()).toContain('公开驾校服务离线')
    expect(enrollment.find('[data-testid="retry-public-schools"]').exists()).toBe(true)

    await enrollment.get('[data-testid="retry-public-schools"]').trigger('click')
    expect(api.schoolsPublic).toHaveBeenCalledTimes(2)
  })

  it.each([
    ['guest', { token: '', user: null, isStudent: false }],
    ['coach', { token: 'coach-token', user: { roleCode: 'COACH', nickname: '教练' }, isStudent: false }],
  ])('uses public enrollment copy for a %s', async (_role, auth) => {
    Object.assign(store, auth)
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    const enrollmentNav = wrapper.find('.site-nav button:last-child')
    expect(enrollmentNav.text()).toBe('报名入口')
    expect(wrapper.findAll('.site-nav button').some((button) => button.text() === '我的报名')).toBe(false)
  })

  it('retries the failed school ranking through the real section action', async () => {
    api.schoolsPublicRankings
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce([{ id: 2, name: '重试驾校', ratingAvg: 4.8, ratingCount: 12 }])
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    const schoolPanel = wrapper.findAll('#schools .rank-panel')[0]
    expect(schoolPanel.text()).toContain('加载失败')
    await schoolPanel.get('button.text-button').trigger('click')
    await flushPromises()

    expect(api.schoolsPublicRankings).toHaveBeenCalledTimes(2)
    expect(schoolPanel.text()).toContain('重试驾校')
  })

  it('retries the currently open school detail without resetting public sections', async () => {
    api.schoolsPublicRankings.mockResolvedValueOnce([{ id: 1, name: '安心驾校', ratingAvg: 4.5, ratingCount: 10 }])
    api.schoolPublicDetail
      .mockRejectedValueOnce(new Error('详情服务离线'))
      .mockResolvedValueOnce({ id: 1, name: '安心驾校' })
    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true, ElDialog: dialogStub } } })
    await flushPromises()

    await wrapper.get('#schools .rank-panel li button').trigger('click')
    await flushPromises()

    expect(api.schoolPublicDetail).toHaveBeenCalledWith(1)
    const retryButton = wrapper.get('[data-testid="retry-school-detail"]')
    expect(retryButton.text()).toBe('重试')
    await retryButton.trigger('click')
    await flushPromises()

    expect(api.schoolPublicDetail).toHaveBeenCalledTimes(2)
    expect(api.schoolPublicDetail).toHaveBeenLastCalledWith(1)
    expect(wrapper.get('[role="dialog"]').text()).toContain('安心驾校')
    expect(api.schoolsPublic).toHaveBeenCalledOnce()
    expect(api.schoolsPublicRankings).toHaveBeenCalledOnce()
    expect(api.coachesPublicRankings).toHaveBeenCalledOnce()
    expect(api.reviewsPublicRecent).toHaveBeenCalledOnce()
  })

  it('passes refreshed reviews to the marquee stream and keeps it interactive', async () => {
    const initialReviews = Array.from({ length: 6 }, (_, index) => ({
      id: index + 1,
      reviewerLabel: '初始学员',
      content: `初始评价${index + 1}`,
    }))
    const refreshedReviews = Array.from({ length: 6 }, (_, index) => ({
      id: index + 11,
      reviewerLabel: '刷新后的学员',
      content: `刷新后的评价${index + 1}`,
    }))
    api.reviewsPublicRecent
      .mockResolvedValueOnce(initialReviews)
      .mockResolvedValueOnce(refreshedReviews)

    const wrapper = mount(HomePage, {
      global: { stubs: { AiChatPanel: true, MockExamPanel: true } },
    })
    try {
      await flushPromises()
      const discovery = wrapper.findComponent(SchoolDiscoverySection)
      expect(discovery.props('reviews')).toEqual(initialReviews)
      expect(discovery.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('marquee')
      expect(discovery.get('[data-testid="reviews-carousel"]').attributes('data-review-count')).toBe('6')

      await wrapper.get('#schools .reviews-panel header .text-button').trigger('click')
      await flushPromises()
      await nextTick()

      expect(api.reviewsPublicRecent).toHaveBeenCalledTimes(2)
      expect(api.reviewsPublicRecent).toHaveBeenLastCalledWith(15)
      expect(discovery.props('reviews')).toEqual(refreshedReviews)
      expect(discovery.text()).toContain('刷新后的学员')
      expect(discovery.get('[data-testid="review-slide-0"]').isVisible()).toBe(true)

      // 暂停/继续与上下步进控件在刷新后依然可用
      const pauseToggle = discovery.get('[data-testid="review-toggle-pause"]')
      await pauseToggle.trigger('click')
      expect(discovery.get('[data-testid="reviews-carousel"]').attributes('data-scroll-state')).toBe('paused')
      await pauseToggle.trigger('click')
      expect(discovery.get('[data-testid="reviews-carousel"]').attributes('data-scroll-state')).toBe('scrolling')
    } finally {
      wrapper.unmount()
    }
  })

  it('ignores stale public ranking responses and keeps loading for the newest retry', async () => {
    const first = deferred()
    const second = deferred()
    api.schoolsPublicRankings.mockResolvedValueOnce([]).mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)
    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    const discovery = wrapper.findComponent(SchoolDiscoverySection)
    const retry = discovery.props('retrySchools')
    const firstRequest = retry()
    const secondRequest = retry()
    first.resolve([{ id: 1, name: '旧榜单' }])
    await flushPromises()

    expect(discovery.text()).not.toContain('旧榜单')
    expect(discovery.text()).toContain('正在加载...')

    second.resolve([{ id: 2, name: '新榜单' }])
    await Promise.all([firstRequest, secondRequest])
    await flushPromises()
    expect(discovery.text()).toContain('新榜单')
    expect(discovery.text()).not.toContain('旧榜单')
  })

  it('ignores stale coach responses when the selected school changes', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    const first = deferred()
    const second = deferred()
    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollment = wrapper.findComponent(EnrollmentSection)
    const loadCoaches = enrollment.props('loadCoaches')

    api.coachesPublicBySchool.mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)
    const firstRequest = loadCoaches(1)
    const secondRequest = loadCoaches(2)
    first.resolve([{ id: 1, name: '旧教练' }])
    await flushPromises()
    expect(enrollment.text()).not.toContain('旧教练')
    expect(enrollment.props('coachLoading')).toBe(true)

    second.resolve([{ id: 2, name: '新教练' }])
    await Promise.all([firstRequest, secondRequest])
    await flushPromises()
    expect(enrollment.props('coaches')).toEqual([{ id: 2, name: '新教练' }])
    expect(enrollment.text()).not.toContain('旧教练')
  })

  it('keeps the newest school detail when A and B are opened quickly', async () => {
    const first = deferred()
    const second = deferred()
    api.schoolsPublicRankings.mockResolvedValueOnce([{ id: 1, name: '驾校A' }, { id: 2, name: '驾校B' }])
    api.schoolPublicDetail.mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)
    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true, 'el-dialog': dialogStub } } })
    await flushPromises()
    const discovery = wrapper.findComponent(SchoolDiscoverySection)
    const buttons = discovery.findAll('.rank-panel li .text-button')
    const firstRequest = buttons[0].trigger('click')
    const secondRequest = buttons[1].trigger('click')
    second.resolve({ id: 2, name: '驾校B详情' })
    await flushPromises()
    first.resolve({ id: 1, name: '驾校A详情' })
    await Promise.all([firstRequest, secondRequest])
    await flushPromises()

    expect(wrapper.get('[role="dialog"]').text()).toContain('驾校B详情')
    expect(wrapper.get('[role="dialog"]').text()).not.toContain('驾校A详情')
  })

  it.each([
    ['smooth', false, 'smooth'],
    ['reduced motion', true, 'auto'],
  ])('uses %s scrolling for anchor navigation', async (_label, reduced, behavior) => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: reduced, addListener: vi.fn(), removeListener: vi.fn() }))
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    const element = wrapper.get('#schools').element
    const scrollIntoView = vi.fn()
    Object.defineProperty(element, 'scrollIntoView', { configurable: true, value: scrollIntoView })
    vi.spyOn(document, 'getElementById').mockImplementation((id) => id === 'schools' ? element : null)
    await wrapper.get('.site-nav button:nth-child(5)').trigger('click')

    expect(scrollIntoView).toHaveBeenCalledWith({ behavior, block: 'start' })
    vi.unstubAllGlobals()
  })

  it('falls back to smooth scrolling when matchMedia is unavailable', async () => {
    vi.stubGlobal('matchMedia', undefined)
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    const element = wrapper.get('#schools').element
    const scrollIntoView = vi.fn()
    Object.defineProperty(element, 'scrollIntoView', { configurable: true, value: scrollIntoView })
    vi.spyOn(document, 'getElementById').mockImplementation((id) => id === 'schools' ? element : null)
    await wrapper.get('.site-nav button:nth-child(5)').trigger('click')

    expect(scrollIntoView).toHaveBeenCalledWith({ behavior: 'smooth', block: 'start' })
    vi.unstubAllGlobals()
  })

  it('does not request student-only data for a guest', async () => {
    mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(api.studentEnrollment).not.toHaveBeenCalled()
    expect(api.wrongBookPage).not.toHaveBeenCalled()
    expect(api.mockRecords).not.toHaveBeenCalled()
    expect(api.schoolsPublic).toHaveBeenCalledOnce()
    expect(api.schoolsPublicRankings).toHaveBeenCalledOnce()
    expect(api.coachesPublicRankings).toHaveBeenCalledOnce()
    expect(api.reviewsPublicRecent).toHaveBeenCalledOnce()
  })

  it('starts public requests before a delayed profile restoration finishes', async () => {
    Object.assign(store, { token: 'student-token', user: null, isStudent: false })
    const profile = deferred()
    store.loadProfile.mockReturnValue(profile.promise)

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })

    expect(api.schoolsPublic).toHaveBeenCalledOnce()
    expect(api.schoolsPublicRankings).toHaveBeenCalledOnce()
    expect(api.coachesPublicRankings).toHaveBeenCalledOnce()
    expect(api.reviewsPublicRecent).toHaveBeenCalledOnce()
    expect(api.studentEnrollment).not.toHaveBeenCalled()

    profile.resolve()
    await flushPromises()
    wrapper.unmount()
  })

  it('starts all student-only requests after profile confirmation and keeps the section loading state', async () => {
    Object.assign(store, { token: 'student-token', user: null, isStudent: false })
    const enrollment = deferred()
    const wrongBook = deferred()
    const records = deferred()
    const sequence = []
    store.loadProfile.mockImplementation(async () => {
      sequence.push('profile')
      store.user = { roleCode: 'STUDENT', nickname: '小林' }
      store.isStudent = true
    })
    api.studentEnrollment.mockImplementation(() => { sequence.push('enrollment'); return enrollment.promise })
    api.wrongBookPage.mockImplementation(() => { sequence.push('wrong-book'); return wrongBook.promise })
    api.mockRecords.mockImplementation(() => { sequence.push('records'); return records.promise })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    expect(store.loadProfile).toHaveBeenCalledOnce()
    expect(api.studentEnrollment).toHaveBeenCalledOnce()
    expect(api.wrongBookPage).toHaveBeenCalledWith({ current: 1, size: 1 })
    expect(api.mockRecords).toHaveBeenCalledWith({ current: 1, size: 1 })
    expect(sequence.indexOf('profile')).toBeLessThan(sequence.indexOf('enrollment'))
    expect(sequence.indexOf('profile')).toBeLessThan(sequence.indexOf('wrong-book'))
    expect(sequence.indexOf('profile')).toBeLessThan(sequence.indexOf('records'))
    expect(wrapper.find('[data-testid="student-state-loading"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(false)
    expect(wrapper.findAll('.student-snapshot strong').map((item) => item.text())).toEqual([
      '科目一阶段',
      '加载中',
      '加载中',
      '加载中',
    ])

    enrollment.resolve({ enrolled: false })
    wrongBook.resolve({ total: 3 })
    records.resolve({ records: [] })
    await flushPromises()

    expect(wrapper.find('[data-testid="student-state-loading"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(true)
    expect(wrapper.findAll('.student-snapshot strong').map((item) => item.text())).toEqual([
      '科目一阶段',
      '3 道',
      '暂无',
      '尚未报名驾校',
    ])
  })

  it('does not let a stale profile restoration clear or expose the new session', async () => {
    Object.assign(store, { token: 'old-token', user: null, isStudent: false })
    const profile = deferred()
    store.loadProfile.mockImplementation(async () => {
      await profile.promise
      store.user = { id: 1, roleCode: 'STUDENT', nickname: '旧用户' }
      store.isStudent = true
    })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    Object.assign(store, { token: 'new-token', user: { id: 2, roleCode: 'COACH', nickname: '新用户' }, isStudent: false })
    await flushPromises()

    profile.resolve({ id: 1, roleCode: 'STUDENT', nickname: '旧用户' })
    await flushPromises()

    expect(store.clearAuth).not.toHaveBeenCalled()
    expect(store.token).toBe('new-token')
    expect(store.user).toEqual({ id: 2, roleCode: 'COACH', nickname: '新用户' })
    expect(wrapper.text()).toContain('新用户')
    expect(wrapper.text()).not.toContain('旧用户')
    expect(api.studentEnrollment).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not clear a same-token replacement session when the old profile fails', async () => {
    Object.assign(store, { token: 'shared-token', user: null, isStudent: false })
    const profile = deferred()
    store.loadProfile.mockReturnValue(profile.promise)

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    Object.assign(store, { token: 'shared-token', user: { id: 2, roleCode: 'COACH', nickname: '新用户' }, isStudent: false })
    await flushPromises()

    profile.reject(new Error('旧 profile 失败'))
    await flushPromises()

    expect(store.clearAuth).not.toHaveBeenCalled()
    expect(store.token).toBe('shared-token')
    expect(store.user).toEqual({ id: 2, roleCode: 'COACH', nickname: '新用户' })
    expect(wrapper.text()).toContain('新用户')
    expect(api.studentEnrollment).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('keeps the latest student identity when token and user arrive in separate ticks during profile restoration', async () => {
    Object.assign(store, { token: 'old-token', user: null, isStudent: false })
    const profile = deferred()
    store.loadProfile.mockImplementation(async () => {
      await profile.promise
      store.user = { id: 1, roleCode: 'STUDENT', nickname: '旧用户' }
      store.isStudent = true
    })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    Object.assign(store, { token: 'new-token' })
    await nextTick()
    Object.assign(store, { user: { id: 2, roleCode: 'STUDENT', nickname: '新学员' }, isStudent: true })
    await nextTick()

    profile.resolve({ id: 1, roleCode: 'STUDENT', nickname: '旧用户' })
    await flushPromises()

    expect(store.token).toBe('new-token')
    expect(store.user).toEqual({ id: 2, roleCode: 'STUDENT', nickname: '新学员' })
    expect(api.studentEnrollment).toHaveBeenCalledOnce()
    expect(api.wrongBookPage).toHaveBeenCalledOnce()
    expect(api.wrongBookPage).toHaveBeenCalledWith({ current: 1, size: 1 })
    expect(api.mockRecords).toHaveBeenCalledOnce()
    expect(api.mockRecords).toHaveBeenCalledWith({ current: 1, size: 1 })
    expect(wrapper.text()).toContain('新学员')
    expect(wrapper.text()).not.toContain('旧用户')
    wrapper.unmount()
  })

  it('keeps the latest coach identity when a split replacement arrives before profile restoration fails', async () => {
    Object.assign(store, { token: 'old-token', user: null, isStudent: false })
    const profile = deferred()
    store.loadProfile.mockImplementation(async () => {
      try {
        await profile.promise
      } finally {
        store.user = { id: 1, roleCode: 'STUDENT', nickname: '旧用户' }
        store.isStudent = true
      }
    })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    Object.assign(store, { token: 'new-token' })
    await nextTick()
    Object.assign(store, { user: { id: 2, roleCode: 'COACH', nickname: '新教练' }, isStudent: false })
    await nextTick()

    profile.reject(new Error('旧 profile 失败'))
    await flushPromises()

    expect(store.clearAuth).not.toHaveBeenCalled()
    expect(store.token).toBe('new-token')
    expect(store.user).toEqual({ id: 2, roleCode: 'COACH', nickname: '新教练' })
    expect(wrapper.text()).toContain('新教练')
    expect(wrapper.text()).not.toContain('旧用户')
    wrapper.unmount()
  })

  it('invalidates all deferred private requests across student identity changes', async () => {
    Object.assign(store, { token: 'token-a', user: { id: 1, roleCode: 'STUDENT', nickname: '学员A' }, isStudent: true })
    const aEnrollment = deferred()
    const aWrongBook = deferred()
    const aRecords = deferred()
    const bEnrollment = deferred()
    const bWrongBook = deferred()
    const bRecords = deferred()
    api.studentEnrollment.mockImplementationOnce(() => aEnrollment.promise).mockImplementationOnce(() => bEnrollment.promise)
    api.wrongBookPage.mockImplementationOnce(() => aWrongBook.promise).mockImplementationOnce(() => bWrongBook.promise)
    api.mockRecords.mockImplementationOnce(() => aRecords.promise).mockImplementationOnce(() => bRecords.promise)

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    Object.assign(store, { token: 'token-b', user: { id: 2, roleCode: 'STUDENT', nickname: '学员B' }, isStudent: true })
    await flushPromises()

    expect(api.studentEnrollment).toHaveBeenCalledTimes(2)
    expect(api.wrongBookPage).toHaveBeenCalledTimes(2)
    expect(api.mockRecords).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('学员B')
    expect(wrapper.find('[data-testid="student-state-loading"]').exists()).toBe(true)

    aEnrollment.resolve({ enrolled: true, schoolName: 'A驾校' })
    aWrongBook.resolve({ total: 99 })
    aRecords.resolve({ records: [{ id: 'a', subject: 1 }] })
    await flushPromises()
    expect(wrapper.text()).not.toContain('A驾校')
    expect(wrapper.text()).not.toContain('99 道')

    bEnrollment.resolve({ enrolled: true, schoolName: 'B驾校' })
    bWrongBook.resolve({ total: 2 })
    bRecords.resolve({ records: [{ id: 'b', subject: 4 }] })
    await flushPromises()
    expect(wrapper.text()).toContain('B驾校')
    expect(wrapper.text()).toContain('2 道')
    expect(wrapper.text()).not.toContain('A驾校')
    wrapper.unmount()
  })

  it('only ends stale enrollment submission loading after identity changes', async () => {
    Object.assign(store, { token: 'token-a', user: { id: 1, roleCode: 'STUDENT', nickname: '学员A' }, isStudent: true })
    const submit = deferred()
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.studentEnroll.mockReturnValue(submit.promise)
    store.setAuth = vi.fn()

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const submission = enrollmentSection.props('submitEnrollment')({ schoolId: 1, coachId: 2, phone: '13800138000', email: 'a@example.com' })
    await flushPromises()

    Object.assign(store, { token: 'token-b', user: { id: 2, roleCode: 'STUDENT', nickname: '学员B' }, isStudent: true })
    await flushPromises()
    submit.resolve({ token: 'stale-token', user: { id: 1, roleCode: 'STUDENT', nickname: '旧用户' } })
    await submission
    await flushPromises()

    expect(store.setAuth).not.toHaveBeenCalled()
    expect(api.studentEnrollment).toHaveBeenCalledTimes(2)
    expect(wrapper.findComponent(EnrollmentSection).props('submitting')).toBe(false)
    expect(store.token).toBe('token-b')
    expect(store.user.nickname).toBe('学员B')
    wrapper.unmount()
  })

  it('ends enrollment submission loading after a successful auth handoff', async () => {
    Object.assign(store, { token: 'token-a', user: { id: 1, roleCode: 'STUDENT', nickname: '学员A' }, isStudent: true })
    const submit = deferred()
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.studentEnroll.mockReturnValue(submit.promise)
    store.setAuth = vi.fn((token, user) => Object.assign(store, { token, user, isStudent: true }))

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const submission = enrollmentSection.props('submitEnrollment')({ schoolId: 1, coachId: 2, phone: '13800138000', email: 'a@example.com' })

    await nextTick()
    expect(enrollmentSection.props('submitting')).toBe(true)
    submit.resolve({ token: 'token-b', user: { id: 2, roleCode: 'STUDENT', nickname: '学员B' } })
    await submission
    await flushPromises()

    expect(store.setAuth).toHaveBeenCalledWith('token-b', { id: 2, roleCode: 'STUDENT', nickname: '学员B' })
    expect(enrollmentSection.props('submitting')).toBe(false)
    wrapper.unmount()
  })

  it('releases enrollment submission for the new identity while the old request is pending', async () => {
    Object.assign(store, { token: 'token-a', user: { id: 1, roleCode: 'STUDENT', nickname: '学员A' }, isStudent: true })
    const first = deferred()
    const second = deferred()
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.studentEnroll.mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)
    store.setAuth = vi.fn()

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const payload = { schoolId: 1, coachId: 2, phone: '13800138000', email: 'a@example.com' }
    const oldSubmission = enrollmentSection.props('submitEnrollment')(payload)
    await nextTick()
    expect(enrollmentSection.props('submitting')).toBe(true)

    Object.assign(store, { token: 'token-b', user: { id: 2, roleCode: 'STUDENT', nickname: '学员B' }, isStudent: true })
    await flushPromises()
    expect(enrollmentSection.props('submitting')).toBe(false)

    const newSubmission = enrollmentSection.props('submitEnrollment')(payload)
    expect(api.studentEnroll).toHaveBeenCalledTimes(2)
    second.resolve(undefined)
    await newSubmission

    first.resolve({ token: 'stale-token', user: { id: 1, roleCode: 'STUDENT', nickname: '旧用户' } })
    await oldSubmission
    await flushPromises()
    expect(store.setAuth).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('releases review submission for the new identity and ignores the old response', async () => {
    Object.assign(store, { token: 'token-a', user: { id: 1, roleCode: 'STUDENT', nickname: '学员A' }, isStudent: true })
    const first = deferred()
    const second = deferred()
    api.studentEnrollment.mockResolvedValue({ enrolled: true, canSubmitReview: true })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.studentReview.mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const payload = { schoolStars: 4, coachStars: 5 }
    const oldSubmission = enrollmentSection.props('submitReview')(payload)
    await nextTick()
    expect(enrollmentSection.props('reviewSubmitting')).toBe(true)

    Object.assign(store, { token: 'token-b', user: { id: 2, roleCode: 'STUDENT', nickname: '学员B' }, isStudent: true })
    await flushPromises()
    expect(enrollmentSection.props('reviewSubmitting')).toBe(false)
    const enrollmentCallsBeforeOldResponse = api.studentEnrollment.mock.calls.length
    const reviewRefreshCallsBeforeOldResponse = api.reviewsPublicRecent.mock.calls.length

    const newSubmission = enrollmentSection.props('submitReview')(payload)
    expect(api.studentReview).toHaveBeenCalledTimes(2)
    first.resolve(undefined)
    await oldSubmission
    await flushPromises()
    expect(api.studentEnrollment.mock.calls.length).toBe(enrollmentCallsBeforeOldResponse)
    expect(api.reviewsPublicRecent.mock.calls.length).toBe(reviewRefreshCallsBeforeOldResponse)

    second.resolve(undefined)
    await newSubmission
    await flushPromises()
    expect(api.studentEnrollment.mock.calls.length).toBeGreaterThan(enrollmentCallsBeforeOldResponse)
    expect(api.reviewsPublicRecent.mock.calls.length).toBeGreaterThan(reviewRefreshCallsBeforeOldResponse)
    wrapper.unmount()
  })

  it('guards direct parallel enrollment and review submissions at the page boundary', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    const enrollmentSubmit = deferred()
    const reviewSubmit = deferred()
    api.studentEnrollment.mockResolvedValue({ enrolled: true, canSubmitReview: true })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.studentEnroll.mockReturnValue(enrollmentSubmit.promise)
    api.studentReview.mockReturnValue(reviewSubmit.promise)

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const enrollmentPayload = { schoolId: 1, coachId: 2, phone: '13800138000', email: 'a@example.com' }
    const reviewPayload = { schoolStars: 4, coachStars: 5 }

    const firstEnrollment = enrollmentSection.props('submitEnrollment')(enrollmentPayload)
    const secondEnrollment = enrollmentSection.props('submitEnrollment')(enrollmentPayload)
    expect(api.studentEnroll).toHaveBeenCalledOnce()
    enrollmentSubmit.resolve({ enrolled: true })
    await Promise.all([firstEnrollment, secondEnrollment])

    const firstReview = enrollmentSection.props('submitReview')(reviewPayload)
    const secondReview = enrollmentSection.props('submitReview')(reviewPayload)
    expect(api.studentReview).toHaveBeenCalledOnce()
    reviewSubmit.resolve(undefined)
    await Promise.all([firstReview, secondReview])
    wrapper.unmount()
  })

  it('does not let a stale enrollment retry overwrite the latest response', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    const first = deferred()
    const second = deferred()
    api.studentEnrollment.mockImplementationOnce(() => first.promise).mockImplementationOnce(() => second.promise)
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    const firstRequest = enrollmentSection.props('retryStudent')()

    first.resolve({ enrolled: true, schoolName: '旧驾校' })
    await flushPromises()
    expect(enrollmentSection.props('enrollment')).toBe(null)
    expect(enrollmentSection.props('studentLoading')).toBe(true)

    second.resolve({ enrolled: false })
    await firstRequest
    await flushPromises()
    expect(enrollmentSection.props('enrollment')).toEqual({ enrolled: false })
    expect(enrollmentSection.props('studentLoading')).toBe(false)
  })

  it('does not write a pending private response after logout', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    const enrollment = deferred()
    api.studentEnrollment.mockReturnValue(enrollment.promise)
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)

    await wrapper.get('.header-actions .quiet-action').trigger('click')
    enrollment.resolve({ enrolled: true })
    await flushPromises()

    expect(enrollmentSection.props('enrollment')).toBe(null)
    expect(enrollmentSection.props('studentLoading')).toBe(false)
    expect(enrollmentSection.props('studentError')).toBe('')
  })

  it('does not write a pending private response after unmount', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    const enrollment = deferred()
    api.studentEnrollment.mockReturnValue(enrollment.promise)
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()
    const enrollmentSection = wrapper.findComponent(EnrollmentSection)
    wrapper.unmount()

    enrollment.resolve({ enrolled: true })
    await flushPromises()

    expect(enrollmentSection.props('enrollment')).toBe(null)
    expect(enrollmentSection.props('studentLoading')).toBe(true)
    expect(enrollmentSection.props('studentError')).toBe('')
  })

  it('shows no wrong-book data after a successful empty response', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0, records: [] })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(wrapper.findAll('.student-snapshot strong')[1].text()).toBe('暂无')
  })

  it('handles profile restoration failure by clearing authentication and skipping private requests', async () => {
    Object.assign(store, { token: 'expired-token', user: null, isStudent: false })
    store.loadProfile.mockRejectedValueOnce(new Error('expired'))

    mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(store.clearAuth).toHaveBeenCalledOnce()
    expect(api.studentEnrollment).not.toHaveBeenCalled()
    expect(api.wrongBookPage).not.toHaveBeenCalled()
    expect(api.mockRecords).not.toHaveBeenCalled()
  })

  it('clears authentication when profile restoration succeeds without a user', async () => {
    Object.assign(store, { token: 'empty-profile-token', user: null, isStudent: false })
    store.loadProfile.mockResolvedValueOnce(undefined)

    mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(store.clearAuth).toHaveBeenCalledOnce()
    expect(api.studentEnrollment).not.toHaveBeenCalled()
    expect(api.wrongBookPage).not.toHaveBeenCalled()
    expect(api.mockRecords).not.toHaveBeenCalled()
  })

  it('keeps enrollment available when only the wrong-book request fails', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockRejectedValueOnce(new Error('错题服务离线')).mockResolvedValue({ total: 4 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="student-state-error"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="student-wrong-book-error"]').text()).toContain('错题不可用')
    expect(wrapper.findAll('.student-snapshot strong')[1].text()).toBe('暂不可用')

    await wrapper.get('[data-testid="retry-wrong-book"]').trigger('click')
    await flushPromises()
    expect(api.wrongBookPage).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="student-wrong-book-error"]').exists()).toBe(false)
  })

  it('keeps enrollment available when only the latest-record request fails', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 4 })
    api.mockRecords.mockRejectedValueOnce(new Error('成绩服务离线')).mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="student-state-error"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="student-records-error"]').text()).toContain('成绩不可用')
    expect(wrapper.findAll('.student-snapshot strong')[2].text()).toBe('暂不可用')

    await wrapper.get('[data-testid="retry-records"]').trigger('click')
    await flushPromises()
    expect(api.mockRecords).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="student-records-error"]').exists()).toBe(false)
  })

  it('blocks enrollment when the enrollment request fails and retries only that state', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockRejectedValueOnce(new Error('报名状态离线')).mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 4 })
    api.mockRecords.mockResolvedValue({ records: [] })

    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    await flushPromises()

    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="student-state-error"]').text()).toContain('报名状态离线')
    expect(wrapper.findAll('.student-snapshot strong')[3].text()).toBe('暂不可用')
    await wrapper.get('[data-testid="retry-student"]').trigger('click')
    await flushPromises()

    expect(api.studentEnrollment).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="submit-enrollment"]').exists()).toBe(true)
  })

  it('keeps practice and simulation payloads at the page boundary', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 7 })
    api.mockRecords.mockResolvedValue({ records: [] })
    const wrapper = mount(HomePage, { global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    try {
      await flushPromises()

      await wrapper.get('[data-testid="start-practice"]').trigger('click')
      expect(wrapper.get('[data-testid="focused-exam"]').attributes('data-mode')).toBe('WRONG_BOOK')
      expect(document.body.querySelector('[role="dialog"]')).not.toBeNull()

      await wrapper.get('[data-testid="open-simulation-4"]').trigger('click')
      expect(wrapper.get('[data-testid="focused-exam"]').attributes('data-mode')).toBe('SIMULATION')
    } finally {
      wrapper.unmount()
      document.body.querySelectorAll('.focused-exam').forEach((node) => node.remove())
    }
  })

  it('does not let a real simulation click observe the previous wrong-book boundary', async () => {
    Object.assign(store, { token: 'student-token', user: { roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 7 })
    api.mockRecords.mockResolvedValue({ records: [] })
    const wrapper = mount(HomePage, { attachTo: document.body, global: { stubs: { AiChatPanel: true, MockExamPanel: true } } })
    try {
      await flushPromises()

      const practiceClick = wrapper.get('[data-testid="start-practice"]').trigger('click')
      await practiceClick
      expect(wrapper.get('[data-testid="focused-exam"]').attributes('data-mode')).toBe('WRONG_BOOK')

      const simulationClick = wrapper.get('[data-testid="open-simulation-4"]').trigger('click')
      await simulationClick
      expect(wrapper.get('[data-testid="focused-exam"]').attributes('data-mode')).toBe('SIMULATION')
    } finally {
      wrapper.unmount()
      document.body.querySelectorAll('.focused-exam').forEach((node) => node.remove())
    }
  })

  it('clears transform to none after scroll-reveal finishes so homepage bands never trap fixed modals', () => {
    const source = readFileSync('src/views/HomePage.vue', 'utf8')

    expect(source).toMatch(/\.home-page\.motion-ready\s+\[data-reveal\]\.is-revealed\s*\{[^}]*transform:\s*none;/)
    expect(source).not.toMatch(/\.home-page\.motion-ready\s+\[data-reveal\]\.is-revealed\s*\{[^}]*transform:\s*translateY\(0\)/)
  })

  it('places the AI flagship band directly in the first screen before flow-exam without scroll-reveal hiding', async () => {
    const wrapper = mount(HomePage, {
      attachTo: document.body,
      global: { stubs: { AiChatPanel: true, MockExamPanel: true } },
    })
    await flushPromises()

    const heroBand = wrapper.get('.hero-band')
    const aiBand = wrapper.get('.ai-band')
    const flowExamBand = wrapper.get('.flow-exam-band')

    expect(aiBand.element.compareDocumentPosition(flowExamBand.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(heroBand.attributes('data-reveal')).toBeUndefined()
    expect(aiBand.attributes('data-reveal')).toBeUndefined()
    expect(wrapper.find('.lane-divider').exists()).toBe(false)
    expect(wrapper.findAll('.site-nav button').map((btn) => btn.text())).toEqual([
      '首页',
      'AI 助手',
      '学车流程',
      '模拟考试',
      '驾校榜单',
      '报名入口',
    ])
  })

  it('focuses the AI chat input with preventScroll when clicking the nav AI button or hero AI trigger', async () => {
    const focusSpy = vi.fn()
    const wrapper = mount(HomePage, {
      attachTo: document.body,
      global: {
        stubs: {
          AiChatPanel: {
            template: '<div data-testid="ai-panel-stub"><textarea /></div>',
            methods: { focusInput(options) { focusSpy(options) } },
          },
          MockExamPanel: true,
        },
      },
    })
    await flushPromises()

    await wrapper.get('.site-nav .nav-ai-link').trigger('click')
    await wrapper.get('.ai-pill-trigger').trigger('click')

    expect(focusSpy).toHaveBeenCalledTimes(2)
    expect(focusSpy).toHaveBeenNthCalledWith(1, { preventScroll: true })
    expect(focusSpy).toHaveBeenNthCalledWith(2, { preventScroll: true })
  })

  it('uses the unified clean daylight cobalt palette, WCAG AA contrast tokens, mobile button centering, and mono BrandMark', () => {
    const homeSource = readFileSync('src/views/HomePage.vue', 'utf8')
    const examHubSource = readFileSync('src/components/home/ExamHub.vue', 'utf8')

    expect(homeSource).toContain('variant="mono"')
    expect(homeSource).toContain('--hp-canvas: #f7f8fa;')
    expect(homeSource).toContain('--hp-primary: #2563eb;')
    expect(homeSource).toContain('--hp-ink-muted: #526074;')
    expect(homeSource).toContain('--hp-danger: #b91c1c;')
    expect(homeSource).toMatch(/\.school-entry\s*\{[^}]*align-items:\s*center;[^}]*justify-content:\s*center;/)
    expect(homeSource).not.toContain('#14241e')
    expect(homeSource).not.toContain('#faf7f0')
    expect(examHubSource).toContain('--exam-primary: #2563eb;')
  })

  it('loads public batch and detail review insights in HomePage and passes them into pure SchoolDiscoverySection', async () => {
    api.schoolsPublicRankings.mockResolvedValueOnce([
      { id: 1, name: '光谷星辰驾校', ratingAvg: 4.85, ratingCount: 18 },
      { id: 2, name: '江夏阳光驾校', ratingAvg: 4.6, ratingCount: 9 },
    ])
    api.publicReviewInsightsBatch.mockResolvedValueOnce({
      1: {
        status: 'READY',
        reviewCount: 18,
        pros: [{ label: '教学耐心', count: 9 }, { label: '约车快', count: 6 }],
      },
    })
    api.schoolPublicDetail.mockResolvedValueOnce({ id: 1, name: '光谷星辰驾校' })
    api.publicReviewInsight.mockResolvedValueOnce({
      targetType: 'SCHOOL',
      targetId: 1,
      status: 'READY',
      reviewCount: 18,
      avgStars: 4.85,
      summaryText: '光谷星辰驾校教练耐心、收费透明。',
      dimensions: [{ key: 'PATIENCE', label: '教学耐心', score: 4.9, mentionCount: 9 }],
      pros: [{ label: '教学耐心', count: 9 }],
      cons: [],
      aiGenerated: true,
    })

    const wrapper = mount(HomePage, {
      global: { stubs: { AiChatPanel: true, MockExamPanel: true, ElDialog: dialogStub } },
    })
    await flushPromises()

    expect(api.publicReviewInsightsBatch).toHaveBeenCalledWith('SCHOOL', [1, 2], { silentError: true })
    expect(wrapper.get('[data-testid="school-rank-tags-1"]').text()).toContain('教学耐心')

    await wrapper.get('#schools .rank-panel li button').trigger('click')
    await flushPromises()

    expect(api.publicReviewInsight).toHaveBeenCalledWith('SCHOOL', 1, { silentError: true })
    expect(wrapper.get('[role="dialog"]').text()).toContain('光谷星辰驾校教练耐心、收费透明。')
  })

  it('handles guest prefill-enroll banner + login/register redirect params, repeated student school switching, and start-smart-drill navigation', async () => {
    api.schoolsPublic.mockResolvedValue([
      { id: 1, name: '光谷星辰驾校' },
      { id: 2, name: '江夏阳光驾校' },
    ])
    const aiChatStub = {
      name: 'AiChatPanel',
      template: `<div data-testid="ai-chat-stub">
        <button data-testid="stub-prefill-1" @click="$emit('prefill-enroll', { schoolId: 1, schoolName: '光谷星辰驾校' })">预填1</button>
        <button data-testid="stub-prefill-2" @click="$emit('prefill-enroll', { schoolId: 2, schoolName: '江夏阳光驾校' })">预填2</button>
        <button data-testid="stub-drill" @click="$emit('start-smart-drill', { subject: 1, mode: 'smart-drill', chapter: '交通信号与标志', questionCount: 15, routePath: '/app/mock-exam' })">开练</button>
      </div>`,
      emits: ['prefill-enroll', 'inquire-school', 'start-smart-drill'],
    }

    // Guest prefill flow
    const guestWrapper = mount(HomePage, {
      attachTo: document.body,
      global: { stubs: { AiChatPanel: aiChatStub, MockExamPanel: true } },
    })
    await flushPromises()

    await guestWrapper.get('[data-testid="stub-prefill-1"]').trigger('click')
    await flushPromises()
    expect(guestWrapper.get('[data-testid="guest-prefill-banner"]').text()).toContain('已预选【光谷星辰驾校】，登录/注册学员后自动填充')

    await guestWrapper.get('.header-actions button.quiet-action').trigger('click')
    expect(routerPush).toHaveBeenCalledWith({
      path: '/login',
      query: { redirect: '/?scroll=enroll&enrollSchoolId=1' },
    })

    await guestWrapper.get('.header-actions button.small-primary').trigger('click')
    expect(routerPush).toHaveBeenCalledWith({
      path: '/register',
      query: { scroll: 'enroll', enrollSchoolId: '1' },
    })

    // Smart drill launch flow
    await guestWrapper.get('[data-testid="stub-drill"]').trigger('click')
    expect(routerPush).toHaveBeenCalledWith({
      path: '/app/mock-exam',
      query: { subject: '1', mode: 'smart-drill', chapter: '交通信号与标志', count: '15' },
    })
    guestWrapper.unmount()

    // Un-enrolled student repeated prefill overwrite flow
    Object.assign(store, { token: 'student-token', user: { id: 7, roleCode: 'STUDENT', nickname: '小林' }, isStudent: true })
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    api.wrongBookPage.mockResolvedValue({ total: 0 })
    api.mockRecords.mockResolvedValue({ records: [] })
    api.coachesPublicBySchool.mockResolvedValue([])

    const studentWrapper = mount(HomePage, {
      attachTo: document.body,
      global: { stubs: { AiChatPanel: aiChatStub, MockExamPanel: true } },
    })
    await flushPromises()

    await studentWrapper.get('[data-testid="stub-prefill-1"]').trigger('click')
    await flushPromises()
    expect(api.coachesPublicBySchool).toHaveBeenCalledWith(1)

    await studentWrapper.get('[data-testid="stub-prefill-2"]').trigger('click')
    await flushPromises()
    expect(api.coachesPublicBySchool).toHaveBeenCalledWith(2)
  })

  it('stacks roadmap and exam hub as full-width bands and wires roadmap AI prompt action', async () => {
    const homeSource = readFileSync('src/views/HomePage.vue', 'utf8')
    expect(homeSource).toMatch(/\.flow-exam-band\s*\{[^}]*grid-template-columns:\s*1fr;/)

    const prefillSpy = vi.fn()
    const wrapper = mount(HomePage, {
      attachTo: document.body,
      global: {
        stubs: {
          AiChatPanel: {
            template: '<div data-testid="ai-panel-stub"><textarea /></div>',
            methods: {
              focusInput: vi.fn(),
              prefillPrompt(text, opts) { prefillSpy(text, opts) },
            },
          },
          MockExamPanel: true,
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="stage-1-ai-action"]').trigger('click')
    expect(prefillSpy).toHaveBeenCalledTimes(1)
    expect(prefillSpy.mock.calls[0][0]).toContain('科目一')
  })
})
