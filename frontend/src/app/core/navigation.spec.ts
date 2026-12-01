/** Exercise real session service, guards, rendered shell and global HTTP boundaries. */
import { Component } from '@angular/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClient, HTTP_INTERCEPTORS } from '@angular/common/http';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { AuthService, AuthUser } from './auth.service';
import { AuthGuard, SetupGuard } from './auth.guard';
import { ApiInterceptor } from './api.interceptor';
import { ApiFailure, MSG_02 } from './messages';
import { ShellComponent } from '../shell/shell.component';
import { LoginComponent } from '../shell/login.component';
import { ReactiveFormsModule } from '@angular/forms';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';

@Component({ template: '<router-outlet></router-outlet>' })
class Host {}
@Component({ template: '<h1>Test destination</h1>' })
class Destination {}

const analyst: AuthUser = { userId: 'ana.analyst', displayName: 'Ana Analyst', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] };
const support: AuthUser = { userId: 'sam.support', displayName: 'Sam Support', roles: ['PORTAL_VIEW', 'LOAN_SUPPORT'] };
const viewer: AuthUser = { userId: 'vic.viewer', displayName: 'Vic Viewer', roles: ['PORTAL_VIEW'] };

describe('Role-aware navigation', () => {
  let http: HttpTestingController;
  let auth: AuthService;
  let router: Router;
  let client: HttpClient;
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      declarations: [Host, Destination, ShellComponent, LoginComponent],
      imports: [HttpClientTestingModule, NoopAnimationsModule, MatButtonModule, MatIconModule,
        MatTooltipModule, ReactiveFormsModule, MatInputModule, MatFormFieldModule,
        RouterTestingModule.withRoutes([
          { path: 'login', component: LoginComponent },
          { path: '', component: ShellComponent, canActivate: [AuthGuard], canActivateChild: [AuthGuard], children: [
            { path: 'search', component: Destination },
            { path: 'contracts/:contractNumber', component: Destination },
            { path: 'contracts/:contractNumber/loan', component: Destination, canActivate: [SetupGuard] }
          ] }
        ])],
      providers: [{ provide: HTTP_INTERCEPTORS, useClass: ApiInterceptor, multi: true }]
    }).compileComponents();
    http = TestBed.inject(HttpTestingController); auth = TestBed.inject(AuthService);
    router = TestBed.inject(Router); client = TestBed.inject(HttpClient);
  });
  afterEach(() => {
    for (const request of http.match(r => r.url === '/api/business-date' || r.url === '/api/auth/csrf')) {
      expect(request.request.method).toBe('GET');
      if (!request.cancelled) request.flush(request.request.url.endsWith('/csrf')
        ? {token:'bootstrap',businessDate:'2026-11-25'}
        : {businessDate:'2026-11-25',now:'2026-11-25T15:00:00-05:00',zone:'America/New_York',blackoutActive:false,blackoutReleaseDate:null});
    }
    http.verify();
  });
  function identity(user: AuthUser): void {
    auth.me().subscribe(); http.expectOne('/api/auth/me').flush(user);
  }
  function shell(): any {
    const fixture = TestBed.createComponent(Host); fixture.detectChanges(); return fixture;
  }
  function find(root: HTMLElement, text: string): HTMLElement | undefined {
    return Array.from(root.querySelectorAll<HTMLElement>('nav a, nav button')).find(el => el.textContent?.trim().endsWith(text));
  }
  it('restores anonymous protected navigation then redirects to login on 401', fakeAsync(() => {
    const fixture = shell(); void router.navigateByUrl('/search'); tick();
    http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' }); tick(); fixture.detectChanges();
    http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' }); tick(); fixture.detectChanges();
    expect(router.url).toBe('/login'); expect(fixture.nativeElement.querySelector('nav')).toBeNull();
    fixture.destroy();
  }));
  for (const user of [support, viewer]) {
    it(`hides Loan and redirects direct denied URL for ${user.userId} with the exact message`, fakeAsync(() => {
      identity(user); const fixture = shell();
      void router.navigateByUrl('/contracts/GR1000001/loan'); tick(); fixture.detectChanges();
      expect(router.url).toBe('/search?message=MSG-02');
      expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain(MSG_02);
      expect(find(fixture.nativeElement, 'Loan')).toBeUndefined();
      expect((find(fixture.nativeElement, 'Disbursements') as HTMLButtonElement).disabled).toBeTrue();
      fixture.destroy();
    }));
  }
  for (const user of [analyst, { ...analyst, userId: 'tom.lead', displayName: 'Tom Lead' }]) {
    it(`enables only contextual destinations and tracks active Loan for ${user.userId}`, fakeAsync(() => {
      identity(user); const fixture = shell(); void router.navigateByUrl('/search'); tick(); fixture.detectChanges();
      expect((find(fixture.nativeElement, 'Loan') as HTMLButtonElement).disabled).toBeTrue();
      expect((find(fixture.nativeElement, 'Inquiry') as HTMLButtonElement).disabled).toBeTrue();
      const disabled = fixture.nativeElement.querySelector('[aria-label="Loan requires a selected contract"]');
      disabled.dispatchEvent(new Event('mouseenter')); tick(1000); fixture.detectChanges();
      expect(document.body.textContent).toContain('Select a contract to enable Loan.');
      disabled.dispatchEvent(new Event('mouseleave')); tick(1000);
      void router.navigateByUrl('/contracts/GR1000001'); tick(); fixture.detectChanges();
      expect(find(fixture.nativeElement, 'Loan')?.getAttribute('href')).toBe('/contracts/GR1000001/loan');
      find(fixture.nativeElement, 'Loan')?.click(); tick(); fixture.detectChanges();
      expect(router.url).toBe('/contracts/GR1000001/loan');
      expect(find(fixture.nativeElement, 'Loan')?.getAttribute('aria-current')).toBe('page');
      expect(getComputedStyle(fixture.nativeElement.querySelector('header')).height).toBe('64px');
      expect(getComputedStyle(fixture.nativeElement.querySelector('nav')).width).toBe('300px');
      find(fixture.nativeElement, 'Contract Search')?.click(); tick(); fixture.detectChanges();
      expect((find(fixture.nativeElement, 'Loan') as HTMLButtonElement).disabled).toBeTrue();
      fixture.destroy();
    }));
  }
  it('keeps Disbursements disabled with the exact rendered tooltip', fakeAsync(() => {
    identity(analyst); const fixture = shell(); void router.navigateByUrl('/search'); tick(); fixture.detectChanges();
    const target = fixture.nativeElement.querySelector('[aria-label="Disbursements unavailable"]');
    target.dispatchEvent(new Event('mouseenter')); tick(1000); fixture.detectChanges();
    expect(document.body.textContent).toContain('Existing transaction – not part of this build');
    expect((find(fixture.nativeElement, 'Disbursements') as HTMLButtonElement).disabled).toBeTrue();
    fixture.destroy(); tick(1000);
  }));
  it('preserves identity on failed logout then clears context and routes to login on success', fakeAsync(() => {
    identity(analyst); const fixture = shell(); void router.navigateByUrl('/contracts/GR1000001'); tick(); fixture.detectChanges();
    const button: HTMLButtonElement = fixture.nativeElement.querySelector('header button'); button.click(); fixture.detectChanges();
    expect(button.disabled).toBeTrue();
    http.expectOne('/api/auth/csrf').flush({});
    http.expectOne('/api/auth/logout').flush({}, { status: 500, statusText: 'Failure' }); tick(); fixture.detectChanges();
    expect(auth.currentUser).toEqual(analyst); expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Unable to connect');
    button.click(); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/logout').flush({}); tick(); fixture.detectChanges();
    http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' }); tick();
    expect(auth.currentUser).toBeNull(); expect(router.url).toBe('/login'); fixture.destroy();
  }));
  it('redirects authenticated login to a real nested search route', fakeAsync(() => {
    const fixture = shell(); void router.navigateByUrl('/login'); tick(); fixture.detectChanges();
    http.expectOne('/api/auth/me').flush(analyst); tick(); fixture.detectChanges();
    expect(router.url).toBe('/search'); expect(fixture.nativeElement.querySelector('nav')).not.toBeNull(); fixture.destroy();
  }));
  it('maps safe messages and correlation while preserving supplied headers and session on 403', () => {
    identity(analyst); let failure: ApiFailure | undefined;
    client.post('/api/loans', {}, { headers: { 'X-Correlation-Id': 'supplied', 'X-XSRF-TOKEN': 'token' } }).subscribe({ error: error => failure = error });
    const request = http.expectOne('/api/loans'); expect(request.request.headers.get('X-Correlation-Id')).toBe('supplied');
    expect(request.request.headers.get('X-XSRF-TOKEN')).toBe('token');
    request.flush({ messages: [{ code: 'MSG-02', field: null, text: 'untrusted replacement' }], secret: 'not retained' },
      { status: 403, statusText: 'Forbidden', headers: { 'X-Correlation-Id': 'response-id' } });
    expect(failure).toEqual({ status: 403, correlationId: 'response-id', messages: [{ code: 'MSG-02', field: null, text: MSG_02 }] });
    expect(auth.currentUser).toEqual(analyst);
  });
  it('generates correlation, maps network errors and does not clear session', () => {
    identity(analyst); let failure: ApiFailure | undefined;
    client.get('/api/activity').subscribe({ error: error => failure = error });
    const request = http.expectOne('/api/activity'); expect(request.request.headers.get('X-Correlation-Id')).toMatch(/^[a-f0-9-]{36}$/);
    request.error(new ProgressEvent('error'));
    expect(failure?.status).toBe(0); expect(failure?.messages[0].text).toBe('Unable to complete the request. Please try again.');
    expect(auth.currentUser).toEqual(analyst);
  });
  it('expires identity and redirects on a current protected 401', fakeAsync(() => {
    identity(analyst); spyOn(router, 'navigate').and.returnValue(Promise.resolve(true));
    client.get('/api/activity').subscribe({ error: () => {} });
    http.expectOne('/api/activity').flush({}, { status: 401, statusText: 'Unauthorized' }); tick();
    expect(auth.currentUser).toBeNull(); expect(router.navigate).toHaveBeenCalledWith(['/login']);
  }));
  it('does not leak a previous identity failure into a newly restored identity', () => {
    identity(analyst); spyOn(router, 'navigate').and.returnValue(Promise.resolve(true));
    client.get('/api/activity').subscribe({ error: () => {} }); const pending = http.expectOne('/api/activity');
    identity(viewer); pending.flush({}, { status: 401, statusText: 'Unauthorized' });
    expect(auth.currentUser).toEqual(viewer); expect(router.navigate).not.toHaveBeenCalled();
  });
  it('excludes auth endpoints and external URLs from global correlation and identity changes', () => {
    identity(analyst); spyOn(router, 'navigate').and.returnValue(Promise.resolve(true));
    for (const url of ['/api/auth/login', '/api/auth/logout', '/api/auth/me', '/api/auth/csrf', 'https://example.invalid/api/activity']) {
      client.get(url).subscribe({ error: error => expect(error.status).toBe(401) });
      const request = http.expectOne(url); expect(request.request.headers.has('X-Correlation-Id')).toBeFalse();
      request.flush({}, { status: 401, statusText: 'Unauthorized' });
    }
    expect(auth.currentUser).toEqual(analyst); expect(router.navigate).not.toHaveBeenCalled();
  });
});
