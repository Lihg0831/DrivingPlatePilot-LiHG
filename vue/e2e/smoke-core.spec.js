import { expect, test } from '@playwright/test'

const IS_LIVE = process.env.E2E_LIVE === 'true'
const DEMO_PASSWORD = process.env.E2E_DEMO_PASSWORD || 'DemoUser@2027'

function attachErrorCollectors(page) {
  const consoleErrors = []
  const pageErrors = []
  const failedApi = []
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      consoleErrors.push(msg.text())
    }
  })
  page.on('pageerror', (err) => {
    pageErrors.push(err?.message || String(err))
  })
  page.on('response', (res) => {
    if (res.url().includes('/api/') && res.status() >= 400) {
      failedApi.push(`${res.status()} ${res.request().method()} ${res.url()}`)
    }
  })
  return { consoleErrors, pageErrors, failedApi }
}

async function installMockRoutes(page) {
  if (IS_LIVE) return
  await page.route((url) => url.pathname.startsWith('/api/'), async (route) => {
    const url = route.request().url()
    const method = route.request().method()
    if (url.includes('/api/schools/public/list')) {
      return route.fulfill({ json: { code: 0, data: [{ id: 1, name: '武汉南湖示范驾校', city: '武汉市' }] } })
    }
    if (url.includes('/api/schools/public/rankings')) {
      return route.fulfill({ json: { code: 0, data: [{ id: 1, name: '武汉南湖示范驾校', ratingAvg: 4.9, ratingCount: 32 }] } })
    }
    if (url.includes('/api/coaches/public/rankings')) {
      return route.fulfill({ json: { code: 0, data: [{ coachName: '陈教练', schoolName: '武汉南湖示范驾校', ratingAvg: 4.9, ratingCount: 18 }] } })
    }
    if (url.includes('/api/reviews/public/')) {
      return route.fulfill({ json: { code: 0, data: [] } })
    }
    if (url.includes('/api/compliance/documents/current')) {
      return route.fulfill({
        json: {
          code: 0,
          data: [
            { docType: 'PRIVACY_POLICY', version: 'v1.0', title: '驾考直通车隐私政策', contentMd: '标准隐私政策正文', isMajor: true, isCurrent: true, builtInFallback: true },
            { docType: 'TERMS_OF_SERVICE', version: 'v1.0', title: '驾考直通车用户服务协议', contentMd: '标准用户协议正文', isMajor: true, isCurrent: true, builtInFallback: true },
          ],
        },
      })
    }
    if (url.includes('/api/compliance/site-info')) {
      return route.fulfill({ json: { code: 0, data: { icpBeianNo: '', publicSecurityBeianNo: '' } } })
    }
    if (url.includes('/api/auth/login') && method === 'POST') {
      const body = route.request().postDataJSON() || {}
      const isAdmin = body.username === 'demo_admin'
      return route.fulfill({
        json: {
          code: 0,
          data: {
            token: isAdmin ? 'mock-admin-jwt' : 'mock-student-jwt',
            refreshToken: 'mock-refresh-token',
            user: {
              id: isAdmin ? 1 : 10,
              username: body.username || 'demo_student',
              nickname: isAdmin ? '演示管理员' : '演示学员',
              roleCode: isAdmin ? 'ADMIN' : 'STUDENT',
              schoolId: isAdmin ? null : 1,
            },
          },
        },
      })
    }
    if (url.includes('/api/auth/me')) {
      return route.fulfill({
        json: {
          code: 0,
          data: { id: 10, username: 'demo_student', nickname: '演示学员', roleCode: 'STUDENT', schoolId: 1 },
        },
      })
    }
    if (url.includes('/api/mock-exams/chapters')) {
      return route.fulfill({ json: { code: 0, data: ['道路交通安全法律、法规和规章'] } })
    }
    if (url.includes('/api/mock-exams/start') && method === 'POST') {
      return route.fulfill({
        json: {
          code: 0,
          data: {
            sessionId: 'smoke-session-1',
            questions: [{
              id: 101,
              qType: 1,
              title: '驾驶机动车在道路上违反道路交通安全法的行为，属于什么行为？',
              optionA: '违章行为',
              optionB: '违法行为',
              optionC: '过失行为',
              optionD: '违规行为',
            }],
          },
        },
      })
    }
    if (url.includes('/api/reports/overview')) {
      return route.fulfill({
        json: {
          code: 0,
          data: {
            schoolCount: 2,
            coachCount: 3,
            studentCount: 4,
            appointmentCount: 2,
            examPassRate: 96.0,
          },
        },
      })
    }
    return route.fulfill({ json: { code: 0, data: { records: [], items: [], total: 0, unreadCount: 0, highUnreadCount: 0 } } })
  })
}

