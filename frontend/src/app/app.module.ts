/** Compose the Angular fourteen module entry with native forms, HTTP and Material controls. */
import { NgModule } from '@angular/core';
import { BrowserModule } from '@angular/platform-browser';
import { BrowserAnimationsModule } from '@angular/platform-browser/animations';
import { HttpClientModule } from '@angular/common/http';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { AppComponent } from './app.component';
import { LoginComponent } from './shell/login.component';
import { AppRoutingModule } from './app-routing.module';
@NgModule({ declarations: [AppComponent, LoginComponent], imports: [BrowserModule, BrowserAnimationsModule, HttpClientModule, ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule, AppRoutingModule], bootstrap: [AppComponent] })
export class AppModule {}
