/** Prove live UI navigation, context response content and role denial without mocked responses. */
import { test, expect, Page } from '@playwright/test';
/** Record unexpected browser failures before entering the app. */
function capture(page: Page): string[] {
  const errors: string[]=[];
  page.on('pageerror',error=>errors.push(error.message));
  // Only anonymous session discovery is expected to produce a browser auth error.
  page.on('console',message=>{if(message.type()==='error' && !message.text().includes('401 (Unauthorized)')) errors.push(message.text());});
  return errors;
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
    const calls: string[]=[];page.on('request',r=>{if(new URL(r.url()).pathname.endsWith('/loan-context')) calls.push(r.url());});
    const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001/loan-context');
    if(entry==='Loan') await page.getByRole('navigation',{name:'Portal navigation'}).getByRole('link',{name:'Loan',exact:true}).click();
    else await page.getByRole('button',{name:'Set up loan',exact:true}).click();
    const response=await pending;expect(response.status()).toBe(200);const c=await response.json();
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
    await expect(page.getByRole('button',{name:'Submit',exact:true})).toBeDisabled();
    await page.getByRole('button',{name:'Collapse quote',exact:true}).click();await page.getByRole('button',{name:'Expand quote',exact:true}).click();expect(calls).toHaveLength(1);
    await page.getByRole('link',{name:'Back to contract',exact:true}).click();await expect(page).toHaveURL(/\/contracts\/GR1000001$/);expect(errors).toEqual([]);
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
    if(!c.owner.validAddress) await expect(page.getByText('Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.',{exact:true})).toBeVisible();
    if(number==='GR1000005') {expect(c.quote.maximumAvailable).toBe(0);expect(c.eligibility.reason).toBe('maximum outstanding loans reached');}
    if(number==='GR1000012') expect(c.eligibility.reason).toBe('a loan is in default');
    if(number==='GR1000010') {expect(c.quote).toBeNull();expect(c.planRules).toBeNull();await expect(page.getByText('No loan quote applies to this product.',{exact:true})).toBeVisible();}
    expect(errors).toEqual([]);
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
    expect(body.correlationId).toBe(denied.headers()['x-correlation-id']);expect(errors).toEqual([]);
  });
}
