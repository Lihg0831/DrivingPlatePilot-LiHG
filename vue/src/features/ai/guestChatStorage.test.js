import { clearGuestChat, loadGuestChat, saveGuestChat } from './guestChatStorage'

describe('guestChatStorage', () => {
  beforeEach(() => localStorage.clear())

  it('restores a valid versioned conversation', () => {
    saveGuestChat([{ id: 1, role: 'user', content: '科目一怎么复习？' }])

    expect(loadGuestChat()).toHaveLength(1)
  })

  it('keeps only the newest 50 messages and 64000 characters', () => {
    const rows = Array.from({ length: 60 }, (_, id) => ({
      id,
      role: 'user',
      content: '题'.repeat(2000),
    }))

    saveGuestChat(rows)
    const restored = loadGuestChat()

    expect(restored.length).toBeLessThanOrEqual(50)
    expect(restored.reduce((sum, row) => sum + row.content.length, 0)).toBeLessThanOrEqual(64000)
    expect(restored.at(-1).id).toBe(59)
  })

  it('removes damaged or unknown-version data', () => {
    localStorage.setItem('ydt.ai.guest.v1', '{bad')
    expect(loadGuestChat()).toEqual([])
    expect(localStorage.getItem('ydt.ai.guest.v1')).toBeNull()

    localStorage.setItem('ydt.ai.guest.v1', JSON.stringify({ version: 2, messages: [] }))
    expect(loadGuestChat()).toEqual([])
    expect(localStorage.getItem('ydt.ai.guest.v1')).toBeNull()
  })

  it('drops malformed message rows', () => {
    saveGuestChat([
      { id: 1, role: 'system', content: 'ignore' },
      { id: 2, role: 'assistant', content: '保留' },
      { id: 3, role: 'user', content: 42 },
    ])

    expect(loadGuestChat()).toEqual([{ id: 2, role: 'assistant', content: '保留' }])
  })

  it('clears persisted data containing malformed rows', () => {
    localStorage.setItem('ydt.ai.guest.v1', JSON.stringify({
      version: 1,
      messages: [{ id: 1, role: 'system', content: '非法角色' }],
      updatedAt: new Date().toISOString(),
    }))

    expect(loadGuestChat()).toEqual([])
    expect(localStorage.getItem('ydt.ai.guest.v1')).toBeNull()
  })

  it('clears the guest key', () => {
    saveGuestChat([{ id: 1, role: 'user', content: '问题' }])

    clearGuestChat()

    expect(loadGuestChat()).toEqual([])
  })

  it('preserves sanitized dataSources and suggestions on assistant messages across reload', () => {
    saveGuestChat([
      { id: 1, role: 'user', content: '武汉哪家驾校好？' },
      {
        id: 2,
        role: 'assistant',
        content: '武汉兰剑驾校评分 5.0 分。',
        dataSources: ['公开驾校信息', '', 123],
        suggestions: ['对比 C1 和 C2 费用', '哪位教练口碑最好？', null],
      },
    ])

    const restored = loadGuestChat()
    expect(restored[1]).toEqual(expect.objectContaining({
      id: 2,
      role: 'assistant',
      dataSources: ['公开驾校信息'],
      suggestions: ['对比 C1 和 C2 费用', '哪位教练口碑最好？'],
    }))
  })

  it('strips corrupted non-array dataSources or suggestions fields from stored rows', () => {
    localStorage.setItem('ydt.ai.guest.v1', JSON.stringify({
      version: 1,
      messages: [
        { id: 1, role: 'assistant', content: '安全内容', dataSources: 'not-an-array', suggestions: 42 },
      ],
      updatedAt: new Date().toISOString(),
    }))

    const restored = loadGuestChat()
    expect(restored).toHaveLength(1)
    expect(restored[0].dataSources).toBeUndefined()
    expect(restored[0].suggestions).toBeUndefined()
  })

  it('persists sanitized review_trend charts and counts chart payload size within the 64000 char budget', () => {
    const validChart = {
      type: 'review_trend',
      title: '近 90 天学员评价趋势',
      scopeLabel: '全平台公开评价',
      windowDays: 90,
      totalReviews: 12,
      avgSchoolStars: 4.75,
      avgCoachStars: 4.83,
      positiveRatePct: 91.67,
      lowStarCount: 1,
      starDistribution: [{ stars: 5, count: 10, ratioPct: 83.33 }],
      points: Array.from({ length: 6 }, (_, i) => ({
        label: `11-0${i + 1}`,
        reviewCount: 2,
        avgSchoolStars: 4.8,
        avgCoachStars: 4.8,
        positiveRatePct: 100,
      })),
    }

    saveGuestChat([
      {
        id: 1,
        role: 'assistant',
        content: '附趋势图',
        charts: [validChart, { type: 'unknown_chart' }, null],
      },
    ])
    const restored = loadGuestChat()
    expect(restored[0].charts).toHaveLength(1)
    expect(restored[0].charts[0].title).toBe('近 90 天学员评价趋势')

    // Large repeated chart messages must be bounded so total persisted JSON stays within budget
    const bigChart = {
      ...validChart,
      points: Array.from({ length: 40 }, (_, i) => ({
        label: `2026-01-${String(i + 1).padStart(2, '0')}`,
        reviewCount: i + 1,
        avgSchoolStars: 4.5,
        avgCoachStars: 4.6,
        positiveRatePct: 90,
      })),
    }
    const bloatedRows = Array.from({ length: 25 }, (_, id) => ({
      id,
      role: 'assistant',
      content: '简短回答',
      charts: [bigChart, bigChart],
    }))
    saveGuestChat(bloatedRows)
    const rawStored = localStorage.getItem('ydt.ai.guest.v1') || ''
    expect(rawStored.length).toBeLessThanOrEqual(66000)
  })

  it('persists sanitized actionCards (max 2, whitelisted types), omits empty actionCards, and enforces 64KB budget', () => {
    const compareCard = {
      type: 'SCHOOL_COMPARE',
      title: '为你整理了 2 家驾校对比',
      schools: [
        { schoolId: 1, name: '光谷星辰驾校', city: '武汉', priceC1: 3280, ratingAvg: 4.85, ratingCount: 18, pros: ['教学耐心'] },
      ],
    }
    const drillCard = {
      type: 'SMART_DRILL_LAUNCH',
      title: '交通信号与标志 · AI 靶向特训',
      subject: 1,
      mode: 'SMART_DRILL',
      chapter: '交通信号与标志',
      questionCount: 15,
      routePath: '/app/mock-exam',
    }
    const apptCard = {
      type: 'APPOINTMENT_PREFILL',
      title: '练车预约确认卡',
      defaultSubjectType: 'SUBJECT2',
      suggestedTime: '2026-12-27 09:00:00',
    }

    saveGuestChat([
      {
        id: 1,
        role: 'assistant',
        content: '对比如下',
        actionCards: [compareCard, { type: 'UNKNOWN_CARD' }, null, drillCard, apptCard],
      },
      {
        id: 2,
        role: 'assistant',
        content: '纯文本回复',
        actionCards: [],
      },
    ])

    const restored = loadGuestChat()
    expect(restored[0].actionCards).toEqual([compareCard, drillCard])
    expect(Object.prototype.hasOwnProperty.call(restored[1], 'actionCards')).toBe(false)

    // Large actionCards payload must be bounded by 64000 char budget
    const bloatedCard = {
      type: 'SCHOOL_COMPARE',
      title: '超长对比卡片',
      schools: Array.from({ length: 3 }, (_, idx) => ({
        schoolId: idx + 1,
        name: `驾校${idx + 1}`,
        summary: '评'.repeat(1200),
      })),
    }
    const bloatedRows = Array.from({ length: 30 }, (_, id) => ({
      id,
      role: 'assistant',
      content: '短文',
      actionCards: [bloatedCard],
    }))
    saveGuestChat(bloatedRows)
    const rawStored = localStorage.getItem('ydt.ai.guest.v1') || ''
    expect(rawStored.length).toBeLessThanOrEqual(66000)
  })
})
