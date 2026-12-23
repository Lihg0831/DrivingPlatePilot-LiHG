import { describe, expect, it, vi } from 'vitest'
import {
  HOME_CHAT_SCOPE,
  RAG_EMBEDDING_SCOPE,
  SCOPE_META,
  allowedKeyActions,
  buildRollbackFormPatch,
  buildSavePayload,
  buildTestPayload,
  clearSecretFields,
  createScopeFormState,
  isOriginChanged,
  normalizeOrigin,
  validateScopeForm,
} from './agentModelForm'

const sampleOverview = {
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
    revision: 3,
    providerType: 'OPENAI_COMPATIBLE',
    baseUrl: 'https://gateway.example.com/v1',
    modelName: 'qwen-plus',
    apiKeyConfigured: true,
    useConfig: true,
    updatedBy: 'admin',
    updatedAt: '2026-11-24T21:00:00+08:00',
    changeNote: '初始化全局',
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
      revision: 5,
      overrides: ['modelName', 'apiKey'],
      providerType: null,
      baseUrl: null,
      modelName: 'gpt-4o-mini',
      apiKeyConfigured: true,
      useConfig: true,
      effectiveProviderType: 'OPENAI_COMPATIBLE',
      effectiveBaseUrl: 'https://gateway.example.com/v1',
      effectiveModelName: 'gpt-4o-mini',
      effectiveApiKeyConfigured: true,
      updatedBy: 'admin',
      updatedAt: '2026-11-24T21:10:00+08:00',
      changeNote: '教练切换模型',
    },
  },
}

