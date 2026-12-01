/** Define canonical loan transport with session-aware HTTP and safe receipt evidence. */
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environments/environment';
import { ApiMessage } from '../core/messages';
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
/** Carry safe immutable setup/status evidence, with party display kept in local context. */
export interface LoanReceipt {
  loanRef: string; loanId: string | null; status: 'SUBMITTED' | 'LOAN_CREATED' | 'HELD_BLACKOUT' | 'REJECTED' | 'DISB_TRIGGERED' | 'DISB_FAILED';
  tradeDate: string; amount: number; type: 0 | 2; releaseDate: string | null; correlationId: string; messages: ApiMessage[];
}
@Injectable({ providedIn: 'root' })
/** Reuse the existing read transport without a dummy submission endpoint. */
export class LoanApiService {
  /** Inject the established session-aware catalog client. */
  constructor(private readonly catalog: ContractApiService, private readonly http: HttpClient) {}
  /** Delegate context reads; the parent, not the form, owns when to call this. */
  context(number: string): Observable<LoanContext> { return this.catalog.loanContext(number); }
  /** Submit once using the caller's stable per-form UUID; global interceptor maps failures. */
  submit(request: LoanSubmitRequest): Observable<LoanReceipt> { return this.http.post<LoanReceipt>(environment.apiBase + '/loans',request); }
  /** Read safe current state for the next slice's polling orchestration. */
  status(ref: string): Observable<LoanReceipt> { return this.http.get<LoanReceipt>(environment.apiBase + '/loans/' + encodeURIComponent(ref)); }
}
