import { beforeEach, describe, expect, it } from 'vitest'
import {
  buildOfflinePackKey,
  clearLocalProgress,
  clearPendingWrongItems,
  deleteOfflinePack,
  enqueueWrongItem,
  getLocalProgress,
  getOfflinePack,
  listOfflinePacks,
  listPendingWrongItems,
  resetOfflineMemoryFallback,
  resolveOfflineIdentityKey,
  saveLocalProgress,
  saveOfflinePack,
} from './offlineDb'

describe('offlineDb (IndexedDB + in-memory fallback)', () => {
  beforeEach(() => {
    resetOfflineMemoryFallback()
  })

  it('resolves identity keys cleanly for students and guests', () => {
    expect(resolveOfflineIdentityKey(null)).toBe('GUEST')
    expect(resolveOfflineIdentityKey({ id: 101, roleCode: 'STUDENT' })).toBe('STUDENT:101')
    expect(resolveOfflineIdentityKey({ userId: 7, roleCode: 'COACH' })).toBe('COACH:7')
  })

  it('saves, lists, gets, and deletes offline packs', async () => {
    const packKey = buildOfflinePackKey({ subject: 1, licenseType: 'A', regionCode: 'HB' })
    expect(packKey).toBe('S1:A:HB')

    await saveOfflinePack({
      subject: 1,
      licenseType: 'A',
      regionCode: 'HB',
      questions: [{ id: 1, title: '客车限速' }, { id: 2, title: '路口通行' }],
    })

    const fetched = await getOfflinePack(packKey)
    expect(fetched?.total).toBe(2)
    expect(fetched?.questions).toHaveLength(2)

    const list = await listOfflinePacks()
    expect(list.some((p) => p.packKey === packKey)).toBe(true)

    await deleteOfflinePack(packKey)
    expect(await getOfflinePack(packKey)).toBeNull()
  })

  it('strictly partitions pending wrong items and local progress by identityKey', async () => {
    await enqueueWrongItem('STUDENT:1', { questionId: 10, userAnswer: 'A', subject: 1 })
    await enqueueWrongItem('STUDENT:2', { questionId: 20, userAnswer: 'B', subject: 1 })
    await enqueueWrongItem('GUEST', { questionId: 30, userAnswer: 'C', subject: 4 })

    const s1Items = await listPendingWrongItems('STUDENT:1')
    const s2Items = await listPendingWrongItems('STUDENT:2')
    const guestItems = await listPendingWrongItems('GUEST')

    expect(s1Items.map((i) => i.questionId)).toEqual([10])
    expect(s2Items.map((i) => i.questionId)).toEqual([20])
    expect(guestItems.map((i) => i.questionId)).toEqual([30])

    // Clearing STUDENT:1 must NOT affect STUDENT:2 or GUEST
    await clearPendingWrongItems('STUDENT:1')
    expect(await listPendingWrongItems('STUDENT:1')).toEqual([])
    expect((await listPendingWrongItems('STUDENT:2')).map((i) => i.questionId)).toEqual([20])
    expect((await listPendingWrongItems('GUEST')).map((i) => i.questionId)).toEqual([30])

    // Local progress partitioning
    await saveLocalProgress('STUDENT:1', 'S1:C1:ALL', { lastIndex: 12 })
    await saveLocalProgress('STUDENT:2', 'S1:C1:ALL', { lastIndex: 3 })

    expect((await getLocalProgress('STUDENT:1', 'S1:C1:ALL'))?.lastIndex).toBe(12)
    expect((await getLocalProgress('STUDENT:2', 'S1:C1:ALL'))?.lastIndex).toBe(3)

    await clearLocalProgress('STUDENT:1')
    expect(await getLocalProgress('STUDENT:1', 'S1:C1:ALL')).toBeNull()
    expect((await getLocalProgress('STUDENT:2', 'S1:C1:ALL'))?.lastIndex).toBe(3)
  })
})
