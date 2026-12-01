/** Render safe contract inquiry with server quotes and role-aware future setup navigation. */
import { Component, OnInit, OnDestroy } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { AuthService } from '../core/auth.service';
import { ContractApiService, Inquiry, CatalogFailure } from './contract-api.service';
@Component({ selector: 'gr-inquiry', templateUrl: './inquiry.component.html', styles: [`
  :host { display: block; } h1 { font-size: 32px; } h2 { font-size: 24px; margin-top: 32px; }
  .identity { background: var(--navy); color: var(--page); padding: 20px 24px; }
  .parties { display: grid; grid-template-columns: 2fr 1fr 1fr; gap: 20px; margin: 24px 0; }
  .panel, .tile { border: 1px solid var(--divider); padding: 20px; }
  .quotes { display: grid; grid-template-columns: repeat(4,1fr); gap: 16px; }
  .tile strong { display: block; font-size: 24px; font-variant-numeric: tabular-nums; }
  .valid { display: inline-flex; align-items: center; gap: 8px; padding: 4px 8px; border: 1px solid; }
  .success { color: var(--success); background: var(--success-bg); border-color: var(--success-border); }
  .invalid { color: var(--error); background: var(--error-bg); border-color: var(--error-border); }
  table { width: 100%; border-collapse: collapse; } th, td { padding: 12px; border-bottom: 1px solid var(--divider); text-align: left; }
  .number { text-align: right; font-variant-numeric: tabular-nums; } .actions { display:flex; gap:16px; align-items:center; margin:32px 0; }
  .actions .primary-action { width:auto; margin:0; } .status { display:inline-flex; gap:8px; align-items:center; }
  .warning { color:var(--warning); background:var(--warning-bg); } .error-status { color:var(--error); background:var(--error-bg); }
  .skeleton { height:24px; background:var(--disabled); margin:16px 0; }
`] })
/** Cancel obsolete contract loads and leave eligibility calculations on the server. */
export class InquiryComponent implements OnInit, OnDestroy {
  inquiry: Inquiry | null = null;
  loading = true;
  error = '';
  readonly user$ = this.auth.user$;
  private number = '';
  private readonly destroyed = new Subject<void>();
  private readonly requests = new Subject<void>();
  /** Inject session, API and route dependencies. */
  constructor(private readonly api: ContractApiService, private readonly route: ActivatedRoute,
    private readonly router: Router, private readonly auth: AuthService) {}
  /** Reload when a same-component route selects a different contract. */
  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntil(this.destroyed)).subscribe(params => { this.number=params.get('contractNumber') || ''; this.load(); });
  }
  /** Show loading, genuine not-found and safe retryable failures without retaining a previous party. */
  load(): void {
    this.requests.next(); this.loading=true; this.error=''; this.inquiry=null;
    this.api.inquiry(this.number).pipe(takeUntil(this.requests),takeUntil(this.destroyed)).subscribe({
      next: data => { this.inquiry=data; this.loading=false; },
      error: (failure: CatalogFailure) => { this.loading=false; this.error=failure.status===404 ? 'Contract not found.' : 'Unable to load inquiry. Please try again.'; }
    });
  }
  /** Enable setup only when the later slice registers an actual Loan destination. */
  get loanRouteAvailable(): boolean {
    return this.router.config.some(r => r.children?.some(child => child.path==='contracts/:contractNumber/loan' && !!(child.component || child.loadChildren)));
  }
  /** Keep role and eligibility checks at the action boundary as well as in the template. */
  setup(): void {
    if (this.inquiry?.eligibility.eligible && this.auth.currentUser?.roles.includes('LOAN_SETUP') && this.loanRouteAvailable) {
      void this.router.navigate(['/contracts',this.inquiry.contract.contractNumber,'loan']);
    }
  }
  /** Dispose pending reads on exit. */
  ngOnDestroy(): void { this.requests.next(); this.requests.complete(); this.destroyed.next(); this.destroyed.complete(); }
}
