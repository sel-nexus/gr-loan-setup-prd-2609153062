/** Render authoritative Loan context without request inputs or browser policy calculations. */
import { Component, OnDestroy, OnInit } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { Subject } from 'rxjs';
import { distinctUntilChanged, map, takeUntil } from 'rxjs/operators';
import { ContractApiService, CatalogFailure, LoanContext } from '../shell/contract-api.service';
import { BusinessDateService } from '../core/business-date.service';
import { MSG_02 } from '../core/messages';

@Component({ selector: 'gr-loan-context', templateUrl: './context.component.html', styles: [`
  :host { display:block; padding-bottom:100px; } h1 { font-size:32px; margin:0 0 16px; } h2 { font:500 20px Roboto,Arial,sans-serif; margin:0 0 16px; }
  .banner { background:var(--navy); color:var(--page); padding:24px; margin-bottom:20px; }
  .banner h1 { margin-bottom:20px; } .identity { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:20px; }
  dl { margin:0; } dt { font-size:14px; margin-bottom:4px; } dd { margin:0; font-weight:500; overflow-wrap:anywhere; }
  .banner small { display:block; margin-top:8px; } .panel { border:1px solid var(--divider); padding:24px; margin:20px 0; }
  .quote-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:24px; }
  .quote-grid dd { font-size:24px; font-variant-numeric:tabular-nums; } .quote-header { display:flex; align-items:center; justify-content:space-between; }
  .details { display:grid; grid-template-columns:1fr 1fr; gap:20px; } .details .panel { margin:0; }
  .fields { display:grid; grid-template-columns:1fr 1fr; gap:20px; } .fields dt { color:var(--primary); }
  .status { display:inline-flex; align-items:center; gap:8px; padding:4px 8px; border:1px solid; }
  .success { color:var(--success); background:var(--success-bg); border-color:var(--success-border); }
  .invalid { color:var(--error); background:var(--error-bg); border-color:var(--error-border); }
  .warning { color:var(--warning); background:var(--warning-bg); border-color:var(--warning-border); }
  .info { color:var(--navy); background:var(--info-bg); border-color:var(--info-border); }
  .actions { display:flex; align-items:center; gap:16px; margin-top:24px; padding:16px 0; border-top:1px solid var(--divider); }
  .actions .primary-action { width:auto; margin:0; } .skeleton { height:24px; margin:16px 0; background:var(--disabled); }
  .banner .skeleton { max-width:75%; } .dates { margin:16px 0; } .empty { margin:0; }
`] })
/** Replace obsolete route snapshots and keep all displayed values read-only. */
export class ContextComponent implements OnInit, OnDestroy {
  context: LoanContext | null = null;
  loading = true;
  error = '';
  correlationId = '';
  quoteExpanded = true;
  readonly invalidAddress = 'Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.';
  private number = '';
  private readonly requests = new Subject<void>();
  private readonly destroyed = new Subject<void>();
  /** Inject the existing typed API and active contract route. */
  constructor(private readonly api: ContractApiService, private readonly route: ActivatedRoute, private readonly dates: BusinessDateService) {}
  /** Request one snapshot per distinct contract open, not per query-string change. */
  ngOnInit(): void {
    this.route.paramMap.pipe(map(params => params.get('contractNumber') || ''), distinctUntilChanged(), takeUntil(this.destroyed))
      .subscribe(number => { this.number = number; this.load(); });
  }
  /** Clear stale identity and show a safe failure with explicit retry. */
  load(): void {
    this.dates.clear();
    this.requests.next(); this.context = null; this.loading = true; this.error = ''; this.correlationId = ''; this.quoteExpanded = true;
    this.api.loanContext(this.number).pipe(takeUntil(this.requests), takeUntil(this.destroyed)).subscribe({
      next: context => { this.dates.acceptContext(context); this.context = context; this.loading = false; },
      error: (failure: CatalogFailure) => {
        this.dates.fail();
        this.loading = false; this.correlationId = failure.correlationId || '';
        this.error = failure.status === 403 ? MSG_02 : failure.status === 404 ? 'Contract not found.' : 'Unable to load Loan context. Please try again.';
      }
    });
  }
  /** Stop pending reads when leaving Loan so old party data cannot reappear. */
  ngOnDestroy(): void { this.requests.next(); this.requests.complete(); this.destroyed.next(); this.destroyed.complete(); }
}
