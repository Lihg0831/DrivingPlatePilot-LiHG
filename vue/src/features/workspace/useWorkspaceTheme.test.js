import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const THEME_STORAGE_KEY = 'ydt_ws_theme'

describe('useWorkspaceTheme', () => {
  beforeEach(() => {
    vi.resetModules()
    localStorage.clear()
    document.documentElement.removeAttribute('data-ws-theme')
  })

  afterEach(() => {
    document.documentElement.removeAttribute('data-ws-theme')
    localStorage.clear()
    vi.unstubAllGlobals()
  })

  it('defaults to light theme when localStorage has no saved value', async () => {
    const { useWorkspaceTheme } = await import('./useWorkspaceTheme')
    const { theme, isDark } = useWorkspaceTheme()

    expect(theme.value).toBe('light')
    expect(isDark.value).toBe(false)
  })

  it('restores saved dark theme and ignores invalid stored values', async () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'dark')
    let mod = await import('./useWorkspaceTheme')
    expect(mod.useWorkspaceTheme().theme.value).toBe('dark')
    expect(mod.useWorkspaceTheme().isDark.value).toBe(true)

    vi.resetModules()
    localStorage.setItem(THEME_STORAGE_KEY, 'unexpected-mode')
    mod = await import('./useWorkspaceTheme')
    expect(mod.useWorkspaceTheme().theme.value).toBe('light')
  })

  it('shares singleton state across callers, toggles theme, and persists to localStorage', async () => {
    const { useWorkspaceTheme } = await import('./useWorkspaceTheme')
    const first = useWorkspaceTheme()
    const second = useWorkspaceTheme()

    first.toggleTheme()
    expect(first.theme.value).toBe('dark')
    expect(second.theme.value).toBe('dark')
    expect(second.isDark.value).toBe(true)
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')

    second.setTheme('light')
    expect(first.theme.value).toBe('light')
    expect(first.isDark.value).toBe(false)
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
  })

  it('syncBodyPortal(true) applies data-ws-theme and syncBodyPortal(false) always removes it so HomePage never turns dark', async () => {
    const { useWorkspaceTheme } = await import('./useWorkspaceTheme')
    const { setTheme, toggleTheme, syncBodyPortal } = useWorkspaceTheme()

    setTheme('dark')
    expect(document.documentElement.hasAttribute('data-ws-theme')).toBe(false)

    syncBodyPortal(true)
    expect(document.documentElement.getAttribute('data-ws-theme')).toBe('dark')

    toggleTheme()
    expect(document.documentElement.getAttribute('data-ws-theme')).toBe('light')

    setTheme('dark')
    expect(document.documentElement.getAttribute('data-ws-theme')).toBe('dark')

    syncBodyPortal(false)
    expect(document.documentElement.hasAttribute('data-ws-theme')).toBe(false)

    setTheme('light')
    expect(document.documentElement.hasAttribute('data-ws-theme')).toBe(false)
  })

  it('uses document.startViewTransition on toggleTheme when supported and reduced motion is off', async () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: false }))
    const startViewTransition = vi.fn((cb) => {
      cb()
      return { finished: Promise.resolve() }
    })
    document.startViewTransition = startViewTransition

    try {
      const { useWorkspaceTheme } = await import('./useWorkspaceTheme')
      const { theme, toggleTheme } = useWorkspaceTheme()

      toggleTheme({ clientX: 10, clientY: 20 })
      expect(startViewTransition).toHaveBeenCalledTimes(1)
      expect(theme.value).toBe('dark')
    } finally {
      delete document.startViewTransition
    }
  })

  it('updates synchronously without startViewTransition when prefers-reduced-motion is enabled', async () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))
    const startViewTransition = vi.fn((cb) => cb())
    document.startViewTransition = startViewTransition

    try {
      const { useWorkspaceTheme } = await import('./useWorkspaceTheme')
      const { theme, toggleTheme } = useWorkspaceTheme()

      toggleTheme()
      expect(startViewTransition).not.toHaveBeenCalled()
      expect(theme.value).toBe('dark')
    } finally {
      delete document.startViewTransition
    }
  })
})
