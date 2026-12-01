/** Exercise the real auth HTTP service and rendered Material login interactions. */
import { TestBed, ComponentFixture, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { ReactiveFormsModule } from '@angular/forms';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { RouterTestingModule } from '@angular/router/testing';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { AuthService, AuthUser, AuthFailure } from './auth.service';
import { LoginComponent } from '../shell/login.component';

const ana: AuthUser = { userId: 'ana.analyst', displayName: 'Ana Analyst', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] };
describe('AuthService HTTP session contract', () => {
  let auth: AuthService; let http: HttpTestingController; let identity: AuthUser | null;
  beforeEach(() => { TestBed.configureTestingModule({ imports: [HttpClientTestingModule] }); auth = TestBed.inject(AuthService); http = TestBed.inject(HttpTestingController); auth.user$.subscribe(user => identity = user); });
  afterEach(() => http.verify());
  it('bootstraps CSRF and sets flat identity only after successful login', () => {
    let result: AuthUser | undefined;
    auth.login('ana.analyst', 'demo').subscribe(user => result = user);
    const csrf = http.expectOne('/api/auth/csrf'); expect(csrf.request.headers.get('X-Correlation-Id')).toMatch(/^[a-f0-9-]{36}$/); csrf.flush({ token: 'token' });
    const login = http.expectOne('/api/auth/login'); expect(login.request.method).toBe('POST'); expect(login.request.body).toEqual({ userId: 'ana.analyst', password: 'demo' }); login.flush(ana);
    http.expectOne('/api/auth/csrf').flush({ token: 'rotated' });
    expect(result).toEqual(ana); expect(identity).toEqual(ana);
  });
  it('maps generic invalid credentials without retaining identity', () => {
    let failure: AuthFailure | undefined;
    auth.login('unknown', 'wrong').subscribe({ error: error => failure = error });
    http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/login').flush({ password: 'must not render', correlationId: 'c' }, { status: 401, statusText: 'Unauthorized' });
    expect(failure).toEqual({ text: 'Invalid user ID or password.', status: 401, correlationId: 'c' }); expect(identity).toBeNull();
  });
  it('blocks login if bootstrap fails and maps network errors safely', () => {
    let failure: AuthFailure | undefined; auth.login('ana.analyst', 'demo').subscribe({ error: error => failure = error });
    http.expectOne('/api/auth/csrf').error(new ProgressEvent('error'));
    http.expectNone('/api/auth/login'); expect(failure?.text).toBe('Unable to connect. Please try again.');
  });
  it('restores me then clears stale identity after an unauthorized session', () => {
    auth.me().subscribe(); http.expectOne('/api/auth/me').flush(ana); expect(identity).toEqual(ana);
    auth.me().subscribe({ error: () => {} }); http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' }); expect(identity).toBeNull();
  });
  it('clears identity only when logout succeeds', () => {
    auth.me().subscribe(); http.expectOne('/api/auth/me').flush(ana);
    auth.logout().subscribe({ error: () => {} }); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/logout').flush({}, { status: 500, statusText: 'Error' }); expect(identity).toEqual(ana);
    auth.logout().subscribe(); http.expectOne('/api/auth/csrf').flush({}); const logout = http.expectOne('/api/auth/logout'); expect(logout.request.method).toBe('POST'); logout.flush({}); expect(identity).toBeNull();
  });
  it('maps expired CSRF to a retry message and retains response correlation', () => {
    let failure: AuthFailure | undefined; auth.logout().subscribe({ error: error => failure = error }); http.expectOne('/api/auth/csrf').flush({});
    http.expectOne('/api/auth/logout').flush({}, { status: 403, statusText: 'Forbidden', headers: { 'X-Correlation-Id': 'header-id' } });
    expect(failure?.text).toBe('Your session security token expired. Please try again.'); expect(failure?.correlationId).toBe('header-id');
  });
});

