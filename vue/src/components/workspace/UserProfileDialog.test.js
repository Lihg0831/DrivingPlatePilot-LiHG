import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import * as authApi from '@/api/auth'
import UserProfileDialog from './UserProfileDialog.vue'

const mockStore = reactive({
  token: 'old-jwt',
  user: {
    id: 101,
    username: 'coach01',
    nickname: '张教练',
    roleCode: 'COACH',
    phone: '13800138000',
    email: 'coach01@example.com',
  },
  setUser: vi.fn((u) => { mockStore.user = u }),
  setAuth: vi.fn((t, u) => { mockStore.token = t; mockStore.user = u }),
})

vi.mock('@/stores/user', () => ({
  useUserStore: () => mockStore,
}))

vi.mock('@/api/auth', () => ({
  fetchMe: vi.fn(),
  updateMyProfile: vi.fn(),
  changeMyPassword: vi.fn(),
}))

const stubs = {
  Dialog: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open" data-stub-dialog><slot /></div>',
  },
  DialogContent: { template: '<div data-testid="user-profile-dialog"><slot /></div>' },
  DialogHeader: { template: '<div><slot /></div>' },
  DialogTitle: { template: '<h2><slot /></h2>' },
  DialogDescription: { template: '<p><slot /></p>' },
  DialogFooter: { template: '<div><slot /></div>' },
  Tabs: {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    template: '<div data-tabs :data-active="modelValue"><slot /></div>',
  },
  TabsList: { template: '<div><slot /></div>' },
  TabsTrigger: {
    props: ['value'],
    template: '<button type="button" :data-tab-trigger="value" @click="$parent.$parent.$emit(\'update:modelValue\', value)"><slot /></button>',
  },
  TabsContent: {
    props: ['value'],
    template: '<div :data-tab-panel="value"><slot /></div>',
  },
}

describe('UserProfileDialog.vue (AC-PF-01 / AC-PF-02)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockStore.token = 'old-jwt'
    mockStore.user = {
      id: 101,
      username: 'coach01',
      nickname: '张教练',
      roleCode: 'COACH',
      phone: '13800138000',
      email: 'coach01@example.com',
    }
  })

  it('loads coach profile on open, submits role-scoped updates, and syncs Pinia store', async () => {
    authApi.fetchMe.mockResolvedValue({
      id: 101,
      username: 'coach01',
      nickname: '张教练',
      roleCode: 'COACH',
      phone: '13800138000',
      email: 'coach01@example.com',
      schoolName: '星辰驾校',
      coachLicenseNo: 'JZ-001',
      coachSpecialty: 'C1 科目二',
      coachIntro: '耐心教学',
      createTime: '2026-08-01 09:00:00',
    })
    authApi.updateMyProfile.mockResolvedValue({
      id: 101,
      username: 'coach01',
      nickname: '张金牌教练',
      roleCode: 'COACH',
      phone: '13900139000',
      email: 'coach01@example.com',
      schoolName: '星辰驾校',
      coachLicenseNo: 'JZ-009',
      coachSpecialty: 'C1 科目二/科目三',
      coachIntro: '十年教龄',
    })

    const wrapper = mount(UserProfileDialog, {
      props: { open: false },
      global: { stubs },
    })
    expect(authApi.fetchMe).not.toHaveBeenCalled()

    await wrapper.setProps({ open: true })
    await flushPromises()

    expect(authApi.fetchMe).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('星辰驾校')
    expect(wrapper.get('[data-testid="profile-input-license-no"]').element.value).toBe('JZ-001')

    await wrapper.get('[data-testid="profile-input-nickname"]').setValue('张金牌教练')
    await wrapper.get('[data-testid="profile-input-phone"]').setValue('13900139000')
    await wrapper.get('[data-testid="profile-input-license-no"]').setValue('JZ-009')
    await wrapper.get('[data-testid="profile-input-specialty"]').setValue('C1 科目二/科目三')
    await wrapper.get('[data-testid="profile-input-intro"]').setValue('十年教龄')
    await wrapper.get('[data-testid="profile-save-btn"]').trigger('submit')
    await flushPromises()

    expect(authApi.updateMyProfile).toHaveBeenCalledWith({
      nickname: '张金牌教练',
      phone: '13900139000',
      email: 'coach01@example.com',
      avatar: '',
      licenseNo: 'JZ-009',
      specialty: 'C1 科目二/科目三',
      intro: '十年教龄',
    })
    expect(mockStore.setUser).toHaveBeenCalled()
    expect(mockStore.user.nickname).toBe('张金牌教练')
    expect(wrapper.get('[data-testid="profile-success"]').text()).toContain('个人资料已保存')
  })

  it('displays masked ID card for STUDENT and omits blank idCardNo from update payload', async () => {
    mockStore.user = { id: 202, username: 'stu01', nickname: '小明', roleCode: 'STUDENT' }
    authApi.fetchMe.mockResolvedValue({
      id: 202,
      username: 'stu01',
      nickname: '小明',
      roleCode: 'STUDENT',
      schoolName: '星辰驾校',
      coachName: '张教练',
      learningStage: 2,
      idCardMasked: '4201**********1234',
    })
    authApi.updateMyProfile.mockResolvedValue({
      id: 202,
      username: 'stu01',
      nickname: '王小明',
      roleCode: 'STUDENT',
      idCardMasked: '4201**********1234',
    })

    const wrapper = mount(UserProfileDialog, {
      props: { open: false },
      global: { stubs },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()

    expect(wrapper.text()).toContain('4201**********1234')
    expect(wrapper.text()).toContain('科目二实操')

    await wrapper.get('[data-testid="profile-input-nickname"]').setValue('王小明')
    await wrapper.get('[data-testid="profile-save-btn"]').trigger('submit')
    await flushPromises()

    const sentPayload = authApi.updateMyProfile.mock.calls[0][0]
    expect(sentPayload).toEqual({
      nickname: '王小明',
      phone: '',
      email: '',
      avatar: '',
    })
    expect(sentPayload.idCardNo).toBeUndefined()
  })

  it('validates password form and refreshes auth token via store.setAuth on success', async () => {
    authApi.fetchMe.mockResolvedValue({ ...mockStore.user })
    authApi.changeMyPassword.mockResolvedValue({
      token: 'fresh-jwt-v2',
      user: { ...mockStore.user },
    })

    const wrapper = mount(UserProfileDialog, {
      props: { open: false },
      global: { stubs },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()

    // Mismatched confirm password -> client error, no API call
    await wrapper.get('[data-testid="password-input-current"]').setValue('oldPass123')
    await wrapper.get('[data-testid="password-input-new"]').setValue('newPass456')
    await wrapper.get('[data-testid="password-input-confirm"]').setValue('different456')
    await wrapper.get('[data-testid="password-save-btn"]').trigger('submit')
    await flushPromises()

    expect(authApi.changeMyPassword).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="password-error"]').text()).toContain('不一致')

    // Valid submit -> refreshes token
    await wrapper.get('[data-testid="password-input-confirm"]').setValue('newPass456')
    await wrapper.get('[data-testid="password-save-btn"]').trigger('submit')
    await flushPromises()

    expect(authApi.changeMyPassword).toHaveBeenCalledWith({
      currentPassword: 'oldPass123',
      newPassword: 'newPass456',
    })
    expect(mockStore.setAuth).toHaveBeenCalledWith('fresh-jwt-v2', expect.objectContaining({ username: 'coach01' }))
    expect(wrapper.get('[data-testid="password-success"]').text()).toContain('密码已更新')
  })
})
