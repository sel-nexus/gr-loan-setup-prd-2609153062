/** Share only server-authored calendar state; never derive time or blackout in the browser. */
import { Injectable } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { BehaviorSubject, Observable, throwError } from 'rxjs';
import { catchError, tap } from 'rxjs/operators';
import { environment } from '../../environments/environment';

/** Carry the exact authenticated calendar response. */
export interface BusinessDate {
  businessDate: string; now?: string; zone: string; blackoutActive: boolean;
  blackoutReleaseDate: string | null; correlationId?: string;
}
/** Describe loading and safe failure without displaying stale date data. */
export interface DateDisplay { value: BusinessDate | null; loading: boolean; error: string; }
@Injectable({ providedIn: 'root' })
/** Keep header state synchronized with authenticated date or the existing context response. */
export class BusinessDateService {
  private readonly state = new BehaviorSubject<DateDisplay>({value:null,loading:true,error:''});
  readonly state$ = this.state.asObservable();
  /** Inject the same-origin session-aware HTTP client. */
  constructor(private readonly http: HttpClient) {}
  /** Fetch the protected contract and replace stale state on failure. */
  refresh(): Observable<BusinessDate> {
    this.clear();
    return this.http.get<BusinessDate>(`${environment.apiBase}/business-date`, {
      headers:new HttpHeaders({'X-Correlation-Id':crypto.randomUUID()})
    }).pipe(tap(value => this.state.next({value,loading:false,error:''})),
      catchError(error => { this.fail(); return throwError(error); }));
  }
  /** Reuse Loan's one authoritative context call without another date request. */
  acceptContext(context: { businessDate: string; blackout: {active:boolean;releaseDate:string|null} }): void {
    this.state.next({value:{businessDate:context.businessDate,zone:'America/New_York',
      blackoutActive:context.blackout.active,blackoutReleaseDate:context.blackout.releaseDate},loading:false,error:''});
  }
  /** Remove old date and warning while awaiting new server state. */
  clear(): void { this.state.next({value:null,loading:true,error:''}); }
  /** Display an unavailable state rather than using the browser clock or stale data. */
  fail(): void { this.state.next({value:null,loading:false,error:'Business date unavailable. Please try again.'}); }
  /** Read only the safe date field from the existing public CSRF bootstrap. */
  loginDate(): Observable<{businessDate:string}> {
    return this.http.get<{businessDate:string}>(`${environment.apiBase}/auth/csrf`, {
      headers:new HttpHeaders({'X-Correlation-Id':crypto.randomUUID()})
    });
  }
}
