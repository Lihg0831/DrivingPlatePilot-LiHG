import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import KbSearchTestTab from './KbSearchTestTab.vue'

const api = vi.hoisted(() => ({
  ragSearch: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

vi.mock('@/api/ai', () => api)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

enableAutoUnmount(afterEach)

describe('KbSearchTestTab.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.ragSearch.mockResolvedValue({
      items: [
        {
          id: 'doc:101:chunk:0',
          questionId: null,
          subject: 1,
          qType: null,
          chapter: '第一章 扣分规则',
          content: '饮酒后驾驶机动车的，一次记12分。',
          score: 0.923,
          sourceType: 'DOCUMENT',
          documentId: 101,
          title: '2026年驾考新规手册',
          category: 'REGULATION',
          chunkIndex: 0,
        },
        {
          id: 'question:42',
          questionId: 42,
          subject: 1,
          qType: 1,
          chapter: '交通法规',
          content: '题干：饮酒后驾驶机动车一次记几分？答案：12分。',
          score: 0.875,
          sourceType: 'QUESTION',
          documentId: null,
          title: null,
          category: null,
          chunkIndex: null,
        },
      ],
    })
  })

  it('executes ragSearch with selected filters and renders mixed DOCUMENT and QUESTION hits with similarity scores', async () => {
    const wrapper = mount(KbSearchTestTab, {
      props: { ragEnabled: true, milvusConnected: true },
    })

    await wrapper.get('[data-testid="kb-search-query-input"]').setValue('酒驾扣几分')
    await wrapper.get('[data-testid="kb-search-scope-DOCUMENT"]').trigger('click')
    await wrapper.get('[data-testid="kb-search-subject-1"]').trigger('click')
    await wrapper.get('[data-testid="kb-search-submit-btn"]').trigger('click')
    await flushPromises()

    expect(api.ragSearch).toHaveBeenCalledWith({
      query: '酒驾扣几分',
      subject: 1,
      topK: 5,
      sourceScope: 'DOCUMENT',
      category: null,
    })

    const cards = wrapper.findAll('[data-testid="kb-search-item"]')
    expect(cards).toHaveLength(2)
    expect(cards[0].text()).toContain('文档')
    expect(cards[0].text()).toContain('2026年驾考新规手册')
    expect(cards[0].text()).toContain('92.3%')
    expect(cards[1].text()).toContain('题库')
    expect(cards[1].text()).toContain('题目 #42')
    expect(cards[1].text()).toContain('87.5%')
  })

  it('displays offline warning when RAG is disabled or Milvus is disconnected', () => {
    const wrapper = mount(KbSearchTestTab, {
      props: { ragEnabled: true, milvusConnected: false },
    })
    expect(wrapper.get('[data-testid="kb-search-offline-banner"]').text()).toContain('Milvus')
  })
})
