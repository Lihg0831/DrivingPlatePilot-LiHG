import { flushPromises, mount } from '@vue/test-utils'
import { h, inject, provide } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AgentModelSettings from './AgentModelSettings.vue'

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
  ElForm: { template: '<form><slot /></form>' },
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
    props: ['modelValue', 'title'],
    emits: ['update:modelValue'],
    template: '<div v-if="modelValue" role="dialog"><h3>{{ title }}</h3><slot /><slot name="footer" /></div>',
  },
  ElDrawer: {
    props: ['modelValue', 'title'],
    emits: ['update:modelValue'],
    template: '<div v-if="modelValue" class="el-drawer" role="region" :aria-label="title"><h3>{{ title }}</h3><slot /></div>',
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
})