async function loginAs(page, username) {
  if (IS_LIVE) {
    const res = await page.request.post('/api/auth/login', {
      data: { username, password: DEMO_PASSWORD },
    })
    expect(res.ok()).toBeTruthy()
    const payload = await res.json()
    expect(payload.code).toBe(0)
    await page.addInitScript(({ token, user, refreshToken }) => {
      localStorage.setItem('ydt_token', token)
      localStorage.setItem('ydt_user', JSON.stringify(user))
      if (refreshToken) {
        localStorage.setItem('ydt_refresh_token', refreshToken)
      }
    }, payload.data)
    return
  }
  const isAdmin = username === 'demo_admin'
  await page.addInitScript(({ isAdminRole, uname }) => {
    localStorage.setItem('ydt_token', isAdminRole ? 'mock-admin-jwt' : 'mock-student-jwt')
    localStorage.setItem('ydt_user', JSON.stringify({
      id: isAdminRole ? 1 : 10,
      username: uname,
      nickname: isAdminRole ? '演示管理员' : '演示学员',
      roleCode: isAdminRole ? 'ADMIN' : 'STUDENT',
      schoolId: isAdminRole ? null : 1,
    }))
  }, { isAdminRole: isAdmin, uname: username })
}

test.describe('Core smoke paths (OPT-06)', () => {
  test('guest homepage and legal pages render cleanly with zero errors', async ({ page }) => {
    const { consoleErrors, pageErrors, failedApi } = attachErrorCollectors(page)
    await installMockRoutes(page)

    await page.goto('/', { waitUntil: 'domcontentloaded' })
    await expect(page.getByText('驾考直通车').first()).toBeVisible()
    await expect(page.getByTestId('footer-privacy-link')).toBeVisible()
    await expect(page.getByTestId('footer-terms-link')).toBeVisible()

    await page.goto('/legal/privacy', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('legal-document-article')).toBeVisible()

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(failedApi).toEqual([])
  })

  test('login page renders password & SMS tabs and authenticates cleanly', async ({ page }) => {
    const { consoleErrors, pageErrors, failedApi } = attachErrorCollectors(page)
    await installMockRoutes(page)

    await page.goto('/login', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('login-tab-password')).toBeVisible()
    await expect(page.getByTestId('login-tab-sms')).toBeVisible()
    await expect(page.getByTestId('login-privacy-link')).toBeVisible()

    await page.locator('#login-username').fill('demo_student')
    await page.locator('#login-password').fill(DEMO_PASSWORD)
    await page.locator('button.submit-btn').click()
    await page.waitForTimeout(600)

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(failedApi).toEqual([])
  })

  test('student mock exam page loads without runtime errors', async ({ page }) => {
    const { consoleErrors, pageErrors, failedApi } = attachErrorCollectors(page)
    await installMockRoutes(page)
    await loginAs(page, 'demo_student')

    await page.goto('/app/mock-exam', { waitUntil: 'domcontentloaded' })
    await page.waitForTimeout(600)
    await expect(page.locator('body')).not.toContainText('系统异常')

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(failedApi).toEqual([])
  })

  test('admin dashboard loads without runtime errors', async ({ page }) => {
    const { consoleErrors, pageErrors, failedApi } = attachErrorCollectors(page)
    await installMockRoutes(page)
    await loginAs(page, 'demo_admin')

    await page.goto('/app/dashboard', { waitUntil: 'domcontentloaded' })
    await page.waitForTimeout(600)
    await expect(page.locator('body')).not.toContainText('系统异常')

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(failedApi).toEqual([])
  })
})
