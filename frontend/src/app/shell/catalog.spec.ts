/** Verify rendered search events and HTTP result, validation, loading and failure states. */
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { ReactiveFormsModule } from '@angular/forms';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { SearchComponent } from './search.component';
import { CatalogFailure, ContractSummary, ContractApiService } from './contract-api.service';
const jordan: ContractSummary = { contractNumber: 'GR1000001', ownerName: 'Jordan Avery', annuitantName: 'Jordan Avery', product: '403(b)', planId: 'P-100', planName: 'Northwind Public Schools 403(b)', tpaName: 'Northwind TPA', status: 'ACTIVE', vestedBalance: 120000, ownerSsnMasked: '***-**-4821' };
describe('Catalog search', () => {
  let fixture: ComponentFixture<SearchComponent>;
  let http: HttpTestingController;
  beforeEach(async () => {
    await TestBed.configureTestingModule({ declarations: [SearchComponent], imports: [HttpClientTestingModule,
      RouterTestingModule, NoopAnimationsModule, ReactiveFormsModule, MatInputModule, MatFormFieldModule, MatButtonModule, MatIconModule] }).compileComponents();
    http = TestBed.inject(HttpTestingController); fixture = TestBed.createComponent(SearchComponent); fixture.detectChanges();
    spyOn(TestBed.inject(Router), 'navigate').and.returnValue(Promise.resolve(true));
    http.expectOne('/api/activity').flush({ businessDate:'2026-11-25', zone:'America/New_York', seedInstant:'2026-11-25', metrics:{submittedOnBusinessDate:0,straightThroughPercent:0,openDisbursementFailures:0,heldForBlackout:0,staleCreated:0},blackout:{active:false,releaseDate:null,tradeDate:'2026-11-25'},recent:[],needsLook:[],triggeredCount:0,completedCount:0 });
  });
  afterEach(() => { fixture.destroy(); http.verify(); });
  /** Flush only the book request under test. */
  function book(rows: ContractSummary[] = [jordan]): void {
    http.expectOne(r => r.url === '/api/contracts').flush({ contracts: rows, correlationId: 'book' }); fixture.detectChanges();
  }
  /** Dispatch actual user input to a stable rendered control. */
  function input(id: string, value: string): void {
    const el = fixture.nativeElement.querySelector(id) as HTMLInputElement; el.value=value; el.dispatchEvent(new Event('input')); fixture.detectChanges();
  }
  /** Submit via the actual Search button. */
  function submit(): void { fixture.nativeElement.querySelector('button[type="submit"]').click(); fixture.detectChanges(); }
  it('renders loading then actual currency, plan and complete book columns', () => {
    expect(fixture.nativeElement.textContent).toContain('Loading contracts'); book();
    expect(fixture.nativeElement.querySelector('table').textContent).toContain('Jordan Avery');
    expect(fixture.nativeElement.querySelector('table').textContent).toContain('$120,000.00');
    expect(fixture.nativeElement.querySelector('table[aria-label="Contract book"]').querySelectorAll('th[scope="col"]').length).toBe(7);
    expect(fixture.nativeElement.textContent).not.toContain('4821');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toBe('/contracts/GR1000001');
  });
  it('fills canonical helper without issuing search and only explicit Search resolves a number', () => {
    book(); fixture.nativeElement.querySelector('[aria-label="Use GR1000001"]').click(); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('#contract-number').value).toBe('GR1000001'); http.expectNone('/api/contracts/GR1000001');
    submit(); expect(fixture.nativeElement.querySelector('button[type="submit"]').disabled).toBeTrue();
    const request=http.expectOne('/api/contracts/GR1000001'); request.flush({ contract: jordan, correlationId: 'found' }); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Contract GR1000001 found.');
    expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/contracts','GR1000001']);
    expect(fixture.nativeElement.querySelector('button[type="submit"]').disabled).toBeFalse();
  });
  it('prevents duplicate exact searches and cancels an in-flight book load', () => {
    const pending = http.expectOne(r => r.url === '/api/contracts');
    input('#contract-number', 'GR1000001'); submit();
    fixture.componentInstance.search(); expect(pending.cancelled).toBeTrue();
    http.expectOne('/api/contracts/GR1000001').flush({ contract: jordan }); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('table').textContent).toContain('Jordan Avery');
    expect(fixture.nativeElement.textContent).not.toContain('Loading contracts');
  });
  it('typing exact number does not issue an exact lookup until Search', () => {
    book(); input('#contract-number','gr1000001'); http.expectNone('/api/contracts/GR1000001'); submit();
    http.expectOne('/api/contracts/GR1000001').flush({ contract: jordan }); fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('tbody tr').length).toBe(1);
  });
  it('rejects missing and invalid numbers without HTTP and renders associated validation', () => {
    book(); for (const value of ['', 'bad!', '12345678']) { input('#contract-number',value); submit(); expect(fixture.nativeElement.textContent).toContain('Enter a 9-character'); }
    http.expectNone(r=>r.url.includes('/contracts/'));
  });
  it('filters owner on backend without triggering exact search and shows filtered empty', () => {
    book(); input('#book-filter','Jordan'); const request=http.expectOne(r=>r.url==='/api/contracts' && r.params.get('q')==='Jordan');
    request.flush({ contracts: [jordan] }); fixture.detectChanges(); expect(fixture.nativeElement.querySelector('table').textContent).toContain('Jordan Avery');
    input('#book-filter','absent'); book([]); expect(fixture.nativeElement.textContent).toContain('No contracts match this filter.');
  });
  it('cancels old filters and never renders obsolete results', () => {
    book(); input('#book-filter','old'); const old=http.expectOne(r=>r.params.get('q')==='old');
    input('#book-filter','new'); expect(old.cancelled).toBeTrue(); book([]); expect(fixture.nativeElement.querySelector('table')).toBeNull();
  });
  it('renders filter validation rather than calling HTTP for oversized input', () => {
    book(); input('#book-filter','x'.repeat(101)); expect(fixture.nativeElement.textContent).toContain('100 characters or fewer');
    http.expectNone(r=>r.url==='/api/contracts');
  });
  it('shows safe book error and Retry reloads actual data', () => {
    http.expectOne(r=>r.url==='/api/contracts').flush({ secret: 'stack private' },{status:500,statusText:'Failed'}); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Unable to load contracts');
    expect(fixture.nativeElement.textContent).not.toContain('stack private'); fixture.nativeElement.querySelector('[role="alert"] button').click(); book();
    expect(fixture.nativeElement.querySelector('table')).not.toBeNull();
  });
  it('keeps book on genuine exact 404 then allows a retry', () => {
    book(); input('#contract-number','GR9999999'); submit(); http.expectOne('/api/contracts/GR9999999').flush({}, {status:404,statusText:'Not found'}); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('No contract found for GR9999999.'); expect(fixture.nativeElement.querySelector('table').textContent).toContain('Jordan Avery');
    input('#contract-number','GR1000001'); submit(); http.expectOne('/api/contracts/GR1000001').flush({contract:jordan}); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Contract GR1000001 found.');
    expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/contracts','GR1000001']);
  });
  it('renders safe network error on exact search without exposing arbitrary server content', () => {
    book(); input('#contract-number','GR1000001'); submit(); http.expectOne('/api/contracts/GR1000001').error(new ProgressEvent('error')); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Unable to search contracts. Please try again.');
  });
  it('renders nullable plan as not applicable and preserves stable track identity', () => {
    book([{...jordan,product:'457(b)',planId:null,planName:null,tpaName:null}]);
    expect(fixture.nativeElement.querySelector('table').textContent).toContain('Not applicable');
    expect(fixture.componentInstance.trackContract(0,jordan)).toBe('GR1000001');
  });
  it('encodes exact client identifiers and normalizes correlation errors', () => {
    book(); let failure: CatalogFailure | undefined;
    TestBed.inject(ContractApiService).exact('bad/number').subscribe({error:e=>failure=e});
    http.expectOne('/api/contracts/bad%2Fnumber').flush({}, {status:400,statusText:'Bad request',headers:{'X-Correlation-Id':'safe-id'}});
    expect(failure).toEqual({status:400,correlationId:'safe-id'});
  });
});
