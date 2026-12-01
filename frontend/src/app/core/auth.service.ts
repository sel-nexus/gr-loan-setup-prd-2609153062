/** Manage session identity using real same-origin HTTP and Angular's cookie CSRF support. */
import { Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { BehaviorSubject, Observable, throwError } from 'rxjs';
import { catchError, switchMap, tap } from 'rxjs/operators';
import { environment } from '../../environments/environment';

/** Describe only public identity fields; never retain passwords or session cookies. */
export interface AuthUser { userId: string; displayName: string; roles: string[]; correlationId?: string; }
/** Carry a controlled display message and correlation for auth failures. */
export interface AuthFailure { text: string; correlationId?: string; status: number; }

@Injectable({ providedIn: 'root' })
/** Keep the browser identity synchronized with successful server session operations. */
export class AuthService {
  private readonly identity = new BehaviorSubject<AuthUser | null>(null);
  readonly user$ = this.identity.asObservable();
  /** Inject the native session-aware HTTP client. */
  constructor(private readonly http: HttpClient) {}

  /** Bootstrap a readable CSRF cookie without creating an authenticated session. */
  csrf(): Observable<unknown> {
    return this.http.get(`${environment.apiBase}/auth/csrf`, { headers: this.headers() })
      .pipe(catchError(error => this.failure(error)));
  }
  /** Fetch the saved session identity, clearing stale browser identity on failure. */
  me(): Observable<AuthUser> {
    return this.http.get<AuthUser>(`${environment.apiBase}/auth/me`, { headers: this.headers() }).pipe(
      tap(user => this.identity.next(user)),
      catchError(error => { this.identity.next(null); return this.failure(error); }));
  }
  /** Obtain CSRF first, authenticate explicitly, then refresh the rotated token. */
  login(userId: string, password: string): Observable<AuthUser> {
    return this.csrf().pipe(switchMap(() => this.http.post<AuthUser>(`${environment.apiBase}/auth/login`,
      { userId, password }, { headers: this.headers() })),
      tap(user => this.identity.next(user)),
      switchMap(user => this.csrf().pipe(switchMap(() => [user]))),
      catchError(error => this.failure(error)));
  }
  /** End the server session before clearing identity; preserve it if sign-out fails. */
  logout(): Observable<unknown> {
    return this.csrf().pipe(switchMap(() => this.http.post(`${environment.apiBase}/auth/logout`, {},
      { headers: this.headers() })), tap(() => this.identity.next(null)),
      catchError(error => this.failure(error)));
  }
  /** Read the current identity for entitlement checks without storing credentials. */
  get currentUser(): AuthUser | null { return this.identity.value; }
  /** Clear expired identity only if the failing request belongs to the same session identity. */
  expire(expected: AuthUser | null): boolean {
    if (this.identity.value !== expected) { return false; }
    this.identity.next(null); return true;
  }
  /** Add a nonsecret request identifier without replacing Angular's XSRF interceptor. */
  private headers(): HttpHeaders { return new HttpHeaders({ 'X-Correlation-Id': crypto.randomUUID() }); }
  /** Normalize network and API errors without rendering arbitrary server or HTML content. */
  private failure(error: HttpErrorResponse | AuthFailure): Observable<never> {
    const status = error.status || 0;
    const correlationId = error instanceof HttpErrorResponse
      ? error.headers.get('X-Correlation-Id') || error.error?.correlationId : error.correlationId;
    return throwError({ status, correlationId, text: status === 401 ? 'Invalid user ID or password.'
      : status === 403 ? 'Your session security token expired. Please try again.'
      : 'Unable to connect. Please try again.' } as AuthFailure);
  }
}
