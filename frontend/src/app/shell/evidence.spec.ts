/** Verify authoritative runtime evidence, safe failures and lifecycle refresh without demo controls. */
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { RouterTestingModule } from '@angular/router/testing';
import { ReactiveFormsModule } from '@angular/forms';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { SearchComponent } from './search.component';
import { Activity, ActivityRow } from './contract-api.service';

const row: ActivityRow={loanRef:'GRL-20261117-000123',loanId:'LN7000123',contractNumber:'GR1000001',ownerName:'Jordan Avery',
  time:'11/17/2026 12:00 EST',businessDate:'2026-11-17',type:0,amount:10000,status:'DISB_TRIGGERED',reason:null};
const baseline: Activity={businessDate:'2026-11-17',zone:'America/New_York',seedInstant:'2026-11-25T15:00:00-05:00',correlationId:'evidence',
  blackout:{active:false,releaseDate:null,tradeDate:'2026-11-17'},metrics:{submittedOnBusinessDate:1,straightThroughPercent:89.2,
  openDisbursementFailures:4,heldForBlackout:6,staleCreated:2},recent:[row],needsLook:[],triggeredCount:33,completedCount:37};

describe('Runtime operational evidence',()=>{
  let fixture:ComponentFixture<SearchComponent>;
  let http:HttpTestingController;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({declarations:[SearchComponent],imports:[HttpClientTestingModule,RouterTestingModule,
      ReactiveFormsModule,NoopAnimationsModule,MatInputModule,MatFormFieldModule,MatButtonModule,MatIconModule]}).compileComponents();
    http=TestBed.inject(HttpTestingController);fixture=TestBed.createComponent(SearchComponent);fixture.detectChanges();
    http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[],correlationId:'book'});
  });
  afterEach(()=>{fixture.destroy();http.verify();});
  /** Flush the exact same-origin activity contract rather than setting component state. */
  function activity(value:Activity=baseline):void {http.expectOne('/api/activity').flush(value);fixture.detectChanges();}
  it('renders current submission and computed totals with safe links and no control screens',()=>{
    expect(fixture.nativeElement.textContent).toContain('Loading activity');activity();
    const recent=fixture.nativeElement.querySelector('table[aria-label="Recent loan activity"]');
    expect(recent.textContent).toContain(row.loanRef);expect(recent.textContent).toContain('$10,000.00');
    expect(recent.querySelector('a').getAttribute('href')).toBe('/contracts/GR1000001');
    expect(recent.querySelector('.status.success mat-icon').textContent).toBe('check_circle');
    expect(fixture.nativeElement.querySelectorAll('.tile').length).toBe(4);
    expect(fixture.nativeElement.textContent).toContain('33 triggered / 37');
    expect(fixture.nativeElement.textContent).toContain('89.2%');
    const buttons=Array.from(fixture.nativeElement.querySelectorAll('button')) as HTMLButtonElement[];
    expect(buttons.some(b=>/reset|stub|clock|replay/i.test(b.textContent || ''))).toBeFalse();
  });
  it('refreshes failed evidence after replay from a new authoritative response without duplicates',()=>{
    activity({...baseline,recent:[{...row,status:'DISB_FAILED',reason:'ATTEMPTS_EXHAUSTED'}],needsLook:[{...row,status:'DISB_FAILED',reason:'ATTEMPTS_EXHAUSTED'}],
      metrics:{...baseline.metrics,openDisbursementFailures:5},triggeredCount:32,completedCount:37});
    expect(fixture.nativeElement.querySelector('table[aria-label="Needs a look"]').textContent).toContain(row.loanRef);
    fixture.componentInstance.loadActivity();activity();
    expect(fixture.nativeElement.querySelectorAll('table[aria-label="Recent loan activity"] tbody tr').length).toBe(1);
    expect(fixture.nativeElement.textContent).toContain('No loans need a look.');
    expect(fixture.nativeElement.textContent).toContain('33 triggered / 37');
  });
  it('renders error safely and retry recovers to explicit empty activity',()=>{
    http.expectOne('/api/activity').flush({stack:'private-host owner secret'},{status:500,statusText:'Failure'});fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Unable to load activity');
    expect(fixture.nativeElement.textContent).not.toContain('private-host');
    fixture.nativeElement.querySelector('[role="alert"] button').click();activity({...baseline,recent:[],needsLook:[]});
    expect(fixture.nativeElement.textContent).toContain('No recent loan activity.');
    expect(fixture.nativeElement.textContent).toContain('No loans need a look.');
  });
  it('revisiting search requests fresh backend activity and sees the reset baseline',()=>{
    activity();fixture.destroy();fixture=TestBed.createComponent(SearchComponent);fixture.detectChanges();
    http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[]});
    activity({...baseline,recent:[],triggeredCount:32,completedCount:36,metrics:{...baseline.metrics,submittedOnBusinessDate:0,straightThroughPercent:88.9}});
    expect(fixture.nativeElement.textContent).not.toContain(row.loanRef);expect(fixture.nativeElement.textContent).toContain('88.9%');
    expect(fixture.nativeElement.textContent).toContain('32 triggered / 36');
  });
  it('cancels pending activity on departure and honors server blackout and stale values',()=>{
    const pending=http.expectOne('/api/activity');fixture.destroy();expect(pending.cancelled).toBeTrue();
    fixture=TestBed.createComponent(SearchComponent);fixture.detectChanges();http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[]});
    activity({...baseline,blackout:{active:true,releaseDate:'2026-12-01',tradeDate:'2026-12-02'}});
    expect(fixture.nativeElement.querySelector('.alert.warning').textContent).toContain('12/02/2026');
    expect(fixture.nativeElement.textContent).toContain('2 created loans older than 30 minutes');
  });
});
