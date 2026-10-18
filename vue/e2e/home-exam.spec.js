import { expect, test } from '@playwright/test'

async function mockGuestHome(page) {
  const requests = { progress: [] }
  await page.route('**/api/schools/public/list', route => route.fulfill({
    json: { code: 0, data: [{ id: 1, name: '安心驾校' }] },
  }))
  await page.route('**/api/schools/public/rankings', route => route.fulfill({
    json: { code: 0, data: [{ id: 1, name: '安心驾校', ratingAvg: 4.8, ratingCount: 28 }] },
  }))
  await page.route('**/api/coaches/public/rankings', route => route.fulfill({
    json: { code: 0, data: [{ coachName: '李教练', schoolName: '安心驾校', ratingAvg: 4.9, ratingCount: 16 }] },
  }))
  await page.route('**/api/reviews/public/recent**', route => route.fulfill({
    json: { code: 0, data: [] },
  }))
  await page.route('**/api/mock-exams/public/start', async route => {
    const body = route.request().postDataJSON()
    const simulation = body.mode === 'SIMULATION'
    await route.fulfill({
      json: {
        code: 0,
        data: {
          sessionId: simulation ? 'simulation-session' : 'practice-session',
          expiresAt: null,
          questions: [{
            id: 1,
            qType: 1,
            title: simulation ? '实战题：车辆靠边停车前应当怎么做？' : '车辆靠边停车前应当怎么做？',
            optionA: '观察后视镜',
            optionB: '直接停车',
          }],
          actions: {},
        },
      },
    })
  })
  await page.route('**/api/mock-exams/public/progress', async route => {
    const request = route.request()
    requests.progress.push({
      method: request.method(),
      payload: request.postDataJSON(),
    })
    await route.fulfill({
      json: { code: 0, data: { failed: false } },
    })
  })
  await page.route('**/api/mock-exams/public/check', route => route.fulfill({
    json: {
      code: 0,
      data: {
        questionId: 1,
        userAnswer: 'A',
        correct: true,
        correctAnswer: 'A',
        analysis: '先观察后视镜，确认安全后再靠边停车。',
        chapter: '安全驾驶',
      },
    },
  }))
  await page.route('**/api/mock-exams/public/submit', route => route.fulfill({
    json: {
      code: 0,
      data: {
        id: null,
        subject: 1,
        score: 100,
        totalCount: 1,
        correctCount: 1,
        durationSec: 12,
        passed: true,
        details: [{
          questionId: 1,
          userAnswer: 'A',
          correctAnswer: 'A',
          correct: true,
          title: '实战题：车辆靠边停车前应当怎么做？',
          analysis: '先观察后视镜，确认安全后再靠边停车。',
          chapter: '安全驾驶',
        }],
      },
    },
  }))
  return requests
}

test('guest can start practice and see answer feedback', async ({ page }) => {
  await mockGuestHome(page)
  await page.goto('/')
  await page.getByTestId('start-practice').click()
  const dialog = page.getByRole('dialog', { name: '科目一练习' })
  await dialog.getByRole('button', { name: '开始练习' }).click()
  await dialog.locator('[data-answer="A"]').click()
  await page.getByRole('button', { name: '确认答案' }).click()
  await expect(page.getByText('回答正确')).toBeVisible()
  await expect(page.getByText('先观察后视镜，确认安全后再靠边停车。')).toBeVisible()
})

test('guest AI chat renders the streamed assistant response', async ({ page }) => {
  await mockGuestHome(page)
  const requests = []
  await page.route('**/api/ai/chat/stream', async route => {
    requests.push(route.request().postDataJSON())
    await route.fulfill({
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
      body: 'event: start\ndata: {}\n\n'
        + 'event: delta\ndata: {"content":"第一段"}\n\n'
        + 'event: delta\ndata: {"content":"第二段"}\n\n'
        + 'event: complete\ndata: {"reply":"第一段第二段","model":"test-model","sources":[]}\n\n',
    })
  })

  await page.goto('/')
  const ai = page.locator('#ai')
  await ai.locator('textarea').fill('科目一怎么复习？')
  await ai.getByRole('button', { name: '发送' }).click()

  await expect(ai.locator('.ai-bubble.assistant').last()).toContainText('第一段第二段')
  expect(requests).toEqual([{
    message: '科目一怎么复习？',
    history: [],
    turnId: expect.stringMatching(/\S+/),
  }])
})

