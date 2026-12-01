/** Present setup evidence using authorized local context rather than adding party data to status APIs. */
import { Component, Input, OnChanges, OnDestroy } from '@angular/core';
import { LoanContext } from '../shell/contract-api.service';
import { LoanReceipt, LoanSubmitRequest, LoanApiService } from './loan-api.service';
import { Subscription, timer } from 'rxjs';
import { exhaustMap, takeUntil } from 'rxjs/operators';
import { derive } from './loan-validators';
@Component({selector:'gr-loan-receipt',templateUrl:'./receipt.component.html',styles:[`
  .workspace { display:grid; grid-template-columns:minmax(0,1fr) 32%; gap:24px; }
  .panel { border:1px solid var(--divider); padding:24px; margin:20px 0; }
  h2 { font-family:'PT Serif',serif; } dl { display:grid; grid-template-columns:1fr 1fr; gap:16px; }
  dt { margin-top:12px; } dd { margin:0; font-weight:500; font-variant-numeric:tabular-nums; }
  .actions { display:flex; gap:16px; padding:16px 0; } .rail { align-self:start; }
`]})
/** Display pending creation or terminal blackout honestly; show only authoritative disbursement success. */
export class ReceiptComponent implements OnChanges, OnDestroy {
  private polling?: Subscription;
  private refreshRequest?: Subscription;
  expired = false;
  refreshError = false;
  refreshing = false;
  /** Inject the established status transport. */
  constructor(private readonly api: LoanApiService) {}
  /** Restart only when the parent supplies a new receipt; terminal receipts need no polling. */
  ngOnChanges(): void {
    this.polling?.unsubscribe(); this.refreshRequest?.unsubscribe(); this.expired=false;this.refreshing=false;this.refreshError=false;
    if(this.receipt?.status!=='LOAN_CREATED') return;
    this.polling=timer(1000,1000).pipe(exhaustMap(()=>this.api.status(this.receipt.loanRef)),takeUntil(timer(15000))).subscribe({
      next: status=>{ this.receipt={...status,correlationId:this.receipt.correlationId}; if(status.status!=='LOAN_CREATED') this.polling?.unsubscribe(); },
      error: ()=>{this.expired=true;this.refreshError=true;},
      complete: ()=>{this.expired=this.receipt.status==='LOAN_CREATED';}
    });
  }
  /** Read later authoritative state without restarting the bounded automatic polling window. */
  refresh(): void {
    if(this.refreshing) return; this.refreshing=true;this.refreshError=false;
    this.refreshRequest=this.api.status(this.receipt.loanRef).subscribe({
      next: status=>{this.receipt={...status,correlationId:this.receipt.correlationId};this.refreshing=false;},
      error: ()=>{this.refreshError=true;this.refreshing=false;}
    });
  }
  /** Cancel timers and in-flight requests when navigation removes the receipt. */
  ngOnDestroy(): void {this.polling?.unsubscribe();this.refreshRequest?.unsubscribe();}
  @Input() receipt!: LoanReceipt;
  @Input() context!: LoanContext;
  @Input() request!: LoanSubmitRequest;
  /** Derive the immutable receipt rail from the submitted term and authorized plan. */
  get repayment(): ReturnType<typeof derive> { return derive(this.context.planRules?.loanType,this.request.loanUse,String(this.request.years ?? '')); }
}
