/** Verify rendered status polling, bounded pending state and request cancellation. */
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { AppModule } from '../app.module';
import { ReceiptComponent } from './receipt.component';
import { LoanReceipt } from './loan-api.service';
const receipt:LoanReceipt={loanRef:'GRL-20261117-000001',loanId:'LN7000001',status:'LOAN_CREATED',amount:10000,type:0,tradeDate:'2026-11-17',releaseDate:null,correlationId:'original',messages:[]};
describe('Automatic trigger receipt',()=>{
  let fixture:ComponentFixture<ReceiptComponent>,http:HttpTestingController;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule,NoopAnimationsModule]}).compileComponents();
    http=TestBed.inject(HttpTestingController);fixture=TestBed.createComponent(ReceiptComponent);
    fixture.componentInstance.receipt={...receipt};
    fixture.componentInstance.context={contract:{contractNumber:'GR1000001',ownerName:'Jordan Avery'},planRules:{loanType:'ENHANCED'}} as any;
    fixture.componentInstance.request={interestRate:7.5,loanUse:'FIVE_YEAR',checkStatus:'PRINT'} as any;
  });
  afterEach(()=>{fixture.destroy();http.verify();});
  /** Start the same lifecycle used when a submitted receipt enters the parent template. */
  function start():void {fixture.componentInstance.ngOnChanges();fixture.detectChanges();}
  for(const status of ['DISB_TRIGGERED','DISB_FAILED'] as const)it(`polls after one second and stops with ${status} exact message and palette`,fakeAsync(()=>{
    start();tick(999);http.expectNone('/api/loans/'+receipt.loanRef);tick(1);
    const req=http.expectOne('/api/loans/'+receipt.loanRef);expect(req.request.method).toBe('GET');req.flush({...receipt,status,correlationId:'poll'});fixture.detectChanges();
    const alert=fixture.nativeElement.querySelector('.alert');expect(alert.classList.contains(status==='DISB_TRIGGERED'?'success':'warning')).toBeTrue();
    expect(alert.textContent).toContain(status==='DISB_TRIGGERED'?'Loan LN7000001 created. Disbursement has been initiated. Confirmation # GRL-20261117-000001.':'Loan LN7000001 was created but the disbursement could not be initiated. Support has been alerted. Confirmation # GRL-20261117-000001.');
    expect(fixture.nativeElement.textContent).toContain('original');tick(20000);http.expectNone('/api/loans/'+receipt.loanRef);
  }));
  it('polls at most fifteen seconds then truthfully allows one refresh',fakeAsync(()=>{
    start();for(let second=1;second<15;second++){tick(1000);http.expectOne('/api/loans/'+receipt.loanRef).flush(receipt);}
    tick(1000);fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('Disbursement is in progress');
    tick(5000);http.expectNone('/api/loans/'+receipt.loanRef);fixture.nativeElement.querySelector('button').click();fixture.detectChanges();
    const refresh=http.expectOne('/api/loans/'+receipt.loanRef);refresh.flush({...receipt,status:'DISB_TRIGGERED'});fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('Disbursement has been initiated');
  }));
  it('cancels an in-flight poll on destruction and never creates overlapping requests',fakeAsync(()=>{
    start();tick(1000);const req=http.expectOne('/api/loans/'+receipt.loanRef);tick(2000);http.expectNone('/api/loans/'+receipt.loanRef);fixture.destroy();expect(req.cancelled).toBeTrue();tick(20000);
  }));
  it('cancels unfinished request at the time limit',fakeAsync(()=>{
    start();tick(1000);const req=http.expectOne('/api/loans/'+receipt.loanRef);tick(14000);expect(req.cancelled).toBeTrue();fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('in progress');
  }));
  it('retains honest pending on network failure and refresh failure',fakeAsync(()=>{
    start();tick(1000);http.expectOne('/api/loans/'+receipt.loanRef).error(new ProgressEvent('error'));fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('Unable to refresh status');
    fixture.nativeElement.querySelector('button').click();http.expectOne('/api/loans/'+receipt.loanRef).error(new ProgressEvent('error'));fixture.detectChanges();expect(fixture.nativeElement.textContent).not.toContain('Disbursement has been initiated');tick(20000);
  }));
  for(const status of ['HELD_BLACKOUT','REJECTED','DISB_TRIGGERED','DISB_FAILED'] as const)it(`does not poll terminal ${status}`,fakeAsync(()=>{
    fixture.componentInstance.receipt={...receipt,status};start();tick(20000);http.expectNone('/api/loans/'+receipt.loanRef);
  }));
});
