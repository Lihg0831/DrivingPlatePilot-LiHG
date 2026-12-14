import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import AgentDelivery from './AgentDelivery.vue'

const UNSAFE_PAYLOADS = [
  '<script>alert(1)</script>',
  '<img src=x onerror=alert(1)>',
  '[x](javascript:alert(1))',
  '![x](https://evil.example/a.png)',
  '<iframe src="https://evil.example"></iframe>',
  '[x](http://plain.example)',
]

const UNSAFE_OUTPUT = /script|onerror|javascript:|<img|iframe|http:\/\//i

function mountDelivery(delivery) {
  return mount(AgentDelivery, { props: { delivery } })
}

describe('AgentDelivery 安全渲染', () => {
  it.each(UNSAFE_PAYLOADS)('renders %s as inert content', (payload) => {
    const wrapper = mountDelivery(payload)

    expect(wrapper.html()).not.toMatch(UNSAFE_OUTPUT)
    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(wrapper.find('img').exists()).toBe(false)
    // 六个载荷都不允许产出链接——用长度断言，而不是在空列表上恒真的 every()。
    expect(wrapper.findAll('a')).toHaveLength(0)
  })

  it('removes raw HTML from a model delivery instead of mounting it', () => {
    const wrapper = mountDelivery('<b>加粗</b> 与 <span onclick="alert(1)">文本</span>')

    expect(wrapper.find('b').exists()).toBe(false)
    expect(wrapper.find('span').exists()).toBe(false)
    expect(wrapper.html()).not.toMatch(/onclick/i)
    expect(wrapper.text()).toContain('加粗')
  })

  it('renders the supported subset through the cleaned sink', () => {
    const wrapper = mountDelivery([
      '# 科目一练习建议',
      '',
      '**结论**：保持每日练习。',
      '',
      '- 每天 30 题',
      '- 错题复盘',
      '',
      '| 项目 | 数值 |',
      '| --- | --- |',
      '| 正确率 | 92 |',
      '',
      '[官方说明](https://example.com/help)',
    ].join('\n'))

    expect(wrapper.find('h1').text()).toBe('科目一练习建议')
    expect(wrapper.find('strong').text()).toBe('结论')
    expect(wrapper.findAll('li')).toHaveLength(2)
    expect(wrapper.find('table').exists()).toBe(true)
    expect(wrapper.find('tbody').text()).toContain('92')
    const anchor = wrapper.get('a')
    expect(anchor.attributes('href')).toBe('https://example.com/help')
    expect(anchor.attributes('rel')).toBe('noopener noreferrer nofollow')
  })

  it('keeps a hostile payload that is inside a code fence inert', () => {
    const wrapper = mountDelivery('```\n<script>alert(1)</script>\n```')

    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.find('pre code').text()).toContain('<script>')
  })
})

