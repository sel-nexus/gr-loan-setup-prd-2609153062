/** Fetch safe catalog summaries from the same-origin session API. */
import { Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { environment } from '../../environments/environment';
/** Describe public book rows without raw identifier or address fields. */
export interface ContractSummary {
  contractNumber: string; ownerName: string; annuitantName: string; product: string;
  planId: string | null; planName: string | null; tpaName: string | null; status: string;
  vestedBalance: number; ownerSsnMasked: string;
}
/** Carry the filtered book and backend correlation identity. */
export interface ContractBook { contracts: ContractSummary[]; correlationId: string; }
/** Carry an exact safe contract summary. */
export interface ExactContract { contract: ContractSummary; correlationId: string; }
/** Carry server-computed operational rows with New York display time. */
export interface ActivityRow { loanRef: string; loanId: string | null; contractNumber: string; ownerName: string;
  time: string; businessDate: string; type: number; amount: number; status: string; reason: string | null; }
/** Carry authoritative quote fields without client calculation. */
export interface Quote { vestedBalance: number; maximumAvailable: number; minimumLoanAmount: number;
  outstandingLoanCount: number; outstandingLoanBalance: number; highestBalanceLast12Months: number; }
/** Carry complete safe inquiry parties and historical rows. */
export interface Inquiry extends ExactContract {
  owner: { name: string; ownerSsnMasked: string; address: { address1: string; address2: string; city: string; state: string; zip: string; validAddress: boolean } };
  annuitantName: string; servicingAgent: { agentId: string; name: string }; quote: Quote | null;
  eligibility: { eligible: boolean; reason: string | null }; history: ActivityRow[]; seedInstant: string;
  outstandingLoans: { loanId: string; issuedDate: string; originalAmount: number; balance: number; status: string }[];
}
/** Carry exact metric names and server blackout dates. */
export interface Activity { businessDate: string; zone: string; seedInstant: string; correlationId: string;
  blackout: { active: boolean; releaseDate: string | null; tradeDate: string };
  metrics: { submittedOnBusinessDate: number; straightThroughPercent: number; openDisbursementFailures: number; heldForBlackout: number; staleCreated: number };
  recent: ActivityRow[]; needsLook: ActivityRow[]; triggeredCount: number; completedCount: number;
}
/** Carry the single authoritative snapshot used when opening Loan. */
export interface LoanContext {
  contract: { contractNumber: string; product: string; ownerName: string; annuitantName: string;
    tpaName: string | null; ownerSsnMasked: string };
  eligibility: { eligible: boolean; reason: string | null }; quote: Quote | null;
  planRules: { loanType: string; defaultInterestRate: number; erisaIndicator: string;
    employerApprovalRequired: boolean } | null;
  owner: { name: string; address1: string; address2: string; city: string; state: string; zip: string; validAddress: boolean };
  blackout: { active: boolean; releaseDate: string | null; tradeDate: string };
  businessDate: string; correlationId: string;
}
/** Normalize failures for controlled UI rendering. */
export interface CatalogFailure { status: number; correlationId?: string; }
@Injectable({ providedIn: 'root' })
/** Keep the UI independent of packaged fixture internals. */
export class ContractApiService {
  /** Inject Angular's session-aware native HTTP client. */
  constructor(private readonly http: HttpClient) {}
  /** Filter on the backend while preserving its deterministic ordering. */
  search(q = ''): Observable<ContractBook> {
    return this.http.get<ContractBook>(`${environment.apiBase}/contracts`, { params: new HttpParams().set('q', q) })
      .pipe(catchError(error => this.failure(error)));
  }
  /** Resolve an explicit contract-number search against the real backend. */
  exact(number: string): Observable<ExactContract> {
    return this.http.get<ExactContract>(`${environment.apiBase}/contracts/${encodeURIComponent(number)}`)
      .pipe(catchError(error => this.failure(error)));
  }
  /** Fetch inquiry from the same endpoint used for exact resolution. */
  inquiry(number: string): Observable<Inquiry> {
    return this.http.get<Inquiry>(`${environment.apiBase}/contracts/${encodeURIComponent(number)}`).pipe(catchError(error => this.failure(error)));
  }
  /** Fetch operational metrics without fabricating date or history in the browser. */
  activity(): Observable<Activity> {
    return this.http.get<Activity>(`${environment.apiBase}/activity`).pipe(catchError(error => this.failure(error)));
  }
  /** Fetch Loan once without a second quote, plan or date request. */
  loanContext(number: string): Observable<LoanContext> {
    return this.http.get<LoanContext>(`${environment.apiBase}/contracts/${encodeURIComponent(number)}/loan-context`)
      .pipe(catchError(error => this.failure(error)));
  }
  /** Discard arbitrary server text and retain only safe troubleshooting identity. */
  private failure(error: HttpErrorResponse | CatalogFailure): Observable<never> {
    return throwError({ status: error.status || 0, correlationId: error instanceof HttpErrorResponse
      ? error.headers.get('X-Correlation-Id') || error.error?.correlationId : error.correlationId } as CatalogFailure);
  }
}
