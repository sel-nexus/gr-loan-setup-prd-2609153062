/** Verify failed receipts refresh support outcomes without exposing replay controls. */
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { AppModule } from '../app.module';
import { ReceiptComponent } from './receipt.component';
import { LoanReceipt } from './loan-api.service';
const failed:LoanReceipt={loanRef:'GRL-20261117-000001',loanId:'LN7000001',status:'DISB_FAILED',amount:10000,type:0,tradeDate:'2026-11-17',releaseDate:null,correlationId:'original',messages:[]};
describe('Support outcome receipt refresh',()=>{
  let fixture:ComponentFixture<ReceiptComponent>,http:HttpTestingController;
  beforeEach(async()=>{
    await TestBed.configureTestingModule({imports:[AppModule,HttpClientTestingModule,NoopAnimationsModule]}).compileComponents();
    http=TestBed.inject(HttpTestingController);fixture=TestBed.createComponent(ReceiptComponent);
    fixture.componentInstance.receipt={...failed};
    fixture.componentInstance.context={contract:{contractNumber:'GR1000001',ownerName:'Jordan Avery'},planRules:{loanType:'ENHANCED'}} as any;
    fixture.componentInstance.request={interestRate:7.5,loanUse:'FIVE_YEAR',checkStatus:'PRINT'} as any;
    fixture.componentInstance.ngOnChanges();fixture.detectChanges();
  });
  afterEach(()=>{fixture.destroy();http.verify();});
  it('renders exact warning and no replay control or automatic request',fakeAsync(()=>{
    const alert=fixture.nativeElement.querySelector('.alert');expect(alert.classList.contains('warning')).toBeTrue();
    expect(alert.getAttribute('aria-live')).toBe('polite');
    expect(alert.textContent).toContain('Loan LN7000001 was created but the disbursement could not be initiated. Support has been alerted. Confirmation # GRL-20261117-000001.');
    expect(fixture.nativeElement.querySelector('button').textContent.trim()).toBe('Refresh status');
    expect(fixture.nativeElement.textContent.toLowerCase()).not.toContain('replay');tick(20000);http.expectNone('/api/loans/'+failed.loanRef);
  }));
  it('refreshes by GET after API replay and renders exact successful outcome',()=>{
    fixture.nativeElement.querySelector('button').click();fixture.detectChanges();expect(fixture.nativeElement.querySelector('button').disabled).toBeTrue();
    fixture.componentInstance.refresh();const request=http.expectOne('/api/loans/'+failed.loanRef);expect(request.request.method).toBe('GET');
    request.flush({...failed,status:'DISB_TRIGGERED',correlationId:'sam-replay'});fixture.detectChanges();
    const alert=fixture.nativeElement.querySelector('.alert');expect(alert.classList.contains('success')).toBeTrue();expect(alert.classList.contains('warning')).toBeFalse();
    expect(alert.textContent).toContain('Loan LN7000001 created. Disbursement has been initiated. Confirmation # GRL-20261117-000001.');
    expect(fixture.nativeElement.textContent).toContain('original');expect(fixture.nativeElement.querySelector('button')).toBeNull();http.expectNone(r=>r.method==='POST');
  });
  it('retains failure when the authoritative replay also failed',()=>{
    fixture.nativeElement.querySelector('button').click();http.expectOne('/api/loans/'+failed.loanRef).flush(failed);fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.alert').classList.contains('warning')).toBeTrue();expect(fixture.nativeElement.textContent).not.toContain('Disbursement has been initiated');expect(fixture.nativeElement.querySelector('button').disabled).toBeFalse();
  });
  for(const status of [403,404,500])it(`keeps warning on ${status} and permits a later refresh`,()=>{
    fixture.nativeElement.querySelector('button').click();http.expectOne('/api/loans/'+failed.loanRef).flush({messages:[]},{status,statusText:'Failure'});fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Unable to refresh status');expect(fixture.nativeElement.querySelector('.alert').classList.contains('warning')).toBeTrue();expect(fixture.nativeElement.querySelector('button').disabled).toBeFalse();
    fixture.nativeElement.querySelector('button').click();http.expectOne('/api/loans/'+failed.loanRef).flush({...failed,status:'DISB_TRIGGERED'});fixture.detectChanges();expect(fixture.nativeElement.textContent).not.toContain('Unable to refresh status');
  });
  it('cancels an in-flight refresh on destruction',()=>{
    fixture.nativeElement.querySelector('button').click();const request=http.expectOne('/api/loans/'+failed.loanRef);fixture.destroy();expect(request.cancelled).toBeTrue();
  });
  it('renders initially successful receipt without refresh or replay action',fakeAsync(()=>{
    fixture.componentInstance.receipt={...failed,status:'DISB_TRIGGERED'};fixture.componentInstance.ngOnChanges();fixture.detectChanges();expect(fixture.nativeElement.querySelector('.alert').classList.contains('success')).toBeTrue();expect(fixture.nativeElement.querySelector('button')).toBeNull();tick(20000);http.expectNone('/api/loans/'+failed.loanRef);
  }));
});
