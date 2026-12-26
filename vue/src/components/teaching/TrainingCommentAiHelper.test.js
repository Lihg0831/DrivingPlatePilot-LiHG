import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import TrainingCommentAiHelper from './TrainingCommentAiHelper.vue'

const copilotApi = vi.hoisted(() => ({
  coachTrainingCommentExpand: vi.fn(),
}))

vi.mock('@/api/copilot', () => copilotApi)

enableAutoUnmount(afterEach)

function deferred() {
  let resolve
  const promise = new Promise((res) => { resolve = res })
  return { promise, resolve }
}

describe('TrainingCommentAiHelper (#7A)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('switches quick tags dynamically by subjectType, clears incompatible tags, and uses independent aria-label without WsStatusBadge', async () => {
    const wrapper = mount(TrainingCommentAiHelper, {
      props: { subjectType: 'SUBJECT2', studentId: 4, score: 86, durationHours: 2 },
    })

    expect(wrapper.find('[role="group"][aria-label="实操快捷标签"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-slot="ws-status-badge"]')).toHaveLength(0)

    await wrapper.get('[data-testid="ai-comment-tag-倒库点位稳"]').trigger('click')
    expect(wrapper.vm.selectedTags).toEqual(['倒库点位稳'])

    await wrapper.setProps({ subjectType: 'SUBJECT3' })
    await nextTick()
    expect(wrapper.vm.selectedTags).toEqual([])
    expect(wrapper.find('[data-testid="ai-comment-tag-直线行驶稳"]').exists()).toBe(true)
  })

  it('expands comment with tone and emits apply-comment + renders nextFocus', async () => {
    copilotApi.coachTrainingCommentExpand.mockResolvedValueOnce({
      content: '本次科目二倒库点位稳定，离合半联动还需更柔和控速。',
      nextFocus: ['加强半坡起步离合控速', '连贯完成左右倒库'],
      imMessageDraft: '张同学今天倒库点位很稳，下次咱们重点练半坡离合控制！',
      source: 'LLM',
    })

    const wrapper = mount(TrainingCommentAiHelper, {
      props: { subjectType: 'SUBJECT2', studentId: 4, score: 88, durationHours: 2 },
    })

    await wrapper.get('[data-testid="ai-comment-tag-倒库点位稳"]').trigger('click')
    await wrapper.get('[data-testid="ai-comment-tone-ENCOURAGING"]').trigger('click')
    await wrapper.get('[data-testid="ai-comment-raw-notes"]').setValue('右库微调及时')
    await wrapper.get('[data-testid="ai-comment-expand-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.coachTrainingCommentExpand).toHaveBeenCalledWith(
      {
        studentId: 4,
        subjectType: 'SUBJECT2',
        score: 88,
        durationHours: 2,
        tone: 'ENCOURAGING',
        tags: ['倒库点位稳'],
        rawNotes: '右库微调及时',
      },
      { silentError: true },
    )
    expect(wrapper.emitted('apply-comment')?.[0]?.[0]).toMatchObject({
      content: '本次科目二倒库点位稳定，离合半联动还需更柔和控速。',
      imMessageDraft: '张同学今天倒库点位很稳，下次咱们重点练半坡离合控制！',
    })
    expect(wrapper.get('[data-testid="ai-comment-next-focus"]').text()).toContain('加强半坡起步离合控速')
  })

  it('discards stale expand responses when resetGeneration increments', async () => {
    const req = deferred()
    copilotApi.coachTrainingCommentExpand.mockReturnValueOnce(req.promise)

    const wrapper = mount(TrainingCommentAiHelper, {
      props: { subjectType: 'SUBJECT2', resetGeneration: 0 },
    })
    await wrapper.get('[data-testid="ai-comment-tag-倒库点位稳"]').trigger('click')
    await wrapper.get('[data-testid="ai-comment-expand-btn"]').trigger('click')
    expect(wrapper.vm.expanding).toBe(true)

    await wrapper.setProps({ resetGeneration: 1 })
    await nextTick()
    expect(wrapper.vm.expanding).toBe(false)
    expect(wrapper.vm.selectedTags).toEqual([])

    req.resolve({ content: '过期评语', nextFocus: [], imMessageDraft: '', source: 'LLM' })
    await flushPromises()
    expect(wrapper.emitted('apply-comment')).toBeUndefined()
  })
})
