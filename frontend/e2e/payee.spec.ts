/** Exercise real login/search/inquiry/Loan payee branches; no fake responses. */
import { test, expect, Page, APIRequestContext } from '@playwright/test';
/** Match only known negative HTTP responses to their exact Chromium resource errors. */
function capture(page: Page): () => string[] {
  const failures: string[] = [];
  const consoleErrors: { text: string; url: string }[] = [];
  const expected: { url: string; status: number }[] = [];
  let anonymous = true;
  page.on('pageerror', error => failures.push(error.message));
  page.on('response', response => {
    const path = new URL(response.url()).pathname;
    const method = response.request().method();
    if (path === '/api/auth/login' && method === 'POST' && response.status() === 200) anonymous = false;
    if (path === '/api/auth/logout' && method === 'POST' && response.status() === 200) anonymous = true;
    if (anonymous && path === '/api/auth/me' && method === 'GET' && response.status() === 401) {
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

for (const number of ['GR1000001','GR1000002','GR1000004','GR1000007','GR1000008']) {
  test(`payee controls and Cancel use authoritative context for ${number}`, async ({page}) => {
    const errors=capture(page);let writes=0;
    page.on('request',request=>{if(new URL(request.url()).pathname==='/api/loans' && request.method()==='POST')writes++;});
    await page.goto('/login');
    await page.getByRole('button',{name:'Select Ana Analyst',exact:true}).click();
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await expect(page).toHaveURL(/\/search$/);
    await page.getByRole('button',{name:`Use ${number}`,exact:true}).click();
    await page.getByRole('button',{name:'Search',exact:true}).click();
    await expect(page).toHaveURL(new RegExp(`/contracts/${number}$`));
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/contracts/${number}/loan-context`);
    await page.getByRole('button',{name:'Set up loan',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(200);const context=await response.json();
    const form=page.getByRole('form',{name:'Loan request'});
    const payee=page.getByRole('region',{name:'Pay to Owner',exact:true});
    await expect(payee).toHaveCount(1);
    for(const value of [context.owner.name,context.owner.address1,context.owner.city,context.owner.state,context.owner.zip])await expect(payee).toContainText(value);
    await expect(payee).toContainText(`Valid Address ${context.owner.validAddress?'YES':'NO'}`);
    // An unchanged request returns directly through the real Cancel action.
    await form.getByRole('button',{name:'Cancel',exact:true}).click();
    await expect(page).toHaveURL(new RegExp(`/contracts/${number}$`));await expect(page.getByRole('dialog')).toHaveCount(0);
    const reopen=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/contracts/${number}/loan-context`);
    await page.getByRole('button',{name:'Set up loan',exact:true}).click();expect((await reopen).status()).toBe(200);
    await form.locator('[data-field="type"] mat-select').click();await page.getByRole('option',{name:'2 – Maximum available',exact:true}).click();
    const spousal=form.getByRole('checkbox',{name:'Spousal Approval Received? *',exact:true});
    const employer=form.getByRole('checkbox',{name:'Employer Approval Received? *',exact:true});
    await expect(spousal).toHaveCount(context.planRules.erisaIndicator==='Y'?1:0);
    await expect(employer).toHaveCount(context.planRules.employerApprovalRequired?1:0);
    if(context.planRules.erisaIndicator==='P')await expect(form).toContainText('Plan is responsible for spousal approval.');
    if(context.owner.validAddress){
      // Only approval-required plans are invalid at this point.
      if(context.planRules.erisaIndicator==='Y' || context.planRules.employerApprovalRequired)
        await form.getByRole('button',{name:'Submit',exact:true}).click();
      if(context.planRules.erisaIndicator==='Y'){await expect(form).toContainText('Spousal approval is required for this plan.');{ const approval=spousal; await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }}
      if(context.planRules.employerApprovalRequired){await expect(form).toContainText('Employer approval is required for this plan.');{ const approval=employer; await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }}
      { const radio=form.locator('[data-field="otherDeduction"]').getByRole('radio',{name:'Yes',exact:true}); await radio.locator('xpath=ancestor::mat-radio-button').locator('label').click(); await expect(radio).toBeChecked(); }
      const deduction=form.locator('[data-field="otherDeductionAmount"] input');await expect(deduction).toHaveValue('35.00');
      await deduction.fill(String(context.quote.maximumAvailable));await deduction.blur();
      await form.getByRole('button',{name:'Submit',exact:true}).click();
      await expect(form).toContainText('Other deduction must be 0.00 or more and less than the loan amount.');
      expect(writes).toBe(0);
      await deduction.fill('0.00');await deduction.blur();
      { const radio=form.locator('[data-field="checkStatus"]').getByRole('radio',{name:'Hold',exact:true}); await radio.locator('xpath=ancestor::mat-radio-button').locator('label').click(); await expect(radio).toBeChecked(); }
      await expect(form.getByRole('complementary',{name:'Request summary'})).toContainText('Hold');
      // Leave this now-valid form unsubmitted so Cancel still proves no write.
    }else{
      await expect(form).toContainText('Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.');
      await expect(form.getByRole('button',{name:'Submit',exact:true})).toBeDisabled();
    }
    const cancel=form.getByRole('button',{name:'Cancel',exact:true});await cancel.click();
    const dialog=page.getByRole('dialog',{name:'Discard this loan request?',exact:true});await expect(dialog).toBeVisible();
    await expect(dialog.getByRole('button',{name:'Keep editing'})).toBeFocused();
    await page.keyboard.press('Shift+Tab');await expect(dialog.getByRole('button',{name:'Discard',exact:true})).toBeFocused();
    await page.keyboard.press('Tab');await expect(dialog.getByRole('button',{name:'Keep editing'})).toBeFocused();
    await page.keyboard.press('Escape');await expect(dialog).toHaveCount(0);await expect(cancel).toBeFocused();
    await cancel.click();await dialog.getByRole('button',{name:'Discard',exact:true}).click();await expect(page).toHaveURL(new RegExp(`/contracts/${number}$`));
    expect(writes).toBe(0);expect(errors()).toEqual([]);
  });
}

/** Use existing demo controls to isolate real submissions, not a backend test hook. */
async function mutate(api: APIRequestContext, path: string, method: string, data?: unknown) {
  const bootstrap=await api.get('/api/auth/csrf');expect(bootstrap.status()).toBe(200);
  return api.fetch(path,{method,data,headers:{'X-XSRF-TOKEN':(await bootstrap.json()).token}});
}
for (const number of ['GR1000001','GR1000002','GR1000007','GR1000008']) {
  test(`valid Type 2 payee request creates a correlated receipt and one disbursement for ${number}`,async({page})=>{
    const errors=capture(page);let writes=0;
    page.on('request',r=>{if(new URL(r.url()).pathname==='/api/loans' && r.method()==='POST')writes++;});
    await page.goto('/login');
    await page.getByRole('button',{name:'Select Ana Analyst',exact:true}).click();
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await expect(page).toHaveURL(/\/search$/);
    expect((await mutate(page.request,'/api/demo/reset','POST')).status()).toBe(200);
    expect((await mutate(page.request,'/api/demo/clock','PUT',{now:'2026-11-17T12:00:00-05:00'})).status()).toBe(200);
    expect((await mutate(page.request,'/api/demo/stub-mode','PUT',{setup:'SUCCESS',trigger:'SUCCESS',triggerLatencyMs:0})).status()).toBe(200);
    await page.getByRole('button',{name:`Use ${number}`,exact:true}).click();
    await page.getByRole('button',{name:'Search',exact:true}).click();
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/contracts/${number}/loan-context`);
    await page.getByRole('button',{name:'Set up loan',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(200);const context=await response.json();
    expect(context.blackout.active).toBe(false);expect(context.owner.validAddress).toBe(true);
    const form=page.getByRole('form',{name:'Loan request'});
    await form.locator('[data-field="type"] mat-select').click();
    await page.getByRole('option',{name:'2 – Maximum available',exact:true}).click();
    await expect(form.locator('[data-field="loanAmount"]')).toHaveCount(0);
    await expect(form.locator('[data-field="loanAmountConfirm"]')).toHaveCount(0);
    if(context.planRules.erisaIndicator==='Y'){ const approval=form.getByRole('checkbox',{name:'Spousal Approval Received? *',exact:true}); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }
    if(context.planRules.employerApprovalRequired){ const approval=form.getByRole('checkbox',{name:'Employer Approval Received? *',exact:true}); await expect(approval).toBeEnabled(); await expect(approval).not.toBeChecked(); await approval.focus(); await expect(approval).toBeFocused(); await approval.press('Space'); await expect(approval).toBeChecked(); }
    { const radio=form.locator('[data-field="otherDeduction"]').getByRole('radio',{name:'Yes',exact:true}); await radio.locator('xpath=ancestor::mat-radio-button').locator('label').click(); await expect(radio).toBeChecked(); }
    await form.locator('[data-field="otherDeductionAmount"] input').fill('0.00');
    await form.locator('[data-field="otherDeductionAmount"] input').blur();
    { const radio=form.locator('[data-field="checkStatus"]').getByRole('radio',{name:'Hold',exact:true}); await radio.locator('xpath=ancestor::mat-radio-button').locator('label').click(); await expect(radio).toBeChecked(); }
    const submitted=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/loans' && r.request().method()==='POST');
    await form.getByRole('button',{name:'Submit',exact:true}).click();
    const created=await submitted;expect(created.status()).toBe(202);
    const payload=created.request().postDataJSON();
    expect(payload).toMatchObject({contractNumber:number,type:2,otherDeduction:{apply:true,amount:0},checkStatus:'HOLD'});
    expect(payload.loanAmount).toBeUndefined();expect(payload.loanAmountConfirm).toBeUndefined();
    expect(payload.spousalApprovalReceived).toBe(context.planRules.erisaIndicator==='Y'?true:undefined);
    expect(payload.employerApprovalReceived).toBe(context.planRules.employerApprovalRequired?true:undefined);
    const receipt=await created.json();expect(receipt.status).toBe('LOAN_CREATED');
    expect(receipt.correlationId).toBe(created.headers()['x-correlation-id']);
    expect(receipt.type).toBe(2);expect(receipt.amount).toBe(context.quote.maximumAvailable);
    expect(receipt.loanRef).toMatch(/^GRL-20261117-\d{6}$/);expect(receipt.loanId).toMatch(/^LN\d{7}$/);
    const region=page.getByRole('region',{name:'Loan receipt'});
    await expect(region).toContainText(receipt.loanRef);await expect(region).toContainText(receipt.loanId);
    await expect(region).toContainText('DISB_TRIGGERED',{timeout:15000});
    await expect(region).toContainText('Disbursement has been initiated');
    await expect(form).toHaveCount(0);
    const status=await page.request.get('/api/loans/'+receipt.loanRef);expect(status.status()).toBe(200);
    expect(await status.json()).toMatchObject({loanRef:receipt.loanRef,loanId:receipt.loanId,status:'DISB_TRIGGERED',type:2,amount:context.quote.maximumAvailable});
    const proof=await page.request.get('/api/demo/disbursements?loanId='+receipt.loanId);expect(proof.status()).toBe(200);
    const envelope=await proof.json();expect(envelope.correlationId).toBe(proof.headers()['x-correlation-id']);
    expect(envelope.items).toHaveLength(1);
    expect(envelope.items[0]).toMatchObject({idempotencyKey:receipt.loanId+'-DISB',amount:context.quote.maximumAvailable});
    expect(writes).toBe(1);expect(errors()).toEqual([]);
  });
}
