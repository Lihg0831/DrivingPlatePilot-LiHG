export const PROVIDER_OPTIONS = [
  { value: 'DASHSCOPE_NATIVE', label: 'DashScope 原生 (DASHSCOPE_NATIVE)' },
  { value: 'OPENAI_COMPATIBLE', label: 'OpenAI 兼容 (OPENAI_COMPATIBLE)' },
]

export const ROLE_SCOPES = ['STUDENT', 'COACH', 'SCHOOL', 'ADMIN']
export const HOME_CHAT_SCOPE = 'HOME_CHAT'
export const RAG_EMBEDDING_SCOPE = 'RAG_EMBEDDING'

export const SCOPE_META = {
  GLOBAL: { title: '全局默认 (GLOBAL)', subtitle: '所有未单独覆盖的角色与首页对话默认继承此处配置' },
  HOME_CHAT: {
    title: '首页对话智能体 (HOME_CHAT)',
    subtitle: '仅作用于首页只读数据库问答智能体，独立于工作台四角色 Agent 与 RAG 向量检索',
  },
  RAG_EMBEDDING: {
    title: 'RAG 向量模型 (RAG_EMBEDDING)',
    subtitle: '仅作用于 AI 知识库题库与文档向量化检索；不继承全局聊天模型名，返回维度需与向量库一致',
  },
  STUDENT: { title: '学员端 (STUDENT)', subtitle: '仅作用于学员学习诊断 Agent' },
  COACH: { title: '教练端 (COACH)', subtitle: '仅作用于教练教学分析 Agent' },
  SCHOOL: { title: '驾校端 (SCHOOL)', subtitle: '仅作用于驾校运营管理 Agent' },
  ADMIN: { title: '管理员端 (ADMIN)', subtitle: '仅作用于管理员平台洞察 Agent' },
}

export const KEY_ACTION_LABELS = {
  KEEP: '保留现有密钥',
  REPLACE: '替换/录入新密钥',
  CLEAR: '清除覆盖（继承上级）',
}

function emptyToNull(value) {
  if (value === null || value === undefined) return null
  const trimmed = String(value).trim()
  return trimmed ? trimmed : null
}

/**
 * 规范化 URL Origin（scheme://host[:port]，去除默认端口 80/443）。
 * 空串返回 ''；非法 URL 或非 http/https 协议返回 null。
 */
export function normalizeOrigin(rawUrl) {
  if (rawUrl === null || rawUrl === undefined) return ''
  const trimmed = String(rawUrl).trim()
  if (!trimmed) return ''
  try {
    const parsed = new URL(trimmed)
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null
    }
    return parsed.origin.toLowerCase()
  } catch {
    return null
  }
}

/**
 * 判断草稿有效地址的 Origin 是否相对基线密钥地址发生了变更。
 */
export function isOriginChanged(baselineUrl, draftEffectiveUrl) {
  const baselineOrigin = normalizeOrigin(baselineUrl)
  if (!baselineOrigin) return false
  const draftOrigin = normalizeOrigin(draftEffectiveUrl)
  if (!draftOrigin) return true
  return baselineOrigin !== draftOrigin
}

/**
 * 计算当前允许的密钥操作动作集合：
 * - 主密钥未配置时返回空数组（禁止保存/测试）；
 * - Origin 变更或无已存密钥时禁用 KEEP；
 * - 角色填写自定义 baseUrl 时禁用 CLEAR。
 */
export function allowedKeyActions({
  scope,
  masterKeyConfigured = true,
  hasStoredKey = false,
  originChanged = false,
  draftBaseUrl = '',
  useConfig = true,
} = {}) {
  if (!masterKeyConfigured) return []
  const isGlobal = scope === 'GLOBAL'
  const hasCustomUrl = Boolean(String(draftBaseUrl ?? '').trim())
  const actions = []
  if (hasStoredKey && !originChanged) {
    actions.push('KEEP')
  }
  if (!isGlobal && !hasCustomUrl) {
    actions.push('CLEAR')
  } else if (isGlobal && !useConfig && !hasCustomUrl) {
    actions.push('CLEAR')
  }
  actions.push('REPLACE')
  return actions
}

export function createScopeFormState(scope, overview) {
  if (scope === 'GLOBAL') {
    const g = overview?.global || {}
    const hasRevision = Number(g.revision || 0) > 0
    return {
      expectedRevision: Number(g.revision ?? 0),
      providerType: g.providerType || overview?.environmentFallback?.provider || 'DASHSCOPE_NATIVE',
      baseUrl: g.baseUrl || '',
      modelName: g.modelName || '',
      useConfig: hasRevision ? Boolean(g.useConfig) : true,
      apiKeyAction: g.apiKeyConfigured ? 'KEEP' : 'REPLACE',
      apiKey: '',
      changeNote: '',
    }
  }
  const r = scope === HOME_CHAT_SCOPE
    ? (overview?.homeChat || {})
    : (scope === RAG_EMBEDDING_SCOPE
      ? (overview?.ragEmbedding || {})
      : (overview?.roles?.[scope] || {}))
  const hasRevision = Number(r.revision || 0) > 0
  return {
    expectedRevision: Number(r.revision ?? 0),
    providerType: r.providerType || '',
    baseUrl: r.baseUrl || '',
    modelName: r.modelName || '',
    useConfig: hasRevision ? Boolean(r.useConfig) : true,
    apiKeyAction: r.apiKeyConfigured ? 'KEEP' : (r.baseUrl ? 'REPLACE' : 'CLEAR'),
    apiKey: '',
    changeNote: '',
  }
}

