/** Present setup evidence using authorized local context rather than adding party data to status APIs. */
import { Component, Input } from '@angular/core';
import { LoanContext } from '../shell/contract-api.service';
import { LoanReceipt, LoanSubmitRequest } from './loan-api.service';
import { derive } from './loan-validators';
@Component({selector:'gr-loan-receipt',templateUrl:'./receipt.component.html',styles:[`
  .workspace { display:grid; grid-template-columns:minmax(0,1fr) 32%; gap:24px; }
  .panel { border:1px solid var(--divider); padding:24px; margin:20px 0; }
  h2 { font-family:'PT Serif',serif; } dl { display:grid; grid-template-columns:1fr 1fr; gap:16px; }
  dt { margin-top:12px; } dd { margin:0; font-weight:500; font-variant-numeric:tabular-nums; }
  .actions { display:flex; gap:16px; padding:16px 0; } .rail { align-self:start; }
`]})
/** Display pending creation or terminal blackout honestly; never claim disbursement success. */
export class ReceiptComponent {
  @Input() receipt!: LoanReceipt;
  @Input() context!: LoanContext;
  @Input() request!: LoanSubmitRequest;
  /** Derive the immutable receipt rail from the submitted term and authorized plan. */
  get repayment(): ReturnType<typeof derive> { return derive(this.context.planRules?.loanType,this.request.loanUse,String(this.request.years ?? '')); }
}
