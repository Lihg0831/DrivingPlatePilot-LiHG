import { computed, getCurrentInstance, onBeforeUnmount, ref } from 'vue'
import { resolveOfflineIdentityKey } from '@/utils/offlineDb'

export function detectStandaloneMode() {
  if (typeof window === 'undefined') return false
  const byMedia = typeof window.matchMedia === 'function'
    && Boolean(window.matchMedia('(display-mode: standalone)')?.matches)
  const byIos = Boolean(window.navigator?.standalone)
  return byMedia || byIos
}

export function usePwaOffline() {
  const isOnline = ref(typeof navigator !== 'undefined' ? navigator.onLine !== false : true)
  const isStandalone = ref(detectStandaloneMode())
  const swSupported = ref(typeof navigator !== 'undefined' && 'serviceWorker' in navigator)
  const deferredPrompt = ref(null)
  const canInstall = computed(() => Boolean(deferredPrompt.value))

  const onOnline = () => {
    isOnline.value = true
  }
  const onOffline = () => {
    isOnline.value = false
  }
  const onBeforeInstallPrompt = (event) => {
    event?.preventDefault?.()
    deferredPrompt.value = event
  }
  const onAppInstalled = () => {
    deferredPrompt.value = null
    isStandalone.value = true
  }

  if (typeof window !== 'undefined') {
    window.addEventListener('online', onOnline)
    window.addEventListener('offline', onOffline)
    window.addEventListener('beforeinstallprompt', onBeforeInstallPrompt)
    window.addEventListener('appinstalled', onAppInstalled)
  }

  function dispose() {
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', onOnline)
      window.removeEventListener('offline', onOffline)
      window.removeEventListener('beforeinstallprompt', onBeforeInstallPrompt)
      window.removeEventListener('appinstalled', onAppInstalled)
    }
  }

  if (getCurrentInstance()) {
    onBeforeUnmount(dispose)
  }

  async function promptInstall() {
    const evt = deferredPrompt.value
    if (!evt || typeof evt.prompt !== 'function') return { outcome: 'unavailable' }
    await evt.prompt()
    const choice = evt.userChoice ? await evt.userChoice : { outcome: 'dismissed' }
    if (choice?.outcome === 'accepted') {
      deferredPrompt.value = null
    }
    return choice
  }

  return {
    isOnline,
    isStandalone,
    swSupported,
    canInstall,
    promptInstall,
    resolveIdentityKey: resolveOfflineIdentityKey,
    dispose,
  }
}