export function buildSavePayload(scope, form) {
  const isReplace = form.apiKeyAction === 'REPLACE'
  return {
    expectedRevision: Number(form.expectedRevision ?? 0),
    providerType: emptyToNull(form.providerType),
    baseUrl: emptyToNull(form.baseUrl),
    modelName: emptyToNull(form.modelName),
    apiKeyAction: form.apiKeyAction,
    apiKey: isReplace ? emptyToNull(form.apiKey) : null,
    useConfig: Boolean(form.useConfig),
    changeNote: emptyToNull(form.changeNote),
  }
}

export function buildTestPayload(scope, form, { canFallbackEnvKey = false } = {}) {
  const trimmedKey = emptyToNull(form.apiKey)
  const useEnvFallbackKeep = scope === 'GLOBAL'
    && form.apiKeyAction === 'REPLACE'
    && !trimmedKey
    && canFallbackEnvKey
  const apiKeyAction = useEnvFallbackKeep ? 'KEEP' : form.apiKeyAction
  const isReplace = apiKeyAction === 'REPLACE'
  return {
    providerType: emptyToNull(form.providerType),
    baseUrl: emptyToNull(form.baseUrl),
    modelName: emptyToNull(form.modelName),
    apiKeyAction,
    apiKey: isReplace ? trimmedKey : null,
  }
}

export function clearSecretFields(form) {
  if (!form || typeof form !== 'object') return
  form.apiKey = ''
}

export function validateScopeForm(scope, form, {
  masterKeyConfigured = true,
  hasStoredKey = false,
  originChanged = false,
} = {}) {
  if (!masterKeyConfigured) {
    return { valid: false, message: '主密钥未配置，无法读取、保存或测试密钥' }
  }
  const baseUrlTrimmed = String(form.baseUrl ?? '').trim()
  if (baseUrlTrimmed && normalizeOrigin(baseUrlTrimmed) === null) {
    return { valid: false, message: '请输入合法的 http/https 模型服务地址' }
  }
  if (scope === 'GLOBAL' && form.useConfig) {
    if (!String(form.providerType ?? '').trim()) {
      return { valid: false, message: '请选择全局模型协议类型' }
    }
    if (!baseUrlTrimmed) {
      return { valid: false, message: '请填写全局 Base URL' }
    }
    if (!String(form.modelName ?? '').trim()) {
      return { valid: false, message: '请填写全局模型名称' }
    }
  }
  if (form.apiKeyAction === 'KEEP') {
    if (originChanged) {
      return { valid: false, message: '地址已更换，请重新输入该地址的 API Key' }
    }
    if (!hasStoredKey) {
      return { valid: false, message: '当前没有可保留的已存密钥，请录入新的 API Key' }
    }
  }
  if (form.apiKeyAction === 'REPLACE' && !String(form.apiKey ?? '').trim()) {
    if (!(scope === 'GLOBAL' && !form.useConfig)) {
      return { valid: false, message: '请输入 API Key' }
    }
  }
  if (form.apiKeyAction === 'CLEAR' && scope !== 'GLOBAL' && baseUrlTrimmed) {
    return { valid: false, message: '填写自定义地址时不能清除密钥，请录入该地址的 API Key' }
  }
  return { valid: true, message: '' }
}

/**
 * 将历史修订构造为回滚草稿/保存补丁：
 * 若目标修订的地址 Origin 与当前已存密钥一致（或角色不覆盖地址且不单独存密钥），可直接保存；
 * 若 Origin 发生变化或缺少可保留密钥，则标记 requiresKeyReentry=true 并回填到表单要求重录 Key。
 */
export function buildRollbackFormPatch(
  scope,
  revisionItem,
  currentBaselineUrl,
  currentHasStoredKey = false,
) {
  const targetBaseUrl = revisionItem?.baseUrl || ''
  const targetEffectiveUrl = targetBaseUrl || currentBaselineUrl || ''
  const originChanged = Boolean(currentBaselineUrl) && isOriginChanged(currentBaselineUrl, targetEffectiveUrl)
  const useConfig = revisionItem?.useConfig !== undefined ? Boolean(revisionItem.useConfig) : true

  let apiKeyAction = 'REPLACE'
  let requiresKeyReentry = false

  if (scope === 'GLOBAL') {
    if (!useConfig && !currentHasStoredKey) {
      apiKeyAction = 'CLEAR'
    } else if (currentHasStoredKey && !originChanged) {
      apiKeyAction = 'KEEP'
    } else {
      apiKeyAction = 'REPLACE'
      requiresKeyReentry = true
    }
  } else if (!targetBaseUrl && !revisionItem?.apiKeyConfigured) {
    apiKeyAction = 'CLEAR'
  } else if (currentHasStoredKey && !originChanged) {
    apiKeyAction = 'KEEP'
  } else if (!targetBaseUrl) {
    apiKeyAction = 'CLEAR'
  } else {
    apiKeyAction = 'REPLACE'
    requiresKeyReentry = true
  }

  return {
    providerType: revisionItem?.providerType || '',
    baseUrl: targetBaseUrl,
    modelName: revisionItem?.modelName || '',
    useConfig,
    apiKeyAction,
    apiKey: '',
    changeNote: `回滚至修订 #${revisionItem?.revision ?? ''}`,
    requiresKeyReentry,
  }
}
