import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import KnowledgeBase from './KnowledgeBase.vue'

const api = vi.hoisted(() => ({
  ragStatus: vi.fn(),
  ragIndex: vi.fn(),
  ragIndexAsync: vi.fn(),
  ragSearch: vi.fn(),
  ragDocumentsPage: vi.fn(),
  ragDocumentUpload: vi.fn(),
  ragDocumentChunks: vi.fn(),
  ragDocumentToggleEnabled: vi.fn(),
  ragDocumentReindex: vi.fn(),
  ragDocumentDelete: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/ai', () => api)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function makeStatus(overrides = {}) {
  return {
    enabled: true,
    collection: 'jiakao_questions_v1',
    status: 'SUCCEEDED',
    running: false,
    lastSubject: 1,
    lastRebuild: false,
    sourceCount: 1280,
    indexedCount: 1276,
    failedCount: 4,
    durationMs: 4320,
    firstFailure: null,
    lastStartedAt: '2026-12-16T08:00:00Z',
    lastCompletedAt: '2026-12-16T08:00:05Z',
    processedCount: 1280,
    skippedCount: 0,
    deletedCount: 0,
    milvusConnected: true,
    milvusMessage: '已连接',
    docCollection: 'ydt_driving_documents',
    vectorStoreProvider: 'qdrant',
    questionStats: {
      subject1SourceCount: 800,
      subject4SourceCount: 480,
      subject1IndexedCount: 800,
      subject4IndexedCount: 476,
      pendingAddCount: 0,
      pendingUpdateCount: 0,
      pendingDeleteCount: 0,
      pendingSyncCount: 0,
    },
    documentStats: {
      totalDocs: 2,
      enabledDocs: 2,
      indexedDocs: 2,
      totalChunks: 18,
      indexedChunks: 18,
    },
    embeddingInfo: {
      source: 'ENV',
      provider: 'DASHSCOPE_NATIVE',
      model: 'text-embedding-v4',
      vectorDimension: 1024,
      configured: true,
    },
    ...overrides,
  }
}

function setDocumentVisibility(state) {
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    value: state,
  })
}

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function mountPage() {
  return mount(KnowledgeBase, { attachTo: document.body })
}

function bodyWrapper() {
  return new DOMWrapper(document.body)
}

