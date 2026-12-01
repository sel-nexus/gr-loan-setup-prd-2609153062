/** Register only the meaningful login entry; later feature slices extend this route table. */
import { NgModule } from '@angular/core';
import { RouterModule, Routes } from '@angular/router';
import { LoginComponent } from './shell/login.component';
import { ShellComponent } from './shell/shell.component';
import { SearchComponent } from './shell/search.component';
import { InquiryComponent } from './shell/inquiry.component';
import { ContextComponent } from './loan/context.component';
import { AuthGuard, SetupGuard } from './core/auth.guard';
const routes: Routes = [{ path: '', redirectTo: 'login', pathMatch: 'full' }, { path: 'login', component: LoginComponent },
  { path: '', component: ShellComponent, canActivate: [AuthGuard], canActivateChild: [AuthGuard], children: [{ path: 'contracts/:contractNumber/loan', component: ContextComponent, canActivate: [SetupGuard], data: { role: 'LOAN_SETUP' } }, { path: 'contracts/:contractNumber', component: InquiryComponent, data: { role: 'PORTAL_VIEW' } }, { path: 'search', component: SearchComponent, data: { role: 'PORTAL_VIEW' } }] }];
@NgModule({ imports: [RouterModule.forRoot(routes)], exports: [RouterModule] })
export class AppRoutingModule {}
