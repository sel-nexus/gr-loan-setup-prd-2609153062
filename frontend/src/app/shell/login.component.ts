/** Provide a deliberate selectable-demo sign-in entry without creating other feature pages. */
import { Component, OnDestroy, OnInit } from '@angular/core';
import { FormControl, FormGroup, Validators } from '@angular/forms';
import { Router, Routes } from '@angular/router';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { BusinessDateService } from '../core/business-date.service';
import { AuthFailure, AuthService, AuthUser } from '../core/auth.service';

@Component({ selector: 'gr-login', templateUrl: './login.component.html', styles: [] })
/** Render credential entry and the authenticated identity until the search slice is available. */
export class LoginComponent implements OnInit, OnDestroy {
  readonly accounts = [
    { userId: 'ana.analyst', displayName: 'Ana Analyst', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
    { userId: 'tom.lead', displayName: 'Tom Lead', roles: ['PORTAL_VIEW', 'LOAN_SETUP'] },
    { userId: 'sam.support', displayName: 'Sam Support', roles: ['PORTAL_VIEW', 'LOAN_SUPPORT'] },
    { userId: 'vic.viewer', displayName: 'Vic Viewer', roles: ['PORTAL_VIEW'] }
  ];
  readonly form = new FormGroup({ userId: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(80)] }), password: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(128)] }) });
  user: AuthUser | null = null;
  busy = false;
  checking = true;
  error = '';
  businessDate: string | null = null;
  dateLoading = true;
  dateError = '';
  private readonly destroyed = new Subject<void>();
  /** Use injected session and router state rather than browser persistence. */
  constructor(private readonly auth: AuthService, private readonly router: Router, private readonly dates: BusinessDateService) {}
  /** Restore an existing session, treating anonymous access as the expected initial state. */
  ngOnInit(): void {
    this.loadDate();
    this.auth.me().pipe(takeUntil(this.destroyed)).subscribe({ next: user => { this.user = user; this.checking = false; this.openSearchIfAvailable(); }, error: (failure: AuthFailure) => { this.checking = false; if (failure.status !== 401) { this.error = failure.text; } } });
  }
  /** Obtain the login date from the safe CSRF bootstrap, never a public calendar endpoint. */
  loadDate(): void {
    this.businessDate = null; this.dateLoading = true; this.dateError = '';
    this.dates.loginDate().pipe(takeUntil(this.destroyed)).subscribe({
      next: response => { this.dateLoading = false; this.businessDate = response.businessDate || null;
        if (!this.businessDate) { this.dateError = 'Business date unavailable. Please try again.'; } },
      error: () => { this.dateLoading = false; this.dateError = 'Business date unavailable. Please try again.'; }
    });
  }
  /** Fill demonstration credentials without submitting the form. */
  select(account: AuthUser): void { if (this.busy) { return; } this.form.setValue({ userId: account.userId, password: 'demo' }); this.error = ''; }
  /** Validate and submit once, announcing generic failures while keeping typed input. */
  signIn(): void {
    if (this.busy || this.checking) { return; }
    if (this.form.invalid) { this.form.markAllAsTouched(); this.error = 'Enter User ID and Password.'; return; }
    this.busy = true; this.error = '';
    const { userId, password } = this.form.getRawValue();
    this.auth.login(userId, password).pipe(takeUntil(this.destroyed)).subscribe({ next: user => { this.user = user; this.busy = false; this.form.controls.password.reset(); this.openSearchIfAvailable(); }, error: (failure: AuthFailure) => { this.busy = false; this.error = failure.text; } });
  }
  /** Return to credential entry only after the backend invalidates the session. */
  signOut(): void {
    if (this.busy) { return; } this.busy = true; this.error = '';
    this.auth.logout().pipe(takeUntil(this.destroyed)).subscribe({ next: () => { this.user = null; this.busy = false; this.form.reset(); }, error: (failure: AuthFailure) => { this.busy = false; this.error = failure.text; } });
  }
  /** Navigate to the real search route when a later slice registers it; never invent a placeholder. */
  private openSearchIfAvailable(): void {
    if (this.hasSearch(this.router.config)) {
      void this.router.navigate(['/search']).catch(() => { this.error = 'Unable to open Contract Search. Please try again.'; });
    }
  }
  /** Recognize real search children when the shell owns future feature routes. */
  private hasSearch(routes: Routes): boolean {
    return routes.some(route => route.path === 'search' || (!!route.children && this.hasSearch(route.children)));
  }
  /** Cancel pending subscriptions when navigation destroys the entry screen. */
  ngOnDestroy(): void { this.destroyed.next(); this.destroyed.complete(); }
}
