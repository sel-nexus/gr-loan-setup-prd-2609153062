/** Verify login and logout across the real UI, session cookie and backend response boundary. */
import { test, expect, Page } from '@playwright/test';
/** Match only known negative HTTP responses to their exact Chromium resource errors. */
function capture(page: Page, invalidLogin = false, initiallyAnonymous = true): () => string[] {
  const failures: string[] = [];
  const consoleErrors: { text: string; url: string }[] = [];
  const expected: { url: string; status: number }[] = [];
  let anonymous = initiallyAnonymous;
  page.on('pageerror', error => failures.push(error.message));
  page.on('response', response => {
    const path = new URL(response.url()).pathname;
    const method = response.request().method();
    if (path === '/api/auth/login' && method === 'POST' && response.status() === 200) anonymous = false;
    if (path === '/api/auth/logout' && method === 'POST' && response.status() === 200) anonymous = true;
    if ((anonymous && path === '/api/auth/me' && method === 'GET' && response.status() === 401)
      || (invalidLogin && path === '/api/auth/login' && method === 'POST' && response.status() === 401)) {
      expected.push({ url: response.url(), status: response.status() });
    }
  });
  page.on('console', message => {
    if (message.type() === 'error') consoleErrors.push({ text: message.text(), url: message.location().url });
  });
  return () => {
    const remaining = [...expected];
    return [...failures, ...consoleErrors.filter(error => {
      const match = /^Failed to load resource: the server responded with a status of (401) \((?:Unauthorized)?\)$/.exec(error.text);
      const index = match ? remaining.findIndex(response => response.url === error.url && response.status === Number(match[1])) : -1;
      if (index < 0) return true;
      remaining.splice(index, 1); return false;
    }).map(error => `${error.url}: ${error.text}`)];
  };
}

const accounts = [
  { userId: 'ana.analyst', name: 'Ana Analyst', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
  { userId: 'tom.lead', name: 'Tom Lead', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
  { userId: 'sam.support', name: 'Sam Support', roles: ['PORTAL_VIEW', 'LOAN_SUPPORT'] },
  { userId: 'vic.viewer', name: 'Vic Viewer', roles: ['PORTAL_VIEW'] }
];
for (const account of accounts) {
  test(`select ${account.name}, authenticate explicitly, verify session and sign out`, async ({ page, context }) => {
    const errors = capture(page);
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
    await expect(page).toHaveURL(/\/search$/);
    const logoutPromise = page.waitForResponse(response => response.url().endsWith('/api/auth/logout'));
    await page.getByRole('button', { name: 'Sign out', exact: true }).click(); expect((await logoutPromise).status()).toBe(200);
    await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible(); expect((await context.request.get('/api/auth/me')).status()).toBe(401);
    expect(errors()).toEqual([]);
  });
}
test('typed wrong credentials remain editable and backend rejects missing CSRF', async ({ page, context }) => {
  const errors = capture(page, true);
  await page.goto('/login'); await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeEnabled();
  await page.getByLabel('User ID').fill('ana.analyst'); await page.getByLabel('Password').fill('wrong');
  const failedPromise = page.waitForResponse(response => response.url().endsWith('/api/auth/login')); await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  const failed = await failedPromise; expect(failed.status()).toBe(401); expect((await failed.json()).messages[0].text).toBe('Invalid user ID or password.');
  await expect(page.getByRole('alert')).toContainText('Invalid user ID or password.'); await expect(page.getByLabel('User ID')).toHaveValue('ana.analyst');
  const denied = await context.request.post('/api/auth/login', { data: { userId: 'ana.analyst', password: 'demo' } }); expect(denied.status()).toBe(403); expect((await denied.json()).correlationId).toBe(denied.headers()['x-correlation-id']);
  expect((await context.request.get('/api/auth/me')).status()).toBe(401); expect(errors()).toEqual([]);
});

for (const account of accounts) {
  test(`authenticated bookmark /login restores ${account.name} before first browser entry`, async ({ page, context }) => {
    const errors = capture(page, false, false);
    const bootstrap = await context.request.get('/api/auth/csrf'); expect(bootstrap.status()).toBe(200);
    const login = await context.request.post('/api/auth/login', {
      data: { userId: account.userId, password: 'demo' },
      headers: { 'X-XSRF-TOKEN': (await bootstrap.json()).token }
    });
    expect(login.status()).toBe(200);
    expect(await login.json()).toMatchObject({ userId: account.userId, displayName: account.name, roles: account.roles });
    const restored = page.waitForResponse(r => new URL(r.url()).pathname === '/api/auth/me' && r.request().method() === 'GET');
    await page.goto('/login');
    const response = await restored; expect(response.status()).toBe(200);
    expect(await response.json()).toMatchObject({ userId: account.userId, roles: account.roles });
    await expect(page).toHaveURL(/\/search$/);
    await expect(page.getByRole('button', { name: 'Sign out', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toHaveCount(0);
    expect(errors()).toEqual([]);
  });
}
