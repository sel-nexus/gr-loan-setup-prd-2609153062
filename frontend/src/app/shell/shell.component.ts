/** Render the desktop GR shell around real child routes only. */
import { Component, OnDestroy, OnInit } from '@angular/core';
import { ActivatedRoute, NavigationEnd, Router } from '@angular/router';
import { Subject } from 'rxjs';
import { filter, takeUntil } from 'rxjs/operators';
import { AuthFailure, AuthService } from '../core/auth.service';
import { BusinessDateService } from '../core/business-date.service';
import { MSG_02 } from '../core/messages';

@Component({ selector: 'gr-shell', templateUrl: './shell.component.html', styles: [`
  :host { display: block; min-width: 1280px; }
  header { height: 64px; display: flex; align-items: center; gap: 24px; padding: 0 1.7rem; background: var(--navy); color: var(--page); }
  header strong { margin-right: auto; }
   .blackout-chip { display:inline-flex; align-items:center; gap:8px; padding:4px 8px; border:1px solid var(--warning-border); color:var(--warning); background:var(--warning-bg); }
  header button { border: 2px solid var(--page); border-radius: 5em; min-height: 42px; }
  .workspace { display: grid; grid-template-columns: 300px minmax(0, 1fr); min-height: calc(100vh - 64px); }
  nav { padding: 24px 0; border-right: 1px solid var(--divider); }
  nav a, nav button { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 48px; padding: 0 24px; border: 0; border-left: 3px solid transparent; border-radius: 0; color: var(--navy); background: var(--page); text-decoration: none; text-align: left; }
  nav a.active { border-left-color: var(--primary); background: var(--info-bg); font-weight: 500; }
  nav button:disabled { background: var(--disabled); color: var(--navy); }
  .transactions { margin: 24px 27px 8px; font-weight: 500; }
  .tooltip-target { display: block; }
  main { padding: 1rem 1.7rem; }
`] })
/** Derive selected context from completed routing and discard it with session identity. */
export class ShellComponent implements OnInit, OnDestroy {
  readonly user$ = this.auth.user$;
  readonly date$ = this.dates.state$;
  readonly disbursementsTooltip = 'Existing transaction – not part of this build';
  readonly contextTooltip = 'Select a contract to enable Loan.';
  contractNumber: string | null = null;
  message = '';
  error = '';
  busy = false;
  private readonly destroyed = new Subject<void>();
  /** Connect navigation to the current session without browser storage. */
  constructor(private readonly auth: AuthService, private readonly router: Router, private readonly route: ActivatedRoute, private readonly dates: BusinessDateService) {}
  /** Follow completed routes and render only the allowlisted redirect message. */
  ngOnInit(): void {
    this.updateContext();
    this.router.events.pipe(filter(event => event instanceof NavigationEnd), takeUntil(this.destroyed))
      .subscribe(() => this.updateContext());
    this.auth.user$.pipe(takeUntil(this.destroyed)).subscribe(user => {
      if (!user) { this.contractNumber = null; this.message = ''; this.dates.clear(); }
      else if (!this.router.url.split('?')[0].endsWith('/loan')) { this.refreshDate(); }
    });
  }
  /** Refresh authenticated header state with an explicit retry on safe failure. */
  refreshDate(): void {
    this.dates.refresh().pipe(takeUntil(this.destroyed)).subscribe({error: () => { /* The shared service exposes the safe error. */ }});
  }
  /** Read contract parameters from the actual active child route tree. */
  private updateContext(): void {
    let snapshot = this.route.snapshot;
    let contract: string | null = null;
    while (snapshot) {
      contract = snapshot.paramMap.get('contractNumber') || contract;
      if (!snapshot.firstChild) { break; }
      snapshot = snapshot.firstChild;
    }
    this.contractNumber = contract && /^[A-Za-z0-9]{9}$/.test(contract) ? contract : null;
    this.message = this.route.snapshot.queryParamMap.get('message') === 'MSG-02' ? MSG_02 : '';
  }
  /** Do not enable navigation to an unregistered future Loan screen. */
  get loanRouteAvailable(): boolean { return this.router.config.some(r => r.children?.some(c => c.path === 'contracts/:contractNumber/loan' && !!(c.component || c.loadChildren))); }
  /** Retain identity on failed sign-out and prevent duplicate operations. */
  signOut(): void {
    if (this.busy) { return; }
    this.busy = true; this.error = '';
    this.auth.logout().pipe(takeUntil(this.destroyed)).subscribe({
      next: () => { this.busy = false; this.contractNumber = null; void this.router.navigate(['/login']); },
      error: (failure: AuthFailure) => { this.busy = false; this.error = failure.text; }
    });
  }
  /** Stop listeners when the shell leaves the active route tree. */
  ngOnDestroy(): void { this.destroyed.next(); this.destroyed.complete(); }
}
