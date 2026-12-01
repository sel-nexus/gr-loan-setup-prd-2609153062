/** Edit the core loan request using one parent-owned context snapshot. */
import { Component, Input, Output, EventEmitter, OnChanges, OnDestroy, ElementRef, Injectable } from '@angular/core';
import { FormControl, FormGroup } from '@angular/forms';
import { ErrorStateMatcher } from '@angular/material/core';
import { DateAdapter, MAT_DATE_FORMATS } from '@angular/material/core';
import { Subscription } from 'rxjs';
import { LoanContext } from '../shell/contract-api.service';
import { ApiMessage } from '../core/messages';
import { LoanSubmitRequest } from './loan-api.service';
import { cents, coreMessages, coreValidator, derive, OVERRIDE_REASONS, isoDate, daysInMonth, ordinal, validTradeDate } from './loan-validators';

@Injectable()
/** Adapt Material's datepicker to ISO civil strings, without a local clock or timezone. */
export class TradeDateAdapter extends DateAdapter<string> {
  suppliedToday = '0001-01-01';
  /** Extract a civil year. */
  getYear(d: string): number { return Number(d.slice(0,4)); }
  /** Extract a zero-based month. */
  getMonth(d: string): number { return Number(d.slice(5,7))-1; }
  /** Extract a day of month. */
  getDate(d: string): number { return Number(d.slice(8,10)); }
  /** Calculate weekday independently of container and browser timezones. */
  getDayOfWeek(d: string): number { return ((ordinal(d)+4)%7+7)%7; }
  /** Supply the English month labels. */
  getMonthNames(style: 'long' | 'short' | 'narrow'): string[] {
    const names = ['January','February','March','April','May','June','July','August','September','October','November','December'];
    return style === 'long' ? names : names.map(n => n.slice(0,style === 'short' ? 3 : 1));
  }
  /** Supply day-of-month labels. */
  getDateNames(): string[] { return Array.from({length:31},(_,i)=>String(i+1)); }
  /** Supply English weekday labels. */
  getDayOfWeekNames(style: 'long' | 'short' | 'narrow'): string[] {
    const names=['Sunday','Monday','Tuesday','Wednesday','Thursday','Friday','Saturday'];
    return style === 'long' ? names : names.map(n=>n.slice(0,style === 'short' ? 3 : 1));
  }
  /** Format a year label. */
  getYearName(d: string): string { return d.slice(0,4); }
  /** Keep the supplied US calendar start. */
  getFirstDayOfWeek(): number { return 0; }
  /** Return the actual civil month length. */
  getNumDaysInMonth(d: string): number { return daysInMonth(this.getYear(d),this.getMonth(d)); }
  /** Preserve immutable date strings. */
  clone(d: string): string { return d; }
  /** Construct only valid civil dates. */
  createDate(y: number,m: number,d: number): string {
    const value=`${String(y).padStart(4,'0')}-${String(m+1).padStart(2,'0')}-${String(d).padStart(2,'0')}`;
    if (!isoDate(value)) throw Error('Invalid trade date.');
    return value;
  }
  /** Use the parent-supplied business date, never the browser's current time. */
  today(): string { return this.suppliedToday; }
  /** Parse the exact display format or an ISO string. */
  parse(value: unknown): string | null {
    if (isoDate(value)) return value;
    if (typeof value !== 'string' || !/^\d{2}\/\d{2}\/\d{4}$/.test(value)) return null;
    const [m,d,y]=value.split('/'); const iso=`${y}-${m}-${d}`;
    return isoDate(iso) ? iso : null;
  }
  /** Render the required US display date or month/year calendar heading. */
  format(d: string, display: string): string {
    return display === 'month' ? `${this.getMonthNames('long')[this.getMonth(d)]} ${this.getYear(d)}` : `${d.slice(5,7)}/${d.slice(8,10)}/${d.slice(0,4)}`;
  }
  /** Shift civil years with leap-day clamping. */
  addCalendarYears(d: string,n: number): string { return this.addCalendarMonths(d,n*12); }
  /** Shift civil months with day clamping. */
  addCalendarMonths(d: string,n: number): string {
    const months=this.getYear(d)*12+this.getMonth(d)+n, y=Math.floor(months/12), m=((months%12)+12)%12;
    return this.createDate(y,m,Math.min(this.getDate(d),daysInMonth(y,m)));
  }
  /** Shift calendar days through actual month lengths. */
  addCalendarDays(d: string,n: number): string {
    let y=this.getYear(d),m=this.getMonth(d),day=this.getDate(d)+n;
    while(day>daysInMonth(y,m)) { day-=daysInMonth(y,m); if(++m===12) {m=0;y++;} }
    while(day<1) { if(--m<0) {m=11;y--;} day+=daysInMonth(y,m); }
    return this.createDate(y,m,day);
  }
  /** Preserve the request's ISO date. */
  toIso8601(d: string): string { return d; }
  /** Recognize civil strings rather than browser Date instances. */
  isDateInstance(d: unknown): boolean { return typeof d === 'string'; }
  /** Reject invalid civil dates. */
  isValid(d: string): boolean { return isoDate(d); }
  /** Provide Material's invalid-date sentinel. */
  invalid(): string { return ''; }
  /** Read prefilled ISO values without converting timezone. */
  override deserialize(value: unknown): string | null { return this.parse(value); }
}
@Component({ selector: 'gr-loan-form', templateUrl: './loan-form.component.html',
  providers: [{provide:DateAdapter,useClass:TradeDateAdapter},{provide:MAT_DATE_FORMATS,useValue:{parse:{dateInput:'input'},display:{dateInput:'input',monthYearLabel:'month',dateA11yLabel:'input',monthYearA11yLabel:'month'}}}],
  styles: [`
    :host { display:block; } .workspace { display:grid; grid-template-columns:minmax(0,1fr) 32%; gap:24px; }
    .panel, .inset { border:1px solid var(--divider); padding:24px; margin:20px 0; background:var(--page); }
    .grid { display:grid; grid-template-columns:1fr 1fr; gap:20px; } h2 { font:500 20px Roboto,Arial,sans-serif; }
    mat-label, .radio-label { color:var(--primary); } mat-radio-button { margin-right:16px; }
    .actions { position:sticky; bottom:0; display:flex; align-items:center; gap:16px; padding:16px; background:var(--page); border-top:1px solid var(--divider); }
    .actions .primary-action { width:auto; margin:0; } .rail { align-self:start; } dl { margin:0; } dt { margin-top:16px; } dd { margin:0; font-weight:500; }
    .field-error { color:var(--error); } .summary { color:var(--navy); }
  `] })
