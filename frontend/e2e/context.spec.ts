/** Prove live UI navigation, context response content and role denial without mocked responses. */
import { test, expect, Page } from '@playwright/test';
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
/** Select demonstration credentials and sign in explicitly through the UI. */
async function login(page: Page, name: string): Promise<void> {
  await page.goto('/login');await page.getByRole('button',{name:`Select ${name}`,exact:true}).click();
  await page.getByRole('button',{name:'Sign in',exact:true}).click();await expect(page).toHaveURL(/\/search$/);
}
for(const entry of ['Set up loan','Loan']) {
  test(`analyst opens authoritative context via ${entry}, once per open`,async({page})=>{
    const errors=capture(page);await login(page,'Ana Analyst');
    await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();
    await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
    const calls: string[]=[];let writes=0;page.on('request',r=>{const path=new URL(r.url()).pathname;if(path.endsWith('/loan-context')) calls.push(r.url());if(path==='/api/loans' && r.method()==='POST')writes++;});
    // Delay only dispatch: the unmodified request must still reach the real backend.
    let release!: () => void;
    const gate=new Promise<void>(resolve=>{release=resolve;});
    const contextPath='/api/contracts/GR1000001/loan-context';
    await page.route(url=>url.pathname===contextPath,async route=>{await gate;await route.continue();});
    const requested=page.waitForRequest(r=>new URL(r.url()).pathname===contextPath && r.method()==='GET');
    let completed=false;
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname===contextPath && r.request().method()==='GET').then(response=>{completed=true;return response;});
    try {
      if(entry==='Loan') await page.getByRole('navigation',{name:'Portal navigation'}).getByRole('link',{name:'Loan',exact:true}).click();
      else await page.getByRole('button',{name:'Set up loan',exact:true}).click();
      await requested;
      const loading=page.getByRole('status',{name:'Loading Loan context',exact:true});
      await expect(loading).toBeVisible();
      await expect(loading.locator('.banner .skeleton')).toHaveCount(1);
      await expect(loading.locator('.panel .skeleton')).toHaveCount(2);
      await expect(page.getByRole('form',{name:'Loan request'})).toHaveCount(0);
      await expect(page.getByRole('button',{name:'Submit',exact:true})).toHaveCount(0);
      expect(completed).toBe(false);
    } finally { release(); }
    const response=await pending;expect(response.status()).toBe(200);const c=await response.json();
    await expect(page.getByRole('status',{name:'Loading Loan context',exact:true})).toHaveCount(0);
    expect(Object.keys(c).sort()).toEqual(['blackout','businessDate','contract','correlationId','eligibility','owner','planRules','quote'].sort());
    expect(c.contract.ownerSsnMasked).toBe('***-**-4821');expect(c.contract.ssnLastFour).toBeUndefined();
    expect(c.quote).toEqual({vestedBalance:120000,maximumAvailable:50000,minimumLoanAmount:1000,outstandingLoanCount:0,outstandingLoanBalance:0,highestBalanceLast12Months:0});
    expect(c.owner).toEqual({name:'Jordan Avery',address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true});
    expect(c.planRules).toEqual({loanType:'ENHANCED',defaultInterestRate:7.5,erisaIndicator:'Y',employerApprovalRequired:false});
    expect(c.businessDate).toMatch(/^\d{4}-\d{2}-\d{2}$/);expect(c.blackout.tradeDate).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(response.headers()['x-correlation-id']).toBe(c.correlationId);
    await expect(page).toHaveURL(/\/contracts\/GR1000001\/loan$/);
    await expect(page.getByRole('region',{name:'Loan summary',exact:true})).toContainText(c.contract.ownerName);
    await expect(page.getByRole('region',{name:'Loan summary',exact:true})).toContainText(c.contract.ownerSsnMasked);
    await expect(page.getByRole('region',{name:'Loan quote',exact:true})).toContainText('$50,000.00');
    await expect(page.getByRole('region',{name:'Pay to Owner',exact:true})).toContainText(c.owner.address2);
    const form=page.getByRole('form',{name:'Loan request'});
    const submit=form.getByRole('button',{name:'Submit',exact:true});
    const type=form.locator('[data-field="type"] mat-select');
    await expect(type).toBeEnabled();
    await expect(form.locator('.actions [aria-live="polite"]')).toHaveText('Type is required.');
    await expect(form.locator('[data-field="loanAmount"]')).toHaveCount(0);
    await expect(form.getByRole('checkbox',{name:'Spousal Approval Received? *',exact:true})).not.toBeChecked();
    // Eligible forms allow Submit to announce validation, not to write invalid defaults.
    await expect(submit).toBeEnabled();await submit.click();
    await expect(form.locator('#type-error')).toHaveText('Type is required.');
    await expect(type).toBeFocused();await expect(form).toBeVisible();
    await expect(page.getByRole('region',{name:'Loan receipt'})).toHaveCount(0);
    expect(writes).toBe(0);
    await page.getByRole('button',{name:'Collapse quote',exact:true}).click();await page.getByRole('button',{name:'Expand quote',exact:true}).click();expect(calls).toHaveLength(1);expect(writes).toBe(0);
    await page.getByRole('link',{name:'Back to contract',exact:true}).click();await expect(page).toHaveURL(/\/contracts\/GR1000001$/);expect(errors()).toEqual([]);
  });
}
for(const number of ['GR1000004','GR1000005','GR1000010','GR1000012']) {
  test(`analyst reads negative canonical context ${number} via shell Loan`,async({page})=>{
    const errors=capture(page);await login(page,'Ana Analyst');
    await page.getByRole('table',{name:'Contract book',exact:true}).getByRole('link',{name:number,exact:true}).click();await expect(page).toHaveURL(new RegExp(`/contracts/${number}$`));
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/contracts/${number}/loan-context`);
    await page.getByRole('navigation',{name:'Portal navigation'}).getByRole('link',{name:'Loan',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(200);const c=await response.json();
    await expect(page.getByRole('button',{name:'Submit',exact:true})).toBeDisabled();
    if(!c.eligibility.eligible) await expect(page.getByText(`This contract is not eligible for a new loan: ${c.eligibility.reason}.`,{exact:true})).toBeVisible();
    if(!c.owner.validAddress) {
      const alert=page.getByRole('form',{name:'Loan request'}).getByRole('region',{name:'Pay to Owner',exact:true}).getByRole('alert');
      await expect(alert).toBeVisible();
      await expect(alert).toContainText('Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.');
    }
    if(number==='GR1000005') {expect(c.quote.maximumAvailable).toBe(0);expect(c.eligibility.reason).toBe('maximum outstanding loans reached');}
    if(number==='GR1000012') expect(c.eligibility.reason).toBe('a loan is in default');
    if(number==='GR1000010') {expect(c.quote).toBeNull();expect(c.planRules).toBeNull();await expect(page.getByText('No loan quote applies to this product.',{exact:true})).toBeVisible();}
    expect(errors()).toEqual([]);
  });
}
for(const name of ['Vic Viewer','Sam Support']) {
  test(`${name} cannot see Loan or read protected context`,async({page})=>{
    const errors=capture(page);await login(page,name);
    await page.getByRole('table',{name:'Contract book',exact:true}).getByRole('link',{name:'GR1000001',exact:true}).click();await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
    await expect(page.getByRole('navigation',{name:'Portal navigation'}).getByRole('link',{name:'Loan',exact:true})).toHaveCount(0);
    await expect(page.getByRole('button',{name:'Set up loan',exact:true})).toHaveCount(0);
    const denied=await page.request.get('/api/contracts/GR1000001/loan-context');expect(denied.status()).toBe(403);
    const body=await denied.json();expect(body.messages[0]).toEqual({code:'MSG-02',field:null,text:'You do not have access to Loan transactions. Contact your team lead.'});
    expect(body.correlationId).toBe(denied.headers()['x-correlation-id']);expect(errors()).toEqual([]);
  });
}
