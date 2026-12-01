/** Verify rendered inquiry, real HTTP contracts, route selection and independent activity states. */
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { RouterTestingModule } from '@angular/router/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { ReactiveFormsModule } from '@angular/forms';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { InquiryComponent } from './inquiry.component';
import { SearchComponent } from './search.component';
import { Inquiry, Activity } from './contract-api.service';
import { AuthService } from '../core/auth.service';
const data: Inquiry = { correlationId:'proof',contract:{contractNumber:'GR1000001',ownerName:'Jordan Avery',annuitantName:'Jordan Avery',product:'403(b)',status:'ACTIVE',planId:'P-100',planName:'Northwind Public Schools 403(b)',tpaName:'Northwind TPA',vestedBalance:120000,ownerSsnMasked:'***-**-4821'},owner:{name:'Jordan Avery',ownerSsnMasked:'***-**-4821',address:{address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true}},annuitantName:'Jordan Avery',servicingAgent:{name:'Avery Whitfield',agentId:'AGT-1001'},quote:{vestedBalance:120000,maximumAvailable:50000,minimumLoanAmount:1000,outstandingLoanCount:0,outstandingLoanBalance:0,highestBalanceLast12Months:0},eligibility:{eligible:true,reason:null},history:[],outstandingLoans:[],seedInstant:'2026-11-25T15:00:00-05:00'};
const activity: Activity = {correlationId:'activity',businessDate:'2026-11-25',zone:'America/New_York',seedInstant:data.seedInstant,blackout:{active:false,releaseDate:null,tradeDate:'2026-11-25'},metrics:{submittedOnBusinessDate:8,straightThroughPercent:88.9,openDisbursementFailures:4,heldForBlackout:6,staleCreated:2},recent:[],needsLook:[],triggeredCount:32,completedCount:36};
describe('Contract inquiry and activity', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<InquiryComponent>;
  let params: BehaviorSubject<ReturnType<typeof convertToParamMap>>;
  beforeEach(async () => {
    params=new BehaviorSubject(convertToParamMap({contractNumber:'GR1000001'}));
    await TestBed.configureTestingModule({declarations:[InquiryComponent,SearchComponent],imports:[HttpClientTestingModule,RouterTestingModule,NoopAnimationsModule,ReactiveFormsModule,MatInputModule,MatFormFieldModule,MatButtonModule,MatIconModule],providers:[{provide:ActivatedRoute,useValue:{paramMap:params,queryParamMap:new BehaviorSubject(convertToParamMap({})),snapshot:{queryParamMap:convertToParamMap({})}}}]}).compileComponents();
    http=TestBed.inject(HttpTestingController);
    TestBed.inject(AuthService).me().subscribe(); http.expectOne('/api/auth/me').flush({userId:'ana.analyst',displayName:'Ana Analyst',roles:['PORTAL_VIEW','LOAN_SETUP']});
    fixture=TestBed.createComponent(InquiryComponent); fixture.detectChanges();
  });
  afterEach(() => {fixture.destroy(); http.verify();});
  /** Resolve the actual rendered inquiry request. */
  function flush(value: Inquiry=data): void {http.expectOne('/api/contracts/GR1000001').flush(value);fixture.detectChanges();}
  it('renders loading then all parties, masked SSN, quote currency and explicit empty histories', () => {
    expect(fixture.nativeElement.textContent).toContain('Loading inquiry');flush();
    const text=fixture.nativeElement.textContent;for(const value of ['Jordan Avery','Avery Whitfield','Suite 200','06103','***-**-4821','$50,000.00','No outstanding loans.','No historical Portal loans']) expect(text).toContain(value);
    expect(fixture.nativeElement.querySelector('.valid.success').textContent).toContain('Valid Address YES');
    expect(fixture.nativeElement.querySelector('.valid mat-icon').textContent).toBe('check_circle');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toBe('/search');
    expect(fixture.nativeElement.querySelector('.actions button').disabled).toBeTrue();
    expect(text).toContain('Loan setup is not available');
  });
  it('renders invalid address using error palette and icon without changing eligibility', () => {
    flush({...data,owner:{...data.owner,address:{...data.owner.address,validAddress:false}}});
    expect(fixture.nativeElement.querySelector('.valid.invalid').textContent).toContain('Valid Address NO');
    expect(fixture.nativeElement.querySelector('.valid mat-icon').textContent).toBe('error_outline');
  });
  it('shows ineligible reason and does not navigate when setup is attempted', () => {
    flush({...data,eligibility:{eligible:false,reason:'maximum outstanding loans reached'}});
    const navigate=spyOn(TestBed.inject(Router),'navigate').and.returnValue(Promise.resolve(true));
    expect(fixture.nativeElement.querySelector('.actions button').disabled).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('maximum outstanding loans reached'); fixture.componentInstance.setup();expect(navigate).not.toHaveBeenCalled();
  });
  it('enables a rendered setup action only when an actual future route exists', () => {
    TestBed.inject(Router).resetConfig([{path:'',children:[{path:'contracts/:contractNumber/loan',component:SearchComponent}]}]);
    flush();const navigate=spyOn(TestBed.inject(Router),'navigate').and.returnValue(Promise.resolve(true));
    fixture.nativeElement.querySelector('.actions button').click();expect(navigate).toHaveBeenCalledWith(['/contracts','GR1000001','loan']);
  });
  for(const roles of [['PORTAL_VIEW'],['PORTAL_VIEW','LOAN_SUPPORT']]) {
    it(`hides setup for ${roles.join(',')} while retaining inquiry`, () => {
      TestBed.inject(AuthService).me().subscribe();http.expectOne('/api/auth/me').flush({userId:'reader',displayName:'Reader',roles});flush();
      expect(fixture.nativeElement.querySelector('.actions button')).toBeNull();expect(fixture.nativeElement.textContent).toContain('Jordan Avery');
    });
  }
  it('keeps the no-plan quote absent and renders actual outstanding and historical evidence', () => {
    flush({...data,quote:null,outstandingLoans:[{loanId:'LN6000001',issuedDate:'2026-08-03',originalAmount:12000,balance:8000,status:'DEFAULT'}],history:[{loanRef:'GRL-20261125-000001',loanId:'LN7000001',contractNumber:'GR1000001',ownerName:'Jordan Avery',time:'11/25/2026 10:00 EST',businessDate:'2026-11-25',type:2,amount:10000,status:'DISB_FAILED',reason:'Three failed attempts',}]});
    expect(fixture.nativeElement.textContent).toContain('No loan quote applies');expect(fixture.nativeElement.querySelector('table[aria-label="Outstanding loans"]').textContent).toContain('$8,000.00');
    expect(fixture.nativeElement.querySelector('table[aria-label="Portal loan activity"]').textContent).toContain('Three failed attempts');
  });
  it('renders genuine unknown contract then Retry recovers without leaking server text', () => {
    http.expectOne('/api/contracts/GR1000001').flush({secret:'private stack'},{status:404,statusText:'Missing'});fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Contract not found.');
    fixture.nativeElement.querySelector('[role="alert"] button').click();flush();expect(fixture.nativeElement.textContent).not.toContain('private stack');
  });
  it('renders a safe network error and retains Back to search', () => {
    http.expectOne('/api/contracts/GR1000001').error(new ProgressEvent('error'));fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Unable to load inquiry');expect(fixture.nativeElement.querySelector('a').textContent).toContain('Back to search');
  });
  it('cancels obsolete selected contracts and replaces all party data', () => {
    const previous=http.expectOne('/api/contracts/GR1000001');params.next(convertToParamMap({contractNumber:'GR1000005'}));expect(previous.cancelled).toBeTrue();
    http.expectOne('/api/contracts/GR1000005').flush({...data,owner:{...data.owner,name:'Taylor Brooks'}});fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[aria-label="Owner"]').textContent).toContain('Taylor Brooks');
  });
  it('renders computed tiles, all eight exceptions, and actual inquiry row links', () => {
    flush();const search=TestBed.createComponent(SearchComponent);search.detectChanges();
    expect(search.nativeElement.textContent).toContain('Loading activity');
    http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[data.contract]});
    const rows=Array.from({length:8},(_,i)=>({loanRef:`GRL-20261125-${i}`,loanId:null,contractNumber:'GR1000005',ownerName:'Taylor Brooks',time:'11/25/2026 10:00 EST',businessDate:'2026-11-25',type:0,amount:12000,status:i<4?'DISB_FAILED':'REJECTED',reason:'Needs support'}));
    http.expectOne('/api/activity').flush({...activity,needsLook:rows,recent:rows});search.detectChanges();
    expect(search.nativeElement.querySelectorAll('.tile').length).toBe(4);expect(search.nativeElement.querySelectorAll('.tile mat-icon').length).toBe(4);
    expect(search.nativeElement.textContent).toContain('88.9%');expect(search.nativeElement.textContent).toContain('32 triggered / 36');
    expect(search.nativeElement.querySelector('table[aria-label="Needs a look"]').querySelectorAll('tbody tr').length).toBe(8);
    expect(search.nativeElement.querySelector('table[aria-label="Contract book"] a').getAttribute('href')).toBe('/contracts/GR1000001');
    search.destroy();
  });
  it('retains the book on activity error then retry renders empty activity and server blackout', () => {
    flush();const search=TestBed.createComponent(SearchComponent);search.detectChanges();http.expectOne(r=>r.url==='/api/contracts').flush({contracts:[data.contract]});
    http.expectOne('/api/activity').flush({secret:'private'},{status:500,statusText:'Failed'});search.detectChanges();
    expect(search.nativeElement.textContent).toContain('Unable to load activity');expect(search.nativeElement.textContent).not.toContain('private');
    search.nativeElement.querySelector('[role="alert"] button').click();http.expectOne('/api/activity').flush({...activity,blackout:{active:true,releaseDate:'2026-12-01',tradeDate:'2026-12-02'}});search.detectChanges();
    expect(search.nativeElement.textContent).toContain('No recent loan activity');expect(search.nativeElement.textContent).toContain('No loans need a look');expect(search.nativeElement.textContent).toContain('12/02/2026');
    expect(search.nativeElement.querySelector('table[aria-label="Contract book"]')).not.toBeNull();search.destroy();
  });
});