describe('KnowledgeBase.vue (WsKnowledgeBase)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useRealTimers()
    setDocumentVisibility('visible')
    api.ragStatus.mockResolvedValue(makeStatus())
    api.ragIndex.mockResolvedValue({
      sourceCount: 1280,
      indexedCount: 1280,
      failedCount: 0,
      collection: 'jiakao_questions_v1',
      durationMs: 3200,
      firstFailure: null,
    })
    api.ragIndexAsync.mockResolvedValue(makeStatus({ running: true, status: 'RUNNING', processedCount: 0 }))
    api.ragDocumentsPage.mockResolvedValue({ records: [], total: 0 })
    api.ragSearch.mockResolvedValue({ items: [] })
  })

  afterEach(() => {
    vi.useRealTimers()
    setDocumentVisibility('visible')
  })

  it('declares WsKnowledgeBase name, renders WsPageHeader, 4 KPI WsStatCards, WsStatusBadge, metadata details, and role="group" subject switcher', async () => {
    expect(KnowledgeBase.name).toBe('WsKnowledgeBase')

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-slot="ws-page-header"]').text()).toContain('AI 知识库')
    expect(wrapper.findAll('[data-slot="ws-stat-card"]')).toHaveLength(4)
    expect(wrapper.find('[data-slot="ws-status-badge"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('1280')
    expect(wrapper.text()).toContain('1276')
    expect(wrapper.text()).toContain('jiakao_questions_v1')

    const subjectGroup = wrapper.get('[data-testid="kb-subject-group"]')
    expect(subjectGroup.attributes('role')).toBe('group')
    expect(wrapper.find('[role="radiogroup"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="kb-subject-1"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-testid="kb-subject-4"]').attributes('aria-pressed')).toBe('false')
  })

  it('does NOT poll when status.running is false', async () => {
    vi.useFakeTimers()
    api.ragStatus.mockResolvedValue(makeStatus({ running: false, status: 'IDLE' }))

    mountPage()
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(1)
  })

  it('polls conditionally ONLY while running and visible, pauses when hidden, resumes on visible, and stops when finished', async () => {
    vi.useFakeTimers()
    api.ragStatus.mockResolvedValue(makeStatus({ running: true, status: 'RUNNING' }))

    mountPage()
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(1)

    // Visible & running -> polls on interval (5s-10s)
    await vi.advanceTimersByTimeAsync(10000)
    await flushPromises()
    const callsWhileVisible = api.ragStatus.mock.calls.length
    expect(callsWhileVisible).toBeGreaterThanOrEqual(2)

    // Hidden -> stops polling immediately
    setDocumentVisibility('hidden')
    document.dispatchEvent(new Event('visibilitychange'))
    await flushPromises()
    const callsAfterHidden = api.ragStatus.mock.calls.length
    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(callsAfterHidden)

    // Visible again while still running -> resumes polling
    setDocumentVisibility('visible')
    document.dispatchEvent(new Event('visibilitychange'))
    await flushPromises()
    await vi.advanceTimersByTimeAsync(10000)
    await flushPromises()
    expect(api.ragStatus.mock.calls.length).toBeGreaterThan(callsAfterHidden)

    // Transitions to finished (running: false) -> stops polling immediately
    api.ragStatus.mockResolvedValue(makeStatus({ running: false, status: 'SUCCEEDED' }))
    await vi.advanceTimersByTimeAsync(10000)
    await flushPromises()
    const callsAfterFinish = api.ragStatus.mock.calls.length
    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(callsAfterFinish)
  })

  it('pauses polling on KeepAlive deactivation, resumes on reactivation, and cleans up on unmount', async () => {
    vi.useFakeTimers()
    api.ragStatus.mockResolvedValue(makeStatus({ running: true, status: 'RUNNING' }))

    const active = ref(true)
    const Host = defineComponent({
      setup() {
        return () => h(KeepAlive, { include: ['WsKnowledgeBase'] }, () => (active.value ? h(KnowledgeBase) : h('div', 'away')))
      },
    })

    const host = mount(Host, { attachTo: document.body })
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(1)

    // Deactivate under KeepAlive -> pauses polling
    active.value = false
    await nextTick()
    await flushPromises()

    const callsWhileDeactivated = api.ragStatus.mock.calls.length
    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(callsWhileDeactivated)

    // Reactivate -> refreshes & resumes polling
    active.value = true
    await nextTick()
    await flushPromises()
    expect(api.ragStatus.mock.calls.length).toBeGreaterThan(callsWhileDeactivated)

    const callsBeforeUnmount = api.ragStatus.mock.calls.length
    host.unmount()
    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.ragStatus).toHaveBeenCalledTimes(callsBeforeUnmount)
  })

  it('opens WsConfirmDialog before rebuilding index, closes it on KeepAlive deactivation, and calls ragIndex on confirm', async () => {
    const active = ref(true)
    const Host = defineComponent({
      setup() {
        return () => h(KeepAlive, { include: ['WsKnowledgeBase'] }, () => (active.value ? h(KnowledgeBase) : h('div', 'away')))
      },
    })

    const host = mount(Host, { attachTo: document.body })
    await flushPromises()

    await host.get('[data-testid="kb-subject-4"]').trigger('click')
    await host.get('[data-testid="kb-rebuild-btn"]').trigger('click')
    await flushPromises()

    expect(api.ragIndex).not.toHaveBeenCalled()
    expect(bodyWrapper().find('[data-slot="ws-confirm-dialog"]').exists()).toBe(true)
    expect(bodyWrapper().get('[data-slot="ws-confirm-dialog"]').text()).toContain('科目四')

    // Deactivating under KeepAlive closes the confirm dialog cleanly
    active.value = false
    await nextTick()
    await flushPromises()
    expect(bodyWrapper().find('[data-slot="ws-confirm-dialog"]').exists()).toBe(false)

    // Reactivate, reopen, and confirm rebuild
    active.value = true
    await nextTick()
    await flushPromises()
    await host.get('[data-testid="kb-rebuild-btn"]').trigger('click')
    await flushPromises()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()

    expect(api.ragIndexAsync).toHaveBeenCalledWith({ subject: 4, rebuild: true })
    expect(message.success).toHaveBeenCalledWith(expect.stringContaining('索引'))
  })

  it('handles ragStatus and ragIndexAsync errors via WsErrorBanner with retry and deduplicates handled API error toasts', async () => {
    const handledErr = new Error('知识库服务暂不可用')
    handledErr.__handledByInterceptor = true
    api.ragStatus.mockRejectedValueOnce(handledErr)

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="kb-error-banner"]').text()).toContain('知识库服务暂不可用')
    expect(message.error).not.toHaveBeenCalled()

    // Retry recovers cleanly
    api.ragStatus.mockResolvedValueOnce(makeStatus())
    await wrapper.get('[data-testid="kb-retry-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="kb-error-banner"]').exists()).toBe(false)

    // ragIndexAsync failure surfaces WsErrorBanner after confirming incremental index dialog without unhandled rejection
    api.ragIndexAsync.mockRejectedValueOnce(new Error('向量写入失败'))
    api.ragStatus.mockResolvedValueOnce(makeStatus())
    await wrapper.get('[data-testid="kb-incremental-btn"]').trigger('click')
    await flushPromises()
    expect(api.ragIndexAsync).not.toHaveBeenCalled()
    expect(bodyWrapper().get('[data-slot="ws-confirm-dialog"]').text()).toContain('增量索引')
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="kb-error-banner"]').text()).toContain('向量写入失败')
    expect(message.error).toHaveBeenCalledWith('向量写入失败')
  })

  it('guards against stale ragStatus responses (latestStatusSeq) and unmount mutations (disposed)', async () => {
    const first = deferred()
    const second = deferred()
    api.ragStatus
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)

    const wrapper = mountPage()
    await nextTick()

    // Trigger overlapping refresh while first request is still in-flight
    const secondLoad = wrapper.vm.refreshStatus({ background: false })
    expect(api.ragStatus).toHaveBeenCalledTimes(2)
    second.resolve(makeStatus({ sourceCount: 2048, collection: 'fresh_collection' }))
    await secondLoad
    await flushPromises()

    expect(wrapper.text()).toContain('2048')
    expect(wrapper.text()).toContain('fresh_collection')

    // Late stale response must NOT overwrite fresher state
    first.resolve(makeStatus({ sourceCount: 100, collection: 'stale_collection' }))
    await flushPromises()

    expect(wrapper.text()).toContain('2048')
    expect(wrapper.text()).toContain('fresh_collection')
    expect(wrapper.text()).not.toContain('stale_collection')

    // Unmount while request is in-flight must not throw or leave timers
    const afterUnmountReq = deferred()
    api.ragStatus.mockReturnValueOnce(afterUnmountReq.promise)
    const lateLoad = wrapper.vm.refreshStatus({ background: true })
    wrapper.unmount()
    afterUnmountReq.resolve(makeStatus({ running: true, status: 'RUNNING' }))
    await lateLoad
    await flushPromises()
  })

  it('renders accurate chunk stat card tone and hint for IDLE, FAILED, PARTIAL, and SUCCEEDED states', async () => {
    // IDLE (never indexed: indexedCount 0, failedCount 0) -> default tone & neutral hint
    api.ragStatus.mockResolvedValueOnce(makeStatus({
      status: 'IDLE',
      sourceCount: 0,
      indexedCount: 0,
      failedCount: 0,
    }))
    const wrapper = mountPage()
    await flushPromises()

    const getChunkCard = () => wrapper.findAll('[data-slot="ws-stat-card"]').find((card) => card.text().includes('分片总数'))
    expect(getChunkCard().attributes('data-tone')).toBe('default')
    expect(getChunkCard().text()).toContain('尚未写入向量分片')
    expect(getChunkCard().text()).not.toContain('已全部完成向量写入')

    // FAILED even when failedCount === 0 -> danger tone & failure hint
    api.ragStatus.mockResolvedValueOnce(makeStatus({
      status: 'FAILED',
      sourceCount: 120,
      indexedCount: 0,
      failedCount: 0,
      firstFailure: 'Embedding 服务连接超时',
    }))
    await wrapper.vm.refreshStatus({ background: false })
    await flushPromises()

    expect(getChunkCard().attributes('data-tone')).toBe('danger')
    expect(getChunkCard().text()).toContain('最近一次任务失败')
    expect(getChunkCard().text()).not.toContain('已全部完成向量写入')

    // SUCCEEDED with indexedCount > 0 and failedCount === 0 -> success tone & positive hint
    api.ragStatus.mockResolvedValueOnce(makeStatus({
      status: 'SUCCEEDED',
      sourceCount: 1280,
      indexedCount: 1280,
      failedCount: 0,
    }))
    await wrapper.vm.refreshStatus({ background: false })
    await flushPromises()

    expect(getChunkCard().attributes('data-tone')).toBe('success')
    expect(getChunkCard().text()).toContain('已全部完成向量写入')

    // PARTIAL with failedCount > 0 -> warning tone & failure count hint
    api.ragStatus.mockResolvedValueOnce(makeStatus({
      status: 'PARTIAL',
      sourceCount: 1280,
      indexedCount: 1276,
      failedCount: 4,
    }))
    await wrapper.vm.refreshStatus({ background: false })
    await flushPromises()

    expect(getChunkCard().attributes('data-tone')).toBe('warning')
    expect(getChunkCard().text()).toContain('写入失败 4 条')
  })

  it('renders accessible 3-tab switcher, ALL-subject button, Milvus health & Embedding summary, pending-sync banner, and async progress bar', async () => {
    api.ragStatus.mockResolvedValueOnce(makeStatus({
      running: true,
      status: 'RUNNING',
      sourceCount: 100,
      processedCount: 45,
      indexedCount: 30,
      skippedCount: 15,
      deletedCount: 2,
      milvusConnected: true,
      milvusMessage: '已连接',
      questionStats: {
        subject1SourceCount: 60,
        subject4SourceCount: 40,
        subject1IndexedCount: 55,
        subject4IndexedCount: 38,
        pendingAddCount: 4,
        pendingUpdateCount: 3,
        pendingDeleteCount: 1,
        pendingSyncCount: 8,
      },
    }))

    const wrapper = mountPage()
    await flushPromises()

    // Accessible tablist with 3 tabs
    const tablist = wrapper.get('[role="tablist"]')
    const tabs = tablist.findAll('[role="tab"]')
    expect(tabs).toHaveLength(3)
    expect(tabs[0].attributes('aria-selected')).toBe('true')
    expect(tabs[1].attributes('aria-selected')).toBe('false')
    expect(tabs[2].attributes('aria-selected')).toBe('false')

    // Milvus health, Embedding info, pending-sync banner, async progress bar
    expect(wrapper.get('[data-testid="kb-milvus-health"]').text()).toContain('已连接')
    expect(wrapper.get('[data-testid="kb-embedding-info"]').text()).toContain('text-embedding-v4')
    expect(wrapper.get('[data-testid="kb-embedding-info"]').text()).toContain('1024')
    expect(wrapper.get('[data-testid="kb-pending-sync-banner"]').text()).toContain('8')
    expect(wrapper.get('[data-testid="kb-async-progress"]').text()).toContain('45 / 100')
    expect(wrapper.get('[data-testid="kb-async-progress"]').text()).toContain('跳过 15')

    // Switch to Documents tab and Search tab lazily
    await tabs[1].trigger('click')
    await flushPromises()
    expect(tabs[1].attributes('aria-selected')).toBe('true')
    expect(api.ragDocumentsPage).toHaveBeenCalledTimes(1)

    await tabs[2].trigger('click')
    await flushPromises()
    expect(tabs[2].attributes('aria-selected')).toBe('true')
    expect(wrapper.find('[data-testid="kb-search-query-input"]').exists()).toBe(true)

    // Back to tab 0, select ALL subjects and trigger incremental index
    await tabs[0].trigger('click')
    api.ragStatus.mockResolvedValueOnce(makeStatus({ running: false, status: 'SUCCEEDED' }))
    await wrapper.vm.refreshStatus({ background: false })
    await flushPromises()

    await wrapper.get('[data-testid="kb-subject-all"]').trigger('click')
    expect(wrapper.get('[data-testid="kb-subject-all"]').attributes('aria-pressed')).toBe('true')
    await wrapper.get('[data-testid="kb-incremental-btn"]').trigger('click')
    await flushPromises()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.ragIndexAsync).toHaveBeenCalledWith({ subject: null, rebuild: false })
  })

  it('displays vectorStoreProvider engine badge for qdrant and milvus', async () => {
    api.ragStatus.mockResolvedValueOnce(makeStatus({ vectorStoreProvider: 'qdrant', milvusMessage: 'Qdrant 连接正常' }))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="kb-provider-badge"]').text()).toContain('Qdrant')
    expect(wrapper.get('[data-testid="kb-milvus-health"]').text()).toContain('Qdrant：Qdrant 连接正常')

    api.ragStatus.mockResolvedValueOnce(makeStatus({ vectorStoreProvider: 'milvus', milvusMessage: 'Milvus 连接正常' }))
    await wrapper.vm.refreshStatus({ background: false })
    await flushPromises()

    expect(wrapper.get('[data-testid="kb-provider-badge"]').text()).toContain('Milvus')
    expect(wrapper.get('[data-testid="kb-milvus-health"]').text()).toContain('Milvus：Milvus 连接正常')
  })
})
