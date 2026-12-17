import { computed, ref } from 'vue'

const THEME_STORAGE_KEY = 'ydt_ws_theme'

function normalizeTheme(mode) {
  return mode === 'dark' ? 'dark' : 'light'
}

function readStoredTheme() {
  if (typeof window === 'undefined' || !window.localStorage) return 'light'
  try {
    return normalizeTheme(window.localStorage.getItem(THEME_STORAGE_KEY))
  } catch {
    return 'light'
  }
}

function writeStoredTheme(mode) {
  if (typeof window === 'undefined' || !window.localStorage) return
  try {
    window.localStorage.setItem(THEME_STORAGE_KEY, mode)
  } catch {
    // Ignore storage quota or privacy-mode errors gracefully
  }
}

function prefersReducedMotion() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  return Boolean(window.matchMedia('(prefers-reduced-motion: reduce)').matches)
}

const theme = ref(readStoredTheme())
const isDark = computed(() => theme.value === 'dark')
let portalActive = false

function applyPortalAttribute() {
  if (typeof document === 'undefined' || !document.documentElement) return
  if (portalActive) {
    document.documentElement.setAttribute('data-ws-theme', theme.value)
  } else {
    document.documentElement.removeAttribute('data-ws-theme')
  }
}

export function useWorkspaceTheme() {
  function setTheme(mode) {
    const next = normalizeTheme(mode)
    theme.value = next
    writeStoredTheme(next)
    if (portalActive) {
      applyPortalAttribute()
    }
  }

  function toggleTheme(_event) {
    const next = theme.value === 'dark' ? 'light' : 'dark'
    if (
      typeof document !== 'undefined' &&
      typeof document.startViewTransition === 'function' &&
      !prefersReducedMotion()
    ) {
      try {
        return document.startViewTransition(() => {
          setTheme(next)
        })
      } catch {
        if (theme.value !== next) {
          setTheme(next)
        }
        return undefined
      }
    }
    setTheme(next)
    return undefined
  }

  function syncBodyPortal(active) {
    portalActive = Boolean(active)
    applyPortalAttribute()
  }

  return {
    theme,
    isDark,
    setTheme,
    toggleTheme,
    syncBodyPortal,
  }
}
