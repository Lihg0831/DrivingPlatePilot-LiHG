import { beforeEach, describe, expect, it, vi } from 'vitest'

let loadAmapScript

beforeEach(async () => {
  vi.resetModules()
  window.AMap = undefined
  document.head.querySelectorAll('script[src*="webapi.amap.com"]').forEach((script) => script.remove())
  loadAmapScript = (await import('./amapLoader')).loadAmapScript
})

describe('loadAmapScript', () => {
  it('reuses the same pending promise for concurrent callers', async () => {
    const first = loadAmapScript('test-key')
    const second = loadAmapScript('test-key')
    const script = document.head.querySelector('script[src*="webapi.amap.com"]')
    window.AMap = { Map: vi.fn() }
    script.onload()

    expect(second).toBe(first)
    await expect(first).resolves.toBe(window.AMap)
    expect(document.head.querySelectorAll('script[src*="webapi.amap.com"]')).toHaveLength(1)
  })

  it('creates a new script after a rejected load so a later call can succeed', async () => {
    const first = loadAmapScript('test-key')
    const firstScript = document.head.querySelector('script[src*="webapi.amap.com"]')
    firstScript.onerror()
    await expect(first).rejects.toThrow('高德地图脚本加载失败')

    window.AMap = undefined
    const second = loadAmapScript('test-key')
    const scripts = document.head.querySelectorAll('script[src*="webapi.amap.com"]')
    const secondScript = scripts[scripts.length - 1]
    window.AMap = { Map: vi.fn() }
    secondScript.onload()

    expect(second).not.toBe(first)
    await expect(second).resolves.toBe(window.AMap)
    expect(scripts).toHaveLength(2)
  })

  it('rejects and clears the cache when onload fires before AMap is ready', async () => {
    const first = loadAmapScript('test-key')
    const firstScript = document.head.querySelector('script[src*="webapi.amap.com"]')

    firstScript.onload()

    await expect(first).rejects.toThrow('高德地图脚本加载完成但 AMap 未就绪')

    window.AMap = undefined
    const second = loadAmapScript('test-key')
    const scripts = document.head.querySelectorAll('script[src*="webapi.amap.com"]')
    const secondScript = scripts[scripts.length - 1]
    window.AMap = { Map: vi.fn() }
    secondScript.onload()

    expect(second).not.toBe(first)
    await expect(second).resolves.toBe(window.AMap)
    expect(scripts).toHaveLength(2)
  })

  it('does not cache a synchronous script creation failure', async () => {
    const createScript = vi.spyOn(document, 'createElement').mockImplementationOnce(() => {
      throw new Error('cannot create script')
    })
    const first = loadAmapScript('test-key')
    createScript.mockRestore()

    const second = loadAmapScript('test-key')
    await expect(first).rejects.toThrow('cannot create script')
    expect(second).not.toBe(first)
    const script = document.head.querySelector('script[src*="webapi.amap.com"]')
    window.AMap = { Map: vi.fn() }
    script.onload()

    await expect(second).resolves.toBe(window.AMap)
  })

  it('does not cache a synchronous script append failure', async () => {
    const appendScript = vi.spyOn(document.head, 'appendChild').mockImplementationOnce(() => {
      throw new Error('cannot append script')
    })
    const first = loadAmapScript('test-key')
    appendScript.mockRestore()

    const second = loadAmapScript('test-key')
    await expect(first).rejects.toThrow('cannot append script')
    expect(second).not.toBe(first)
    const script = document.head.querySelector('script[src*="webapi.amap.com"]')
    window.AMap = { Map: vi.fn() }
    script.onload()

    await expect(second).resolves.toBe(window.AMap)
  })
})
