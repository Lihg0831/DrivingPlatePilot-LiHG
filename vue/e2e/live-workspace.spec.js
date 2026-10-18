import { expect, test } from '@playwright/test'

const roles = [
  {
    name: 'admin',
    username: 'admin',
    defaultPath: '/app/dashboard',
    paths: [
      '/app/dashboard',
      '/app/schools',
      '/app/users',
      '/app/questions',
      '/app/knowledge-base',
      '/app/intelligent-assistant',
      '/app/enrollments',
      '/app/appointments',
      '/app/trainings',
      '/app/venues',
      '/app/exam-reg',
      '/app/reports',
    ],
  },
  {
    name: 'school',
    username: 'school_001',
    defaultPath: '/app/dashboard',
    paths: ['/app/dashboard', '/app/users', '/app/enrollments', '/app/appointments', '/app/trainings', '/app/venues', '/app/exam-reg', '/app/reports'],
  },
  {
    name: 'coach',
    username: 'coach_101',
    defaultPath: '/app/my-students',
    paths: ['/app/my-students', '/app/appointments', '/app/trainings', '/app/venues', '/app/exam-reg', '/app/mock-records', '/app/intelligent-assistant'],
  },
  {
    name: 'student',
    username: 'student_501',
    defaultPath: '/app/appointments',
    paths: ['/app/appointments', '/app/trainings', '/app/my-driving', '/app/venues', '/app/exam-reg', '/app/mock-exam', '/app/mock-records', '/app/wrong-book'],
  },
]

async function authenticate(page, username) {
  const response = await page.request.post('/api/auth/login', {
    data: { username, password: '123456' },
  })
  expect(response.ok()).toBeTruthy()
  const payload = await response.json()
  expect(payload.code).toBe(0)
  await page.addInitScript((token) => localStorage.setItem('ydt_token', token), payload.data.token)
}

async function assertHealthyPage(page, path, errors) {
  await page.goto(path, { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(700)
  await expect(page.locator('body')).not.toContainText('服务器错误')
  await expect(page.locator('body')).not.toContainText('系统异常')
  expect(errors, `${path} returned server error or page exception`).toEqual([])
}

for (const role of roles) {
  test(`${role.name} workspace routes stay healthy`, async ({ page }) => {
    const errors = []
    page.on('response', (response) => {
      if (response.url().includes('/api/') && response.status() >= 500) {
        errors.push(`${response.status()} ${response.request().method()} ${response.url()}`)
      }
    })
    page.on('pageerror', (error) => errors.push(`pageerror: ${error.message}`))

    await authenticate(page, role.username)
    for (const path of role.paths) {
      await assertHealthyPage(page, path, errors)
    }
    expect(page.url()).toContain(role.paths.at(-1))
  })
}