describe('AgentDelivery 空态与契约', () => {
  it.each(['', '   \n  ', undefined, null])('shows the empty state for %s', (delivery) => {
    const wrapper = mountDelivery(delivery)

    expect(wrapper.get('[data-testid="agent-delivery-empty"]').text()).toContain('暂无交付物')
    expect(wrapper.find('[data-testid="agent-delivery-body"]').exists()).toBe(false)
  })

  it('shows the delivery section title and exposes a stable testid', () => {
    const wrapper = mountDelivery('正文')

    expect(wrapper.get('[data-testid="agent-delivery"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('交付物')
    expect(wrapper.get('[data-testid="agent-delivery-body"]').html()).toContain('<p>正文</p>')
  })

  it('does not hard-code a DOM id, so two deliveries can coexist on one page', () => {
    const wrapper = mountDelivery('正文')

    expect(wrapper.findAll('[id]')).toHaveLength(0)
  })

  it('re-renders when the delivery prop changes', async () => {
    const wrapper = mountDelivery('第一版')

    expect(wrapper.text()).toContain('第一版')

    await wrapper.setProps({ delivery: '<script>alert(1)</script>第二版' })

    expect(wrapper.text()).toContain('第二版')
    expect(wrapper.html()).not.toMatch(UNSAFE_OUTPUT)
  })
})

describe('AgentDelivery 章节层次', () => {
  const SEVEN_SECTIONS = [
    '## 每日题量',
    '本次分析范围内错题本共计 24 题。',
    '## 复习频次',
    '按常规节奏复练。',
    '## 错题类型分布',
    '单选题 14 题。',
    '## 薄弱章节分布',
    '安全法 19 题。',
    '## 针对性练习动作',
    '动作：复练单选题与判断题。',
    '## 每日练习建议',
    '第一阶段·补最薄弱章节：练习内容为安全法错题。',
    '## 下一步行动',
    '1. 核对安全法错题记录，确认错因归类。',
  ].join('\n')

  it('shows a section nav built from the rendered headings', () => {
    const wrapper = mountDelivery(SEVEN_SECTIONS)
    const nav = wrapper.get('[data-testid="agent-delivery-nav"]')

    expect(nav.text()).toContain('每日题量')
    expect(nav.text()).toContain('每日练习建议')
    expect(nav.findAll('button')).toHaveLength(7)
  })

  it('rebuilds the nav when the delivery prop changes', async () => {
    // 章节标签必须跟着 delivery 走。这正是"靠 deliveryHtml 求值"而不是"在渲染期读正文 DOM"的原因：
    // 正文元素的引用在更新时不会变化，读 DOM 的写法会永远停在上一次的章节列表上（慢一拍）。
    const wrapper = mountDelivery('## 第一版\n正文。')
    expect(wrapper.find('[data-testid="agent-delivery-nav"]').exists()).toBe(false)

    await wrapper.setProps({ delivery: SEVEN_SECTIONS.replace('## 下一步行动', '## 收尾行动') })

    const nav = wrapper.get('[data-testid="agent-delivery-nav"]')
    expect(nav.findAll('button')).toHaveLength(7)
    expect(nav.text()).toContain('收尾行动')
    expect(nav.text()).not.toContain('下一步行动')
  })

  it('lists only real sections, never a `##` inside a fenced example', () => {
    // 这条用例区分"读渲染结果"与"正则扫 Markdown 源码"：源码里 `## ` 有三处，围栏里那处只是
    // <pre><code> 里的惰性文本。扫源码的实现会渲染出 3 个按钮并把「示例标题」列进导航。
    const wrapper = mountDelivery('~~~\n## 示例标题\n~~~\n## 真实章节\n正文。\n## 第二个真实章节')
    const nav = wrapper.get('[data-testid="agent-delivery-nav"]')

    expect(nav.findAll('button')).toHaveLength(2)
    expect(nav.text()).toContain('真实章节')
    expect(nav.text()).toContain('第二个真实章节')
    expect(nav.text()).not.toContain('示例标题')
  })

  it('renders a legacy one-line delivery without losing any text', () => {
    // 口径更正（2026-09-20 最终评审 Important 1）：这条用例原先叫
    // "still renders every section …"，但它锁不住"分层"——该输入只产出**一个** h2
    // （整行都是标题文本），旧名字与注释都是对行为的错误陈述。
    //
    // 真实的契约是：**前端不为未归一化的旧行补结构**（补结构是服务端的职责，见 Task 2 的
    // `normalizeDeliveryStructure`），旧行只保证文本不丢。实测 40 条学员落库行没有一条是
    // 一长条，所以这条路径只服务极端的历史行。
    const oneLine = '## 每日题量 错题本共计 24 题。 ## 下一步行动 核对错题本记录。'
    const wrapper = mountDelivery(oneLine)

    expect(wrapper.findAll('h2')).toHaveLength(1)
    expect(wrapper.text()).toContain('核对错题本记录')
    expect(wrapper.text()).toContain('错题本共计 24 题')
  })

  it('never emits an id even with a section nav present', () => {
    const wrapper = mountDelivery(SEVEN_SECTIONS)

    expect(wrapper.findAll('[id]')).toHaveLength(0)
  })

  it('does not render a nav for a single-section delivery', () => {
    // 单段落交付物必须保持原有 DOM 形状（导航条只在多于一个章节时出现）。
    const wrapper = mountDelivery('正文只有一段。')

    expect(wrapper.find('[data-testid="agent-delivery-nav"]').exists()).toBe(false)
    expect(wrapper.findAll('button')).toHaveLength(0)
  })

  it('scrolls to the matching heading through an element reference', async () => {
    // 锚点必须靠元素引用 + scrollIntoView：id 会硬编码，两个交付物同页就会撞车。
    const wrapper = mountDelivery(SEVEN_SECTIONS)
    const headings = wrapper.findAll('h2')
    const calls = []
    headings.forEach((heading) => {
      heading.element.scrollIntoView = (options) => calls.push({ heading, options })
    })

    await wrapper.findAll('[data-testid="agent-delivery-nav"] button')[6].trigger('click')

    expect(calls).toHaveLength(1)
    expect(calls[0].heading.text()).toBe(headings[6].text())
    expect(calls[0].options).toEqual({ behavior: 'smooth', block: 'start' })
  })

  it('survives a jsdom environment where scrollIntoView does not exist', async () => {
    const wrapper = mountDelivery(SEVEN_SECTIONS)

    // jsdom 不实现滚动；导航点击必须被守卫挡住，而不是抛异常。
    expect(typeof wrapper.get('h2').element.scrollIntoView).toBe('undefined')

    for (const button of wrapper.findAll('[data-testid="agent-delivery-nav"] button')) {
      await button.trigger('click')
    }

    expect(wrapper.findAll('[id]')).toHaveLength(0)
  })

  it('renders multi-section reports as distinct section cards and expands dense semicolon walls of text', () => {
    const denseReport = [
      '## 本期教学重点',
      '刘宇航：学习阶段1，最新模拟分30分，通过率0.000000%；伍颖：学习阶段2，最新模拟分91分，通过率40.000000%。',
      '## 复习节奏',
      '刘宇航：复核平均分30.0000；伍颖：观察平均分85.6000。',
    ].join('\n')

    const wrapper = mount(AgentDelivery, {
      props: { delivery: denseReport, title: '查看完整分析说明', hideTitle: true },
    })

    // hideTitle 隐藏重复标题，但保留 aria-label
    expect(wrapper.find('.delivery-title').exists()).toBe(false)
    expect(wrapper.get('[data-testid="agent-delivery"]').attributes('aria-label')).toBe('查看完整分析说明')

    // 每个二级章节渲染为独立卡片，且仍保留 h2 与零 id 契约
    const cards = wrapper.findAll('[data-testid="delivery-section-card"]')
    expect(cards).toHaveLength(2)
    expect(cards[0].get('h2').text()).toBe('本期教学重点')
    expect(cards[1].get('h2').text()).toBe('复习节奏')
    expect(wrapper.findAll('[id]')).toHaveLength(0)

    // 一大坨分号文本自动拆为清晰列表项，冗长小数已整理
    expect(cards[0].findAll('li')).toHaveLength(2)
    expect(cards[0].text()).toContain('刘宇航')
    expect(cards[0].text()).toContain('通过率0%')
    expect(cards[0].text()).toContain('通过率40%')
    expect(cards[0].text()).not.toContain('0.000000%')
    expect(cards[1].findAll('li')).toHaveLength(2)
    expect(cards[1].text()).toContain('平均分85.6')
    expect(cards[1].text()).not.toContain('85.6000')
  })
})
