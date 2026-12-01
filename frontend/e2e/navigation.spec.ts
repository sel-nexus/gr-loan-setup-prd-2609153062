/** Specify real future shell journeys; run after search, inquiry and loan slices exist. */
import { test, expect, Page } from '@playwright/test';
const deniedText = 'You do not have access to Loan transactions. Contact your team lead.';

/** Capture application failures, allowing only the expected anonymous session bootstrap. */
function errorsOn(page: Page): string[] {
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('console', message => {
    if (message.type() === 'error' && !message.text().includes('401 (Unauthorized)')) { errors.push(message.text()); }
  });
  return errors;
}
/** Sign in by selecting a real demonstration row and waiting for the real response. */
async function signIn(page: Page, name: string): Promise<void> {
  await page.getByRole('button', { name: `Select ${name}`, exact: true }).click();
  const response = page.waitForResponse(result => result.url().endsWith('/api/auth/login'));
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  expect((await response).status()).toBe(200);
  await expect(page).toHaveURL(/\/search$/);
}
for (const name of ['Ana Analyst', 'Tom Lead', 'Sam Support', 'Vic Viewer']) {
  test(`${name} uses real search and contextual role navigation`, async ({ page, context }) => {
    const errors = errorsOn(page); await page.goto('/login'); await signIn(page, name);
    const nav = page.getByRole('navigation', { name: 'Portal navigation' });
    await expect(nav.getByRole('button', { name: 'Disbursements', exact: true })).toBeDisabled();
    const setup = name === 'Ana Analyst' || name === 'Tom Lead';
    if (setup) { await expect(nav.getByRole('button', { name: 'Loan', exact: true })).toBeDisabled(); }
    else { await expect(nav.getByRole('link', { name: 'Loan', exact: true })).toHaveCount(0); }
    await page.getByLabel('Contract Number', { exact: true }).fill('GR1000001');
    const inquiryResponse = page.waitForResponse(result => result.url().endsWith('/api/contracts/GR1000001'));
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    const inquiry = await inquiryResponse; expect(inquiry.status()).toBe(200);
    await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
    await expect(page.getByText('Jordan Avery').first()).toBeVisible();
    expect(await inquiry.json()).toBeTruthy();
    await expect(nav.getByRole('link', { name: 'Inquiry', exact: true })).toBeVisible();
    if (setup) {
      const loanResponse = page.waitForResponse(result => result.url().endsWith('/api/contracts/GR1000001/loan-context'));
      await nav.getByRole('link', { name: 'Loan', exact: true }).click();
      expect((await loanResponse).status()).toBe(200);
      await expect(page).toHaveURL(/\/contracts\/GR1000001\/loan$/);
      await expect(nav.getByRole('link', { name: 'Loan', exact: true })).toHaveAttribute('aria-current', 'page');
    } else {
      const forbidden = await context.request.get('/api/contracts/GR1000001/loan-context');
      expect(forbidden.status()).toBe(403); expect((await forbidden.json()).messages[0]).toMatchObject({ code: 'MSG-02', text: deniedText });
      const csrf = await context.request.get('/api/auth/csrf'); expect(csrf.status()).toBe(200);
      const submit = await context.request.post('/api/loans', { headers: { 'X-XSRF-TOKEN': (await csrf.json()).token }, data: {} });
      expect(submit.status()).toBe(403); expect((await submit.json()).messages[0].text).toBe(deniedText);
    }
    await nav.getByRole('link', { name: 'Contract Search', exact: true }).click();
    await expect(page).toHaveURL(/\/search$/);
    await page.getByRole('button', { name: 'Sign out', exact: true }).click();
    await expect(page).toHaveURL(/\/login$/); expect((await context.request.get('/api/auth/me')).status()).toBe(401);
    expect(errors).toEqual([]);
  });
}
for (const account of [{ id: 'vic.viewer', name: 'Vic Viewer' }, { id: 'sam.support', name: 'Sam Support' }]) {
  test(`${account.name} cannot bypass Loan with a bookmarked URL`, async ({ page, context }) => {
    const csrf = await context.request.get('/api/auth/csrf'); expect(csrf.status()).toBe(200);
    const login = await context.request.post('/api/auth/login', { headers: { 'X-XSRF-TOKEN': (await csrf.json()).token }, data: { userId: account.id, password: 'demo' } });
    expect(login.status()).toBe(200);
    const errors = errorsOn(page);
    // Initial entry intentionally exercises a direct bookmarked route, not an internal journey shortcut.
    await page.goto('/contracts/GR1000001/loan');
    await expect(page).toHaveURL(/\/search\?message=MSG-02$/);
    await expect(page.getByRole('alert')).toContainText(deniedText);
    await expect(page.getByRole('navigation').getByRole('link', { name: 'Loan', exact: true })).toHaveCount(0);
    expect(errors).toEqual([]);
  });
}
test('anonymous bookmarked Loan requires login', async ({ page }) => {
  const errors = errorsOn(page); await page.goto('/contracts/GR1000001/loan');
  await expect(page).toHaveURL(/\/login$/); await expect(page.getByLabel('User ID')).toBeVisible();
  expect(errors).toEqual([]);
});
