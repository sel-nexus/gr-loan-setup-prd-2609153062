/** Compose the Angular fourteen module entry with native forms, HTTP and Material controls. */
import { NgModule } from '@angular/core';
import { BrowserModule } from '@angular/platform-browser';
import { BrowserAnimationsModule } from '@angular/platform-browser/animations';
import { HTTP_INTERCEPTORS, HttpClientModule } from '@angular/common/http';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { ApiInterceptor } from './core/api.interceptor';
import { ShellComponent } from './shell/shell.component';
import { AppComponent } from './app.component';
import { LoginComponent } from './shell/login.component';
import { SearchComponent } from './shell/search.component';
import { InquiryComponent } from './shell/inquiry.component';
import { MatSelectModule } from '@angular/material/select';
import { MatRadioModule } from '@angular/material/radio';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialogModule } from '@angular/material/dialog';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { LoanFormComponent, DiscardLoanDialogComponent } from './loan/loan-form.component';
import { ReceiptComponent } from './loan/receipt.component';
import { ContextComponent } from './loan/context.component';
import { AppRoutingModule } from './app-routing.module';
@NgModule({ declarations: [AppComponent, LoginComponent, ShellComponent, SearchComponent, InquiryComponent, ContextComponent, ReceiptComponent, LoanFormComponent, DiscardLoanDialogComponent], imports: [BrowserModule, BrowserAnimationsModule, HttpClientModule, ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule, MatTooltipModule, MatSelectModule, MatRadioModule, MatDatepickerModule, MatCheckboxModule, MatDialogModule, AppRoutingModule], providers: [{ provide: HTTP_INTERCEPTORS, useClass: ApiInterceptor, multi: true }], bootstrap: [AppComponent] })
export class AppModule {}