describe('LoginComponent rendered access', () => {
  let fixture: ComponentFixture<LoginComponent>; let http: HttpTestingController;
  beforeEach(() => { TestBed.configureTestingModule({ declarations: [LoginComponent], imports: [HttpClientTestingModule, ReactiveFormsModule, NoopAnimationsModule, RouterTestingModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule] }); fixture = TestBed.createComponent(LoginComponent); http = TestBed.inject(HttpTestingController); fixture.detectChanges(); http.expectOne('/api/auth/csrf').flush({token:'bootstrap',businessDate:'2026-11-25'}); fixture.detectChanges(); });
  afterEach(() => { fixture.destroy(); http.verify(); });
  /** Complete the normal anonymous session probe before interacting with inputs. */
  function anonymous(): void { http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' }); fixture.detectChanges(); }
  /** Type through real input events instead of patching the reactive form. */
  function type(selector: string, value: string): void { const input: HTMLInputElement = fixture.nativeElement.querySelector(selector); input.value = value; input.dispatchEvent(new Event('input')); fixture.detectChanges(); }
  /** Submit the actual form event. */
  function submit(): void { fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit')); fixture.detectChanges(); }
  it('renders split brand, masked password, four native keyboard-operable rows and no signup', () => {
    anonymous(); const root: HTMLElement = fixture.nativeElement;
    expect(root.querySelector('.brand-pane')?.textContent).toContain('GR Service'); expect(root.querySelectorAll('button.demo-row').length).toBe(4);
    expect(root.querySelector('#password')?.getAttribute('type')).toBe('password'); expect(root.textContent).not.toContain('Sign up');
  });
  it('each selection fills credentials without performing a login mutation', () => {
    anonymous(); const rows = fixture.nativeElement.querySelectorAll('button.demo-row');
    rows.forEach((row: HTMLButtonElement, index: number) => { row.click(); fixture.detectChanges(); expect(fixture.nativeElement.querySelector('#user-id').value).toBe(fixture.componentInstance.accounts[index].userId); expect(fixture.nativeElement.querySelector('#password').value).toBe('demo'); });
    http.expectNone('/api/auth/login');
  });
  it('allows typing and explicit submit, then renders server identity and signs out', () => {
    anonymous(); type('#user-id', 'ana.analyst'); type('#password', 'demo'); submit();
    expect(fixture.nativeElement.querySelector('button[type=submit]').disabled).toBeTrue(); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/login').flush(ana); http.expectOne('/api/auth/csrf').flush({}); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Welcome, Ana Analyst'); expect(fixture.nativeElement.querySelector('#password')).toBeNull();
    fixture.nativeElement.querySelector('button').click(); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/logout').flush({}); fixture.detectChanges(); expect(fixture.nativeElement.querySelector('#user-id').value).toBe('');
  });
  it('announces invalid credentials and retains typed inputs for retry', () => {
    anonymous(); type('#user-id', 'unknown'); type('#password', 'wrong'); submit(); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/login').flush({}, { status: 401, statusText: 'Unauthorized' }); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('Invalid user ID or password.'); expect(fixture.nativeElement.querySelector('#user-id').value).toBe('unknown'); expect(fixture.nativeElement.querySelector('button[type=submit]').disabled).toBeFalse();
  });
  it('blocks blank submission locally and marks field errors', fakeAsync(() => {
    anonymous(); submit(); tick(); fixture.detectChanges(); http.expectNone('/api/auth/csrf'); expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('Enter User ID and Password.'); expect(fixture.nativeElement.querySelectorAll('mat-error').length).toBe(2);
  }));
  it('does not double-submit or change selected identity while busy', () => {
    anonymous(); fixture.nativeElement.querySelector('.demo-row').click(); submit(); fixture.componentInstance.signIn(); fixture.componentInstance.select(fixture.componentInstance.accounts[3]);
    expect(fixture.componentInstance.form.controls.userId.value).toBe('ana.analyst'); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/login').flush(ana); http.expectOne('/api/auth/csrf').flush({});
  });
  it('restores authenticated sessions without exposing credentials', () => {
    http.expectOne('/api/auth/me').flush(ana); fixture.detectChanges(); expect(fixture.nativeElement.textContent).toContain('Ana Analyst'); expect(fixture.nativeElement.querySelector('form')).toBeNull();
  });
  it('announces startup and sign-out failures without pretending success', () => {
    http.expectOne('/api/auth/me').flush({}, { status: 503, statusText: 'Unavailable' }); fixture.detectChanges(); expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('Unable to connect');
    fixture.componentInstance.user = ana; fixture.detectChanges(); fixture.nativeElement.querySelector('button').click(); http.expectOne('/api/auth/csrf').flush({}); http.expectOne('/api/auth/logout').flush({}, { status: 503, statusText: 'Unavailable' }); fixture.detectChanges(); expect(fixture.nativeElement.textContent).toContain('Ana Analyst'); expect(fixture.componentInstance.busy).toBeFalse();
  });
});
