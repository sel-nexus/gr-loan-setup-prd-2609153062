/** Prove UI creation, authoritative activity and reset restoration using API-only controls. */
import { test, expect, APIRequestContext } from '@playwright/test';

/** Send real session/CSRF mutations; controls are never exposed as UI actions. */
async function mutate(api:APIRequestContext,path:string,method:string,data?:unknown) {
  const csrf=await api.get('/api/auth/csrf');expect(csrf.status()).toBe(200);
  return api.fetch(path,{method,data,headers:{'X-XSRF-TOKEN':(await csrf.json()).token}});
}

test('created loan appears on revisited search then API reset restores book and inquiry baseline',async({page})=>{
  const errors:string[]=[];page.on('pageerror',e=>errors.push(e.message));
  page.on('console',m=>{if(m.type()==='error')errors.push(m.text());});
  expect((await mutate(page.request,'/api/auth/login','POST',{userId:'ana.analyst',password:'demo'})).status()).toBe(200);
  expect((await mutate(page.request,'/api/demo/reset','POST')).status()).toBe(200);
  expect((await mutate(page.request,'/api/demo/clock','PUT',{now:'2026-11-17T12:00:00-05:00'})).status()).toBe(200);
  const baselineResponse=await page.request.get('/api/activity');expect(baselineResponse.status()).toBe(200);const baseline=await baselineResponse.json();
  const bookResponse=await page.request.get('/api/contracts');expect(bookResponse.status()).toBe(200);const book=await bookResponse.json();
  await page.goto('/search');
  await expect(page.getByRole('table',{name:'Contract book',exact:true}).locator('tbody tr')).toHaveCount(book.contracts.length);
  await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();
  await page.getByRole('button',{name:'Set up loan',exact:true}).click();
  const form=page.getByRole('form',{name:'Loan request'});await form.locator('[data-field="type"] mat-select').click();
  await page.getByRole('option',{name:'0 – Prorated across all available funds',exact:true}).click();
  await form.locator('[data-field="loanAmount"] input').fill('10000');await form.locator('[data-field="loanAmountConfirm"] input').fill('10000');
  { const approval=form.locator('[data-field="spousalApprovalReceived"] input'); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }
  const submitted=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans' && r.request().method()==='POST');
  await form.getByRole('button',{name:'Submit',exact:true}).click();const response=await submitted;expect(response.status()).toBe(202);const receipt=await response.json();
  await expect(page.getByRole('region',{name:'Loan receipt'})).toContainText('DISB_TRIGGERED',{timeout:15000});
  const list=await page.request.get('/api/demo/disbursements?loanId='+receipt.loanId);expect(list.status()).toBe(200);
  const acceptance=await list.json();expect(acceptance.items).toHaveLength(1);expect(acceptance.items[0].idempotencyKey).toBe(receipt.loanId+'-DISB');
  const activityResponse=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/activity');
  await page.getByRole('link',{name:'New loan for another contract',exact:true}).click();const activity=await activityResponse;expect(activity.status()).toBe(200);const live=await activity.json();
  expect(live.metrics.submittedOnBusinessDate).toBe(baseline.metrics.submittedOnBusinessDate+1);
  expect(live.triggeredCount).toBe(baseline.triggeredCount+1);
  await expect(page.getByRole('table',{name:'Recent loan activity',exact:true})).toContainText(receipt.loanRef);
  await expect(page.getByRole('button',{name:/reset|stub mode|demo clock|replay/i})).toHaveCount(0);
  await page.getByRole('table',{name:'Recent loan activity',exact:true}).getByRole('link',{name:'GR1000001',exact:true}).click();
  await expect(page.getByRole('table',{name:'Portal loan activity',exact:true})).toContainText(receipt.loanRef);
  expect((await mutate(page.request,'/api/demo/reset','POST')).status()).toBe(200);
  expect((await mutate(page.request,'/api/demo/clock','PUT',{now:'2026-11-17T12:00:00-05:00'})).status()).toBe(200);
  const resetActivity=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/activity');
  await page.getByRole('link',{name:'Back to search',exact:true}).click();const restored=await resetActivity;expect(restored.status()).toBe(200);
  const restoredBody=await restored.json();expect(restoredBody.metrics).toEqual(baseline.metrics);expect(restoredBody.recent).toEqual(baseline.recent);
  expect(restoredBody.needsLook).toEqual(baseline.needsLook);
  await expect(page.getByRole('table',{name:'Contract book',exact:true}).locator('tbody tr')).toHaveCount(book.contracts.length);
  await expect(page.getByRole('table',{name:'Recent loan activity',exact:true})).not.toContainText(receipt.loanRef);
  const absent=await page.request.get('/api/loans/'+receipt.loanRef);expect(absent.status()).toBe(404);
  await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();
  await expect(page.getByText('No historical Portal loans for this contract.',{exact:true})).toBeVisible();
  expect(errors).toEqual([]);
});
