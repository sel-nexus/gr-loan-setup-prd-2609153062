/** Prove a UI-created failure, real support HTTP replay, receipt refresh and one backend acceptance. */
import { test, expect, request as requests, APIRequestContext, Page } from '@playwright/test';
import { LoanReceipt } from '../src/app/loan/loan-api.service';

/** Obtain the actual session cookie's CSRF token without mocking any endpoint. */
async function csrf(api: APIRequestContext): Promise<string> {
  const response=await api.get('/api/auth/csrf');expect(response.status()).toBe(200);
  return (await response.json()).token;
}
/** Send a mutation using the real session and rotated cookie token. */
async function mutate(api: APIRequestContext,path: string,method: string,data?: unknown,correlation?: string) {
  return api.fetch(path,{method,data,headers:{'X-XSRF-TOKEN':await csrf(api),...(correlation?{'X-Correlation-Id':correlation}:{})}});
}
/** Capture every browser error, including errors that occur during initial navigation. */
function errorsFor(page: Page): string[] {
  const errors:string[]=[];
  page.on('pageerror',error=>errors.push(error.message));
  page.on('console',message=>{if(message.type()==='error') errors.push(message.text());});
  return errors;
}

test('support API replay updates analyst receipt without a replay screen',async({page,baseURL})=>{
  test.setTimeout(60000);
  const errors=errorsFor(page);
  const sam=await requests.newContext({baseURL});
  try {
    const login=await mutate(sam,'/api/auth/login','POST',{userId:'sam.support',password:'demo'});
    expect(login.status()).toBe(200);expect((await login.json()).userId).toBe('sam.support');
    expect((await mutate(sam,'/api/demo/reset','POST')).status()).toBe(200);
    expect((await mutate(sam,'/api/demo/clock','PUT',{now:'2026-11-17T12:00:00-05:00'})).status()).toBe(200);
    expect((await mutate(sam,'/api/demo/stub-mode','PUT',{setup:'SUCCESS',trigger:'FAIL_THEN_SUCCEED',triggerLatencyMs:0})).status()).toBe(200);
    // Establish the real analyst session before navigation to avoid an expected anonymous /me console error.
    const anaLogin=await mutate(page.request,'/api/auth/login','POST',{userId:'ana.analyst',password:'demo'});
    expect(anaLogin.status()).toBe(200);
    await csrf(page.request);
    await page.goto('/search');
    await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();
    await page.getByRole('button',{name:'Search',exact:true}).click();
    const contextResponse=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001/loan-context');
    await page.getByRole('button',{name:'Set up loan',exact:true}).click();
    const context=await contextResponse;expect(context.status()).toBe(200);
    const form=page.getByRole('form',{name:'Loan request'});
    await form.locator('[data-field="type"] mat-select').click();
    await page.getByRole('option',{name:'0 – Prorated across all available funds',exact:true}).click();
    await form.locator('[data-field="loanAmount"] input').fill('10000');
    await form.locator('[data-field="loanAmountConfirm"] input').fill('10000');
    { const approval=form.locator('[data-field="spousalApprovalReceived"] input'); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }
    const submitted=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans' && r.request().method()==='POST');
    await form.getByRole('button',{name:'Submit',exact:true}).click();
    const response=await submitted;expect(response.status()).toBe(202);
    const receipt:LoanReceipt=await response.json();expect(receipt.status).toBe('LOAN_CREATED');
    const region=page.getByRole('region',{name:'Loan receipt'});
    await expect(region).toContainText('DISB_FAILED',{timeout:15000});
    await expect(region).toContainText(receipt.loanRef);
    await expect(region.locator('.alert')).toHaveClass(/warning/);
    await expect(region).toContainText('Support has been alerted');
    await expect(page.getByRole('button',{name:/replay/i})).toHaveCount(0);
    const before=await sam.get('/api/demo/disbursements?loanId='+receipt.loanId);
    expect(before.status()).toBe(200);const empty=await before.json();expect(empty.items).toEqual([]);expect(empty.correlationId).toBe(before.headers()['x-correlation-id']);
    const analystDenied=await mutate(page.request,'/api/loans/'+receipt.loanRef+'/disbursement/replay','POST');
    expect(analystDenied.status()).toBe(403);
    const forbiddenSetup=await mutate(sam,'/api/loans','POST',{});expect(forbiddenSetup.status()).toBe(403);
    const replay=await mutate(sam,'/api/loans/'+receipt.loanRef+'/disbursement/replay','POST',undefined,'sam-e2e-replay');
    expect(replay.status()).toBe(200);const outcome=await replay.json();
    expect(outcome.status).toBe('DISB_TRIGGERED');expect(outcome.loanId).toBe(receipt.loanId);
    expect(outcome.correlationId).toBe('sam-e2e-replay');
    const refreshed=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans/'+receipt.loanRef && r.request().method()==='GET');
    await region.getByRole('button',{name:'Refresh status',exact:true}).click();
    expect((await refreshed).status()).toBe(200);
    await expect(region.locator('.alert')).toHaveClass(/success/);
    await expect(region).toContainText('Disbursement has been initiated');
    await expect(region).toContainText('DISB_TRIGGERED');
    const audit=await sam.get('/api/loans/'+receipt.loanRef+'/audit');expect(audit.status()).toBe(200);
    const rows=await audit.json();
    expect(rows.some((row:any)=>row.event==='DISBURSEMENT_REPLAY' && row.userId==='sam.support' && row.correlationId==='sam-e2e-replay')).toBe(true);
    expect(rows.some((row:any)=>row.event==='STATUS_TRANSITION' && row.before==='DISB_FAILED' && row.after==='DISB_TRIGGERED' && row.userId==='sam.support')).toBe(true);
    const again=await mutate(sam,'/api/loans/'+receipt.loanRef+'/disbursement/replay','POST');expect(again.status()).toBe(409);
    expect((await again.json()).messages[0].text).toBe('Replay allowed only for DISB_FAILED loans.');
    const proof=await sam.get('/api/demo/disbursements?loanId='+receipt.loanId);expect(proof.status()).toBe(200);
    const envelope=await proof.json();expect(envelope.correlationId).toBe(proof.headers()['x-correlation-id']);
    const accepted=envelope.items;expect(accepted).toHaveLength(1);
    expect(accepted[0].idempotencyKey).toBe(receipt.loanId+'-DISB');expect(accepted[0].amount).toBe(receipt.amount);
    expect(errors).toEqual([]);
  } finally {await sam.dispose();}
});
