import request from '@/api/request'

/**
 * dev/demo 沙箱接口独立模块（仅在沙箱环境激活时可用）
 */

export function getSandboxStatus(config = {}) {
  return request.get('/sandbox/status', { skipAuth: true, ...config })
}

export function switchSandboxRole(roleCode, config = {}) {
  return request.post('/sandbox/switch-role', { roleCode }, { skipAuth: true, ...config })
}

export function resetSandboxData(config = {}) {
  return request.post('/sandbox/reset', {}, { skipAuth: true, ...config })
}

export function seedDemoPackages(includeBaselines = true, config = {}) {
  return request.post(`/sandbox/seed-demo-packages?includeBaselines=${Boolean(includeBaselines)}`, {}, config)
}
