import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import OfflinePackPanel from './OfflinePackPanel.vue'
import {
  enqueueWrongItem,
  listPendingWrongItems,
  resetOfflineMemoryFallback,
} from '@/utils/offlineDb'

const studyPlusApiMock = vi.hoisted(() => ({
  downloadOfflinePack: vi.fn(),
  syncOfflineProgress: vi.fn(),
}))

vi.mock('@/api/studyPlus', () => studyPlusApiMock)

enableAutoUnmount(afterEach)

describe('OfflinePackPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetOfflineMemoryFallback()
  })

  it('downloads an offline pack into IndexedDB/fallback and lists it', async () => {
    studyPlusApiMock.downloadOfflinePack.mockResolvedValueOnce({
      packKey: 'S1:C1:HB',
      subject: 1,
      licenseType: 'C1',
      regionCode: 'HB',
      total: 2,
      questions: [{ id: 1 }, { id: 2 }],
    })

    const wrapper = mount(OfflinePackPanel, {
      props: {
        subject: 1,
        licenseType: 'C1',
        regionCode: 'HB',
        identityKey: 'STUDENT:11',
        canSyncToServer: true,
      },
    })
    await flushPromises()

    await wrapper.find('[data-testid="download-offline-pack-btn"]').trigger('click')
    await flushPromises()

    expect(studyPlusApiMock.downloadOfflinePack).toHaveBeenCalledWith({
      subject: 1,
      licenseType: 'C1',
      regionCode: 'HB',
    })
    expect(wrapper.find('[data-testid="cached-pack-S1:C1:HB"]').exists()).toBe(true)
    expect(wrapper.emitted('pack-downloaded')).toHaveLength(1)
  })

  it('syncs pending wrong items only for the active identityKey without touching other users', async () => {
    await enqueueWrongItem('STUDENT:11', { questionId: 501, userAnswer: 'B' })
    await enqueueWrongItem('STUDENT:22', { questionId: 602, userAnswer: 'C' })
    studyPlusApiMock.syncOfflineProgress.mockResolvedValueOnce({ syncedWrongCount: 1 })

    const wrapper = mount(OfflinePackPanel, {
      props: {
        subject: 1,
        licenseType: 'C1',
        regionCode: 'ALL',
        identityKey: 'STUDENT:11',
        canSyncToServer: true,
      },
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="pending-wrong-count"]').text()).toBe('1')
    await wrapper.find('[data-testid="sync-offline-wrong-btn"]').trigger('click')
    await flushPromises()

    expect(studyPlusApiMock.syncOfflineProgress).toHaveBeenCalledWith(
      expect.objectContaining({
        wrongItems: [{ questionId: 501, userAnswer: 'B' }],
      }),
    )
    expect(wrapper.find('[data-testid="pending-wrong-count"]').text()).toBe('0')
    expect((await listPendingWrongItems('STUDENT:22')).map((i) => i.questionId)).toEqual([602])
  })

  it('formats sync checkinDate in Asia/Shanghai even between 00:00 and 08:00 CST (previous UTC date)', async () => {
    vi.useFakeTimers()
    // 2027-01-01T20:00:00Z == 2027-01-02 04:00:00 Asia/Shanghai
    vi.setSystemTime(new Date('2027-01-01T20:00:00.000Z'))
    try {
      await enqueueWrongItem('STUDENT:11', { questionId: 777, userAnswer: 'A' })
      studyPlusApiMock.syncOfflineProgress.mockResolvedValueOnce({ syncedWrongCount: 1 })

      const wrapper = mount(OfflinePackPanel, {
        props: {
          subject: 1,
          licenseType: 'C1',
          regionCode: 'ALL',
          identityKey: 'STUDENT:11',
          canSyncToServer: true,
        },
      })
      await flushPromises()

      await wrapper.find('[data-testid="sync-offline-wrong-btn"]').trigger('click')
      await flushPromises()

      expect(studyPlusApiMock.syncOfflineProgress).toHaveBeenCalledWith(
        expect.objectContaining({
          checkinDate: '2027-01-02',
          wrongItems: [{ questionId: 777, userAnswer: 'A' }],
        }),
      )
    } finally {
      vi.useRealTimers()
    }
  })
})
