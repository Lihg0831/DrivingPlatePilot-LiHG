import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, inject, nextTick, provide, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AgentModelSettings from './AgentModelSettings.vue'
import AgentModelSettingsSource from './AgentModelSettings.vue?raw'
import AgentModelScopeCardSource from '@/components/admin/AgentModelScopeCard.vue?raw'

const api = vi.hoisted(() => ({
  getAgentModelOverview: vi.fn(),
  saveAgentModelConfig: vi.fn(),
  testAgentModelConnection: vi.fn(),
  getAgentModelRevisions: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/agentModel', () => api)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

const TableDataKey = Symbol('tableData')

const stubs = {
  ElCard: { template: '<section class="el-card"><slot name="header" /><slot /></section>' },
  ElAlert: {
    props: ['title', 'description', 'type'],
    template: '<div class="el-alert" :data-type="type"><strong>{{ title }}</strong><p v-if="description">{{ description }}</p><slot /></div>',
  },
  ElTag: { props: ['type'], template: '<span class="el-tag"><slot /></span>' },
  ElButton: {
    props: ['loading', 'disabled', 'type'],
    emits: ['click'],
    template: '<button :disabled="disabled" :data-loading="loading" @click="$emit(\'click\')"><slot /></button>',
  },
  ElForm: { props: ['labelPosition'], template: '<form :data-label-position="labelPosition"><slot /></form>' },
  ElFormItem: { props: ['label'], template: '<label><span>{{ label }}</span><slot /></label>' },
  ElInput: {
    props: ['modelValue', 'disabled', 'type', 'placeholder'],
    emits: ['update:modelValue'],
    template: '<input :value="modelValue" :type="type || \'text\'" :disabled="disabled" :placeholder="placeholder" @input="$emit(\'update:modelValue\', $event.target.value)" />',
  },
  ElSelect: {
    props: ['modelValue', 'disabled'],
    emits: ['update:modelValue'],
    template: '<select :value="modelValue" :disabled="disabled" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
  },
  ElOption: { props: ['value', 'label'], template: '<option :value="value">{{ label }}</option>' },
  ElRadioGroup: {
    props: ['modelValue', 'disabled'],
    emits: ['update:modelValue'],
    template: '<div class="radio-group"><slot /></div>',
  },
  ElRadio: {
    inheritAttrs: false,
    props: ['value', 'disabled'],
    template: '<label><input type="radio" v-bind="$attrs" :value="value" :disabled="disabled" /><slot /></label>',
  },
  ElSwitch: {
    props: ['modelValue', 'disabled'],
    emits: ['update:modelValue'],
    template: '<input type="checkbox" :checked="modelValue" :disabled="disabled" @change="$emit(\'update:modelValue\', $event.target.checked)" />',
  },
  ElDialog: {
    props: ['modelValue', 'title', 'width'],
    emits: ['update:modelValue'],
    template: '<div v-if="modelValue" role="dialog" :data-width="width"><h3>{{ title }}</h3><slot /><slot name="footer" /></div>',
  },
  ElDrawer: {
    props: ['modelValue', 'title', 'size'],
    emits: ['update:modelValue'],
    template: '<div v-if="modelValue" class="el-drawer" role="region" :aria-label="title" :data-size="size"><h3>{{ title }}</h3><slot /></div>',
  },
  ElTable: {
    props: ['data'],
    setup(props, { slots }) {
      provide(TableDataKey, () => props.data)
      return () => h('div', { class: 'el-table' }, slots.default?.())
    },
  },
  ElTableColumn: {
    props: ['prop', 'label'],
    setup(props, { slots }) {
      const getData = inject(TableDataKey, () => [])
      return () => h(
        'div',
        { class: 'el-table-col' },
        (getData() || []).map((row) =>
          h('div', { class: 'table-row' }, slots.default ? slots.default({ row }) : String(row[props.prop] ?? '')),
        ),
      )
    },
  },
  ElPagination: true,
  ElDescriptions: { template: '<div class="el-descriptions"><slot /></div>' },
  ElDescriptionsItem: { props: ['label'], template: '<div><span>{{ label }}</span><slot /></div>' },
  ElEmpty: { props: ['description'], template: '<div>{{ description }}</div>' },
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function makeOverview(overrides = {}) {
  return {
    enabled: false,
    masterKeyConfigured: true,
    allowedHostsConfigured: false,
    allowedHosts: [],
    environmentFallback: {
      configured: true,
      provider: 'DASHSCOPE_NATIVE',
      baseUrl: 'https://dashscope.aliyuncs.com',
      modelName: 'qwen-plus',
      apiKeyConfigured: true,
    },
    global: {
      revision: 2,
      providerType: 'OPENAI_COMPATIBLE',
      baseUrl: 'https://gateway.example.com/v1',
      modelName: 'qwen-plus',
      apiKeyConfigured: true,
      useConfig: true,
      updatedBy: '管理员',
      updatedAt: '2026-11-24T21:00:00+08:00',
      changeNote: '全局默认',
    },
    roles: {
      STUDENT: {
        source: 'GLOBAL',
        revision: 0,
        overrides: [],
        providerType: null,
        baseUrl: null,
        modelName: null,
        apiKeyConfigured: false,
        useConfig: true,
        effectiveProviderType: 'OPENAI_COMPATIBLE',
        effectiveBaseUrl: 'https://gateway.example.com/v1',
        effectiveModelName: 'qwen-plus',
        effectiveApiKeyConfigured: true,
        updatedBy: null,
        updatedAt: null,
        changeNote: null,
      },
      COACH: {
        source: 'ROLE',
        revision: 4,
        overrides: ['modelName'],
        providerType: null,
        baseUrl: null,
        modelName: 'gpt-4o-mini',
        apiKeyConfigured: false,
        useConfig: true,
        effectiveProviderType: 'OPENAI_COMPATIBLE',
        effectiveBaseUrl: 'https://gateway.example.com/v1',
        effectiveModelName: 'gpt-4o-mini',
        effectiveApiKeyConfigured: true,
        updatedBy: '管理员',
        updatedAt: '2026-11-24T21:05:00+08:00',
        changeNote: '教练专用模型',
      },
      SCHOOL: {
        source: 'GLOBAL',
        revision: 0,
        overrides: [],
        providerType: null,
        baseUrl: null,
        modelName: null,
        apiKeyConfigured: false,
        useConfig: true,
        effectiveProviderType: 'OPENAI_COMPATIBLE',
        effectiveBaseUrl: 'https://gateway.example.com/v1',
        effectiveModelName: 'qwen-plus',
        effectiveApiKeyConfigured: true,
        updatedBy: null,
        updatedAt: null,
        changeNote: null,
      },
      ADMIN: {
        source: 'GLOBAL',
        revision: 0,
        overrides: [],
        providerType: null,
        baseUrl: null,
        modelName: null,
        apiKeyConfigured: false,
        useConfig: true,
        effectiveProviderType: 'OPENAI_COMPATIBLE',
        effectiveBaseUrl: 'https://gateway.example.com/v1',
        effectiveModelName: 'qwen-plus',
        effectiveApiKeyConfigured: true,
        updatedBy: null,
        updatedAt: null,
        changeNote: null,
      },
    },
    ...overrides,
  }
}

function mountSettings() {
  return mount(AgentModelSettings, {
    global: { stubs },
  })
}

describe('AgentModelSettings.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getAgentModelOverview.mockResolvedValue(makeOverview())
    api.saveAgentModelConfig.mockResolvedValue({ revision: 3 })
    api.testAgentModelConnection.mockResolvedValue({
      success: true,
      category: 'OK',
      chat: 'OK',
      toolCall: 'OK',
      latencyMs: 320,
      model: 'qwen-plus',
      message: '连接可用，工具调用已通过',
    })
    api.getAgentModelRevisions.mockResolvedValue({
      items: [
        {
          revision: 2,
          providerType: 'OPENAI_COMPATIBLE',
          baseUrl: 'https://gateway.example.com/v1',
          modelName: 'qwen-plus',
          apiKeyConfigured: true,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '全局默认',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T21:00:00+08:00',
        },
        {
          revision: 1,
          providerType: 'DASHSCOPE_NATIVE',
          baseUrl: 'https://dashscope.aliyuncs.com',
          modelName: 'qwen-turbo',
          apiKeyConfigured: true,
          useConfig: true,
          changedFields: ['providerType', 'baseUrl', 'modelName'],
          changeNote: '初始版本',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T20:00:00+08:00',
        },
      ],
      total: 2,
      page: 1,
      pageSize: 20,
    })
  })

  it('renders switch-off info bar, §23 allowed-hosts warning, env fallback, global and 4 role cards', async () => {
    const wrapper = mountSettings()
    await flushPromises()

    expect(wrapper.get('[data-testid="switch-disabled-banner"]').text()).toContain('环境变量')
    expect(wrapper.get('[data-testid="allowed-hosts-warning"]').text()).toContain('AI_AGENT_MODEL_ALLOWED_HOSTS')
    expect(wrapper.get('[data-testid="allowed-hosts-warning"]').text()).toContain('默认值，待负责人确认')
    expect(wrapper.get('[data-testid="scope-card-GLOBAL"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="scope-card-STUDENT"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="scope-card-COACH"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="scope-card-SCHOOL"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="scope-card-ADMIN"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="scope-card-COACH"]').text()).toContain('ROLE')
  })

  it('shows red master-key-missing banner, keeps non-sensitive fields visible, and disables save/test', async () => {
    api.getAgentModelOverview.mockResolvedValue(
      makeOverview({
        masterKeyConfigured: false,
        global: {
          revision: 2,
          providerType: 'OPENAI_COMPATIBLE',
          baseUrl: 'https://gateway.example.com/v1',
          modelName: 'qwen-plus',
          apiKeyConfigured: false,
          useConfig: true,
          updatedBy: '管理员',
          updatedAt: '2026-11-24T21:00:00+08:00',
          changeNote: '',
        },
      }),
    )

    const wrapper = mountSettings()
    await flushPromises()

    expect(wrapper.get('[data-testid="master-key-missing-banner"]').text()).toContain('主密钥')
    const globalCard = wrapper.get('[data-testid="scope-card-GLOBAL"]')
    expect(globalCard.text()).toContain('不可用')
    expect(globalCard.get('[data-testid="save-btn-GLOBAL"]').attributes('disabled')).toBeDefined()
    expect(globalCard.get('[data-testid="test-btn-GLOBAL"]').attributes('disabled')).toBeDefined()
  })

  it('disables KEEP when origin changes and clears plaintext API key immediately after save', async () => {
    const wrapper = mountSettings()
    await flushPromises()

    const globalCard = wrapper.get('[data-testid="scope-card-GLOBAL"]')
    const baseUrlInput = globalCard.get('[data-testid="base-url-input-GLOBAL"]')
    await baseUrlInput.setValue('https://new-gateway.example.com/v1')
    await flushPromises()

    expect(globalCard.get('[data-testid="origin-changed-hint-GLOBAL"]').text()).toContain('API Key')
    expect(globalCard.get('[data-testid="key-action-keep-GLOBAL"]').attributes('disabled')).toBeDefined()

    const keyInput = globalCard.get('[data-testid="api-key-input-GLOBAL"]')
    await keyInput.setValue('sk-live-secret-123456')
    await globalCard.get('[data-testid="save-btn-GLOBAL"]').trigger('click')
    await flushPromises()

    expect(api.saveAgentModelConfig).toHaveBeenCalledWith(
      'GLOBAL',
      expect.objectContaining({
        expectedRevision: 2,
        baseUrl: 'https://new-gateway.example.com/v1',
        apiKeyAction: 'REPLACE',
        apiKey: 'sk-live-secret-123456',
      }),
    )
    expect(keyInput.element.value).toBe('')
    expect(message.success).toHaveBeenCalledWith(expect.stringContaining('总开关开启后对新任务生效'))
  })

  it('handles 409 revision conflict without overwriting unsaved form edits', async () => {
    const conflictErr = new Error('配置已被其他管理员修改，请刷新')
    conflictErr.code = 409
    api.saveAgentModelConfig.mockRejectedValueOnce(conflictErr)

    const wrapper = mountSettings()
    await flushPromises()

    const coachCard = wrapper.get('[data-testid="scope-card-COACH"]')
    const modelInput = coachCard.get('[data-testid="model-name-input-COACH"]')
    await modelInput.setValue('unsaved-custom-model')
    await coachCard.get('[data-testid="save-btn-COACH"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="conflict-banner"]').text()).toContain('刷新')
    expect(modelInput.element.value).toBe('unsaved-custom-model')
  })

  it('distinguishes chat success vs toolCall failure in test dialog and blocks duplicate test submits', async () => {
    let resolveTest
    api.testAgentModelConnection.mockReturnValueOnce(new Promise((resolve) => { resolveTest = resolve }))

    const wrapper = mountSettings()
    await flushPromises()

    const globalCard = wrapper.get('[data-testid="scope-card-GLOBAL"]')
    const testBtn = globalCard.get('[data-testid="test-btn-GLOBAL"]')
    await testBtn.trigger('click')
    await testBtn.trigger('click')

    expect(api.testAgentModelConnection).toHaveBeenCalledTimes(1)

    resolveTest({
      success: false,
      category: 'TOOL_UNSUPPORTED',
      chat: 'OK',
      toolCall: 'TOOL_UNSUPPORTED',
      latencyMs: 512,
      model: 'qwen-plus',
      message: '该模型不支持 Agent 所需的工具调用',
    })
    await flushPromises()

    const dialog = wrapper.get('[data-testid="agent-model-test-dialog"]')
    expect(dialog.text()).toContain('对话测试')
    expect(dialog.text()).toContain('工具调用')
    expect(dialog.text()).toContain('TOOL_UNSUPPORTED')
    expect(dialog.text()).toContain('该模型不支持 Agent 所需的工具调用')
  })

  it('opens history drawer and performs two-step rollback confirmation into a new revision save', async () => {
    const wrapper = mountSettings()
    await flushPromises()

    const coachCard = wrapper.get('[data-testid="scope-card-COACH"]')
    api.getAgentModelRevisions.mockResolvedValueOnce({
      items: [
        {
          revision: 4,
          providerType: null,
          baseUrl: null,
          modelName: 'gpt-4o-mini',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '教练专用模型',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T21:05:00+08:00',
        },
        {
          revision: 3,
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-max',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '旧版模型',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T19:00:00+08:00',
        },
      ],
      total: 2,
      page: 1,
      pageSize: 20,
    })

    await coachCard.get('[data-testid="history-btn-COACH"]').trigger('click')
    await flushPromises()

    const drawer = wrapper.get('[data-testid="revision-history-drawer"]')
    expect(drawer.text()).toContain('#3')
    expect(drawer.text()).toContain('qwen-max')

    await drawer.get('[data-testid="rollback-btn-3"]').trigger('click')
    await flushPromises()

    // Two-step confirmation: must not save before confirming
    expect(api.saveAgentModelConfig).not.toHaveBeenCalled()
    expect(drawer.get('[data-testid="rollback-confirm-box"]').text()).toContain('#3')

    await drawer.get('[data-testid="rollback-confirm-submit"]').trigger('click')
    await flushPromises()

    expect(api.saveAgentModelConfig).toHaveBeenCalledWith(
      'COACH',
      expect.objectContaining({
        expectedRevision: 4,
        modelName: 'qwen-max',
        apiKeyAction: 'CLEAR',
        useConfig: true,
        changeNote: expect.stringContaining('3'),
      }),
    )
  })

  it('declares WsAgentModelSettings name, renders compact top status bar, responsive ENV fallback grid, top-aligned labels, and responsive drawer', async () => {
    expect(AgentModelSettings.name).toBe('WsAgentModelSettings')

    const wrapper = mountSettings()
    await flushPromises()

    expect(wrapper.get('[data-testid="model-status-bar"]').exists()).toBe(true)
    const envGrid = wrapper.get('[data-testid="env-fallback-grid"]')
    expect(envGrid.classes()).toEqual(expect.arrayContaining(['grid', 'grid-cols-1', 'sm:grid-cols-2', 'lg:grid-cols-4']))
    expect(envGrid.text()).toContain('https://dashscope.aliyuncs.com')
    expect(AgentModelSettingsSource).not.toContain('<el-descriptions')
    expect(AgentModelScopeCardSource).toContain('label-position="top"')

    await wrapper.get('[data-testid="history-btn-GLOBAL"]').trigger('click')
    await flushPromises()
    const drawer = wrapper.get('[data-testid="revision-history-drawer"]')
    expect(drawer.attributes('data-size')).toBe('min(680px, 94vw)')
  })

  it('prevents stale overview and revision responses from overwriting newer state (latestOverviewSeq / latestRevisionsSeq)', async () => {
    const firstOverview = deferred()
    const secondOverview = deferred()
    api.getAgentModelOverview
      .mockReturnValueOnce(firstOverview.promise)
      .mockReturnValueOnce(secondOverview.promise)

    const wrapper = mountSettings()
    await nextTick()

    const secondLoad = wrapper.vm.loadOverview({ preserveDrafts: false })
    expect(api.getAgentModelOverview).toHaveBeenCalledTimes(2)
    secondOverview.resolve(makeOverview({
      environmentFallback: {
        configured: true,
        provider: 'OPENAI_COMPATIBLE',
        baseUrl: 'https://fresh-gateway.example.com/v1',
        modelName: 'fresh-model',
        apiKeyConfigured: true,
      },
    }))
    await secondLoad
    await flushPromises()

    expect(wrapper.get('[data-testid="env-fallback-grid"]').text()).toContain('fresh-model')

    firstOverview.resolve(makeOverview({
      environmentFallback: {
        configured: true,
        provider: 'DASHSCOPE_NATIVE',
        baseUrl: 'https://stale-gateway.example.com/v1',
        modelName: 'stale-model',
        apiKeyConfigured: true,
      },
    }))
    await flushPromises()

    expect(wrapper.get('[data-testid="env-fallback-grid"]').text()).toContain('fresh-model')
    expect(wrapper.get('[data-testid="env-fallback-grid"]').text()).not.toContain('stale-model')

    // Rapidly switch revision history scopes: stale first scope must not overwrite newer scope
    const firstRev = deferred()
    const secondRev = deferred()
    api.getAgentModelRevisions
      .mockReturnValueOnce(firstRev.promise)
      .mockReturnValueOnce(secondRev.promise)

    const rev1 = wrapper.vm.openHistory('GLOBAL')
    const rev2 = wrapper.vm.openHistory('COACH')

    secondRev.resolve({
      items: [{ revision: 9, modelName: 'coach-latest', baseUrl: null, changeNote: '最新', updatedBy: '管理员' }],
      total: 1,
    })
    await rev2
    await flushPromises()
    expect(wrapper.get('[data-testid="revision-history-drawer"]').text()).toContain('coach-latest')

    firstRev.resolve({
      items: [{ revision: 1, modelName: 'global-stale', baseUrl: null, changeNote: '旧版', updatedBy: '管理员' }],
      total: 1,
    })
    await rev1
    await flushPromises()
    expect(wrapper.get('[data-testid="revision-history-drawer"]').text()).toContain('coach-latest')
    expect(wrapper.get('[data-testid="revision-history-drawer"]').text()).not.toContain('global-stale')
  })

  it('closes revision drawer and test dialog on KeepAlive deactivation and refreshes in background on activation without losing drafts', async () => {
    const active = ref(true)
    const Host = defineComponent({
      setup() {
        return () => h(KeepAlive, { include: ['WsAgentModelSettings'] }, () => (active.value ? h(AgentModelSettings) : h('div', 'away')))
      },
    })

    const host = mount(Host, { global: { stubs } })
    await flushPromises()
    expect(api.getAgentModelOverview).toHaveBeenCalledTimes(1)

    // Edit draft & open both drawer and test dialog
    const coachModelInput = host.get('[data-testid="model-name-input-COACH"]')
    await coachModelInput.setValue('draft-kept-alive')
    await host.get('[data-testid="history-btn-GLOBAL"]').trigger('click')
    await host.get('[data-testid="test-btn-GLOBAL"]').trigger('click')
    await flushPromises()

    expect(host.find('[data-testid="revision-history-drawer"]').exists()).toBe(true)
    expect(host.find('[data-testid="agent-model-test-dialog"]').exists()).toBe(true)

    // Deactivate under KeepAlive -> closes drawer & dialog
    active.value = false
    await nextTick()
    await flushPromises()

    // Reactivate -> drawer & dialog stay closed, background overview refresh fires, draft is preserved
    active.value = true
    await nextTick()
    await flushPromises()

    expect(api.getAgentModelOverview).toHaveBeenCalledTimes(2)
    expect(host.find('[data-testid="revision-history-drawer"]').exists()).toBe(false)
    expect(host.find('[data-testid="agent-model-test-dialog"]').exists()).toBe(false)
    expect(host.get('[data-testid="model-name-input-COACH"]').element.value).toBe('draft-kept-alive')
  })

  it('deduplicates error toasts when API errors are already handled by interceptor and guards against unmount mutations', async () => {
    const handledErr = new Error('网络繁忙')
    handledErr.__handledByInterceptor = true
    api.saveAgentModelConfig.mockRejectedValueOnce(handledErr)

    const wrapper = mountSettings()
    await flushPromises()

    await wrapper.get('[data-testid="save-btn-GLOBAL"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="scope-error-GLOBAL"]').text()).toContain('网络繁忙')
    expect(message.error).not.toHaveBeenCalled()

    // Unhandled error (not flagged by interceptor) shows toast once
    api.saveAgentModelConfig.mockRejectedValueOnce(new Error('下游网关超时'))
    await wrapper.get('[data-testid="save-btn-GLOBAL"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="scope-error-GLOBAL"]').text()).toContain('下游网关超时')
    expect(message.error).toHaveBeenCalledWith('下游网关超时')

    // Late overview resolution after unmount does not throw
    const lateOverview = deferred()
    api.getAgentModelOverview.mockReturnValueOnce(lateOverview.promise)
    await wrapper.get('[data-testid="refresh-overview-btn"]').trigger('click')
    wrapper.unmount()
    lateOverview.resolve(makeOverview())
    await flushPromises()
  })

  it('guards loadOverview, loadRevisions, and confirmRollback against post-unmount and KeepAlive deactivation', async () => {
    const active = ref(true)
    const Host = defineComponent({
      setup() {
        return () => h(KeepAlive, { include: ['WsAgentModelSettings'] }, () => (active.value ? h(AgentModelSettings) : h('div', 'away')))
      },
    })

    const host = mount(Host, { global: { stubs } })
    await flushPromises()

    api.getAgentModelRevisions.mockResolvedValueOnce({
      items: [
        {
          revision: 3,
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-max',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '旧版模型',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T19:00:00+08:00',
        },
      ],
      total: 1,
      page: 1,
      pageSize: 20,
    })

    await host.get('[data-testid="history-btn-COACH"]').trigger('click')
    await flushPromises()
    expect(api.getAgentModelRevisions).toHaveBeenCalledTimes(1)

    await host.get('[data-testid="rollback-btn-3"]').trigger('click')
    await flushPromises()

    const rollbackOverview = deferred()
    api.getAgentModelOverview.mockReturnValueOnce(rollbackOverview.promise)
    await host.get('[data-testid="rollback-confirm-submit"]').trigger('click')
    await flushPromises()

    // Deactivate under KeepAlive while post-rollback loadOverview is still in flight
    active.value = false
    await nextTick()
    await flushPromises()

    rollbackOverview.resolve(makeOverview())
    await flushPromises()

    expect(api.getAgentModelRevisions).toHaveBeenCalledTimes(1)
    expect(message.error).not.toHaveBeenCalled()
    host.unmount()

    // Unmounting while post-rollback loadOverview is in flight must also skip getAgentModelRevisions,
    // and calling loadOverview / loadRevisions after unmount must be a no-op
    vi.clearAllMocks()
    api.getAgentModelOverview.mockResolvedValue(makeOverview())
    api.saveAgentModelConfig.mockResolvedValue({ revision: 5 })
    api.getAgentModelRevisions.mockResolvedValue({
      items: [
        {
          revision: 3,
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-max',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '旧版模型',
          updatedBy: '管理员',
          updatedAt: '2026-11-24T19:00:00+08:00',
        },
      ],
      total: 1,
      page: 1,
      pageSize: 20,
    })

    const wrapper = mountSettings()
    await flushPromises()

    await wrapper.get('[data-testid="history-btn-COACH"]').trigger('click')
    await flushPromises()
    expect(api.getAgentModelRevisions).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="rollback-btn-3"]').trigger('click')
    await flushPromises()

    const unmountOverview = deferred()
    api.getAgentModelOverview.mockReturnValueOnce(unmountOverview.promise)
    await wrapper.get('[data-testid="rollback-confirm-submit"]').trigger('click')
    await flushPromises()

    wrapper.unmount()
    unmountOverview.resolve(makeOverview())
    await flushPromises()

    expect(api.getAgentModelRevisions).toHaveBeenCalledTimes(1)

    const overviewCallsAfterUnmount = api.getAgentModelOverview.mock.calls.length
    await wrapper.vm.loadOverview({ preserveDrafts: false })
    await wrapper.vm.loadRevisions(1)
    expect(api.getAgentModelOverview).toHaveBeenCalledTimes(overviewCallsAfterUnmount)
    expect(api.getAgentModelRevisions).toHaveBeenCalledTimes(1)
  })

  it('clears testingScope and suppresses late test results/toasts when AgentModelTestDialog is dismissed mid-flight', async () => {
    const globalTest = deferred()
    const coachTest = deferred()
    api.testAgentModelConnection
      .mockReturnValueOnce(globalTest.promise)
      .mockReturnValueOnce(coachTest.promise)

    const wrapper = mountSettings()
    await flushPromises()

    const globalTestBtn = wrapper.get('[data-testid="test-btn-GLOBAL"]')
    const coachTestBtn = wrapper.get('[data-testid="test-btn-COACH"]')

    await globalTestBtn.trigger('click')
    await nextTick()
    expect(api.testAgentModelConnection).toHaveBeenCalledTimes(1)
    expect(globalTestBtn.attributes('data-loading')).toBe('true')
    expect(wrapper.find('[data-testid="agent-model-test-dialog"]').exists()).toBe(true)

    // Dismiss the dialog while GLOBAL test is still in flight
    const dialogComp = wrapper.getComponent('[data-testid="agent-model-test-dialog"]')
    dialogComp.vm.$emit('update:modelValue', false)
    await nextTick()

    expect(wrapper.find('[data-testid="agent-model-test-dialog"]').exists()).toBe(false)
    expect(globalTestBtn.attributes('data-loading')).toBe('false')

    // Immediately able to start a test for another scope without being blocked by stale testingScope
    await coachTestBtn.trigger('click')
    await nextTick()
    expect(api.testAgentModelConnection).toHaveBeenCalledTimes(2)
    expect(api.testAgentModelConnection).toHaveBeenLastCalledWith('COACH', expect.any(Object))
    expect(coachTestBtn.attributes('data-loading')).toBe('true')

    // Late rejection from dismissed GLOBAL test must not toast, overwrite error state, or clear COACH loading
    globalTest.reject(new Error('过期测试失败'))
    await flushPromises()

    expect(message.error).not.toHaveBeenCalled()
    expect(coachTestBtn.attributes('data-loading')).toBe('true')
    expect(wrapper.get('[data-testid="agent-model-test-dialog"]').text()).not.toContain('过期测试失败')

    // Active COACH test resolves normally
    coachTest.resolve({
      success: true,
      category: 'OK',
      chat: 'OK',
      toolCall: 'OK',
      latencyMs: 210,
      model: 'gpt-4o-mini',
      message: '教练模型连接正常',
    })
    await flushPromises()

    expect(coachTestBtn.attributes('data-loading')).toBe('false')
    expect(wrapper.get('[data-testid="agent-model-test-dialog"]').text()).toContain('教练模型连接正常')
  })

  it('clears historyLoading and pendingRollback and suppresses late rejection toasts when revision drawer is dismissed mid-flight', async () => {
    const wrapper = mountSettings()
    await flushPromises()

    await wrapper.get('[data-testid="history-btn-GLOBAL"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="rollback-btn-2"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="rollback-confirm-box"]').exists()).toBe(true)

    // Start an in-flight revision load while pendingRollback is active
    const inFlightRevisions = deferred()
    api.getAgentModelRevisions.mockReturnValueOnce(inFlightRevisions.promise)
    const pendingLoad = wrapper.vm.loadRevisions(2)
    await nextTick()

    // Dismiss the revision drawer mid-flight
    const drawerComp = wrapper.getComponent('[data-testid="revision-history-drawer"]')
    drawerComp.vm.$emit('update:modelValue', false)
    await nextTick()

    expect(wrapper.find('[data-testid="revision-history-drawer"]').exists()).toBe(false)

    // Late rejection from cancelled revision fetch must not toast or write historyError
    inFlightRevisions.reject(new Error('修订接口超时'))
    await pendingLoad
    await flushPromises()

    expect(message.error).not.toHaveBeenCalled()

    // Re-open the drawer shell directly without triggering a new fetch:
    // pendingRollback & historyError must remain cleared
    drawerComp.vm.$emit('update:modelValue', true)
    await nextTick()
    expect(wrapper.find('[data-testid="rollback-confirm-box"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="revision-history-drawer"]').text()).not.toContain('修订接口超时')

    // Verify historyLoading is immediately reset to false on dismiss when revisions list is empty
    const emptyMount = mountSettings()
    await flushPromises()
    const firstRev = deferred()
    api.getAgentModelRevisions.mockReturnValueOnce(firstRev.promise)
    const openPromise = emptyMount.vm.openHistory('GLOBAL')
    await nextTick()

    const emptyDrawerComp = emptyMount.getComponent('[data-testid="revision-history-drawer"]')
    expect(emptyDrawerComp.text()).not.toContain('暂无修订记录')

    emptyDrawerComp.vm.$emit('update:modelValue', false)
    await nextTick()
    emptyDrawerComp.vm.$emit('update:modelValue', true)
    await nextTick()
    expect(emptyDrawerComp.text()).toContain('暂无修订记录')

    firstRev.reject(new Error('首次加载被取消'))
    await openPromise
    await flushPromises()
    expect(message.error).not.toHaveBeenCalled()
    expect(emptyDrawerComp.text()).not.toContain('首次加载被取消')
  })

  it('renders independent HOME_CHAT card, shows switch-disabled banner when homeChatAgentEnabled is false, and supports save/test/history/rollback', async () => {
    api.getAgentModelOverview.mockResolvedValue(
      makeOverview({
        homeChatAgentEnabled: false,
        homeChatEnvironmentFallback: {
          configured: true,
          provider: 'OPENAI_COMPATIBLE',
          baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
          modelName: 'qwen-plus',
          apiKeyConfigured: true,
        },
        homeChat: {
          source: 'HOME_CHAT',
          revision: 2,
          overrides: ['modelName'],
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-turbo',
          apiKeyConfigured: false,
          useConfig: true,
          effectiveProviderType: 'OPENAI_COMPATIBLE',
          effectiveBaseUrl: 'https://gateway.example.com/v1',
          effectiveModelName: 'qwen-turbo',
          effectiveApiKeyConfigured: true,
          updatedBy: '管理员',
          updatedAt: '2026-12-20T10:00:00+08:00',
          changeNote: '首页对话提速',
        },
      }),
    )

    const wrapper = mountSettings()
    await flushPromises()

    const banner = wrapper.get('[data-testid="home-chat-switch-disabled-banner"]')
    expect(banner.text()).toContain('AI_CHAT_AGENT_ENABLED=false')

    const homeChatCard = wrapper.get('[data-testid="scope-card-HOME_CHAT"]')
    expect(homeChatCard.text()).toContain('HOME_CHAT')
    expect(homeChatCard.text()).toContain('qwen-turbo')
    expect(homeChatCard.get('[data-testid="save-btn-HOME_CHAT"]').attributes('disabled')).toBeUndefined()
    expect(homeChatCard.get('[data-testid="test-btn-HOME_CHAT"]').attributes('disabled')).toBeUndefined()

    await homeChatCard.get('[data-testid="test-btn-HOME_CHAT"]').trigger('click')
    await flushPromises()
    expect(api.testAgentModelConnection).toHaveBeenCalledWith(
      'HOME_CHAT',
      expect.objectContaining({
        modelName: 'qwen-turbo',
        apiKeyAction: 'CLEAR',
      }),
    )

    wrapper.getComponent('[data-testid="agent-model-test-dialog"]').vm.$emit('update:modelValue', false)
    await nextTick()

    await homeChatCard.get('[data-testid="save-btn-HOME_CHAT"]').trigger('click')
    await flushPromises()
    expect(api.saveAgentModelConfig).toHaveBeenCalledWith(
      'HOME_CHAT',
      expect.objectContaining({
        expectedRevision: 2,
        modelName: 'qwen-turbo',
        apiKeyAction: 'CLEAR',
      }),
    )

    api.getAgentModelRevisions.mockResolvedValueOnce({
      items: [
        {
          revision: 1,
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-plus',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '首版配置',
          updatedBy: '管理员',
          updatedAt: '2026-12-20T09:00:00+08:00',
        },
      ],
      total: 1,
      page: 1,
      pageSize: 20,
    })
    await homeChatCard.get('[data-testid="history-btn-HOME_CHAT"]').trigger('click')
    await flushPromises()
    expect(api.getAgentModelRevisions).toHaveBeenCalledWith('HOME_CHAT', { page: 1, pageSize: 20 })

    const drawer = wrapper.get('[data-testid="revision-history-drawer"]')
    await drawer.get('[data-testid="rollback-btn-1"]').trigger('click')
    await flushPromises()
    await drawer.get('[data-testid="rollback-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.saveAgentModelConfig).toHaveBeenLastCalledWith(
      'HOME_CHAT',
      expect.objectContaining({
        expectedRevision: 2,
        modelName: 'qwen-plus',
        apiKeyAction: 'CLEAR',
      }),
    )
  })

  it('hides home-chat switch banner when homeChatAgentEnabled is true and handles legacy overview without homeChat', async () => {
    api.getAgentModelOverview.mockResolvedValue(makeOverview({ homeChatAgentEnabled: true }))

    const wrapper = mountSettings()
    await flushPromises()

    expect(wrapper.find('[data-testid="scope-card-HOME_CHAT"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="home-chat-switch-disabled-banner"]').exists()).toBe(false)
  })

  it('shows honest rollback toast for HOME_CHAT when global enabled is true but homeChatAgentEnabled is false', async () => {
    api.getAgentModelOverview.mockResolvedValue(
      makeOverview({
        enabled: true,
        homeChatAgentEnabled: false,
        homeChat: {
          source: 'HOME_CHAT',
          revision: 2,
          overrides: ['modelName'],
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-turbo',
          apiKeyConfigured: false,
          useConfig: true,
          effectiveProviderType: 'OPENAI_COMPATIBLE',
          effectiveBaseUrl: 'https://gateway.example.com/v1',
          effectiveModelName: 'qwen-turbo',
          effectiveApiKeyConfigured: true,
          updatedBy: '管理员',
          updatedAt: '2026-12-20T10:00:00+08:00',
          changeNote: '首页对话提速',
        },
      }),
    )
    api.getAgentModelRevisions.mockResolvedValueOnce({
      items: [
        {
          revision: 1,
          providerType: null,
          baseUrl: null,
          modelName: 'qwen-plus',
          apiKeyConfigured: false,
          useConfig: true,
          changedFields: ['modelName'],
          changeNote: '首版配置',
          updatedBy: '管理员',
          updatedAt: '2026-12-20T09:00:00+08:00',
        },
      ],
      total: 1,
      page: 1,
      pageSize: 20,
    })

    const wrapper = mountSettings()
    await flushPromises()

    await wrapper.get('[data-testid="history-btn-HOME_CHAT"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="rollback-btn-1"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="rollback-confirm-submit"]').trigger('click')
    await flushPromises()

    expect(message.success).toHaveBeenCalledWith(expect.stringContaining('首页智能体开关开启后对新对话生效'))
    expect(message.success).not.toHaveBeenCalledWith(expect.stringContaining('将对新任务生效'))
  })

  it('renders RAG_EMBEDDING scope card without inheriting GLOBAL chat modelName and supports embedding probe & save', async () => {
    api.getAgentModelOverview.mockResolvedValue(
      makeOverview({
        ragEnabled: false,
        ragEmbeddingEnvironmentFallback: {
          configured: true,
          provider: 'DASHSCOPE_NATIVE',
          baseUrl: 'https://dashscope.aliyuncs.com',
          modelName: 'text-embedding-v4',
          apiKeyConfigured: true,
        },
        ragEmbedding: {
          source: 'ENV',
          revision: 1,
          overrides: [],
          providerType: null,
          baseUrl: null,
          modelName: null,
          apiKeyConfigured: false,
          useConfig: true,
          effectiveProviderType: 'OPENAI_COMPATIBLE',
          effectiveBaseUrl: 'https://gateway.example.com/v1',
          effectiveModelName: 'text-embedding-v4',
          effectiveApiKeyConfigured: true,
          updatedBy: '管理员',
          updatedAt: '2026-12-23T10:00:00+08:00',
          changeNote: '初始化向量模型',
        },
      }),
    )
    api.testAgentModelConnection.mockResolvedValueOnce({
      success: true,
      category: 'OK',
      chat: 'OK',
      toolCall: 'SKIPPED',
      latencyMs: 180,
      model: 'text-embedding-v4',
      message: '向量连接可用（维度 1024 匹配）',
    })

    const wrapper = mountSettings()
    await flushPromises()

    expect(wrapper.get('[data-testid="rag-embedding-switch-disabled-banner"]').text()).toContain('AI_RAG_ENABLED=false')
    const card = wrapper.get('[data-testid="scope-card-RAG_EMBEDDING"]')
    expect(card.text()).toContain('text-embedding-v4')
    const modelInput = card.get('[data-testid="model-name-input-RAG_EMBEDDING"]')
    expect(modelInput.attributes('placeholder')).toContain('text-embedding-v4')
    expect(modelInput.attributes('placeholder')).not.toContain('qwen-plus')

    await card.get('[data-testid="test-btn-RAG_EMBEDDING"]').trigger('click')
    await flushPromises()
    expect(api.testAgentModelConnection).toHaveBeenCalledWith('RAG_EMBEDDING', expect.any(Object))
    expect(wrapper.get('[data-testid="agent-model-test-dialog"]').text()).toContain('向量连接可用（维度 1024 匹配）')

    wrapper.getComponent('[data-testid="agent-model-test-dialog"]').vm.$emit('update:modelValue', false)
    await nextTick()

    await modelInput.setValue('text-embedding-3-small')
    await card.get('[data-testid="save-btn-RAG_EMBEDDING"]').trigger('click')
    await flushPromises()
    expect(api.saveAgentModelConfig).toHaveBeenCalledWith(
      'RAG_EMBEDDING',
      expect.objectContaining({
        expectedRevision: 1,
        modelName: 'text-embedding-3-small',
      }),
    )
  })
})