test('simulation does not expose answer before submit', async ({ page }) => {
  const requests = await mockGuestHome(page)
  await page.goto('/')
  await page.getByRole('button', { name: '科目一实战模拟' }).click()
  const dialog = page.getByRole('dialog', { name: '科目一实战模拟' })
  await dialog.getByRole('button', { name: '开始实战模拟' }).click()
  await dialog.locator('[data-answer="A"]').click()
  await expect(dialog).not.toContainText('正确答案')
  await expect(dialog).not.toContainText('回答正确')
  await dialog.getByRole('button', { name: '交卷' }).click()
  await dialog.getByRole('button', { name: '确认交卷' }).click()
  await expect(page.getByText('逐题结果')).toBeVisible()
  await expect(page.locator('[data-result-heading]')).toBeFocused()
  await expect(page.getByText('正确答案：A')).toBeVisible()
  await expect.poll(() => requests.progress).toHaveLength(1)
  expect(requests.progress[0]).toMatchObject({
    method: 'POST',
    payload: {
      sessionId: 'simulation-session',
      subject: 1,
      answers: [{ questionId: 1, userAnswer: 'A' }],
    },
  })
})

test('guest sees public rankings and recent reviews', async ({ page }) => {
  const requests = { reviews: 0 }
  await page.route('**/api/schools/public/list', route => route.fulfill({
    json: { code: 0, data: [{ id: 1, name: '安心驾校' }] },
  }))
  await page.route('**/api/schools/public/rankings', route => route.fulfill({
    json: {
      code: 0,
      data: [
        { id: 1, name: '安心驾校', ratingAvg: 4.8, ratingCount: 28 },
        { id: 2, name: '平安驾校', ratingAvg: 4.7, ratingCount: 18 },
        { id: 3, name: '顺达驾校', ratingAvg: 4.6, ratingCount: 12 },
        { id: 4, name: '远航驾校', ratingAvg: 4.5, ratingCount: 9 },
      ],
    },
  }))
  await page.route('**/api/coaches/public/rankings', route => route.fulfill({
    json: {
      code: 0,
      data: [
        { coachId: 1, coachName: '李教练', schoolName: '安心驾校', ratingAvg: 4.9, ratingCount: 16 },
        { coachId: 2, coachName: '王教练', schoolName: '平安驾校', ratingAvg: 4.8, ratingCount: 11 },
        { coachId: 3, coachName: '赵教练', schoolName: '顺达驾校', ratingAvg: 4.7, ratingCount: 8 },
        { coachId: 4, coachName: '陈教练', schoolName: '远航驾校', ratingAvg: 4.6, ratingCount: 6 },
      ],
    },
  }))
  await page.route('**/api/reviews/public/recent**', async route => {
    requests.reviews += 1
    const reviewerLabel = requests.reviews === 1 ? '王同学' : '李同学'
    await route.fulfill({
      json: {
        code: 0,
        data: [{ reviewerLabel, schoolName: '安心驾校', coachName: '李教练', schoolStars: 5, coachStars: 4 }],
      },
    })
  })

  await page.goto('/')
  const discovery = page.locator('#schools')
  await expect(discovery.locator('.rank-panel').nth(0)).toContainText('安心驾校')
  await expect(discovery.locator('.rank-panel').nth(1)).toContainText('李教练')
  await expect(discovery.locator('.reviews-panel')).toContainText('王同学')
  await expect.poll(() => requests.reviews).toBe(1)

  const schoolPanel = discovery.locator('.rank-panel').nth(0)
  await schoolPanel.getByRole('button', { name: '查看完整榜单' }).click()
  await expect(schoolPanel.getByRole('button', { name: '收起榜单' })).toBeVisible()
  await discovery.locator('[data-testid="school-page-2"]').click()
  await expect(schoolPanel).toContainText('远航驾校')
  await schoolPanel.getByRole('button', { name: '收起榜单' }).click()
  await expect(schoolPanel.getByRole('button', { name: '查看完整榜单' })).toBeVisible()
  await expect(schoolPanel).toContainText('安心驾校')
  await expect(schoolPanel).not.toContainText('远航驾校')

  const coachPanel = discovery.locator('.rank-panel').nth(1)
  await coachPanel.getByRole('button', { name: '查看完整榜单' }).click()
  await expect(coachPanel.getByRole('button', { name: '收起榜单' })).toBeVisible()
  await coachPanel.locator('[aria-label="教练榜单分页"] button').nth(1).click()
  await expect(coachPanel).toContainText('陈教练')
  await coachPanel.getByRole('button', { name: '收起榜单' }).click()
  await expect(coachPanel.getByRole('button', { name: '查看完整榜单' })).toBeVisible()
  await expect(coachPanel).toContainText('李教练')
  await expect(coachPanel).not.toContainText('陈教练')

  await discovery.locator('.reviews-panel').getByRole('button', { name: '刷新评价' }).click()
  await expect.poll(() => requests.reviews).toBe(2)
  await expect(discovery.locator('.reviews-panel')).toContainText('李同学')
  await expect(discovery.locator('.reviews-panel')).not.toContainText('王同学')
})

