import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import AiChatPanel from './AiChatPanel.vue'

describe('AiChatPanel', () => {
  it('defaults its header to visible for existing callers', () => {
    expect(AiChatPanel.props).toHaveProperty('showHeader')
    expect(AiChatPanel.props.showHeader.default).toBe(true)
  })

  it('sends homepage messages through the streaming session method', () => {
    const source = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')

    expect(source).toContain('sendStream,')
    expect(source).toContain('await sendStream(content)')
  })

  it('renders one thinking state inside the streaming assistant row', () => {
    const source = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')

    expect(source).toContain("message.streamState === 'streaming'")
    expect(source).toContain('正在思考...')
    expect(source).toContain('重试本轮')
    expect(source).not.toContain('<article v-if="sending"')
    expect(source).toContain('retryLast')
  })

  it('uses the shared 45 second Agent timeout constant', () => {
    const source = readFileSync('src/api/ai.js', 'utf8')

    expect(source).toContain('export const DRIVING_AGENT_TIMEOUT_MS = 45_000')
    expect(source).toContain('timeout: DRIVING_AGENT_TIMEOUT_MS')
  })
})
