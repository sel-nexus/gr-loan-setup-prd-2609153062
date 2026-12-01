/** Share the exact access message without introducing other feature catalogs. */
export const MSG_02 = 'You do not have access to Loan transactions. Contact your team lead.';
/** Describe a public field or transaction message. */
export interface ApiMessage { code: string; field?: string | null; text: string; }
/** Carry safe API failures without retaining the raw transport response. */
export interface ApiFailure { status: number; correlationId?: string; messages: ApiMessage[]; }

/** Keep exact loan messages shared by blur, readiness and submit. */
export const LOAN_MESSAGES: { [code: string]: string } = {
  'MSG-03': 'Loan amounts do not match. Re-enter the amount.',
  'MSG-04': 'Loan amount exceeds the maximum available of {max}.',
  'MSG-05': 'Loan amount is below the plan minimum of {min}.',
  'MSG-08': 'Enter an interest rate between 0.01% and 25.00%. A reason is required when overriding the default.',
  'MSG-09': 'Enter a whole number of years from 1 to 5. Choose 10 Year Loan (residential) for a longer term.',
  'MSG-10': 'Spousal approval is required for this plan.',
  'MSG-11': 'Employer approval is required for this plan.',
  'MSG-15': 'Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.',
  'MSG-21': 'Other deduction must be 0.00 or more and less than the loan amount.',
  'MSG-16': 'This contract is not eligible for a new loan: {reason}.',
  'MSG-14': '{Field} is required.',
  'MSG-20': 'Trade date must be a business day within 60 days before or 30 days after the business date.'
};
