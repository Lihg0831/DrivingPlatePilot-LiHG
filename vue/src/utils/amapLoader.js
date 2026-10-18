/**
 * 动态加载高德 JS API 2.0（VITE_AMAP_KEY + 可选 VITE_AMAP_SECURITY_JS_CODE）
 */
let loadPromise = null

export function loadAmapScript(key, securityJsCode) {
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

  let rejectPending
  const pendingPromise = new Promise((resolve, reject) => {
    rejectPending = reject
    script.onload = () => {
      if (!window.AMap) {
        if (loadPromise === pendingPromise) loadPromise = null
        reject(new Error('高德地图脚本加载完成但 AMap 未就绪'))
        return
      }
      resolve(window.AMap)
    }
    script.onerror = () => {
      if (loadPromise === pendingPromise) loadPromise = null
      reject(new Error('高德地图脚本加载失败'))
    }
  })
  loadPromise = pendingPromise

  try {
    document.head.appendChild(script)
  } catch (error) {
    if (loadPromise === pendingPromise) loadPromise = null
    rejectPending(error)
  }
  return pendingPromise
}
