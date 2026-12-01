/** Run later against live tiers after the demo-control slice supplies clock APIs; never mock responses. */
import { test, expect, Page } from '@playwright/test';

/** Format a server date for display assertions without computing a clock or blackout. */
function display(iso: string): string { const [year,month,day]=iso.split('-');return `${month}/${day}/${year}`; }
/** Capture all browser failures except the expected anonymous session probe. */
function capture(page: Page): string[] {
  const errors: string[]=[];
  page.on('pageerror',error=>errors.push(error.message));
  page.on('console',message=>{if(message.type()==='error'&&!message.text().includes('401 (Unauthorized)')) errors.push(message.text());});
  return errors;
}
/** Authenticate deliberately through selectable credentials, not an injected session. */
async function login(page: Page): Promise<void> {
  const bootstrap=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/auth/csrf');
  await page.goto('/login');const response=await bootstrap;expect(response.status()).toBe(200);
  const body=await response.json();expect(body.correlationId).toBe(response.headers()['x-correlation-id']);
  await expect(page.locator('.business-date')).toContainText(display(body.businessDate));
  await page.getByRole('button',{name:'Select Ana Analyst',exact:true}).click();
  await page.getByRole('button',{name:'Sign in',exact:true}).click();await expect(page).toHaveURL(/\/search$/);
}
/** Use the future real authenticated demo clock with its readable CSRF cookie. */
async function clock(page: Page, now: string | null): Promise<void> {
  const csrf=await page.request.get('/api/auth/csrf');expect(csrf.status()).toBe(200);
  const token=(await csrf.json()).token;
  const options={headers:{'X-XSRF-TOKEN':token,'X-Correlation-Id':'calendar-e2e-control'}};
  const response=now===null?await page.request.delete('/api/demo/clock',options)
    :await page.request.put('/api/demo/clock',{...options,data:{now}});
  expect(response.ok()).toBeTruthy();
}
const cases=[
  {now:'2026-11-25T15:59:59-05:00',date:'2026-11-25',active:false,release:null,trade:'2026-11-25'},
  {now:'2026-11-25T16:05:00-05:00',date:'2026-11-25',active:true,release:'2026-12-01',trade:'2026-12-02'},
  {now:'2026-09-25T16:00:00-04:00',date:'2026-09-25',active:true,release:'2026-10-01',trade:'2026-10-02'},
  {now:'2027-03-25T16:00:00-04:00',date:'2027-03-25',active:true,release:'2027-04-01',trade:'2027-04-02'},
  {now:'2026-12-01T23:59:59-05:00',date:'2026-12-01',active:true,release:'2026-12-01',trade:'2026-12-02'},
  {now:'2026-12-02T00:00:00-05:00',date:'2026-12-02',active:false,release:null,trade:'2026-12-02'}
];
for(const value of cases) {
  test(`real login/search/Loan uses server calendar at ${value.now}`,async({page})=>{
    const errors=capture(page);await login(page);
    try {
      await clock(page,value.now);
      const authoritative=await page.request.get('/api/business-date',{headers:{'X-Correlation-Id':'calendar-e2e-proof'}});
      expect(authoritative.status()).toBe(200);const date=await authoritative.json();
      expect(date).toEqual({businessDate:value.date,now:value.now,zone:'America/New_York',blackoutActive:value.active,blackoutReleaseDate:value.release,correlationId:'calendar-e2e-proof'});
      await page.reload();await expect(page.locator('.header-date')).toContainText(display(date.businessDate));
      const activity=await page.request.get('/api/activity');expect(activity.status()).toBe(200);
      expect((await activity.json()).blackout).toEqual({active:value.active,releaseDate:value.release,tradeDate:value.trade});
      await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();await page.getByRole('button',{name:'Search',exact:true}).click();await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
      const calls: string[]=[];const track=(r: {url():string})=>{if(new URL(r.url()).pathname.endsWith('/loan-context')) calls.push(r.url());};page.on('request',track);
      const pending=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001/loan-context');
      await page.getByRole('navigation',{name:'Portal navigation'}).getByRole('link',{name:'Loan',exact:true}).click();
      const response=await pending;expect(response.status()).toBe(200);const context=await response.json();
      expect(context.businessDate).toBe(date.businessDate);expect(context.blackout).toEqual({active:value.active,releaseDate:value.release,tradeDate:value.trade});expect(context.contract.ownerSsnMasked).toBe('***-**-4821');expect(context.correlationId).toBe(response.headers()['x-correlation-id']);
      await expect(page.locator('gr-loan-context .dates')).toContainText(`Business Date ${display(context.businessDate)}`);
      await expect(page.locator('gr-loan-context .dates')).toContainText(`Trade Date ${display(context.blackout.tradeDate)}`);
      if(value.active) {
        await expect(page.locator('.blackout-chip')).toContainText(`Blackout — releases ${display(context.blackout.releaseDate)}`);
        await expect(page.locator('.blackout-chip mat-icon')).toHaveText('warning');
        await expect(page.locator('gr-loan-context .alert.warning')).toContainText(`This request will be held and processed on ${display(context.blackout.releaseDate)}. Trade date has been set to ${display(context.blackout.tradeDate)}.`);
      } else {await expect(page.locator('.blackout-chip')).toHaveCount(0);await expect(page.locator('gr-loan-context .alert.warning')).toHaveCount(0);}
      await page.getByRole('button',{name:'Collapse quote',exact:true}).click();await page.getByRole('button',{name:'Expand quote',exact:true}).click();expect(calls).toHaveLength(1);page.off('request',track);
    } finally {await clock(page,null);}
    expect(errors).toEqual([]);
  });
}