describe('agentModelForm', () => {
  it('normalizes origins including default ports and rejects invalid protocols', () => {
    expect(normalizeOrigin('https://Gateway.Example.com:443/v1')).toBe('https://gateway.example.com')
    expect(normalizeOrigin('http://127.0.0.1:8080/v1')).toBe('http://127.0.0.1:8080')
    expect(normalizeOrigin('http://example.com:80/v1')).toBe('http://example.com')
    expect(normalizeOrigin('   ')).toBe('')
    expect(normalizeOrigin('ftp://example.com/v1')).toBeNull()
    expect(normalizeOrigin('not-a-url')).toBeNull()
  })

  it('initializes GLOBAL and ROLE forms with inheritance metadata and empty secret fields', () => {
    const globalForm = createScopeFormState('GLOBAL', sampleOverview)
    expect(globalForm.expectedRevision).toBe(3)
    expect(globalForm.providerType).toBe('OPENAI_COMPATIBLE')
    expect(globalForm.baseUrl).toBe('https://gateway.example.com/v1')
    expect(globalForm.apiKeyAction).toBe('KEEP')
    expect(globalForm.apiKey).toBe('')

    const studentForm = createScopeFormState('STUDENT', sampleOverview)
    expect(studentForm.expectedRevision).toBe(0)
    expect(studentForm.providerType).toBe('')
    expect(studentForm.baseUrl).toBe('')
    expect(studentForm.modelName).toBe('')
    expect(studentForm.apiKeyAction).toBe('CLEAR')
    expect(studentForm.apiKey).toBe('')

    const coachForm = createScopeFormState('COACH', sampleOverview)
    expect(coachForm.expectedRevision).toBe(5)
    expect(coachForm.modelName).toBe('gpt-4o-mini')
    expect(coachForm.apiKeyAction).toBe('KEEP')
    expect(coachForm.apiKey).toBe('')
  })

  it('detects origin changes and disables KEEP when baseUrl origin changes', () => {
    expect(
      isOriginChanged(
        'https://gateway.example.com/v1',
        'https://gateway.example.com:443/v2',
      ),
    ).toBe(false)

    expect(
      isOriginChanged(
        'https://gateway.example.com/v1',
        'https://other.example.com/v1',
      ),
    ).toBe(true)

    const actionsSameOrigin = allowedKeyActions({
      scope: 'GLOBAL',
      masterKeyConfigured: true,
      hasStoredKey: true,
      originChanged: false,
      draftBaseUrl: 'https://gateway.example.com/v2',
      useConfig: true,
    })
    expect(actionsSameOrigin).toContain('KEEP')
    expect(actionsSameOrigin).toContain('REPLACE')

    const actionsChangedOrigin = allowedKeyActions({
      scope: 'GLOBAL',
      masterKeyConfigured: true,
      hasStoredKey: true,
      originChanged: true,
      draftBaseUrl: 'https://other.example.com/v1',
      useConfig: true,
    })
    expect(actionsChangedOrigin).not.toContain('KEEP')
    expect(actionsChangedOrigin).toEqual(['REPLACE'])
  })

  it('disallows CLEAR on ROLE when custom baseUrl is provided and disallows KEEP without stored key', () => {
    expect(
      allowedKeyActions({
        scope: 'COACH',
        masterKeyConfigured: true,
        hasStoredKey: false,
        originChanged: false,
        draftBaseUrl: '',
        useConfig: true,
      }),
    ).toEqual(['CLEAR', 'REPLACE'])

    expect(
      allowedKeyActions({
        scope: 'COACH',
        masterKeyConfigured: true,
        hasStoredKey: false,
        originChanged: true,
        draftBaseUrl: 'https://coach-only.example.com/v1',
        useConfig: true,
      }),
    ).toEqual(['REPLACE'])
  })

  it('builds save and test payloads without leaking plaintext when action is KEEP or CLEAR', () => {
    const form = createScopeFormState('COACH', sampleOverview)
    form.apiKey = 'sk-should-not-be-sent-on-keep'
    form.changeNote = '  微调参数  '

    const saveKeep = buildSavePayload('COACH', form)
    expect(saveKeep).toEqual({
      expectedRevision: 5,
      providerType: null,
      baseUrl: null,
      modelName: 'gpt-4o-mini',
      apiKeyAction: 'KEEP',
      apiKey: null,
      useConfig: true,
      changeNote: '微调参数',
    })

    const testKeep = buildTestPayload('COACH', form)
    expect(testKeep).toEqual({
      providerType: null,
      baseUrl: null,
      modelName: 'gpt-4o-mini',
      apiKeyAction: 'KEEP',
      apiKey: null,
    })

    form.apiKeyAction = 'REPLACE'
    form.apiKey = '  sk-new-secret  '
    expect(buildSavePayload('COACH', form).apiKey).toBe('sk-new-secret')
    expect(buildTestPayload('COACH', form).apiKey).toBe('sk-new-secret')

    clearSecretFields(form)
    expect(form.apiKey).toBe('')
  })

  it('validates origin change and missing key before submit', () => {
    const form = createScopeFormState('GLOBAL', sampleOverview)
    form.baseUrl = 'https://evil.example.com/v1'
    const res = validateScopeForm('GLOBAL', form, {
      masterKeyConfigured: true,
      hasStoredKey: true,
      originChanged: true,
    })
    expect(res.valid).toBe(false)
    expect(res.message).toContain('API Key')

    const disabledMaster = validateScopeForm('GLOBAL', form, {
      masterKeyConfigured: false,
      hasStoredKey: true,
      originChanged: false,
    })
    expect(disabledMaster.valid).toBe(false)
  })

  it('builds rollback form patch from a historical revision', () => {
    const patch = buildRollbackFormPatch(
      'GLOBAL',
      {
        revision: 2,
        providerType: 'DASHSCOPE_NATIVE',
        baseUrl: 'https://dashscope.aliyuncs.com',
        modelName: 'qwen-max',
        useConfig: true,
      },
      'https://gateway.example.com/v1',
      true,
    )
    expect(patch.providerType).toBe('DASHSCOPE_NATIVE')
    expect(patch.baseUrl).toBe('https://dashscope.aliyuncs.com')
    expect(patch.modelName).toBe('qwen-max')
    expect(patch.useConfig).toBe(true)
    expect(patch.changeNote).toContain('2')
    expect(patch.requiresKeyReentry).toBe(true)
    expect(patch.apiKeyAction).toBe('REPLACE')
  })

  it('calls admin agent-model API endpoints without /api prefix', async () => {
    vi.resetModules()
    const requestMock = {
      get: vi.fn().mockResolvedValue({}),
      put: vi.fn().mockResolvedValue({}),
      post: vi.fn().mockResolvedValue({}),
    }
    vi.doMock('@/api/request', () => ({ default: requestMock }))
    const apiMod = await import('@/api/agentModel')

    await apiMod.getAgentModelOverview()
    await apiMod.saveAgentModelConfig('COACH', { expectedRevision: 1 })
    await apiMod.testAgentModelConnection('GLOBAL', { apiKeyAction: 'KEEP' })
    await apiMod.getAgentModelRevisions('GLOBAL', { page: 2, pageSize: 20 })

    expect(requestMock.get).toHaveBeenNthCalledWith(1, '/admin/ai-agent-models')
    expect(requestMock.put).toHaveBeenCalledWith('/admin/ai-agent-models/COACH', { expectedRevision: 1 })
    expect(requestMock.post).toHaveBeenCalledWith('/admin/ai-agent-models/GLOBAL/test', { apiKeyAction: 'KEEP' })
    expect(requestMock.get).toHaveBeenNthCalledWith(2, '/admin/ai-agent-models/GLOBAL/revisions', {
      params: { page: 2, pageSize: 20 },
    })
    vi.doUnmock('@/api/request')
  })

  it('exports HOME_CHAT_SCOPE and initializes HOME_CHAT form safely whether overview.homeChat is present or omitted', () => {
    expect(HOME_CHAT_SCOPE).toBe('HOME_CHAT')
    expect(SCOPE_META.HOME_CHAT?.title).toContain('首页对话智能体')

    const legacyFallbackForm = createScopeFormState('HOME_CHAT', sampleOverview)
    expect(legacyFallbackForm).toEqual({
      expectedRevision: 0,
      providerType: '',
      baseUrl: '',
      modelName: '',
      useConfig: true,
      apiKeyAction: 'CLEAR',
      apiKey: '',
      changeNote: '',
    })

    const configuredForm = createScopeFormState('HOME_CHAT', {
      ...sampleOverview,
      homeChat: {
        source: 'HOME_CHAT',
        revision: 4,
        overrides: ['providerType', 'baseUrl', 'modelName', 'apiKey'],
        providerType: 'OPENAI_COMPATIBLE',
        baseUrl: 'https://chat-gateway.example.com/v1',
        modelName: 'qwen-turbo',
        apiKeyConfigured: true,
        useConfig: true,
      },
    })
    expect(configuredForm.expectedRevision).toBe(4)
    expect(configuredForm.providerType).toBe('OPENAI_COMPATIBLE')
    expect(configuredForm.baseUrl).toBe('https://chat-gateway.example.com/v1')
    expect(configuredForm.modelName).toBe('qwen-turbo')
    expect(configuredForm.apiKeyAction).toBe('KEEP')
    expect(configuredForm.apiKey).toBe('')

    expect(
      allowedKeyActions({
        scope: 'HOME_CHAT',
        masterKeyConfigured: true,
        hasStoredKey: false,
        originChanged: true,
        draftBaseUrl: 'https://chat-gateway.example.com/v1',
        useConfig: true,
      }),
    ).toEqual(['REPLACE'])
  })

  it('exports RAG_EMBEDDING_SCOPE and initializes RAG_EMBEDDING form safely whether overview.ragEmbedding is present or omitted', () => {
    expect(RAG_EMBEDDING_SCOPE).toBe('RAG_EMBEDDING')
    expect(SCOPE_META.RAG_EMBEDDING?.title).toContain('RAG')

    const fallbackForm = createScopeFormState('RAG_EMBEDDING', sampleOverview)
    expect(fallbackForm.expectedRevision).toBe(0)
    expect(fallbackForm.apiKeyAction).toBe('CLEAR')
    expect(fallbackForm.modelName).toBe('')

    const configured = createScopeFormState('RAG_EMBEDDING', {
      ...sampleOverview,
      ragEmbedding: {
        source: 'RAG_EMBEDDING',
        revision: 2,
        overrides: ['modelName', 'apiKey'],
        providerType: 'DASHSCOPE_NATIVE',
        baseUrl: null,
        modelName: 'text-embedding-v4',
        apiKeyConfigured: true,
        useConfig: true,
      },
    })
    expect(configured.expectedRevision).toBe(2)
    expect(configured.modelName).toBe('text-embedding-v4')
    expect(configured.apiKeyAction).toBe('KEEP')
  })
})
