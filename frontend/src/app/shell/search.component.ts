/** Render the actual seeded book with separate live filtering and explicit exact search. */
import { Component, OnDestroy, OnInit } from '@angular/core';
import { FormControl, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { CatalogFailure, ContractApiService, ContractSummary, Activity } from './contract-api.service';

@Component({ selector: 'gr-search', templateUrl: './search.component.html', styles: [`
  :host { display: block; }
  h1 { font-size: 32px; margin: 12px 0; }
  .search-bar { display: grid; grid-template-columns: minmax(240px, 400px) auto; gap: 16px; align-items: center; max-width: 600px; }
  .search-bar button { width: auto; margin: 0; }
  .helpers { display: flex; flex-wrap: wrap; gap: 8px; margin: 20px 0; }
  .helpers button { border-radius: 5em; border: 1px solid var(--outline); }
  .book-header { display: flex; align-items: center; justify-content: space-between; margin-top: 28px; }
  .book-filter { max-width: 440px; }
  .table-scroll { overflow-x: auto; border: 1px solid var(--divider); }
  table { width: 100%; border-collapse: collapse; font-size: 14px; }
  th, td { padding: 14px 12px; text-align: left; border-bottom: 1px solid var(--divider); }
  th { font-weight: 500; color: var(--navy); }
  tbody tr:hover { background: var(--info-bg); }
  .number { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
  .tiles { display:grid; grid-template-columns:repeat(4,1fr); gap:16px; margin:24px 0; }
  .tile { border:1px solid var(--divider); padding:16px; } .tile strong { display:block; font-size:28px; font-variant-numeric:tabular-nums; }
  .warning { color:var(--warning); background:var(--warning-bg); border-color:var(--warning-border); }
  .success { color:var(--success); background:var(--success-bg); } .rejected { color:var(--error); background:var(--error-bg); }
  .status { display:inline-flex; align-items:center; gap:8px; } a { color:var(--primary); }
  .state { padding: 24px; border: 1px solid var(--divider); }
`] })
/** Keep request state explicit and cancel pending subscriptions when leaving search. */
export class SearchComponent implements OnInit, OnDestroy {
  readonly number = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[A-Za-z0-9]{9}$/)] });
  readonly filter = new FormControl('', { nonNullable: true, validators: [Validators.maxLength(100)] });
  rows: ContractSummary[] = [];
  helpers: string[] = [];
  loading = true;
  searching = false;
  error = '';
  searchMessage = '';
  activity: Activity | null = null;
  activityLoading = true;
  activityError = '';
  private readonly destroyed = new Subject<void>();
  private readonly filterRequests = new Subject<void>();
  /** Inject the real catalog client and URL state. */
  constructor(private readonly api: ContractApiService, private readonly router: Router, private readonly route: ActivatedRoute) {}
  /** Load the book once and apply typed filters without initiating exact search. */
  ngOnInit(): void {
    this.filter.setValue(this.route.snapshot.queryParamMap.get('q') || '', { emitEvent: false });
    this.load();
    this.loadActivity();
    this.route.queryParamMap.pipe(takeUntil(this.destroyed)).subscribe(params => {
      const q = params.get('q') || '';
      if (q !== this.filter.value) { this.filter.setValue(q, { emitEvent: false }); this.load(); }
    });
    this.filter.valueChanges.pipe(takeUntil(this.destroyed)).subscribe(() => {
      void this.router.navigate([], { relativeTo: this.route, queryParams: { q: this.filter.value || null }, queryParamsHandling: 'merge', replaceUrl: true });
      this.load();
    });
  }
  /** Refresh the filtered rows while cancelling obsolete responses. */
  load(): void {
    this.filterRequests.next();
    if (this.filter.invalid) { this.loading = false; this.error = 'Filter must be 100 characters or fewer.'; return; }
    this.loading = true; this.error = '';
    this.api.search(this.filter.value).pipe(takeUntil(this.filterRequests), takeUntil(this.destroyed)).subscribe({
      next: book => {
        this.rows = book.contracts; this.loading = false;
        if (!this.filter.value && !this.helpers.length) {
          this.helpers = book.contracts.filter(c => Number(c.contractNumber.slice(2)) <= 1000012).map(c => c.contractNumber);
        }
      },
      error: () => { this.loading = false; this.error = 'Unable to load contracts. Please try again.'; }
    });
  }
  /** Fill a canonical number without submitting or changing the book. */
  choose(number: string): void { this.number.setValue(number); this.searchMessage = ''; }
  /** Resolve only an explicit Search action; do not invent an inquiry destination. */
  search(): void {
    if (this.searching) { return; }
    this.number.markAsTouched(); this.searchMessage = '';
    if (this.number.invalid) { return; }
    const number = this.number.value.toUpperCase();
    this.filterRequests.next(); this.loading = false;
    this.searching = true;
    this.api.exact(number).pipe(takeUntil(this.destroyed)).subscribe({
      next: result => {
        this.searching = false; this.rows = [result.contract];
        this.searchMessage = `Contract ${result.contract.contractNumber} found.`;
        void this.router.navigate(['/contracts', result.contract.contractNumber]);
      },
      error: (failure: CatalogFailure) => {
        this.searching = false;
        this.searchMessage = failure.status === 404 ? `No contract found for ${number}.` : 'Unable to search contracts. Please try again.';
      }
    });
  }
  /** Refresh activity independently so a search failure never clears operational evidence. */
  loadActivity(): void {
    this.activityLoading=true; this.activityError='';
    this.api.activity().pipe(takeUntil(this.destroyed)).subscribe({
      next: data => { this.activity=data; this.activityLoading=false; },
      error: () => { this.activityLoading=false; this.activityError='Unable to load activity. Please try again.'; }
    });
  }
  /** Preserve row identity while results change. */
  trackContract(_index: number, row: ContractSummary): string { return row.contractNumber; }
  /** Cancel all pending work when the route is destroyed. */
  ngOnDestroy(): void {
    this.filterRequests.next(); this.filterRequests.complete(); this.destroyed.next(); this.destroyed.complete();
  }
}
