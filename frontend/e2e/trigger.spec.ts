/** Prove automatic UI convergence and actual stub records through the later demo evidence API. */
import { test, expect, Page } from '@playwright/test';
import { captureConsoleErrors } from './console-errors';
import { LoanReceipt } from '../src/app/loan/loan-api.service';
test.describe('Automatic disbursement',()=>{
  test.describe.configure({mode:'serial'});
  /** Send real authenticated controls using session CSRF cookies. */
  async function control(page:Page,path:string,data?:unknown,method='PUT') {
    const token=(await page.context().cookies()).find(c=>c.name==='XSRF-TOKEN')?.value;
    const response=await page.request.fetch(path,{method,data,headers:{'X-XSRF-TOKEN':decodeURIComponent(token || '')}});
    expect(response.status()).toBe(200);return response;
  }
  for(const trigger of ['SUCCESS','FAIL_ALWAYS','FAIL_THEN_SUCCEED','SLOW'])test(`${trigger} automatically reaches terminal without analyst action`,async({page})=>{
    const errors=captureConsoleErrors(page);
    await page.goto('/login');await page.getByRole('button',{name:'Select Ana Analyst',exact:true}).click();await page.getByRole('button',{name:'Sign in',exact:true}).click();await expect(page).toHaveURL(/\/search$/);
    await control(page,'/api/demo/reset',undefined,'POST');await control(page,'/api/demo/clock',{now:'2026-11-17T12:00:00-05:00'});
    await control(page,'/api/demo/stub-mode',{setup:'SUCCESS',trigger,triggerLatencyMs:3000});
    await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();await page.getByRole('button',{name:'Set up loan',exact:true}).click();
    const form=page.getByRole('form',{name:'Loan request'});await form.locator('[data-field="type"] mat-select').click();await page.getByRole('option',{name:'0 – Prorated across all available funds',exact:true}).click();
    await form.locator('[data-field="loanAmount"] input').fill('10000');await form.locator('[data-field="loanAmountConfirm"] input').fill('10000');{ const approval=form.locator('[data-field="spousalApprovalReceived"] input'); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans' && r.request().method()==='POST');await form.getByRole('button',{name:'Submit',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(202);const receipt:LoanReceipt=await response.json();expect(receipt.status).toBe('LOAN_CREATED');
    const region=page.getByRole('region',{name:'Loan receipt'});const expected=trigger==='SUCCESS'?'DISB_TRIGGERED':'DISB_FAILED';
    await expect(region).toContainText(expected,{timeout:15000});await expect(region).toContainText(receipt.loanRef);
    await expect(region.locator('.alert')).toHaveClass(trigger==='SUCCESS'?/success/:/warning/);
    await expect(region).toContainText(trigger==='SUCCESS'?'Disbursement has been initiated':'Support has been alerted');
    const status=await page.request.get('/api/loans/'+receipt.loanRef);expect(status.status()).toBe(200);expect((await status.json()).status).toBe(expected);
    const records=await page.request.get('/api/demo/disbursements?loanId='+receipt.loanId);expect(records.status()).toBe(200);
    const proof=await records.json();const rows=Array.isArray(proof)?proof:proof.items;
    expect(rows).toHaveLength(trigger==='SUCCESS'?1:0);if(trigger==='SUCCESS')expect(rows[0].idempotencyKey).toBe(receipt.loanId+'-DISB');
    expect(errors()).toEqual([]);
  });
});
