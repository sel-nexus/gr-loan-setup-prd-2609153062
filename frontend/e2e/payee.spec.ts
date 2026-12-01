/** Exercise real login/search/inquiry/Loan payee branches; no setup endpoint or fake responses. */
import { test, expect } from '@playwright/test';
for (const number of ['GR1000001','GR1000002','GR1000004','GR1000007','GR1000008']) {
  test(`payee controls and Cancel use authoritative context for ${number}`, async ({page}) => {
    const errors:string[]=[];let writes=0;
    page.on('pageerror',error=>errors.push(error.message));
    page.on('console',message=>{if(message.type()==='error' && !message.text().includes('401 (Unauthorized)'))errors.push(message.text());});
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
      await form.getByRole('button',{name:'Submit',exact:true}).click();
      if(context.planRules.erisaIndicator==='Y'){await expect(form).toContainText('Spousal approval is required for this plan.');await spousal.check();}
      if(context.planRules.employerApprovalRequired){await expect(form).toContainText('Employer approval is required for this plan.');await employer.check();}
      await form.locator('[data-field="otherDeduction"]').getByRole('radio',{name:'Yes',exact:true}).check();
      const deduction=form.locator('[data-field="otherDeductionAmount"] input');await expect(deduction).toHaveValue('35.00');
      await deduction.fill(String(context.quote.maximumAvailable));await deduction.blur();
      await expect(form).toContainText('Other deduction must be 0.00 or more and less than the loan amount.');
      await deduction.fill('0.00');await deduction.blur();
      await form.locator('[data-field="checkStatus"]').getByRole('radio',{name:'Hold',exact:true}).check();
      await expect(form.getByRole('complementary',{name:'Request summary'})).toContainText('Hold');
      await form.getByRole('button',{name:'Submit',exact:true}).click();await expect(form).toContainText('No loan has been submitted or created.');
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
    expect(writes).toBe(0);expect(errors).toEqual([]);
  });
}