const authenticatedRoles = ['STUDENT', 'COACH', 'SCHOOL', 'ADMIN']

for (const roleCode of authenticatedRoles) {
  test(`${roleCode.toLowerCase()} sees public rankings and recent reviews`, async ({ page }) => {
    await page.addInitScript((token) => localStorage.setItem('ydt_token', token), `${roleCode.toLowerCase()}-token`)
    await page.route('**/api/auth/me', route => route.fulfill({
      json: { code: 0, data: { id: 1, nickname: roleCode, roleCode } },
    }))
    await page.route('**/api/ai/conversations**', route => route.fulfill({
      json: { code: 0, data: { items: [] } },
    }))
    if (roleCode === 'STUDENT') {
      await page.route('**/api/student/enrollment', route => route.fulfill({ json: { code: 0, data: { enrolled: false } } }))
      await page.route('**/api/wrong-book**', route => route.fulfill({ json: { code: 0, data: { records: [], total: 0 } } }))
      await page.route('**/api/mock-exams/records**', route => route.fulfill({ json: { code: 0, data: { records: [], total: 0 } } }))
    }
    await page.route('**/api/schools/public/list', route => route.fulfill({
      json: { code: 0, data: [{ id: 1, name: '角色驾校' }] },
    }))
    await page.route('**/api/schools/public/rankings', route => route.fulfill({
      json: { code: 0, data: [{ id: 1, name: '角色驾校', ratingAvg: 4.8, ratingCount: 28 }] },
    }))
    await page.route('**/api/coaches/public/rankings', route => route.fulfill({
      json: { code: 0, data: [{ coachId: 1, coachName: '角色教练', schoolName: '角色驾校', ratingAvg: 4.9, ratingCount: 16 }] },
    }))
    await page.route('**/api/reviews/public/recent**', route => route.fulfill({
      json: { code: 0, data: [{ reviewerLabel: '角色学员', schoolName: '角色驾校', coachName: '角色教练', schoolStars: 5, coachStars: 4 }] },
    }))

    await page.goto('/')
    const discovery = page.locator('#schools')
    await expect(discovery.locator('.rank-panel').nth(0)).toContainText('角色驾校')
    await expect(discovery.locator('.rank-panel').nth(1)).toContainText('角色教练')
    await expect(discovery.locator('.reviews-panel')).toContainText('角色学员')
  })
}
