import { DOCUMENT } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import {
  EMPTY, Observable, ReplaySubject, catchError, defer, finalize, map, of, shareReplay,
  switchMap, takeUntil, tap, throwError,
} from 'rxjs';

export type PortalRole = 'REQUESTER' | 'APPROVER';
export const deskPaths = { REQUESTER: '/investment-desk', APPROVER: '/review-desk' } as const;

interface CsrfToken {
  token: string;
  headerName: string;
}

interface Login {
  authorization: string;
  ended: ReplaySubject<void>;
  csrf?: CsrfToken;
  csrfRequest?: Observable<CsrfToken>;
}

type WriteMethod = 'POST' | 'PATCH' | 'PUT' | 'DELETE';

@Injectable({ providedIn: 'root' })
export class PortalSession {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly origin = inject(DOCUMENT).location.origin;
  private readonly currentRole = signal<PortalRole | null>(null);
  private login?: Login;
  private readonly signInVersion = signal(0);
  readonly identity = this.signInVersion.asReadonly();
  readonly role = this.currentRole.asReadonly();

  signIn(username: string, password: string): Observable<PortalRole> {
    if (username.includes(':')) {
      return throwError(() => new HttpErrorResponse({ status: 401 }));
    }
    const bytes = new TextEncoder().encode(`${username}:${password}`);
    const authorization = `Basic ${btoa(Array.from(bytes, (byte) => String.fromCharCode(byte)).join(''))}`;
    return defer(() => {
      this.clear();
      const login: Login = { authorization, ended: new ReplaySubject<void>(1) };
      this.login = login;
      return this.send<{ role?: unknown }>(login, 'GET', '/api/v1/me').pipe(
        takeUntil(login.ended),
        map(({ role }) => {
          if (role !== 'REQUESTER' && role !== 'APPROVER') {
            throw new Error('The service returned an unknown portal role');
          }
          return role;
        }),
        tap((role) => {
          this.signInVersion.update((version) => version + 1);
          this.currentRole.set(role);
        }),
        finalize(() => {
          if (this.login === login && !this.role()) {
            this.clear();
          }
        }),
      );
    });
  }

  signOut(): void {
    this.clear();
    void this.router.navigateByUrl('/sign-in', { replaceUrl: true });
  }

  get<T>(path: string, params?: HttpParams): Observable<T> {
    return this.apiRequest((login) => this.send<T>(login, 'GET', this.apiPath(path), { params }));
  }

  write<T>(method: WriteMethod, path: string, body?: unknown): Observable<T> {
    return this.apiRequest((login) => {
      const url = this.apiPath(path);
      return this.csrfFor(login).pipe(
        switchMap((csrf) => this.send<T>(login, method, url, { body, csrf }).pipe(
          catchError((error: unknown) => {
            if (!(error instanceof HttpErrorResponse) || error.status !== 403 ||
                error.error?.code !== 'CSRF_INVALID') {
              return throwError(() => error);
            }
            if (login.csrf === csrf) {
              login.csrf = undefined;
            }
            // Prepare the next attempt and surface the rejection without replaying the write.
            return this.csrfFor(login).pipe(switchMap(() => throwError(() => error)));
          }),
        )),
      );
    });
  }

  private apiRequest<T>(request: (login: Login) => Observable<T>): Observable<T> {
    const login = this.login;
    if (!login || !this.role()) {
      return throwError(() => new Error('Sign in before making a portal request'));
    }
    return defer(() => {
      if (this.login !== login) {
        return EMPTY;
      }
      return request(login).pipe(
        takeUntil(login.ended),
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 401 && login === this.login) {
            this.signOut();
          }
          return throwError(() => error);
        }),
      );
    });
  }

  private csrfFor(login: Login): Observable<CsrfToken> {
    if (login.csrf) {
      return of(login.csrf);
    }
    login.csrfRequest ??= this.send<CsrfToken>(login, 'GET', '/api/v1/csrf').pipe(
      tap((csrf) => { login.csrf = csrf; }),
      finalize(() => { login.csrfRequest = undefined; }),
      shareReplay({ bufferSize: 1, refCount: true }),
    );
    return login.csrfRequest;
  }

  private send<T>(login: Login, method: 'GET' | WriteMethod, url: string,
                  options: { params?: HttpParams; body?: unknown; csrf?: CsrfToken } = {}): Observable<T> {
    const headers: Record<string, string> = {
      Authorization: login.authorization,
      'X-Investment-Portal': '1',
    };
    if (options.csrf) {
      headers[options.csrf.headerName] = options.csrf.token;
    }
    return this.http.request<T>(method, url, {
      body: options.body,
      params: options.params,
      headers,
      credentials: 'same-origin',
      mode: 'same-origin',
      redirect: 'error',
      cache: 'no-store',
    });
  }

  private apiPath(path: string): string {
    const url = new URL(path, this.origin);
    if (!path.startsWith('/api/') || url.origin !== this.origin ||
        !url.pathname.startsWith('/api/') || url.hash) {
      throw new Error('Portal requests require a same-origin API path');
    }
    return url.pathname + url.search;
  }

  private clear(): void {
    const login = this.login;
    this.login = undefined;
    this.currentRole.set(null);
    if (login) {
      login.authorization = '';
      login.csrf = undefined;
      login.ended.next();
      login.ended.complete();
    }
  }
}
