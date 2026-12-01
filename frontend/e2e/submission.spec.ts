/** Exercise live setup with real session, CSRF, controls and server status proof; execute in the parent E2E phase. */
import { test, expect, Page } from '@playwright/test';
import { captureConsoleErrors } from './console-errors';
import { randomUUID } from 'crypto';
test.describe('Atomic setup and receipt',()=>{
  test.describe.configure({mode:'serial'});
  let errors: ReturnType<typeof captureConsoleErrors>;
  test.beforeEach(async({page})=>{
    errors=captureConsoleErrors(page);
    await page.goto('/login');await page.getByRole('button',{name:'Select Ana Analyst',exact:true}).click();await page.getByRole('button',{name:'Sign in',exact:true}).click();await expect(page).toHaveURL(/\/search$/);
    await control(page,'POST','/api/demo/reset');await control(page,'PUT','/api/demo/clock',{now:'2026-11-17T12:00:00-05:00'});
  });
  test.afterEach(()=>expect(errors()).toEqual([]));
  /** Send authenticated controls/requests using the actual browser cookie contract, never route interception. */
  async function control(page:Page,method:string,path:string,data?:unknown) {
    const token=(await page.context().cookies()).find(c=>c.name==='XSRF-TOKEN')?.value;
    const response=await page.request.fetch(path,{method,data,headers:{'X-XSRF-TOKEN':decodeURIComponent(token || '')}});
    expect(response.status()).toBeGreaterThanOrEqual(200);expect(response.status()).toBeLessThan(300);return response;
  }
  /** Open via existing search/inquiry actions and obtain authoritative context. */
  async function open(page:Page) {
    await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001/loan-context');
    await page.getByRole('button',{name:'Set up loan',exact:true}).click();const response=await pending;expect(response.status()).toBe(200);return response.json();
  }
  /** Complete the real Type Zero fields and mandatory spousal evidence. */
  async function ready(page:Page) {
    const form=page.getByRole('form',{name:'Loan request'});await form.locator('[data-field="type"] mat-select').click();await page.getByRole('option',{name:'0 – Prorated across all available funds',exact:true}).click();
    await form.locator('[data-field="loanAmount"] input').fill('10000');await form.locator('[data-field="loanAmountConfirm"] input').fill('10000');{ const approval=form.locator('[data-field="spousalApprovalReceived"] input'); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }return form;
  }
  test('valid click creates one pending receipt and retry returns exact original',async({page})=>{
    const context=await open(page);const form=await ready(page);let submitted:any;
    page.on('request',r=>{if(new URL(r.url()).pathname==='/api/loans' && r.method()==='POST')submitted=r.postDataJSON();});
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans' && r.request().method()==='POST');await form.getByRole('button',{name:'Submit',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(202);const receipt=await response.json();
    await expect(page.getByRole('region',{name:'Loan receipt'})).toContainText(receipt.loanRef);await expect(page.getByRole('region',{name:'Loan receipt'})).toContainText(context.contract.ownerName);await expect(form).toHaveCount(0);
    expect(receipt.status).toBe('LOAN_CREATED');const status=await page.request.get('/api/loans/'+receipt.loanRef);expect(status.status()).toBe(200);expect((await status.json()).loanId).toBe(receipt.loanId);
    const retry=await control(page,'POST','/api/loans',submitted);expect(await retry.json()).toEqual(receipt);expect(retry.headers()['x-correlation-id']).toBe(response.headers()['x-correlation-id']);
    await page.getByRole('link',{name:'New loan for another contract',exact:true}).click();await expect(page).toHaveURL(/\/search$/);
  });
  test('blackout bypasses timeout setup and has no issued ID',async({page})=>{
    await control(page,'PUT','/api/demo/clock',{now:'2026-11-25T16:05:00-05:00'});await control(page,'PUT','/api/demo/stub-mode',{setup:'TIMEOUT',trigger:'SUCCESS',triggerLatencyMs:0});
    await open(page);const form=await ready(page);await expect(form.locator('[data-field="tradeDate"] input')).toHaveValue('12/02/2026');
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans');await form.getByRole('button',{name:'Submit',exact:true}).click();const response=await pending;expect(response.status()).toBe(202);const receipt=await response.json();
    expect(receipt.status).toBe('HELD_BLACKOUT');expect(receipt.loanId).toBeNull();const proof=await page.request.get('/api/loans/'+receipt.loanRef);expect((await proof.json()).status).toBe('HELD_BLACKOUT');
    await expect(page.getByRole('region',{name:'Loan receipt'})).toContainText('accepted and held for blackout');
  });
  test('rejected setup preserves editable values and correlation',async({page})=>{
    await control(page,'PUT','/api/demo/stub-mode',{setup:'REJECT',trigger:'SUCCESS',triggerLatencyMs:0});await open(page);const form=await ready(page);
    errors.expectResponse({path:'/api/loans',method:'POST',status:422});
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans');await form.getByRole('button',{name:'Submit',exact:true}).click();const response=await pending;expect(response.status()).toBe(422);const body=await response.json();
    await expect(form).toBeVisible();await expect(form.getByRole('button',{name:'Submit',exact:true})).toBeEnabled();await expect(page.getByRole('alert')).toContainText(body.correlationId);
    const proof=await page.request.get('/api/loans/'+body.loanRef);expect((await proof.json()).status).toBe('REJECTED');
  });
  test('concurrent same UUID different amounts returns original; distinct match conflicts',async({page})=>{
    const context=await open(page);const token=(await page.context().cookies()).find(c=>c.name==='XSRF-TOKEN')!.value;
    const request={clientRequestId:randomUUID(),contractNumber:'GR1000001',tradeDate:context.blackout.tradeDate,type:0,loanAmount:10000,loanAmountConfirm:10000,interestRate:7.5,payrollDeduction:false,autoTransfer:true,loanUse:'FIVE_YEAR',confirmationHandling:'0',otherDeduction:{apply:false},checkStatus:'PRINT',spousalApprovalReceived:true};
    const send=(body:unknown)=>page.request.post('/api/loans',{data:body,headers:{'X-XSRF-TOKEN':decodeURIComponent(token)}});
    const responses=await Promise.all([send(request),send({...request,loanAmount:20000,loanAmountConfirm:20000})]);expect(responses.map(r=>r.status())).toEqual([202,202]);const a=await responses[0].json();expect(await responses[1].json()).toEqual(a);
    const duplicate=await send({...request,clientRequestId:randomUUID(),loanAmount:a.amount,loanAmountConfirm:a.amount});expect(duplicate.status()).toBe(409);expect((await duplicate.json()).messages[0].code).toBe('MSG-19');
    const proof=await page.request.get('/api/loans/'+a.loanRef);expect((await proof.json()).loanId).toBe(a.loanId);
  });
});
