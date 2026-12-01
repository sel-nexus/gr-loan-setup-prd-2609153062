/** Define canonical request input separately from the later submission transport. */
import { Injectable } from '@angular/core';
import { LoanContext, ContractApiService } from '../shell/contract-api.service';
import { Observable } from 'rxjs';
/** Carry all public request fields; conditional amounts are absent for maximum loans. */
export interface LoanSubmitRequest {
  clientRequestId: string; contractNumber: string; tradeDate: string; type: 0 | 2;
  loanAmount?: number; loanAmountConfirm?: number; interestRate: number; interestOverrideReason?: string;
  payrollDeduction: boolean; autoTransfer: boolean; loanUse: 'FIVE_YEAR' | 'TEN_YEAR_RESIDENTIAL' | 'OTHER';
  years?: number; confirmationHandling: string; otherDeduction: { apply: boolean; amount?: number };
  checkStatus: 'PRINT' | 'HOLD'; spousalApprovalReceived?: boolean; employerApprovalReceived?: boolean;
}
@Injectable({ providedIn: 'root' })
/** Reuse the existing read transport without a dummy submission endpoint. */
export class LoanApiService {
  /** Inject the established session-aware catalog client. */
  constructor(private readonly catalog: ContractApiService) {}
  /** Delegate context reads; the parent, not the form, owns when to call this. */
  context(number: string): Observable<LoanContext> { return this.catalog.loanContext(number); }
}
