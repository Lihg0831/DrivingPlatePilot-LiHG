import { describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  delete: vi.fn(),
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

vi.mock('./request', () => ({ default: mocks }))

import { deleteAgentRun } from './ai'

describe('agent run history API wrappers', () => {
  // 组件测试都把 deleteAgentRun 整只 mock 掉了，所以"用的是哪个 HTTP 动词"只有这里能证明：
  // 一旦退回 post/put，685 条组件用例全绿，线上却会以 405 收场。
  it('deletes a run through the DELETE verb and its own path', () => {
    deleteAgentRun(91)

    expect(mocks.delete).toHaveBeenCalledWith('/ai/agent-runs/91')
    expect(mocks.post).not.toHaveBeenCalled()
    expect(mocks.put).not.toHaveBeenCalled()
    expect(mocks.get).not.toHaveBeenCalled()
  })
})
