/** Verify rendered context, authoritative currency/date display, one-read routing and negative states. */
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { RouterTestingModule } from '@angular/router/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { ContextComponent } from './context.component';
import { LoanContext } from '../shell/contract-api.service';
import { AppModule } from '../app.module';
import { AppComponent } from '../app.component';
import { AuthService } from '../core/auth.service';
import { MSG_02 } from '../core/messages';

const data: LoanContext = {
  contract: { contractNumber:'GR1000001',product:'403(b)',ownerName:'Jordan Avery',annuitantName:'Jordan Avery',tpaName:'Northwind TPA',ownerSsnMasked:'***-**-4821' },
  eligibility:{eligible:true,reason:null},
  quote:{vestedBalance:120000,maximumAvailable:50000,minimumLoanAmount:1000,outstandingLoanCount:0,outstandingLoanBalance:0,highestBalanceLast12Months:0},
  planRules:{loanType:'ENHANCED',defaultInterestRate:7.5,erisaIndicator:'Y',employerApprovalRequired:false},
  owner:{name:'Jordan Avery',address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true},
  blackout:{active:false,releaseDate:null,tradeDate:'2026-11-25'},businessDate:'2026-11-25',correlationId:'proof'
};
describe('Loan context rendering', () => {
  let fixture: ComponentFixture<ContextComponent>;
  let http: HttpTestingController;
  let params: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  beforeEach(async () => {
    params=new BehaviorSubject(convertToParamMap({contractNumber:'GR1000001'}));
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule,RouterTestingModule,NoopAnimationsModule,MatButtonModule,MatIconModule],providers:[{provide:ActivatedRoute,useValue:{paramMap:params}}]}).compileComponents();
    http=TestBed.inject(HttpTestingController); fixture=TestBed.createComponent(ContextComponent); fixture.detectChanges();
  });
  afterEach(() => {fixture.destroy();// Resolve only the new calendar requests; all original HTTP checks remain strict.
    for (const request of http.match(r => r.url === '/api/business-date' || r.url === '/api/auth/csrf')) {
      expect(request.request.method).toBe('GET');
      if (!request.cancelled) { request.flush(request.request.url.endsWith('/csrf')
        ? {token:'bootstrap',businessDate:'2026-11-25'}
        : {businessDate:'2026-11-25',now:'2026-11-25T15:00:00-05:00',zone:'America/New_York',blackoutActive:false,blackoutReleaseDate:null}); }
    }
    http.verify();});
  /** Resolve the single real HttpClient read and render its response. */
  function flush(value: LoanContext=data): void {
    const request=http.expectOne('/api/contracts/GR1000001/loan-context');expect(request.request.method).toBe('GET');request.flush(value);fixture.detectChanges();
  }
  it('shows banner and quote skeletons then exact server identity, all six quote values and read-only details', () => {
    expect(fixture.nativeElement.querySelector('[aria-label="Loading Loan context"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelectorAll('.skeleton').length).toBe(3);flush();
    const text=fixture.nativeElement.textContent;
    for(const value of ['GR1000001','Jordan Avery','Northwind TPA','***-**-4821','$120,000.00','$50,000.00','$1,000.00','Outstanding loan count','Highest outstanding balance','7.50%','Enhanced','Suite 200','06103','11/25/2026']) expect(text).toContain(value);
    expect(fixture.nativeElement.querySelectorAll('.quote-grid dl').length).toBe(6);
    expect(fixture.nativeElement.querySelector('.status.success').textContent).toContain('Valid Address YES');
    expect(fixture.nativeElement.querySelector('gr-loan-form form')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Derived from plan and term');
    expect(fixture.nativeElement.querySelector('gr-loan-form input')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('a.outline-action').getAttribute('href')).toBe('/contracts/GR1000001');
    fixture.detectChanges();params.next(convertToParamMap({contractNumber:'GR1000001'}));http.expectNone('/api/contracts/GR1000001/loan-context');
    http.expectNone('/api/business-date');http.expectNone('/api/contracts/GR1000001');
  });
  it('collapses and re-expands quote without another GET', () => {
    flush();const button=fixture.nativeElement.querySelector('.quote-header button');expect(button.getAttribute('aria-expanded')).toBe('true');
    button.click();fixture.detectChanges();expect(fixture.nativeElement.querySelector('.quote-grid')).toBeNull();
    button.click();fixture.detectChanges();expect(fixture.nativeElement.querySelector('.quote-grid').textContent).toContain('$50,000.00');http.expectNone('/api/contracts/GR1000001/loan-context');
  });
  for(const reason of ['maximum outstanding loans reached','contract is not active','product is not 403(b)','plan does not permit loans','a loan is in default']) {
    it(`shows exact ineligible message and read-only state for ${reason}`, () => {
      flush({...data,eligibility:{eligible:false,reason},quote:{...data.quote!,maximumAvailable:0}});
      expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain(`This contract is not eligible for a new loan: ${reason}.`);
      expect(fixture.nativeElement.querySelector('.actions button').disabled).toBeTrue();expect(fixture.nativeElement.textContent).toContain('$0.00');
      expect(fixture.nativeElement.querySelector('input,select,textarea')).toBeNull();
    });
  }
  it('shows exact invalid-address message with error icon/palette but does not invent ineligibility', () => {
    flush({...data,owner:{...data.owner,validAddress:false,address2:''}});
    expect(fixture.nativeElement.querySelector('.status.invalid').textContent).toContain('Valid Address NO');
    expect(fixture.nativeElement.querySelector('.status mat-icon').textContent).toBe('error_outline');
    expect(fixture.nativeElement.textContent).toContain('Owner address is not valid. This loan cannot be completed in the Portal. Process it through the standard mainframe procedure.');
    expect(fixture.nativeElement.textContent).not.toContain('not eligible');expect(fixture.nativeElement.querySelector('.actions button').disabled).toBeTrue();
  });
  it('keeps unsupported quote, plan and TPA absent without fallback money', () => {
    flush({...data,contract:{...data.contract,product:'457(b)',tpaName:null},quote:null,planRules:null,eligibility:{eligible:false,reason:'product is not 403(b)'}});
    for(const value of ['No loan quote applies to this product.','No applicable loan plan.','No applicable TPA']) expect(fixture.nativeElement.textContent).toContain(value);
    expect(fixture.nativeElement.textContent).not.toContain('$50,000.00');
  });
  it('renders supplied blackout release and trade dates without a separate date call', () => {
    flush({...data,blackout:{active:true,releaseDate:'2026-12-01',tradeDate:'2026-12-02'}});
    expect(fixture.nativeElement.querySelector('.alert.warning').textContent).toContain('Loan blackout period is in effect. This request will be held and processed on 12/01/2026. Trade date has been set to 12/02/2026.');
    expect(fixture.nativeElement.querySelector('.dates').textContent).toContain('Business Date 11/25/2026');http.expectNone('/api/business-date');
  });
  it('renders Standard rate and plan-responsible approval note from supplied rules', () => {
    flush({...data,planRules:{loanType:'STANDARD',defaultInterestRate:8,erisaIndicator:'P',employerApprovalRequired:true}});
    const text=fixture.nativeElement.querySelector('[aria-label="Plan rules"]').textContent;
    for(const value of ['Standard','8.00%','YES','Plan is responsible for spousal approval.']) expect(text).toContain(value);
  });
  for(const status of [403,404,500]) {
    it(`renders safe ${status} error and explicit Retry recovers with one new GET`, () => {
      http.expectOne('/api/contracts/GR1000001/loan-context').flush({secret:'private stack',correlationId:'failure-proof'},{status,statusText:'Failed'});fixture.detectChanges();
      const text=fixture.nativeElement.querySelector('[role="alert"]').textContent;
      expect(text).toContain(status===403?MSG_02:status===404?'Contract not found.':'Unable to load Loan context. Please try again.');
      expect(text).toContain('failure-proof');expect(text).not.toContain('private stack');
      fixture.nativeElement.querySelector('[role="alert"] button').click();flush();expect(fixture.nativeElement.querySelector('[role="alert"]')).toBeNull();
    });
  }
  it('renders a safe network failure and cancels obsolete requests on contract change and destroy', () => {
    http.expectOne('/api/contracts/GR1000001/loan-context').error(new ProgressEvent('error'));fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('Unable to load Loan context');
    fixture.nativeElement.querySelector('[role="alert"] button').click();const previous=http.expectOne('/api/contracts/GR1000001/loan-context');
    params.next(convertToParamMap({contractNumber:'GR1000005'}));expect(previous.cancelled).toBeTrue();
    const current=http.expectOne('/api/contracts/GR1000005/loan-context');fixture.destroy();expect(current.cancelled).toBeTrue();
  });
});

/** Exercise the shipped route table, guards and real inquiry/shell links together. */
describe('Loan context actual route integration', () => {
  let root: ComponentFixture<AppComponent>;
  let http: HttpTestingController;
  let router: Router;
  beforeEach(async () => {
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule]}).compileComponents();
    http=TestBed.inject(HttpTestingController);router=TestBed.inject(Router);
    root=TestBed.createComponent(AppComponent);root.detectChanges();
  });
  afterEach(() => {root.destroy();// Resolve only the new calendar requests; all original HTTP checks remain strict.
    for (const request of http.match(r => r.url === '/api/business-date' || r.url === '/api/auth/csrf')) {
      expect(request.request.method).toBe('GET');
      if (!request.cancelled) { request.flush(request.request.url.endsWith('/csrf')
        ? {token:'bootstrap',businessDate:'2026-11-25'}
        : {businessDate:'2026-11-25',now:'2026-11-25T15:00:00-05:00',zone:'America/New_York',blackoutActive:false,blackoutReleaseDate:null}); }
    }
    http.verify();});
  /** Restore the configured identity through the actual authentication service. */
  function identity(roles: string[]): void {
    TestBed.inject(AuthService).me().subscribe();http.expectOne('/api/auth/me').flush({userId:'reader',displayName:'Reader',roles});
  }
  it('opens the shipped Loan URL with one context GET and enables shell Loan navigation', fakeAsync(() => {
    identity(['PORTAL_VIEW','LOAN_SETUP']);void router.navigateByUrl('/contracts/GR1000001/loan');tick();root.detectChanges();
    expect(root.nativeElement.textContent).toContain('Loading Loan context');
    http.expectOne('/api/contracts/GR1000001/loan-context').flush(data);tick();root.detectChanges();
    expect(root.nativeElement.querySelector('gr-loan-context').textContent).toContain('$50,000.00');
    expect(root.nativeElement.querySelector('nav a[href="/contracts/GR1000001/loan"]')).not.toBeNull();
    root.detectChanges();http.expectNone('/api/contracts/GR1000001/loan-context');
  }));
  it('clicks the real inquiry Set up loan action into the guarded context view', fakeAsync(() => {
    identity(['PORTAL_VIEW','LOAN_SETUP']);void router.navigateByUrl('/contracts/GR1000001');tick();root.detectChanges();
    http.expectOne('/api/contracts/GR1000001').flush({contract:{...data.contract,status:'ACTIVE',planName:'Northwind Public Schools 403(b)'},owner:{name:data.owner.name,ownerSsnMasked:data.contract.ownerSsnMasked,address:data.owner},annuitantName:data.contract.annuitantName,servicingAgent:{name:'Avery Whitfield',agentId:'AGT-1001'},quote:data.quote,eligibility:data.eligibility,history:[],outstandingLoans:[],seedInstant:'2026-11-25T15:00:00-05:00'});
    root.detectChanges();const setup=root.nativeElement.querySelector('gr-inquiry .actions button');expect(setup.disabled).toBeFalse();setup.click();tick();root.detectChanges();
    expect(router.url).toBe('/contracts/GR1000001/loan');http.expectOne('/api/contracts/GR1000001/loan-context').flush(data);root.detectChanges();
    expect(root.nativeElement.querySelector('gr-loan-context')).not.toBeNull();
  }));
  for(const roles of [['PORTAL_VIEW'],['PORTAL_VIEW','LOAN_SUPPORT']]) {
    it(`denies direct Loan route to ${roles.join(',')} with exact message and no context GET`, fakeAsync(() => {
      identity(roles);void router.navigateByUrl('/contracts/GR1000001/loan');tick();root.detectChanges();
      expect(router.url).toBe('/search?message=MSG-02');expect(root.nativeElement.textContent).toContain(MSG_02);
      http.expectNone('/api/contracts/GR1000001/loan-context');
      http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[]});
      http.expectOne('/api/activity').flush({seedInstant:'2026-11-25T15:00:00-05:00',businessDate:'2026-11-25',zone:'America/New_York',blackout:data.blackout,metrics:{submittedOnBusinessDate:0,straightThroughPercent:0,openDisbursementFailures:0,heldForBlackout:0,staleCreated:0},recent:[],needsLook:[],triggeredCount:0,completedCount:0});root.detectChanges();
      expect(root.nativeElement.querySelector('nav a[href$="/loan"]')).toBeNull();
    }));
  }
  it('redirects anonymous Loan navigation to login without requesting context', fakeAsync(() => {
    void router.navigateByUrl('/contracts/GR1000001/loan');tick();http.expectOne('/api/auth/me').flush({},{status:401,statusText:'Unauthorized'});tick();root.detectChanges();
    http.expectOne('/api/auth/me').flush({},{status:401,statusText:'Unauthorized'});tick();
    expect(router.url).toBe('/login');http.expectNone('/api/contracts/GR1000001/loan-context');
  }));
});
