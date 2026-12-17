import { DOCUMENT } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { EMPTY, Observable, ReplaySubject, catchError, defer, finalize, map, takeUntil, tap, throwError } from 'rxjs';

export type PortalRole = 'REQUESTER' | 'APPROVER';
export const deskPaths = { REQUESTER: '/investment-desk', APPROVER: '/review-desk' } as const;

interface Login {
  authorization: string;
  ended: ReplaySubject<void>;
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
    return this.apiRequest((login) => this.send<T>(login, method, this.apiPath(path), { body }));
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

  private send<T>(login: Login, method: 'GET' | WriteMethod, url: string,
                  options: { params?: HttpParams; body?: unknown } = {}): Observable<T> {
    return this.http.request<T>(method, url, {
      body: options.body,
      params: options.params,
      headers: {
        Authorization: login.authorization,
        'X-Investment-Portal': '1',
      },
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
      login.ended.next();
      login.ended.complete();
    }
  }
}
