import { describe, expect, it } from 'vitest'

import { consumeSse } from './sseClient'

function responseFrom(chunks) {
  const encoder = new TextEncoder()
  return {
    ok: true,
    status: 200,
    body: new ReadableStream({
      start(controller) {
        chunks.forEach((chunk) => controller.enqueue(encoder.encode(chunk)))
        controller.close()
      },
    }),
  }
}

function controlledResponse() {
  let controller
  let readyResolve
  const ready = new Promise((resolve) => {
    readyResolve = resolve
  })
  const encoder = new TextEncoder()
  const response = {
    ok: true,
    status: 200,
    body: new ReadableStream({
      start(next) {
        controller = next
        readyResolve()
      },
    }),
  }

  return {
    response,
    ready,
    push(chunk) {
      controller.enqueue(encoder.encode(chunk))
    },
    close() {
      controller.close()
    },
    fail(error) {
      controller.error(error)
    },
  }
}

describe('consumeSse', () => {
  it('parses events split across response chunks and returns complete data', async () => {
    const events = []
    const result = await consumeSse(responseFrom([
      'event: start\ndata: {"conversationId":9}\n\n',
      'event: delta\ndata: {"content":"第一',
      '段"}\n\n',
      'event: complete\ndata: {"reply":"第一段","sources":[]}\n\n',
    ]), (event) => events.push(event))

    expect(events).toEqual([
      { event: 'start', data: { conversationId: 9 } },
      { event: 'delta', data: { content: '第一段' } },
      { event: 'complete', data: { reply: '第一段', sources: [] } },
    ])
    expect(result).toEqual({ reply: '第一段', sources: [] })
  })

  it('raises the server error event message', async () => {
    await expect(consumeSse(responseFrom([
      'event: error\ndata: {"message":"AI 服务暂时不可用"}\n\n',
    ]))).rejects.toThrow('AI 服务暂时不可用')
  })

  it('rejects a stream that ends without a complete event', async () => {
    await expect(consumeSse(responseFrom([
      'event: delta\ndata: {"content":"未完成"}\n\n',
    ]))).rejects.toThrow('流式响应未完成')
  })

  it('returns partial data so callers can keep already received text', async () => {
    const events = []
    const result = await consumeSse(responseFrom([
      'event: delta\ndata: {"content":"已输出"}\n\n',
      'event: partial\ndata: {"reply":"已输出"}\n\n',
    ]), (event) => events.push(event))

    expect(events.at(-1)).toEqual({ event: 'partial', data: { reply: '已输出' } })
    expect(result).toEqual({ reply: '已输出' })
  })

  it('resolves at a content terminal and drains later persistence events on the same reader', async () => {
    const stream = controlledResponse()
    const events = []
    const pending = consumeSse(stream.response, (event) => events.push(event))
    void pending.catch(() => {})
    await stream.ready
    stream.push(
      'event: delta\ndata: {"content":"已输出"}\n\n'
        + 'event: partial\ndata: {"reply":"已输出","turnId":"turn-1"}\n\n',
    )

    let timer
    try {
      const result = await Promise.race([
        pending,
        new Promise((_, reject) => {
          timer = setTimeout(() => reject(new Error('content terminal was not immediate')), 200)
        }),
      ])
      expect(result).toEqual({ reply: '已输出', turnId: 'turn-1' })

      stream.push('event: persisted\ndata: {"turnId":"turn-1"}\n\n')
      stream.push('event: persist_error\ndata: {"turnId":"turn-1","message":"保存失败"}\n\n')
      stream.close()

      await vi.waitFor(() => {
        expect(events).toEqual([
          { event: 'delta', data: { content: '已输出' } },
          { event: 'partial', data: { reply: '已输出', turnId: 'turn-1' } },
          { event: 'persisted', data: { turnId: 'turn-1' } },
          { event: 'persist_error', data: { turnId: 'turn-1', message: '保存失败' } },
        ])
      })
    } finally {
      clearTimeout(timer)
      try {
        stream.close()
      } catch {
        // The stream may already be closed by the assertion path.
      }
    }
  })

  it('emits a transport error when the reader fails after a partial terminal resolves', async () => {
    const stream = controlledResponse()
    const events = []
    const pending = consumeSse(stream.response, (event) => events.push(event))
    await stream.ready

    stream.push('event: partial\ndata: {"reply":"已输出"}\n\n')

    await expect(pending).resolves.toEqual({ reply: '已输出' })

    stream.fail(new Error('连接中断'))

    await vi.waitFor(() => {
      expect(events.at(-1)).toEqual({
        event: 'transport_error',
        data: { message: '流式连接在内容完成后中断' },
      })
    })
  })

  it('ignores SSE keep-alive comments before the complete event', async () => {
    const events = []
    const result = await consumeSse(responseFrom([
      ': keep-alive\n\n',
      'event: complete\ndata: {"reply":"完成","sources":[]}\n\n',
    ]), (event) => events.push(event))

    expect(events).toEqual([{ event: 'complete', data: { reply: '完成', sources: [] } }])
    expect(result).toEqual({ reply: '完成', sources: [] })
  })
})
