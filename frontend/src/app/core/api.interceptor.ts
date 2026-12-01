/** Correlate same-origin API calls and normalize failures without intercepting auth flows. */
import { Injectable, Injector } from '@angular/core';
import { HttpErrorResponse, HttpEvent, HttpHandler, HttpInterceptor, HttpRequest } from '@angular/common/http';
import { Router } from '@angular/router';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { AuthService } from './auth.service';
import { ApiFailure, ApiMessage, MSG_02 } from './messages';
import { environment } from '../../environments/environment';

@Injectable()
/** Keep auth endpoints and third-party requests outside global session error handling. */
export class ApiInterceptor implements HttpInterceptor {
  /** Resolve identity lazily to avoid the HTTP client's dependency cycle. */
  constructor(private readonly injector: Injector, private readonly router: Router) {}
  /** Preserve CSRF headers, generate correlation, and rethrow a controlled public failure. */
  intercept(request: HttpRequest<unknown>, next: HttpHandler): Observable<HttpEvent<unknown>> {
    const path = request.url.split('?')[0];
    if (!(path === environment.apiBase || path.startsWith(environment.apiBase + '/'))
        || path.startsWith(environment.apiBase + '/auth/')) { return next.handle(request); }
    const auth = this.injector.get(AuthService);
    const identity = auth.currentUser;
    const correlated = request.headers.has('X-Correlation-Id') ? request : request.clone({
      setHeaders: { 'X-Correlation-Id': crypto.randomUUID() }
    });
    return next.handle(correlated).pipe(catchError((error: HttpErrorResponse) => {
      if (error.status === 401 && auth.expire(identity)) {
        void this.router.navigate(['/login']);
      }
      const messages: ApiMessage[] = Array.isArray(error.error?.messages)
        ? error.error.messages.filter((message: ApiMessage) => typeof message?.code === 'string'
            && typeof message?.text === 'string').map((message: ApiMessage) => ({
              code: message.code, field: typeof message.field === 'string' ? message.field : null,
              text: message.code === 'MSG-02' ? MSG_02 : message.text
            })) : [];
      const failure: ApiFailure = { status: error.status,
        correlationId: error.headers?.get('X-Correlation-Id') || error.error?.correlationId,
        messages: messages.length ? messages : [{ code: 'REQUEST_FAILED', text: 'Unable to complete the request. Please try again.' }] };
      return throwError(failure);
    }));
  }
}
