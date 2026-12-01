/** Share complete loan rules across inline errors, readiness and submit. */
import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';
import { LoanContext } from '../shell/contract-api.service';
import { ApiMessage, LOAN_MESSAGES } from '../core/messages';
export const OVERRIDE_REASONS = ['Plan amendment', 'Rate error', 'Management approval', 'Other'];
const HOLIDAYS = new Set(['2026-01-01','2026-01-19','2026-02-16','2026-04-03','2026-05-25','2026-06-19','2026-07-03','2026-09-07','2026-11-26','2026-12-25','2027-01-01','2027-01-18','2027-02-15','2027-03-26','2027-05-31','2027-06-18','2027-07-05','2027-09-06','2027-11-25','2027-12-24']);
/** Return exact cents for ordinary decimal input; reject rounding, exponents and nonfinite values. */
export function cents(value: unknown): number | null {
  const raw = String(value ?? '');
  if (raw.includes(',') && !/^\$?-?\d{1,3}(,\d{3})+(\.\d{1,2})?$/.test(raw)) return null;
  const text = raw.replace(/^\$/, '').replace(/,/g, '');
  if (!/^-?\d+(\.\d{1,2})?$/.test(text)) return null;
  const sign = text.startsWith('-') ? -1 : 1;
  const [whole, fraction = ''] = text.replace('-', '').split('.');
  const result = sign * (Number(whole) * 100 + Number(fraction.padEnd(2, '0')));
  return Number.isSafeInteger(result) ? result : null;
}
/** Get Gregorian month length without using a browser current date. */
export function daysInMonth(year: number, month: number): number {
  return [31,year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0) ? 29 : 28,31,30,31,30,31,31,30,31,30,31][month];
}
/** Verify a strict ISO civil date before using it for calendar arithmetic. */
export function isoDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const [year, month, day] = value.split('-').map(Number);
  return year > 0 && month >= 1 && month <= 12 && day >= 1 && day <= daysInMonth(year, month - 1);
}
/** Count calendar days without computing blackout or reading the browser clock. */
export function ordinal(value: string): number { return Date.parse(value + 'T00:00:00Z') / 86400000; }
/** Check the supplied business-date window and forced trade date, never infer blackout. */
export function validTradeDate(value: unknown, context: LoanContext): boolean {
  if (!isoDate(value)) return false;
  const day = ((ordinal(value) + 4) % 7 + 7) % 7;
  const distance = ordinal(value) - ordinal(context.businessDate);
  return day !== 0 && day !== 6 && !HOLIDAYS.has(value) && distance >= -60 && distance <= 30
    && (!context.blackout.active || value === context.blackout.tradeDate);
}
/** Derive only permitted plans and term choices; invalid input produces no misleading count. */
export function derive(plan: string | undefined, use: unknown, years: unknown): { frequency: string; option: number; years: number; payments: number } | null {
  let term: number;
  if (use === 'FIVE_YEAR') term = 5;
  else if (use === 'TEN_YEAR_RESIDENTIAL') term = 10;
  else if (use === 'OTHER' && /^[1-5]$/.test(String(years))) term = Number(years);
  else return null;
  if (plan !== 'ENHANCED' && plan !== 'STANDARD') return null;
  return { frequency: plan === 'ENHANCED' ? 'Monthly' : 'Quarterly', option: plan === 'ENHANCED' ? 1 : 2,
    years: term, payments: term * (plan === 'ENHANCED' ? 12 : 4) };
}
/** Return complete screen-order messages for inline errors, readiness and submit. */
export function coreMessages(form: AbstractControl, context: LoanContext): ApiMessage[] {
  const v = form.getRawValue();
  const messages: ApiMessage[] = [];
  const add = (code: string, field: string, replacement = ''): void => {
    messages.push({ code, field, text: LOAN_MESSAGES[code].replace('{Field}', replacement).replace('{max}', replacement).replace('{min}', replacement).replace('{reason}', replacement) });
  };
  const currency = (value: number): string => new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' }).format(value);
  if (!context.eligibility.eligible) add('MSG-16','eligibility',context.eligibility.reason ?? '');
  if (!validTradeDate(v.tradeDate, context)) add('MSG-20', 'tradeDate');
  if (v.type !== 0 && v.type !== 2) add('MSG-14', 'type', 'Type');
  if (v.type === 0) {
    const amount = cents(v.loanAmount), confirmation = cents(v.loanAmountConfirm);
    if (amount === null) add('MSG-14', 'loanAmount', 'Loan Amount ($)');
    else if (context.quote) {
      if (amount > Math.round(context.quote.maximumAvailable * 100)) add('MSG-04', 'loanAmount', currency(context.quote.maximumAvailable));
      else if (amount < Math.round(context.quote.minimumLoanAmount * 100)) add('MSG-05', 'loanAmount', currency(context.quote.minimumLoanAmount));
    }
    if (amount === null || confirmation === null || amount !== confirmation) add('MSG-03', 'loanAmountConfirm');
  }
  const rate = cents(v.interestRate);
  if (rate === null || rate < 1 || rate > 2500) add('MSG-08', 'interestRate');
  if (rate !== null && context.planRules && rate !== Math.round(context.planRules.defaultInterestRate * 100) && !OVERRIDE_REASONS.includes(v.interestOverrideReason)) add('MSG-08', 'interestOverrideReason');
  if (typeof v.payrollDeduction !== 'boolean') add('MSG-14', 'payrollDeduction', 'Payroll Deduction');
  if (typeof v.autoTransfer !== 'boolean') add('MSG-14', 'autoTransfer', 'Auto Transfer');
  if (!derive(context.planRules?.loanType, v.loanUse, v.years)) add('MSG-09', v.loanUse === 'OTHER' ? 'years' : 'loanUse');
  if (!['0', '1', '2'].includes(v.confirmationHandling)) add('MSG-14', 'confirmationHandling', 'Confirmation Handling');
  if (!context.owner.validAddress) add('MSG-15', 'owner');
  if (typeof v.otherDeduction !== 'boolean') add('MSG-14','otherDeduction','Other Deduction Amount');
  if (v.otherDeduction === true) {
    const amount=cents(v.otherDeductionAmount);
    const limit=v.type===2 && context.quote ? Math.round(context.quote.maximumAvailable*100) : cents(v.loanAmount);
    if (amount===null || amount<0 || limit===null || amount>=limit) add('MSG-21','otherDeductionAmount');
  }
  if (!['PRINT','HOLD'].includes(v.checkStatus)) add('MSG-14','checkStatus','Check Status');
  if (context.planRules?.erisaIndicator==='Y' && v.spousalApprovalReceived!==true) add('MSG-10','spousalApprovalReceived');
  if (context.planRules?.employerApprovalRequired && v.employerApprovalReceived!==true) add('MSG-11','employerApprovalReceived');
  return messages;
}
/** Bind the same ordered rules as a reactive group validator. */
export function coreValidator(context: LoanContext): ValidatorFn {
  return (form: AbstractControl): ValidationErrors | null => {
    const messages = coreMessages(form, context);
    return messages.length ? { loan: messages } : null;
  };
}
