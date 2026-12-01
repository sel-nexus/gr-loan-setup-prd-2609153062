/** Exercise real rendered submission and receipt wiring with controlled HTTP responses. */
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { of } from 'rxjs';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { AppModule } from '../app.module';
import { ContextComponent } from './context.component';
const context={contract:{contractNumber:'GR1000001',product:'403(b)',ownerName:'Jordan Avery',annuitantName:'Jordan Avery',tpaName:'Northwind TPA',ownerSsnMasked:'***-**-4821'},eligibility:{eligible:true,reason:null},quote:{vestedBalance:120000,maximumAvailable:50000,minimumLoanAmount:1000,outstandingLoanCount:0,outstandingLoanBalance:0,highestBalanceLast12Months:0},planRules:{loanType:'ENHANCED',defaultInterestRate:7.5,erisaIndicator:'Y',employerApprovalRequired:false},owner:{name:'Jordan Avery',address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true},blackout:{active:false,releaseDate:null,tradeDate:'2026-11-17'},businessDate:'2026-11-17',correlationId:'context'};
describe('Setup HTTP and truthful receipt',()=>{
  let fixture:ComponentFixture<ContextComponent>,http:HttpTestingController;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule,NoopAnimationsModule],providers:[{provide:ActivatedRoute,useValue:{paramMap:of(convertToParamMap({contractNumber:'GR1000001'}))}}]}).compileComponents();
    http=TestBed.inject(HttpTestingController);fixture=TestBed.createComponent(ContextComponent);fixture.detectChanges();
    http.expectOne('/api/contracts/GR1000001/loan-context').flush(context);fixture.detectChanges();
  });
  afterEach(()=>{fixture.destroy();http.verify();});
  /** Select and approve a valid maximum loan through rendered controls. */
  function ready():void {
    fixture.nativeElement.querySelector('[data-field="type"] mat-select').click();fixture.detectChanges();
    (Array.from(document.querySelectorAll('mat-option')).find(el=>el.textContent?.trim()==='2 – Maximum available') as HTMLElement).click();fixture.detectChanges();
    fixture.nativeElement.querySelector('[data-field="spousalApprovalReceived"] input').click();fixture.detectChanges();
  }
  /** Click the actual submit action. */
  function click():void {fixture.nativeElement.querySelector('button[type="submit"]').click();fixture.detectChanges();}
  it('writes nothing on render or invalid submit',()=>{http.expectNone('/api/loans');click();http.expectNone('/api/loans');expect(fixture.nativeElement.textContent).toContain('Type is required.');});
  it('disables double click and replaces form with pending receipt and read-only rail',()=>{
    ready();click();const post=http.expectOne('/api/loans');expect(post.request.method).toBe('POST');expect(post.request.body.type).toBe(2);expect(post.request.body.loanAmount).toBeUndefined();
    expect(fixture.nativeElement.querySelector('button[type="submit"]').disabled).toBeTrue();click();http.expectNone('/api/loans');expect(fixture.nativeElement.textContent).toContain('Submitting loan request');
    post.flush({loanRef:'GRL-20261117-000001',loanId:'LN7000001',status:'LOAN_CREATED',amount:50000,type:2,tradeDate:'2026-11-17',releaseDate:null,correlationId:'original',messages:[]});fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('form')).toBeNull();const receipt=fixture.nativeElement.querySelector('gr-loan-receipt');
    for(const text of ['LN7000001','GRL-20261117-000001','Jordan Avery','GR1000001','$50,000.00','11/17/2026','LOAN_CREATED','Disbursement is pending','original'])expect(receipt.textContent).toContain(text);
    expect(receipt.textContent).not.toContain('Disbursement has been initiated');expect(receipt.querySelector('[aria-label="Request summary"]')).not.toBeNull();
    expect(receipt.querySelector('a').getAttribute('href')).toBe('/contracts/GR1000001');expect(receipt.querySelectorAll('a')[1].getAttribute('href')).toBe('/search');
    http.expectNone(r=>r.url.startsWith('/api/loans/'));
  });
  it('shows held identifiers without pretending a loan ID was issued',()=>{
    ready();click();http.expectOne('/api/loans').flush({loanRef:'GRL-20261125-000002',loanId:null,status:'HELD_BLACKOUT',amount:50000,type:2,tradeDate:'2026-12-02',releaseDate:'2026-12-01',correlationId:'hold',messages:[]});fixture.detectChanges();
    const receipt=fixture.nativeElement.querySelector('gr-loan-receipt');expect(receipt.textContent).toContain('accepted and held for blackout');expect(receipt.textContent).toContain('Not issued');expect(receipt.textContent).toContain('12/02/2026');expect(receipt.querySelector('.warning')).not.toBeNull();http.expectNone(r=>r.url.startsWith('/api/loans/'));
  });
  for(const status of [400,409,422,504,0])it(`retains editable form and correlation after ${status} and retries same UUID`,()=>{
    ready();click();const post=http.expectOne('/api/loans'),id=post.request.body.clientRequestId;
    if(status===0)post.error(new ProgressEvent('error'));else post.flush({correlationId:'failure',messages:[{code:status===409?'MSG-19':'SETUP_REJECTED',field:null,text:status===409?'Matching request was not submitted.':'The recordkeeping platform rejected this request.'}]},{status,statusText:'Failure',headers:{'X-Correlation-Id':'failure'}});
    fixture.detectChanges();expect(fixture.nativeElement.querySelector('form')).not.toBeNull();expect(fixture.nativeElement.querySelector('button[type="submit"]').disabled).toBeFalse();expect(fixture.nativeElement.querySelector('.alert.error')).not.toBeNull();
    if(status!==0)expect(fixture.nativeElement.textContent).toContain('failure');
    click();const retry=http.expectOne('/api/loans');expect(retry.request.body.clientRequestId).toBe(id);retry.flush({correlationId:'failure',messages:[{code:'SETUP_REJECTED',text:'Original rejection'}]},{status:422,statusText:'Rejected'});fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('Original rejection');
  });
  it('cancels the pending subscription when the view is destroyed',()=>{ready();click();const post=http.expectOne('/api/loans');fixture.destroy();expect(post.cancelled).toBeTrue();});
});
