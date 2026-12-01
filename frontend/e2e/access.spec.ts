/** Verify login and logout across the real UI, session cookie and backend response boundary. */
import { test, expect } from '@playwright/test';
const accounts = [
  { userId: 'ana.analyst', name: 'Ana Analyst', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
  { userId: 'tom.lead', name: 'Tom Lead', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
  { userId: 'sam.support', name: 'Sam Support', roles: ['PORTAL_VIEW', 'LOAN_SUPPORT'] },
  { userId: 'vic.viewer', name: 'Vic Viewer', roles: ['PORTAL_VIEW'] }
];
for (const account of accounts) {
  test(`select ${account.name}, authenticate explicitly, restore session and sign out`, async ({ page, context }) => {
    const errors: string[] = [];
    page.on('pageerror', error => errors.push(error.message));
    page.on('console', message => { if (message.type() === 'error' && !message.text().includes('401 (Unauthorized)')) { errors.push(message.text()); } });
    let loginCalls = 0; page.on('request', request => { if (request.url().endsWith('/api/auth/login')) { loginCalls++; } });
    await page.goto('/');
    const row = page.getByRole('button', { name: `Select ${account.name}`, exact: true }); await expect(row).toBeEnabled();
    await row.focus(); await page.keyboard.press('Enter');
    await expect(page.getByLabel('User ID')).toHaveValue(account.userId); await expect(page.getByLabel('Password')).toHaveValue('demo'); expect(loginCalls).toBe(0);
    const responsePromise = page.waitForResponse(response => response.url().endsWith('/api/auth/login'));
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    const response = await responsePromise; expect(response.status()).toBe(200);
    const identity = await response.json(); expect(identity).toMatchObject({ userId: account.userId, displayName: account.name, roles: account.roles }); expect(identity.user).toBeUndefined(); expect(identity.password).toBeUndefined(); expect(identity.correlationId).toBe(response.headers()['x-correlation-id']);
    await expect(page.getByRole('button', { name: 'Sign out', exact: true })).toBeVisible();
    const me = await context.request.get('/api/auth/me'); expect(me.status()).toBe(200); expect(await me.json()).toMatchObject({ userId: account.userId, roles: account.roles });
    const cookies = await context.cookies(); expect(cookies.find(cookie => cookie.name === 'JSESSIONID')?.httpOnly).toBe(true);
    await page.goto('/login'); await expect(page.getByRole('button', { name: 'Sign out', exact: true })).toBeVisible();
    const logoutPromise = page.waitForResponse(response => response.url().endsWith('/api/auth/logout'));
    await page.getByRole('button', { name: 'Sign out', exact: true }).click(); expect((await logoutPromise).status()).toBe(200);
    await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible(); expect((await context.request.get('/api/auth/me')).status()).toBe(401);
    expect(errors).toEqual([]);
  });
}
test('typed wrong credentials remain editable and backend rejects missing CSRF', async ({ page, context }) => {
  const errors: string[] = []; page.on('pageerror', error => errors.push(error.message));
  page.on('console', message => { if (message.type() === 'error' && !message.text().includes('401 (Unauthorized)')) { errors.push(message.text()); } });
  await page.goto('/login'); await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeEnabled();
  await page.getByLabel('User ID').fill('ana.analyst'); await page.getByLabel('Password').fill('wrong');
  const failedPromise = page.waitForResponse(response => response.url().endsWith('/api/auth/login')); await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  const failed = await failedPromise; expect(failed.status()).toBe(401); expect((await failed.json()).messages[0].text).toBe('Invalid user ID or password.');
  await expect(page.getByRole('alert')).toContainText('Invalid user ID or password.'); await expect(page.getByLabel('User ID')).toHaveValue('ana.analyst');
  const denied = await context.request.post('/api/auth/login', { data: { userId: 'ana.analyst', password: 'demo' } }); expect(denied.status()).toBe(403); expect((await denied.json()).correlationId).toBe(denied.headers()['x-correlation-id']);
  expect((await context.request.get('/api/auth/me')).status()).toBe(401); expect(errors).toEqual([]);
});
