import { expect, test } from '@playwright/test'

const LAPTOPS = 'Laptops · ₹20L' // 20 lakh -> finance approval
const CHAIRS = 'Chairs · ₹12k each' // 40 x 12k = 4.8 lakh -> manager approval

async function actAs(page, name) {
  await page.getByLabel('Acting as').selectOption(name)
}

/** Analyze a sample chip and submit it as the current user; returns the new request's row. */
async function submit(page, chip) {
  await page.getByRole('button', { name: chip }).click()
  await expect(page.getByRole('heading', { name: 'Preview' })).toBeVisible()
  await page.getByRole('button', { name: 'Submit request' }).click()
  const toast = page.locator('.toast').filter({ hasText: /Request #\d+ created/ }).last()
  await expect(toast).toBeVisible()
  const id = (await toast.textContent()).match(/#(\d+)/)[1]
  // Submitting opens the request's detail drawer over the board; close it as a user would.
  await expect(page.getByRole('dialog', { name: `Request ${id}` })).toBeVisible()
  await page.keyboard.press('Escape')
  const row = page.getByTestId(`request-${id}`)
  await expect(row).toBeVisible()
  return row
}

test.beforeEach(async ({ page }) => {
  await page.goto('/')
  await expect(page.getByLabel('Acting as')).toHaveValue('asha')
})

test('preview shows the extracted fields, the approval route and ranked suppliers', async ({ page }) => {
  await page.getByRole('button', { name: LAPTOPS }).click()

  const preview = page.locator('.preview')
  await expect(preview.locator('.policy .level')).toHaveText(/finance approval/i)
  await expect(preview.locator('.total')).toHaveText('₹20,00,000')
  await expect(preview.locator('.supplier')).toHaveCount(3)
  await expect(page.getByRole('button', { name: 'Submit request' })).toBeEnabled()
})

test('submitting creates a pending request owned by the signed-in user', async ({ page }) => {
  const row = await submit(page, LAPTOPS)
  await expect(row).toContainText(/pending approval/i)
  await expect(row).toContainText('asha')
})

test('a manager approves a manager-level request', async ({ page }) => {
  const row = await submit(page, CHAIRS)
  await actAs(page, 'priya')
  await row.getByRole('button', { name: 'Approve' }).click()
  await expect(page.locator('.toast').filter({ hasText: 'done by priya' })).toBeVisible()
  await expect(row).toContainText(/approved/i)
})

test('the wrong role gets a 403, shown as "Not allowed"', async ({ page }) => {
  const row = await submit(page, LAPTOPS) // finance level
  await actAs(page, 'priya') // a manager
  await row.getByRole('button', { name: 'Approve' }).click()
  await expect(page.locator('.toast').filter({ hasText: 'Not allowed' })).toContainText('only FINANCE')
  await expect(row).toContainText(/pending approval/i)
})

test('nobody can approve their own request', async ({ page }) => {
  await actAs(page, 'ravi') // finance may approve anything... except their own
  const row = await submit(page, CHAIRS)
  await row.getByRole('button', { name: 'Approve' }).click()
  await expect(page.locator('.toast').filter({ hasText: 'Not allowed' })).toContainText('own request')
})

test('a stale tab gets the 409 conflict message instead of overwriting', async ({ page, context }) => {
  const row = await submit(page, CHAIRS)
  const id = (await row.getAttribute('data-testid')).replace('request-', '')

  // A second tab loads the same request at the same version.
  const other = await context.newPage()
  await other.goto('/')
  await actAs(other, 'ravi')
  const staleRow = other.getByTestId(`request-${id}`)
  await expect(staleRow).toContainText(/pending approval/i)

  await actAs(page, 'priya')
  await row.getByRole('button', { name: 'Approve' }).click()
  await expect(row).toContainText(/approved/i)

  await staleRow.getByRole('button', { name: 'Reject' }).click()
  await expect(other.locator('.toast').filter({ hasText: 'updated by someone else' })).toBeVisible()
})

test.describe('policy search (postgres profile)', () => {
  test.beforeEach(async ({ page }) => {
    const panel = page.locator('.policy-panel')
    await expect(panel).toBeVisible()
    test.skip(await panel.getByText('runs in the Postgres mode').isVisible(), 'policy search is off in H2 mode')
  })

  test('a policy question gets a cited section', async ({ page }) => {
    await page.getByRole('button', { name: "What is ErgoNest's late delivery penalty?" }).click()
    const citations = page.locator('.citations')
    await expect(citations).toContainText('ErgoNest Furniture: supply contract · Late delivery penalty')
    await expect(citations).toContainText('1.5%')
  })

  test('an uncovered question is declined, not answered', async ({ page }) => {
    await page.getByRole('button', { name: 'What is the travel expense limit for international flights?' }).click()
    await expect(page.locator('.policy-panel')).toContainText(/do not cover/)
  })
})
