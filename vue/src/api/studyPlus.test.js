import { describe, expect, it, vi, beforeEach } from 'vitest'

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

vi.mock('./request', () => ({
  default: requestMock,
  envelopeError: (code, message, httpStatus) => {
    const e = new Error(message)
    e.code = code
    e.httpStatus = httpStatus
    return e
  },
}))

import {
  batchImportQuestions,
  downloadOfflinePack,
  fetchPracticeProgress,
  fetchQuestionMnemonic,
  fetchStudyCatalog,
  fetchStudyHeatmap,
  fetchStudyQuestions,
  savePracticeProgress,
  seedBuiltinQuestions,
  submitStudyCheckin,
  syncOfflineProgress,
} from './studyPlus'

describe('studyPlus API module', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('calls catalog, questions, and mnemonic endpoints with expected paths and params', async () => {
    requestMock.get.mockResolvedValueOnce({ licenseTypes: [] })
    await fetchStudyCatalog()
    expect(requestMock.get).toHaveBeenCalledWith('/study-plus/catalog')

    requestMock.get.mockResolvedValueOnce({ total: 0, items: [] })
    await fetchStudyQuestions({ subject: 1, licenseType: 'A', regionCode: 'HB', mode: 'RECITE' })
    expect(requestMock.get).toHaveBeenCalledWith('/study-plus/questions', {
      params: { subject: 1, licenseType: 'A', regionCode: 'HB', mode: 'RECITE' },
    })

    requestMock.post.mockResolvedValueOnce({ mnemonic: '口诀' })
    await fetchQuestionMnemonic({ questionId: 10 })
    expect(requestMock.post).toHaveBeenCalledWith('/study-plus/mnemonic', { questionId: 10 })
  })

  it('calls progress, checkin, heatmap, offline-pack, offline-sync, and admin seed/import endpoints', async () => {
    requestMock.get.mockResolvedValueOnce({})
    await fetchPracticeProgress({ subject: 1, licenseType: 'C1' })
    expect(requestMock.get).toHaveBeenCalledWith('/study-plus/progress', {
      params: { subject: 1, licenseType: 'C1' },
    })

    requestMock.put.mockResolvedValueOnce({})
    await savePracticeProgress({ subject: 1, lastIndex: 5 })
    expect(requestMock.put).toHaveBeenCalledWith('/study-plus/progress', { subject: 1, lastIndex: 5 })

    requestMock.post.mockResolvedValueOnce({})
    await submitStudyCheckin({ questionsCount: 3 })
    expect(requestMock.post).toHaveBeenCalledWith('/study-plus/checkin', { questionsCount: 3 })

    requestMock.get.mockResolvedValueOnce({ cells: [] })
    await fetchStudyHeatmap({ days: 182 })
    expect(requestMock.get).toHaveBeenCalledWith('/study-plus/heatmap', { params: { days: 182 } })

    requestMock.get.mockResolvedValueOnce({ packKey: 'S1:C1:ALL', questions: [] })
    await downloadOfflinePack({ subject: 1, licenseType: 'C1', regionCode: 'ALL' })
    expect(requestMock.get).toHaveBeenCalledWith('/study-plus/offline-pack', {
      params: { subject: 1, licenseType: 'C1', regionCode: 'ALL' },
    })

    requestMock.post.mockResolvedValueOnce({ syncedWrongCount: 2 })
    await syncOfflineProgress({ wrongItems: [{ questionId: 1, userAnswer: 'A' }] })
    expect(requestMock.post).toHaveBeenCalledWith('/study-plus/offline-sync', {
      wrongItems: [{ questionId: 1, userAnswer: 'A' }],
    })

    requestMock.post.mockResolvedValueOnce({ importedCount: 5 })
    await batchImportQuestions({ format: 'JSON', items: [] })
    expect(requestMock.post).toHaveBeenCalledWith('/questions/batch-import', { format: 'JSON', items: [] })

    requestMock.post.mockResolvedValueOnce({ insertedCount: 28 })
    await seedBuiltinQuestions()
    expect(requestMock.post).toHaveBeenCalledWith('/questions/seed-builtin', {})
  })
})
