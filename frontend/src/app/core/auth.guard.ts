/** Protect shell children, including direct loan URLs, using server session identity. */
import { Injectable } from '@angular/core';
import { ActivatedRouteSnapshot, CanActivate, CanActivateChild, Router, RouterStateSnapshot, UrlTree } from '@angular/router';
import { Observable, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { AuthService, AuthUser } from './auth.service';

@Injectable({ providedIn: 'root' })
/** Restore the session before making any protected route decision. */
export class AuthGuard implements CanActivate, CanActivateChild {
  /** Inject shared identity and URL-tree creation. */
  constructor(private readonly auth: AuthService, private readonly router: Router) {}
  /** Fail closed to login when the session cannot be restored. */
  canActivate(route: ActivatedRouteSnapshot, state: RouterStateSnapshot, requireSetup = false): Observable<boolean | UrlTree> {
    const user = this.auth.currentUser;
    return (user ? of(user) : this.auth.me()).pipe(
      map(identity => this.allowed(identity, route, state, requireSetup)),
      catchError(() => of(this.router.createUrlTree(['/login']))));
  }
  /** Apply identical checks to every nested shell destination. */
  canActivateChild(route: ActivatedRouteSnapshot, state: RouterStateSnapshot): Observable<boolean | UrlTree> {
    return this.canActivate(route, state);
  }
  /** Require setup for loan URLs even when a child forgets entitlement metadata. */
  private allowed(user: AuthUser, route: ActivatedRouteSnapshot, state: RouterStateSnapshot, requireSetup: boolean): boolean | UrlTree {
    if ((requireSetup || route.data['role'] === 'LOAN_SETUP' || /^\/contracts\/[^/]+\/loan(?:[/?#]|$)/.test(state.url))
        && !user.roles.includes('LOAN_SETUP')) {
      return this.router.createUrlTree(['/search'], { queryParams: { message: 'MSG-02' } });
    }
    return true;
  }
}

@Injectable({ providedIn: 'root' })
/** Allow future loan route registrations to declare setup protection explicitly. */
export class SetupGuard implements CanActivate {
  /** Delegate session restoration and entitlement to the shared guard. */
  constructor(private readonly guard: AuthGuard) {}
  /** Require setup without depending on the destination's chosen path. */
  canActivate(route: ActivatedRouteSnapshot, state: RouterStateSnapshot): Observable<boolean | UrlTree> {
    return this.guard.canActivate(route, state, true);
  }
}
