/** Exercise real login, both inquiry entry points, server evidence and Back navigation without mocks. */
import { test, expect } from '@playwright/test';
for (const user of ['Vic Viewer','Ana Analyst','Sam Support']) {
  test(`${user} opens real inquiry from the book and exact search`, async ({page}) => {
    const errors: string[]=[];
    page.on('pageerror',error=>errors.push(error.message));
    // Anonymous session discovery is an expected auth response before sign-in.
    page.on('console',message=>{if(message.type()==='error' && !message.text().includes('401 (Unauthorized)')) errors.push(message.text());});
    await page.goto('/login');
    await page.getByRole('button',{name:`Select ${user}`,exact:true}).click();
    const activityResponse=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/activity');
    const bookResponse=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    const activity=await activityResponse;expect(activity.status()).toBe(200);const evidence=await activity.json();
    expect(evidence.needsLook).toHaveLength(8);
    await expect(page.getByRole('table',{name:'Needs a look',exact:true}).locator('tbody tr')).toHaveCount(evidence.needsLook.length);
    const book=await bookResponse;expect(book.status()).toBe(200);const rows=(await book.json()).contracts;
    const selected=rows.find((row: {contractNumber:string})=>row.contractNumber==='GR1000005');expect(selected).toBeTruthy();
    const inquiryResponse=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/contracts/${selected.contractNumber}`);
    await page.getByRole('table',{name:'Contract book',exact:true}).getByRole('link',{name:selected.contractNumber,exact:true}).click();
    const response=await inquiryResponse;expect(response.status()).toBe(200);const inquiry=await response.json();
    await expect(page).toHaveURL(new RegExp(`/contracts/${inquiry.contract.contractNumber}$`));
    await expect(page.getByRole('region',{name:'Owner',exact:true})).toContainText(inquiry.owner.name);
    await expect(page.getByRole('region',{name:'Servicing agent',exact:true})).toContainText(inquiry.servicingAgent.name);
    await expect(page.getByRole('table',{name:'Outstanding loans',exact:true})).toContainText(inquiry.outstandingLoans[0].loanId);
    expect(inquiry.contract.ssnLastFour).toBeUndefined();expect(inquiry.quote.maximumAvailable).toBe(0);
    if(user==='Ana Analyst') {
      await expect(page.getByRole('button',{name:'Set up loan',exact:true})).toBeDisabled();
      await expect(page.getByText(`This contract is not eligible for a new loan: ${inquiry.eligibility.reason}.`,{exact:true})).toBeVisible();
    } else await expect(page.getByRole('button',{name:'Set up loan',exact:true})).toHaveCount(0);
    await page.getByRole('link',{name:'Back to search',exact:true}).click();
    await page.getByRole('button',{name:'Use GR1000001',exact:true}).click();
    const exactResponse=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/contracts/GR1000001');
    await page.getByRole('button',{name:'Search',exact:true}).click();
    const exact=await exactResponse;expect(exact.status()).toBe(200);const jordan=await exact.json();
    await expect(page).toHaveURL(/\/contracts\/GR1000001$/);
    await expect(page.getByRole('region',{name:'Owner',exact:true})).toContainText(jordan.owner.ownerSsnMasked);
    expect(jordan.history).toHaveLength(0);await expect(page.getByText('No historical Portal loans for this contract.',{exact:true})).toBeVisible();
    await page.getByRole('link',{name:'Back to search',exact:true}).click();
    await expect(page.getByRole('table',{name:'Contract book',exact:true})).toContainText(selected.ownerName);
    expect(errors).toEqual([]);
  });
}
