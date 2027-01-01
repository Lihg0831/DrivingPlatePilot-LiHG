import { describe, expect, it, vi } from 'vitest'
import { usePwaOffline } from './usePwaOffline'

describe('usePwaOffline', () => {
  it('tracks online/offline events and handles beforeinstallprompt', async () => {
    const pwa = usePwaOffline()
    expect(typeof pwa.isOnline.value).toBe('boolean')

    window.dispatchEvent(new Event('offline'))
    expect(pwa.isOnline.value).toBe(false)

    window.dispatchEvent(new Event('online'))
    expect(pwa.isOnline.value).toBe(true)

    const promptMock = vi.fn().mockResolvedValue(undefined)
    const installEvt = new Event('beforeinstallprompt')
    installEvt.prompt = promptMock
    installEvt.userChoice = Promise.resolve({ outcome: 'accepted' })
    window.dispatchEvent(installEvt)

    expect(pwa.canInstall.value).toBe(true)
    const result = await pwa.promptInstall()
    expect(promptMock).toHaveBeenCalledTimes(1)
    expect(result.outcome).toBe('accepted')
    expect(pwa.canInstall.value).toBe(false)

    pwa.dispose()
  })
})
