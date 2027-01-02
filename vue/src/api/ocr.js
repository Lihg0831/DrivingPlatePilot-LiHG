import request from './request'

/**
 * 触发证件 OCR 自动识别（FEAT-02）。
 * 登录态请求自动携带 JWT；入驻未登录会话传入 onboardingBindToken 并跳过鉴权跳转。
 */
export function recognizeOcr(data, config = {}) {
  const hasBindToken = Boolean(data?.onboardingBindToken)
  const finalConfig = hasBindToken
    ? {
        ...config,
        skipAuth: true,
        skipUnauthorizedRedirect: true,
      }
    : config
  return request.post('/ocr/recognize', data, finalConfig)
}

/**
 * 获取管理员 / 驾校审核差异比对详情（水印原图 + OCR 提取值 + 提交值 + 一致/存疑标注）。
 */
export function fetchOcrAuditCompare(targetType, targetId, config = {}) {
  return request.get('/admin/ocr/compare', {
    ...config,
    params: {
      ...(config.params || {}),
      targetType,
      targetId,
    },
  })
}
