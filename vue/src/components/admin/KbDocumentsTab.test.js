import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import KbDocumentsTab from './KbDocumentsTab.vue'

const api = vi.hoisted(() => ({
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

function makeDoc(overrides = {}) {
  return {
    id: 101,
    title: '2026年驾考新规手册',
    fileName: 'driving-rules-2026.pdf',
    fileType: 'PDF',
    fileSize: 245760,
    category: 'REGULATION',
    subject: 1,
    chunkSize: 500,
    chunkOverlap: 80,
    chunkCount: 12,
    indexedChunkCount: 12,
    status: 'INDEXED',
    enabled: true,
    lastError: null,
    createTime: '2026-12-23 10:00:00',
    updateTime: '2026-12-23 10:01:00',
    ...overrides,
  }
}

function mountTab(props = {}) {
  return mount(KbDocumentsTab, {
    attachTo: document.body,
    props: {
      ragEnabled: true,
      milvusConnected: true,
      docCollection: 'ydt_driving_documents',
      ...props,
    },
  })
}

function bodyWrapper() {
  return new DOMWrapper(document.body)
}

describe('KbDocumentsTab.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.ragDocumentsPage.mockResolvedValue({
      records: [
        makeDoc(),
        makeDoc({
          id: 102,
          title: '科目四常见误区',
          fileName: 's4-faq.md',
          fileType: 'MD',
          fileSize: 8192,
          category: 'FAQ',
          subject: 4,
          chunkCount: 5,
          indexedChunkCount: 0,
          status: 'FAILED',
          enabled: true,
          lastError: 'Milvus 连接超时',
        }),
      ],
      total: 2,
    })
    api.ragDocumentUpload.mockResolvedValue(makeDoc({ id: 103, title: '新增文档', status: 'INDEXING' }))
    api.ragDocumentChunks.mockResolvedValue({
      records: [
        {
          id: 1,
          docId: 101,
          chunkIndex: 0,
          vectorId: 'doc:101:chunk:0',
          heading: '第一章 扣分规则',
          content: '饮酒后驾驶机动车的，一次记12分。',
          charCount: 16,
          indexed: true,
        },
      ],
      total: 1,
    })
    api.ragDocumentToggleEnabled.mockResolvedValue(makeDoc({ enabled: false }))
    api.ragDocumentReindex.mockResolvedValue(makeDoc({ status: 'INDEXING' }))
    api.ragDocumentDelete.mockResolvedValue(null)
  })

  it('loads and renders uploaded knowledge documents with type, category, chunk coverage, status, and failure hints', async () => {
    const wrapper = mountTab()
    await flushPromises()

    expect(api.ragDocumentsPage).toHaveBeenCalledWith(expect.objectContaining({ current: 1, size: 10 }))
    expect(wrapper.text()).toContain('2026年驾考新规手册')
    expect(wrapper.text()).toContain('PDF')
    expect(wrapper.text()).toContain('12 / 12')
    expect(wrapper.text()).toContain('科目四常见误区')
    expect(wrapper.text()).toContain('Milvus 连接超时')
  })

  it('opens upload dialog, submits FormData via ragDocumentUpload, emits changed, and reloads list', async () => {
    const wrapper = mountTab()
    await flushPromises()

    await wrapper.get('[data-testid="kb-doc-upload-btn"]').trigger('click')
    await flushPromises()

    const dialog = bodyWrapper().get('[data-testid="kb-doc-upload-dialog"]')
    const fileInput = dialog.get('[data-testid="kb-doc-file-input"]')
    const file = new File(['# 第一章\n安全驾驶要点'], 'guide.md', { type: 'text/markdown' })
    Object.defineProperty(fileInput.element, 'files', { value: [file], configurable: true })
    await fileInput.trigger('change')

    await dialog.get('[data-testid="kb-doc-title-input"]').setValue('安全驾驶指南')
    await dialog.get('[data-testid="kb-doc-upload-submit"]').trigger('click')
    await flushPromises()

    expect(api.ragDocumentUpload).toHaveBeenCalledTimes(1)
    const fd = api.ragDocumentUpload.mock.calls[0][0]
    expect(fd).toBeInstanceOf(FormData)
    expect(fd.get('title')).toBe('安全驾驶指南')
    expect(fd.get('file')).toBe(file)
    expect(wrapper.emitted('changed')).toBeTruthy()
    expect(api.ragDocumentsPage).toHaveBeenCalledTimes(2)
  })

  it('supports toggling enabled state, previewing chunks, reindexing, and confirmed deletion', async () => {
    const wrapper = mountTab()
    await flushPromises()

    // Toggle enabled
    await wrapper.get('[data-testid="kb-doc-toggle-101"]').trigger('click')
    await flushPromises()
    expect(api.ragDocumentToggleEnabled).toHaveBeenCalledWith(101, false)
    expect(wrapper.emitted('changed')).toBeTruthy()

    // Preview chunks
    await wrapper.get('[data-testid="kb-doc-chunks-btn-101"]').trigger('click')
    await flushPromises()
    expect(api.ragDocumentChunks).toHaveBeenCalledWith(101, { current: 1, size: 20 })
    const chunksDialog = bodyWrapper().get('[data-testid="kb-doc-chunks-dialog"]')
    expect(chunksDialog.text()).toContain('第一章 扣分规则')
    expect(chunksDialog.text()).toContain('饮酒后驾驶机动车的，一次记12分。')

    // Reindex
    await wrapper.get('[data-testid="kb-doc-reindex-btn-102"]').trigger('click')
    await flushPromises()
    expect(api.ragDocumentReindex).toHaveBeenCalledWith(102)

    // Delete with confirmation
    await wrapper.get('[data-testid="kb-doc-delete-btn-101"]').trigger('click')
    await flushPromises()
    expect(api.ragDocumentDelete).not.toHaveBeenCalled()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.ragDocumentDelete).toHaveBeenCalledWith(101)
  })
})
