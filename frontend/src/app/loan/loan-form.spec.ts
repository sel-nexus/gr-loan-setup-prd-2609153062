/** Exercise rendered core loan controls, real context HTTP and emitted draft boundaries. */
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { FormGroup, FormControl } from '@angular/forms';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { of } from 'rxjs';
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
describe('Core Loan request rendered in actual parent context',()=>{
  let fixture: ComponentFixture<ContextComponent>, http: HttpTestingController, form: LoanFormComponent;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule],providers:[{provide:ActivatedRoute,useValue:{paramMap:of(convertToParamMap({contractNumber:'GR1000001'}))}}]}).compileComponents();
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
  it('renders exact defaults, one quote, date and derived inset with no second context or submission HTTP',async()=>{
    open();await fixture.whenStable();fixture.detectChanges();for(const label of ['Transaction Trade Date','Select Type','Interest Rate (%)','Payroll Deduction','Auto Transfer','Loan Type','5 Year Loan','Confirmation Handling','Derived from plan and term','Payment Frequency','Repay Option','# of Payments']) expect(fixture.nativeElement.textContent).toContain(label);
    expect(fixture.nativeElement.querySelectorAll('[aria-label="Loan quote"]').length).toBe(1);
    expect(fixture.nativeElement.querySelector('[data-field="tradeDate"] input').value).toBe('11/17/2026');
    expect(fixture.nativeElement.querySelector('[data-field="interestRate"] input').value).toBe('7.50');
    expect(fixture.nativeElement.querySelector('[data-field="loanAmount"]')).toBeNull();
    expect(form.repayment?.payments).toBe(60);fixture.detectChanges();http.expectNone('/api/loans');http.expectNone('/api/business-date');
  });
  it('announces readiness, focuses first invalid select, then compares dual currency entry on blur',()=>{
    open();submit();expect(document.activeElement?.tagName.toLowerCase()).toBe('mat-select');expect(fixture.nativeElement.textContent).toContain('Type is required.');
    select('type','0 – Prorated across all available funds');input('loanAmount','999.99');input('loanAmountConfirm','1000');
    expect(fixture.nativeElement.textContent).toContain('Loan amount is below the plan minimum of $1,000.00.');
    expect(fixture.nativeElement.textContent).toContain('Loan amounts do not match. Re-enter the amount.');submit();
    expect(document.activeElement).toBe(fixture.nativeElement.querySelector('[data-field="loanAmount"] input'));
    input('loanAmount','50000.01');expect(form.readiness).toContain('maximum available of $50,000.00');
  });
  it('emits an exact core-valid Type Zero draft and clears all stale amounts when switching to Type Two',()=>{
    open();select('type','0 – Prorated across all available funds');input('loanAmount','10000.01');input('loanAmountConfirm','10000.01');
    fixture.nativeElement.querySelector('[data-field="spousalApprovalReceived"] input').click();fixture.detectChanges();
    let request: LoanSubmitRequest | undefined;form.validatedRequest.subscribe(v=>request=v);submit();
    expect(request!.loanAmount).toBe(10000.01);expect(request!.loanAmountConfirm).toBe(10000.01);expect(request!.tradeDate).toBe('2026-11-17');expect(request!.type).toBe(0);
    expect(request!.payrollDeduction).toBeFalse();expect(request!.autoTransfer).toBeTrue();expect(request!.clientRequestId).toMatch(/^[0-9a-f-]{36}$/);
    const post=http.expectOne('/api/loans');expect(post.request.method).toBe('POST');expect(post.request.body).toEqual(request!);post.flush({messages:[{code:'SETUP_REJECTED',text:'Rejected'}],correlationId:'proof'},{status:422,statusText:'Rejected'});fixture.detectChanges();
    select('type','2 – Maximum available');submit();http.expectOne('/api/loans').flush({messages:[{code:'SETUP_REJECTED',text:'Rejected'}],correlationId:'proof'},{status:422,statusText:'Rejected'});fixture.detectChanges();expect(request!.type).toBe(2);expect('loanAmount' in request!).toBeFalse();expect('loanAmountConfirm' in request!).toBeFalse();
    expect(fixture.nativeElement.querySelector('[data-field="loanAmount"]')).toBeNull();select('type','0 – Prorated across all available funds');
    expect(fixture.nativeElement.querySelector('[data-field="loanAmount"] input').value).toBe('');http.expectNone('/api/loans');
  });
  it('disables confirmation paste only, and rejects excess precision rather than rounding',()=>{
    open();select('type','0 – Prorated across all available funds');const confirm=fixture.nativeElement.querySelector('[data-field="loanAmountConfirm"] input');
    const paste=new Event('paste',{cancelable:true});confirm.dispatchEvent(paste);expect(paste.defaultPrevented).toBeTrue();
    input('loanAmount','1000.001');expect(form.readiness).toBe('Loan Amount ($) is required.');expect(fixture.nativeElement.querySelector('[data-field="loanAmount"] input').value).toBe('1000.001');
  });
  it('requires allowlisted override reason and clears it when returning to default',()=>{
    open();fixture.nativeElement.querySelector('[data-field="spousalApprovalReceived"] input').click();fixture.detectChanges();select('type','2 – Maximum available');input('interestRate','8.00');expect(fixture.nativeElement.querySelector('[data-field="interestOverrideReason"]')).not.toBeNull();
    submit();expect(fixture.nativeElement.textContent).toContain('A reason is required when overriding the default.');
    for(const reason of ['Plan amendment','Rate error','Management approval','Other']) {select('interestOverrideReason',reason);expect(form.messages).toEqual([]);}
    input('interestRate','7.50');expect(fixture.nativeElement.querySelector('[data-field="interestOverrideReason"]')).toBeNull();expect(form.request().interestOverrideReason).toBeUndefined();
    for(const bad of ['0','25.01','7.501','<script>']) {input('interestRate',bad);expect(form.readiness).toContain('Enter an interest rate');}
  });
  it('recalculates Other and residential repayment, then clears hidden years',()=>{
    open();select('loanUse','Other');for(const [years,count] of [['1',12],['5',60]] as const) {input('years',years);expect(form.repayment?.payments).toBe(count);}
    for(const value of ['0','6','1.5','-1','<script>']) {input('years',value);expect(form.repayment).toBeNull();}
    select('loanUse','10 Year Loan (residential)');expect(form.repayment?.payments).toBe(120);expect(form.request().years).toBeUndefined();select('loanUse','Other');expect(fixture.nativeElement.querySelector('[data-field="years"] input').value).toBe('');
  });
  it('derives Standard quarterly repayment from the server, never a client plan control',()=>{
    open({...context,planRules:{...context.planRules!,loanType:'STANDARD',defaultInterestRate:8}});expect(form.repayment?.payments).toBe(20);expect(form.repayment?.frequency).toBe('Quarterly');expect(form.repayment?.option).toBe(2);
  });
  it('validates supplied date bounds and forced blackout date with a read-only datepicker',()=>{
    open({...context,blackout:{active:true,releaseDate:'2026-12-01',tradeDate:'2026-12-02'}});expect(fixture.nativeElement.querySelector('[data-field="tradeDate"] input').readOnly).toBeTrue();
    expect(fixture.nativeElement.querySelector('[data-field="tradeDate"] input').value).toBe('12/02/2026');expect(form.dateFilter('2026-12-03')).toBeFalse();
  });
  it('does not render an editable form for ineligible context and preserves disabled Submit',()=>{
    open({...context,eligibility:{eligible:false,reason:'maximum outstanding loans reached'}});expect(form).toBeUndefined();expect(fixture.nativeElement.querySelector('button[disabled]')).not.toBeNull();
  });
});
describe('Core decimal, civil date and repayment negative boundaries',()=>{
  it('parses exact cents and rejects nonfinite, exponent and security input',()=>{
    expect(cents('$12,345.67')).toBe(1234567);expect(cents('0.01')).toBe(1);
    for(const value of ['','1.001','NaN','Infinity','1e4','<script>','900719925474099100','1,0,0','1,000.001']) expect(cents(value)).toBeNull();
  });
  it('enforces calendar endpoints, weekends and exchange holidays from supplied context',()=>{
    for(const date of ['2026-09-18','2026-12-17']) expect(validTradeDate(date,context)).toBeTrue();
    for(const date of ['2026-09-17','2026-12-18','2026-11-26','2026-11-21','2026-02-30','11/17/2026']) expect(validTradeDate(date,context)).toBeFalse();
  });
  it('rejects unsupported plan and every invalid term without a fallback count',()=>{
    expect(derive('BAD','FIVE_YEAR',null)).toBeNull();for(const years of ['0','6','1.5','']) expect(derive('ENHANCED','OTHER',years)).toBeNull();
    for(let y=1;y<=5;y++) expect(derive('STANDARD','OTHER',String(y))?.payments).toBe(y*4);
  });
  it('adapts civil calendar leap days, month boundaries and display without browser current time',()=>{
    const adapter=new TradeDateAdapter();adapter.suppliedToday='2026-11-17';expect(adapter.today()).toBe('2026-11-17');
    expect(adapter.parse('11/17/2026')).toBe('2026-11-17');expect(adapter.parse('02/30/2026')).toBeNull();
    expect(adapter.addCalendarDays('2026-12-31',1)).toBe('2027-01-01');expect(adapter.addCalendarDays('2027-01-01',-1)).toBe('2026-12-31');
    expect(adapter.addCalendarYears('2024-02-29',1)).toBe('2025-02-28');expect(adapter.format('2026-11-17','input')).toBe('11/17/2026');
  });
  it('supplies exact long, short and narrow month and weekday labels',()=>{
    const adapter=new TradeDateAdapter();
    expect(adapter.getMonthNames('long')).toEqual(['January','February','March','April','May','June','July','August','September','October','November','December']);
    expect(adapter.getMonthNames('short')).toEqual(['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec']);
    expect(adapter.getMonthNames('narrow')).toEqual(['J','F','M','A','M','J','J','A','S','O','N','D']);
    expect(adapter.getDayOfWeekNames('long')).toEqual(['Sunday','Monday','Tuesday','Wednesday','Thursday','Friday','Saturday']);
    expect(adapter.getDayOfWeekNames('short')).toEqual(['Sun','Mon','Tue','Wed','Thu','Fri','Sat']);
    expect(adapter.getDayOfWeekNames('narrow')).toEqual(['S','M','T','W','T','F','S']);
    expect(adapter.format('2026-11-17','month')).toBe('November 2026');
  });
  it('constructs valid civil dates and throws for invalid year, month and day',()=>{
    const adapter=new TradeDateAdapter();
    expect(adapter.createDate(2024,1,29)).toBe('2024-02-29');expect(adapter.createDate(1,0,1)).toBe('0001-01-01');
    for(const [year,month,day] of [[2026,1,29],[2026,-1,1],[2026,12,1],[2026,0,0],[2026,3,31],[0,0,1],[10000,0,1]]) {
      expect(()=>adapter.createDate(year,month,day)).toThrowError('Invalid trade date.');
    }
  });
  it('parses ISO and display dates but rejects nonstrings, malformed display and impossible days',()=>{
    const adapter=new TradeDateAdapter();
    expect(adapter.parse('2024-02-29')).toBe('2024-02-29');expect(adapter.parse('02/29/2024')).toBe('2024-02-29');
    for(const value of [null,undefined,20261117,false,{},[],new Date(2026,10,17),'','1/17/2026','11/17/26','2026-02-29','02/29/2026','13/01/2026','11/00/2026','11/17/2026 extra']) {
      expect(adapter.parse(value)).withContext(String(value)).toBeNull();
    }
  });
});
