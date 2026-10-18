import { expect, test } from '@playwright/test'

/**
 * AgentTrajectoryTimeline 的真实浏览器回归。
 *
 * <p>为什么必须是真实引擎：`<details open>` 有两个写入者——Vue 对 `open` 的响应式 patch，以及
 * `<summary>` 的原生默认激活行为。真实浏览器里点击事件派发过程中的微任务检查点会先跑 Vue 的
 * patch，随后默认动作再把 `open` 翻回去，于是面板"永远打不开"。jsdom 既不实现 `<summary>` 的
 * 默认激活行为，`trigger('click')` 又跑在非空 JS 栈上（微任务检查点被推迟），因此这个时序在
 * jsdom 里**不可能**被覆盖，只有真实引擎能证伪。组件侧的对策是 `@click.prevent`（阻止默认动作），
 * 这条用例就是它的守卫。</p>
 */
test('opens the trajectory panel on a real click and keeps it open', async ({ page }) => {
  await page.goto('/e2e/harness/trajectory-timeline.html')

  const details = page.locator('details.trajectory-details')
  const summary = page.locator('summary.trajectory-summary')

  await expect(details).toBeVisible()
  await expect(summary).toContainText('图轨迹（2 条事件）')

  // 默认收起：没有 open 属性，且隐藏的元素确实不可见。
  await expect(details).not.toHaveAttribute('open', '')
  await expect(details.locator('[data-seq="0"]')).toBeHidden()

  // 点击 1：必须展开并真的把面板内容露出来（属性 + 可见性双重断言）。
  await summary.click()
  await expect(details).toHaveAttribute('open', '')
  await expect(details.locator('[data-seq="0"]')).toBeVisible()
  await expect(details.locator('[data-seq="1"]')).toBeVisible()

  // 点击 2：收起。
  await summary.click()
  await expect(details).not.toHaveAttribute('open', '')
  await expect(details.locator('[data-seq="0"]')).toBeHidden()

  // 点击 3：再次展开——多写入者互相翻转时，奇偶次点击会露出马脚。
  await summary.click()
  await expect(details).toHaveAttribute('open', '')
  await expect(details.locator('[data-seq="0"]')).toBeVisible()
})
