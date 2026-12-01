/** Exercise rendered core loan controls, real context HTTP and emitted draft boundaries. */
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { FormGroup, FormControl } from '@angular/forms';
import { Router, ActivatedRoute, convertToParamMap } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { of } from 'rxjs';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { AppModule } from '../app.module';
import { ContextComponent } from './context.component';
import { LoanFormComponent, TradeDateAdapter } from './loan-form.component';
import { LoanContext } from '../shell/contract-api.service';
import { cents, derive, validTradeDate } from './loan-validators';
import { LoanSubmitRequest } from './loan-api.service';
const context: LoanContext = {
  contract:{contractNumber:'GR1000001',product:'403(b)',ownerName:'Jordan Avery',annuitantName:'Jordan Avery',tpaName:'Northwind TPA',ownerSsnMasked:'***-**-4821'},
  eligibility:{eligible:true,reason:null}, quote:{vestedBalance:120000,maximumAvailable:50000,minimumLoanAmount:1000,outstandingLoanCount:0,outstandingLoanBalance:0,highestBalanceLast12Months:0},
  planRules:{loanType:'ENHANCED',defaultInterestRate:7.5,erisaIndicator:'Y',employerApprovalRequired:false},
  owner:{name:'Jordan Avery',address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true},
  blackout:{active:false,releaseDate:null,tradeDate:'2026-11-17'},businessDate:'2026-11-17',correlationId:'proof'
};
describe('Complete Payee request rendered in actual parent context',()=>{
  let fixture: ComponentFixture<ContextComponent>, http: HttpTestingController, form: LoanFormComponent;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule,NoopAnimationsModule],providers:[{provide:ActivatedRoute,useValue:{paramMap:of(convertToParamMap({contractNumber:'GR1000001'}))}}]}).compileComponents();
    http=TestBed.inject(HttpTestingController);fixture=TestBed.createComponent(ContextComponent);fixture.detectChanges();
  });
  afterEach(()=>{fixture.destroy();http.verify();});
  /** Resolve the real context request once and render the child. */
  function open(value=context): void {
    const r=http.expectOne('/api/contracts/GR1000001/loan-context');expect(r.request.method).toBe('GET');r.flush(value);fixture.detectChanges();
    form=fixture.debugElement.query(By.directive(LoanFormComponent))?.componentInstance;
  }
  /** Type into a real input and deliver its input and blur events. */
  function input(field:string,value:string): void {
    const el=fixture.nativeElement.querySelector(`[data-field="${field}"] input`) as HTMLInputElement;
    el.value=value;el.dispatchEvent(new Event('input'));el.dispatchEvent(new Event('blur'));fixture.detectChanges();
  }
  /** Select through Material's rendered overlay, not component state. */
  function select(field:string,label:string): void {
    (fixture.nativeElement.querySelector(`[data-field="${field}"] mat-select`) as HTMLElement).click();fixture.detectChanges();
    const option=Array.from(document.querySelectorAll('mat-option')).find(el=>el.textContent?.trim()===label) as HTMLElement;
    expect(option).toBeDefined();option.click();fixture.detectChanges();
  }
  /** Click the real form submit button. */
  function submit(): void {fixture.nativeElement.querySelector('gr-loan-form button[type="submit"]').click();fixture.detectChanges();}
  /** Elect a real radio option. */
  function radio(field:string,index:number): void { fixture.nativeElement.querySelectorAll(`[data-field="${field}"] input`)[index].click();fixture.detectChanges(); }
  /** Tick a visible approval with the actual checkbox. */
  function approval(field='spousalApprovalReceived'): void {fixture.nativeElement.querySelector(`[data-field="${field}"] input`).click();fixture.detectChanges();}
  it('owns one exact read-only payee and never renders hidden policy inputs',()=>{
    open();expect(fixture.nativeElement.querySelectorAll('[aria-label="Pay to Owner"]').length).toBe(1);
    for(const text of ['Other Payee: 0 – Pay to Owner','Jordan Avery','100 Main Street','Suite 200','Hartford, CT 06103','Valid Address YES'])expect(fixture.nativeElement.querySelector('[aria-label="Pay to Owner"]').textContent).toContain(text);
    for(const name of ['upFrontInterest','otherPayee','payeeName','specialCheckHandling','sendAgentNotification'])expect(fixture.nativeElement.querySelector(`[formControlName="${name}"]`)).toBeNull();
    expect(form.request().otherDeduction).toEqual({apply:false});expect(form.request().employerApprovalReceived).toBeUndefined();
  });
  it('requires spousal evidence, announces the error and focuses the checkbox before emitting a good-order draft',()=>{
    open();select('type','2 – Maximum available');let request:LoanSubmitRequest|undefined;form.validatedRequest.subscribe(v=>request=v);
    submit();expect(request).toBeUndefined();expect(fixture.nativeElement.textContent).toContain('Spousal approval is required for this plan.');
    expect(document.activeElement).toBe(fixture.nativeElement.querySelector('[data-field="spousalApprovalReceived"] input'));
    approval();submit();expect(request!.spousalApprovalReceived).toBeTrue();expect(request!.employerApprovalReceived).toBeUndefined();expect(form.pending).toBeTrue();const post=http.expectOne('/api/loans');expect(post.request.method).toBe('POST');expect(post.request.body.spousalApprovalReceived).toBeTrue();post.flush({messages:[{code:'SETUP_REJECTED',text:'Rejected'}],correlationId:'proof'},{status:422,statusText:'Rejected'});fixture.detectChanges();
  });
  for(const erisa of ['N','E','', 'P']) it(`hides and omits spousal for ${erisa || 'blank'} and shows only the P plan note`,()=>{
    open({...context,planRules:{...context.planRules!,erisaIndicator:erisa,employerApprovalRequired:erisa==='P'}});
    expect(fixture.nativeElement.querySelector('[data-field="spousalApprovalReceived"]')).toBeNull();expect(form.request().spousalApprovalReceived).toBeUndefined();
    expect(fixture.nativeElement.textContent.includes('Plan is responsible for spousal approval.')).toBe(erisa==='P');
    select('type','2 – Maximum available');if(erisa==='P'){submit();expect(form.readiness).toBe('Employer approval is required for this plan.');approval('employerApprovalReceived');expect(form.request().employerApprovalReceived).toBeTrue();}
    expect(form.messages).toEqual([]);
  });
  it('disables invalid-address Submit and announces the authoritative mainframe instruction',()=>{
    open({...context,owner:{...context.owner,validAddress:false}});select('type','2 – Maximum available');approval();
    expect(fixture.nativeElement.querySelector('gr-loan-form button[type="submit"]').disabled).toBeTrue();expect(form.readiness).toContain('Owner address is not valid.');expect(fixture.nativeElement.querySelector('.status.invalid').textContent).toContain('Valid Address NO');
    let emitted=false;form.validatedRequest.subscribe(()=>emitted=true);form.submit();expect(emitted).toBeFalse();http.expectNone('/api/loans');
  });
  it('defaults enabled deduction to 35, validates exact boundaries and clears/omits disabled amount',()=>{
    open();select('type','0 – Prorated across all available funds');input('loanAmount','1000');input('loanAmountConfirm','1000');approval();radio('otherDeduction',1);
    expect(fixture.nativeElement.querySelector('[data-field="otherDeductionAmount"] input').value).toBe('35.00');expect(form.request().otherDeduction).toEqual({apply:true,amount:35});
    for(const bad of ['-0.01','1000','1000.01','0.001','NaN','1e2']){input('otherDeductionAmount',bad);expect(form.readiness).toBe('Other deduction must be 0.00 or more and less than the loan amount.');}
    for(const good of ['0.00','999.99']){input('otherDeductionAmount',good);expect(form.messages).toEqual([]);}
    radio('otherDeduction',0);expect(fixture.nativeElement.querySelector('[data-field="otherDeductionAmount"]')).toBeNull();expect(form.request().otherDeduction).toEqual({apply:false});radio('otherDeduction',1);expect(form.request().otherDeduction.amount).toBe(35);
    select('type','2 – Maximum available');input('otherDeductionAmount','50000');expect(form.readiness).toContain('Other deduction');input('otherDeductionAmount','49999.99');expect(form.messages).toEqual([]);
  });
  it('updates check summary and all confirmation-handling elections from rendered controls',()=>{
    open();radio('checkStatus',1);expect(form.request().checkStatus).toBe('HOLD');expect(fixture.nativeElement.querySelector('.rail').textContent).toContain('Hold');radio('checkStatus',0);expect(form.request().checkStatus).toBe('PRINT');
    for(const [value,label] of [['0','0 – No Suppression / No Redirect'],['1','1 – Suppress Confirmation'],['2','2 – Redirect Confirmation to TPA']]){select('confirmationHandling',label);expect(form.request().confirmationHandling).toBe(value);}
  });
  it('returns unchanged Cancel directly and asks for changed Cancel with focus restoration on Escape',fakeAsync(()=>{
    open();const navigate=spyOn(TestBed.inject(Router),'navigate').and.returnValue(Promise.resolve(true));const cancel=fixture.nativeElement.querySelector('gr-loan-form .actions button[type="button"]');
    cancel.click();tick();expect(navigate).toHaveBeenCalledWith(['/contracts','GR1000001']);expect(document.querySelector('mat-dialog-container')).toBeNull();navigate.calls.reset();
    select('type','2 – Maximum available');cancel.focus();cancel.click();fixture.detectChanges();tick(500);
    const dialog=document.querySelector('mat-dialog-container')!;expect(dialog.textContent).toContain('Discard this loan request?');expect(dialog.contains(document.activeElement)).toBeTrue();
    dialog.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',keyCode:27,bubbles:true}));tick(500);fixture.detectChanges();expect(document.querySelector('mat-dialog-container')).toBeNull();expect(document.activeElement).toBe(cancel);expect(navigate).not.toHaveBeenCalled();
    cancel.click();fixture.detectChanges();tick(500);(Array.from(document.querySelectorAll('mat-dialog-container button')).find(b=>b.textContent?.trim()==='Discard') as HTMLElement).click();tick(500);expect(navigate).toHaveBeenCalledWith(['/contracts','GR1000001']);
  }));
});
