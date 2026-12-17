/**
 * 动态加载高德 JS API 2.0（VITE_AMAP_KEY + 可选 VITE_AMAP_SECURITY_JS_CODE）
 */
const DEFAULT_TIMEOUT_MS = 15000
let loadPromise = null

export function loadAmapScript(key, securityJsCode, options = { timeoutMs: DEFAULT_TIMEOUT_MS }) {
  if (!key) {
    return Promise.reject(new Error('缺少高德地图 Key'))
  }
  if (typeof window !== 'undefined' && securityJsCode) {
    window._AMapSecurityConfig = { securityJsCode }
  }
  if (typeof window !== 'undefined' && window.AMap) {
    return Promise.resolve(window.AMap)
  }
  if (loadPromise) {
    return loadPromise
  }

  let script
  try {
    script = document.createElement('script')
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`
    script.async = true
  } catch (error) {
    return Promise.reject(error)
  }

  const rawTimeout = options?.timeoutMs
  const timeoutMs =
    typeof rawTimeout === 'number' && Number.isFinite(rawTimeout) && rawTimeout > 0
      ? rawTimeout
      : DEFAULT_TIMEOUT_MS

  let rejectPending
  let timerId = null
  let settled = false

  const cleanupTimer = () => {
    if (timerId !== null) {
      clearTimeout(timerId)
      timerId = null
    }
  }

  const cleanupHandlers = () => {
    script.onload = null
    script.onerror = null
  }

  const pendingPromise = new Promise((resolve, reject) => {
    rejectPending = (error) => {
      if (settled) return
      settled = true
      cleanupTimer()
      cleanupHandlers()
      if (loadPromise === pendingPromise) loadPromise = null
      reject(error)
    }

    script.onload = () => {
      if (settled) return
      settled = true
      cleanupTimer()
      cleanupHandlers()
      if (!window.AMap) {
        if (loadPromise === pendingPromise) loadPromise = null
        reject(new Error('高德地图脚本加载完成但 AMap 未就绪'))
        return
      }
      if (loadPromise === pendingPromise) loadPromise = null
      resolve(window.AMap)
    }

    script.onerror = () => {
      if (settled) return
      settled = true
      cleanupTimer()
      cleanupHandlers()
      if (loadPromise === pendingPromise) loadPromise = null
      reject(new Error('高德地图脚本加载失败'))
    }

    timerId = setTimeout(() => {
      if (settled) return
      settled = true
      timerId = null
      cleanupHandlers()
      if (script.parentNode) {
        script.parentNode.removeChild(script)
      } else if (typeof script.remove === 'function') {
        script.remove()
      }
      if (loadPromise === pendingPromise) loadPromise = null
      reject(new Error('高德地图加载超时，请稍后重试'))
    }, timeoutMs)
  })
  loadPromise = pendingPromise

  try {
    document.head.appendChild(script)
  } catch (error) {
    rejectPending(error)
  }
  return pendingPromise
}