/** Clear conditional inputs and emit only a core-valid draft; never pretend a loan was created. */
export class LoanFormComponent implements OnChanges, OnDestroy {
  @Input() context!: LoanContext;
  @Output() validatedRequest = new EventEmitter<LoanSubmitRequest>();
  readonly reasons = OVERRIDE_REASONS;
  /** Let Material show shared group errors on the corresponding touched field. */
  readonly errorMatcher: ErrorStateMatcher = { isErrorState: control => {
    const field = Object.keys(this.form.controls).find(key => this.form.get(key) === control);
    return !!field && !!this.error(field);
  } };
  readonly clientRequestId = crypto.randomUUID();
  form = new FormGroup({
    tradeDate:new FormControl(''), type:new FormControl<number | null>(null), loanAmount:new FormControl(''), loanAmountConfirm:new FormControl(''),
    interestRate:new FormControl(''), interestOverrideReason:new FormControl(''), payrollDeduction:new FormControl(false), autoTransfer:new FormControl(true),
    loanUse:new FormControl('FIVE_YEAR'), years:new FormControl(''), confirmationHandling:new FormControl('0')
  });
  attempted = false;
  draftValidated = false;
  private subscription?: Subscription;
  /** Inject only local element focus and the civil-date adapter, never context HTTP. */
  constructor(private readonly element: ElementRef<HTMLElement>, private readonly adapter: DateAdapter<string>) {}
  /** Reset the form when the parent supplies a different authoritative contract snapshot. */
  ngOnChanges(): void {
    this.subscription?.unsubscribe();
    (this.adapter as TradeDateAdapter).suppliedToday=this.context.businessDate;
    this.form.enable({emitEvent:false});
    this.form.reset({tradeDate:this.context.blackout.tradeDate,type:null,loanAmount:'',loanAmountConfirm:'',
      interestRate:this.context.planRules?.defaultInterestRate.toFixed(2) ?? '',interestOverrideReason:'',payrollDeduction:false,autoTransfer:true,loanUse:'FIVE_YEAR',years:'',confirmationHandling:'0'}, {emitEvent:false});
    this.form.setValidators(coreValidator(this.context));
    this.attempted=false; this.draftValidated=false;
    if (!this.context.eligibility.eligible || !this.context.planRules) this.form.disable({emitEvent:false});
    this.sync();
    this.subscription=this.form.valueChanges.subscribe(()=>{this.draftValidated=false;this.sync();});
  }
  /** Clear and disable every hidden input, preserving no stale amount, reason or years. */
  private sync(): void {
    const hidden: { [key: string]: boolean }={loanAmount:this.form.controls.type.value!==0,loanAmountConfirm:this.form.controls.type.value!==0,
      interestOverrideReason:!this.changedRate,years:this.form.controls.loanUse.value!=='OTHER'};
    for (const key of Object.keys(hidden)) {
      const control=this.form.get(key)!;
      if (hidden[key]) {control.setValue('',{emitEvent:false});control.disable({emitEvent:false});}
      else if(this.context.eligibility.eligible && this.context.planRules) control.enable({emitEvent:false});
    }
    this.form.updateValueAndValidity({emitEvent:false});
  }
  /** Identify the visible rate reason using exact hundredths. */
  get changedRate(): boolean {
    const rate=cents(this.form.controls.interestRate.value);
    return rate!==null && !!this.context.planRules && rate!==Math.round(this.context.planRules.defaultInterestRate*100);
  }
  /** Derive valid repayment display without allowing analyst overrides. */
  get repayment(): ReturnType<typeof derive> { return derive(this.context.planRules?.loanType,this.form.controls.loanUse.value,this.form.controls.years.value); }
  /** Return the shared screen-order validation messages. */
  get messages(): ApiMessage[] { return coreMessages(this.form,this.context); }
  /** Expose readiness honestly while full submission remains unavailable. */
  get readiness(): string { return this.messages[0]?.text ?? 'Core fields ready. Submission is not available yet.'; }
  /** Return only touched or submitted inline errors for a field. */
  error(field: string): string {
    return this.attempted || this.form.get(field)?.touched ? this.messages.find(m=>m.field===field)?.text ?? '' : '';
  }
  /** Match Material calendar choices to the supplied date window. */
  dateFilter = (value: string | null): boolean => validTradeDate(value,this.context);
  /** Format accepted amount entry on blur without rounding invalid precision. */
  blurAmount(field: 'loanAmount' | 'loanAmountConfirm'): void {
    const control=this.form.controls[field], value=cents(control.value);
    control.markAsTouched();
    if(value!==null) control.setValue(new Intl.NumberFormat('en-US',{style:'currency',currency:'USD'}).format(value/100));
  }
  /** Validate and focus the first failing field; a valid click emits a draft, not an HTTP request. */
  submit(): void {
    this.attempted=true; this.form.markAllAsTouched();this.form.updateValueAndValidity();
    if (!this.context.eligibility.eligible || !this.context.owner.validAddress) return;
    const first=this.messages[0];
    if(first) {this.element.nativeElement.querySelector<HTMLElement>(`[data-field="${first.field}"] input, [data-field="${first.field}"] mat-select, [data-field="${first.field}"] mat-radio-button input`)?.focus();return;}
    this.validatedRequest.emit(this.request()); this.draftValidated=true;
  }
  /** Serialize conditional core inputs with the public API names and explicit UI defaults. */
  request(): LoanSubmitRequest {
    const v=this.form.getRawValue();
    const request: LoanSubmitRequest={clientRequestId:this.clientRequestId,contractNumber:this.context.contract.contractNumber,
      tradeDate:v.tradeDate!,type:v.type as 0 | 2,interestRate:cents(v.interestRate)!/100,payrollDeduction:v.payrollDeduction!,autoTransfer:v.autoTransfer!,
      loanUse:v.loanUse as LoanSubmitRequest['loanUse'],confirmationHandling:v.confirmationHandling!,otherDeduction:{apply:false},checkStatus:'PRINT'};
    if(v.type===0) {request.loanAmount=cents(v.loanAmount)!/100;request.loanAmountConfirm=cents(v.loanAmountConfirm)!/100;}
    if(this.changedRate) request.interestOverrideReason=v.interestOverrideReason!;
    if(v.loanUse==='OTHER') request.years=Number(v.years);
    return request;
  }
  /** Stop reactive work when the parent replaces the context or leaves Loan. */
  ngOnDestroy(): void { this.subscription?.unsubscribe(); }
}
