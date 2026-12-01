/** Exercise real viewer login, catalog filtering and explicit exact search without backend mocks. */
import { test, expect } from '@playwright/test';
test('viewer filters the seeded book, searches explicitly and navigates through the shell', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  // Anonymous session discovery is an expected HTTP 401, not an application exception.
  page.on('console', m => { if (m.type() === 'error' && !m.text().includes('401 (Unauthorized)') && !m.text().includes('404 (Not Found)')) errors.push(m.text()); });
  await page.goto('/login');
  await page.getByRole('button', {name:'Select Vic Viewer', exact:true}).click();
  const bookPromise=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts');
  await page.getByRole('button',{name:'Sign in',exact:true}).click();
  const initial=await bookPromise; expect(initial.status()).toBe(200); const book=await initial.json(); expect(book.contracts).toHaveLength(35);
  await expect(page.getByRole('table',{name:'Contract book'})).toContainText(book.contracts[0].ownerName);
  await expect(page.getByRole('navigation')).not.toContainText('Loan');
  const filterPromise=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')==='Jordan');
  await page.getByLabel('Filter by contract, owner or plan').fill('Jordan');
  const filtered=await filterPromise; expect(filtered.status()).toBe(200); const data=await filtered.json(); expect(data.contracts).toHaveLength(1);
  await expect(page.getByRole('table',{name:'Contract book',exact:true})).toContainText(data.contracts[0].ownerName);
  let exactCalls=0; page.on('request',r=>{if(new URL(r.url()).pathname==='/api/contracts/GR1000001') exactCalls++;});
  await page.getByRole('button',{name:'Use GR1000001',exact:true}).click(); expect(exactCalls).toBe(0);
  const exactPromise=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001');
  await page.getByRole('button',{name:'Search',exact:true}).click(); const exact=await exactPromise; expect(exact.status()).toBe(200);
  const found=await exact.json(); await expect(page.getByRole('region',{name:'Owner',exact:true})).toContainText(found.contract.ownerName);
  await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
  await page.getByRole('link',{name:'Back to search',exact:true}).click();
  const emptyPromise=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')==='NoSuchOwner');
  await page.getByLabel('Filter by contract, owner or plan').fill('NoSuchOwner'); expect((await emptyPromise).status()).toBe(200);
  await expect(page.getByText('No contracts match this filter.',{exact:true})).toBeVisible();
  await page.getByLabel('Contract Number',{exact:true}).fill('GR9999999');
  const missingPromise=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR9999999');
  await page.getByRole('button',{name:'Search',exact:true}).click(); expect((await missingPromise).status()).toBe(404);
  await expect(page.getByText('No contract found for GR9999999.',{exact:true})).toBeVisible();
  await page.getByRole('link',{name:'Contract Search',exact:true}).click(); await expect(page).toHaveURL(/\/search$/);
  await page.getByRole('button',{name:'Sign out',exact:true}).click(); await expect(page.getByRole('button',{name:'Sign in',exact:true})).toBeVisible();
  expect(errors).toEqual([]);
});
