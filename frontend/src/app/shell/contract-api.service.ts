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
  /** Discard arbitrary server text and retain only safe troubleshooting identity. */
  private failure(error: HttpErrorResponse | CatalogFailure): Observable<never> {
    return throwError({ status: error.status || 0, correlationId: error instanceof HttpErrorResponse
      ? error.headers.get('X-Correlation-Id') || error.error?.correlationId : error.correlationId } as CatalogFailure);
  }
}
