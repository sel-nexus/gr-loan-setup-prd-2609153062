/** Verify server-only dates, accessible warning chip, safe errors and one-context-read wiring. */
import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { RouterTestingModule } from '@angular/router/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { BehaviorSubject } from 'rxjs';
import { BusinessDate } from '../core/business-date.service';
import { AuthService } from '../core/auth.service';
import { LoginComponent } from '../shell/login.component';
import { ShellComponent } from '../shell/shell.component';
import { ContextComponent } from './context.component';
const active: BusinessDate={businessDate:'2026-11-25',now:'2026-11-25T16:05:00-05:00',zone:'America/New_York',blackoutActive:true,blackoutReleaseDate:'2026-12-01',correlationId:'calendar-proof'};
describe('Authoritative calendar display', () => {
  let http: HttpTestingController;
  beforeEach(async () => {
    await TestBed.configureTestingModule({declarations:[LoginComponent,ShellComponent,ContextComponent],imports:[HttpClientTestingModule,RouterTestingModule,NoopAnimationsModule,ReactiveFormsModule,MatButtonModule,MatIconModule,MatTooltipModule,MatFormFieldModule,MatInputModule]}).compileComponents();
    http=TestBed.inject(HttpTestingController);
  });
  afterEach(()=>http.verify());
  /** Restore service identity through its real HTTP client. */
  function authenticate(): void {TestBed.inject(AuthService).me().subscribe();http.expectOne('/api/auth/me').flush({userId:'ana.analyst',displayName:'Ana Analyst',roles:['PORTAL_VIEW','LOAN_SETUP']});}
  it('renders login date from CSRF bootstrap with loading and no protected date call', () => {
    const fixture=TestBed.createComponent(LoginComponent);fixture.detectChanges();expect(fixture.nativeElement.querySelector('.business-date').textContent).toContain('Loading business date');
    const request=http.expectOne('/api/auth/csrf');expect(request.request.method).toBe('GET');expect(request.request.headers.get('X-Correlation-Id')).toMatch(/^[a-f0-9-]{36}$/);request.flush({businessDate:'2027-01-01',token:'token'});
    http.expectOne('/api/auth/me').flush({},{status:401,statusText:'Unauthorized'});fixture.detectChanges();expect(fixture.nativeElement.querySelector('.business-date').textContent).toContain('01/01/2027 · America/New_York');http.expectNone('/api/business-date');fixture.destroy();
  });
  it('shows safe login date failure and retry without browser fallback', () => {
    const fixture=TestBed.createComponent(LoginComponent);fixture.detectChanges();http.expectOne('/api/auth/csrf').flush({private:'never render'},{status:500,statusText:'Failed'});http.expectOne('/api/auth/me').flush({},{status:401,statusText:'Unauthorized'});fixture.detectChanges();
    const date=fixture.nativeElement.querySelector('.business-date');expect(date.textContent).toContain('Business date unavailable.');expect(date.textContent).not.toContain('never render');date.querySelector('button').click();http.expectOne('/api/auth/csrf').flush({businessDate:'2026-12-02'});fixture.detectChanges();expect(date.textContent).toContain('12/02/2026');fixture.destroy();
  });
  it('does not fabricate a missing bootstrap date', () => {
    const fixture=TestBed.createComponent(LoginComponent);fixture.detectChanges();http.expectOne('/api/auth/csrf').flush({token:'token'});http.expectOne('/api/auth/me').flush({},{status:401,statusText:'Unauthorized'});fixture.detectChanges();expect(fixture.nativeElement.querySelector('.business-date').textContent).toContain('Business date unavailable.');fixture.destroy();
  });
  it('renders exact shell date and icon/text warning from authenticated response', () => {
    authenticate();const fixture=TestBed.createComponent(ShellComponent);fixture.detectChanges();expect(fixture.nativeElement.querySelector('header').textContent).toContain('Loading business date');
    const request=http.expectOne('/api/business-date');expect(request.request.method).toBe('GET');expect(request.request.headers.has('X-Correlation-Id')).toBeTrue();request.flush(active);fixture.detectChanges();expect(fixture.nativeElement.querySelector('.header-date').textContent).toBe('Business Date 11/25/2026');
    const chip=fixture.nativeElement.querySelector('.blackout-chip');expect(chip.textContent).toContain('Blackout — releases 12/01/2026');expect(chip.querySelector('mat-icon').textContent).toBe('warning');expect(chip.getAttribute('role')).toBe('status');expect(getComputedStyle(chip).backgroundColor).toBe('rgb(252, 247, 214)');expect(getComputedStyle(chip).color).toBe('rgb(145, 104, 1)');
    fixture.componentInstance.refreshDate();http.expectOne('/api/business-date').flush({...active,businessDate:'2026-12-02',blackoutActive:false,blackoutReleaseDate:null});fixture.detectChanges();expect(fixture.nativeElement.querySelector('.blackout-chip')).toBeNull();expect(fixture.nativeElement.querySelector('.header-date').textContent).toContain('12/02/2026');fixture.destroy();
  });
  it('clears stale shell dates on failed refresh then recovers by retry', () => {
    authenticate();const fixture=TestBed.createComponent(ShellComponent);fixture.detectChanges();http.expectOne('/api/business-date').flush(active);fixture.detectChanges();fixture.componentInstance.refreshDate();http.expectOne('/api/business-date').error(new ProgressEvent('error'));fixture.detectChanges();expect(fixture.nativeElement.querySelector('.header-date')).toBeNull();expect(fixture.nativeElement.querySelector('.blackout-chip')).toBeNull();expect(fixture.nativeElement.querySelector('header').textContent).toContain('Business date unavailable.');
    fixture.nativeElement.querySelector('header button').click();http.expectOne('/api/business-date').flush(active);fixture.detectChanges();expect(fixture.nativeElement.querySelector('.header-date')).not.toBeNull();fixture.destroy();
  });
  it('updates shell from one Loan context snapshot without a separate date call', () => {
    authenticate();spyOnProperty(TestBed.inject(Router),'url','get').and.returnValue('/contracts/GR1000001/loan');
    const shell=TestBed.createComponent(ShellComponent);shell.detectChanges();const route=TestBed.inject(ActivatedRoute);Object.defineProperty(route,'paramMap',{value:new BehaviorSubject(convertToParamMap({contractNumber:'GR1000001'}))});
    const context=TestBed.createComponent(ContextComponent);context.detectChanges();http.expectOne('/api/contracts/GR1000001/loan-context').flush({contract:{contractNumber:'GR1000001',product:'403(b)',ownerName:'Jordan Avery',annuitantName:'Jordan Avery',tpaName:'Northwind TPA',ownerSsnMasked:'***-**-4821'},eligibility:{eligible:true,reason:null},quote:null,planRules:null,owner:{name:'Jordan Avery',address1:'100 Main Street',address2:'Suite 200',city:'Hartford',state:'CT',zip:'06103',validAddress:true},businessDate:'2026-11-25',blackout:{active:true,releaseDate:'2026-12-01',tradeDate:'2026-12-02'}});
    context.detectChanges();shell.detectChanges();expect(shell.nativeElement.querySelector('.blackout-chip').textContent).toContain('12/01/2026');expect(context.nativeElement.querySelector('.alert.warning').textContent).toContain('Trade date has been set to 12/02/2026.');expect(context.nativeElement.querySelector('.dates').textContent).toContain('Business Date 11/25/2026');http.expectNone('/api/business-date');http.expectNone('/api/contracts/GR1000001/loan-context');context.destroy();shell.destroy();
  });
});
