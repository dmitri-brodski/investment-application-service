import { HttpErrorResponse, provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PortalRole, PortalSession } from './portal-session';

describe('PortalSession', () => {
  const navigate = vi.fn().mockResolvedValue(true);
  let http: HttpTestingController;
  let session: PortalSession;

  beforeEach(() => {
    navigate.mockClear();
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withNoXsrfProtection()),
      provideHttpClientTesting(),
      { provide: Router, useValue: { navigateByUrl: navigate } },
    ] });
    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(PortalSession);
  });

  afterEach(() => http.verify());

  async function login(role: PortalRole, username = 'requester') {
    const result = firstValueFrom(session.signIn(username, 'password'));
    http.expectOne('/api/v1/me').flush({ role });
    expect(await result).toBe(role);
  }

  it('uses the marked, same-origin role probe and handles rejected credentials', async () => {
    const result = firstValueFrom(session.signIn('requester', 'wrong'));
    const probe = http.expectOne({ method: 'GET', url: '/api/v1/me' });
    expect(probe.request.headers.get('Authorization')).toBe(`Basic ${btoa('requester:wrong')}`);
    expect(probe.request.headers.get('X-Investment-Portal')).toBe('1');
    expect(probe.request.credentials).toBe('same-origin');
    expect(probe.request.mode).toBe('same-origin');
    expect(probe.request.redirect).toBe('error');
    expect(probe.request.cache).toBe('no-store');
    probe.flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    expect(session.role()).toBeNull();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('signs out, cancels requests and prevents operations from crossing logins', async () => {
    await login('REQUESTER');
    const lateRead = session.get('/api/v1/applications');
    const result = vi.fn();
    session.get('/api/v1/applications').subscribe(result);
    const oldRequest = http.expectOne('/api/v1/applications');
    session.write('POST', '/api/v1/applications', {}).subscribe(result);
    const oldCsrf = http.expectOne('/api/v1/csrf');

    session.signOut();
    expect(oldRequest.cancelled).toBe(true);
    expect(oldCsrf.cancelled).toBe(true);
    expect(session.role()).toBeNull();
    expect(navigate).toHaveBeenCalledWith('/sign-in', { replaceUrl: true });
    await login('APPROVER', 'approver');
    lateRead.subscribe(result);
    http.expectNone('/api/v1/applications');
    expect(result).not.toHaveBeenCalled();

    const write = firstValueFrom(session.write('POST', '/api/v1/applications/id/decisions'));
    http.expectOne('/api/v1/csrf').flush({ token: 'new-token', headerName: 'X-XSRF-TOKEN' });
    const request = http.expectOne('/api/v1/applications/id/decisions');
    expect(request.request.headers.get('Authorization')).toBe(`Basic ${btoa('approver:password')}`);
    expect(request.request.headers.get('X-XSRF-TOKEN')).toBe('new-token');
    request.flush({});
    await write;
  });

  it('uses the masked token and renews on CSRF_INVALID without replaying the write', async () => {
    await login('APPROVER', 'approver');
    const path = '/api/v1/notifications/1/read';
    const result = firstValueFrom(session.write('PATCH', path));
    http.expectOne('/api/v1/csrf').flush({ token: 'old', headerName: 'X-Masked' });
    const firstWrite = http.expectOne({ method: 'PATCH', url: path });
    expect(firstWrite.request.headers.get('X-Masked')).toBe('old');
    firstWrite.flush({ code: 'CSRF_INVALID' }, { status: 403, statusText: 'Forbidden' });
    http.expectOne('/api/v1/csrf').flush({ token: 'fresh', headerName: 'X-Masked' });
    await expect(result).rejects.toMatchObject({ status: 403, error: { code: 'CSRF_INVALID' } });
    http.expectNone(path);

    const retry = firstValueFrom(session.write('PATCH', path));
    const retryRequest = http.expectOne({ method: 'PATCH', url: path });
    expect(retryRequest.request.headers.get('X-Masked')).toBe('fresh');
    retryRequest.flush({});
    await retry;
  });

  it('clears the active role and cancels other reads when an API request returns 401', async () => {
    await login('REQUESTER');
    session.get('/api/v1/applications').subscribe();
    const pending = http.expectOne('/api/v1/applications');
    const rejected = firstValueFrom(session.get('/api/v1/catalogue'));
    http.expectOne('/api/v1/catalogue').flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(rejected).rejects.toBeInstanceOf(HttpErrorResponse);
    expect(pending.cancelled).toBe(true);
    expect(session.role()).toBeNull();
    expect(navigate).toHaveBeenCalledWith('/sign-in', { replaceUrl: true });
  });

  it('rejects external and frontend paths before attaching credentials', async () => {
    await login('REQUESTER');
    for (const path of ['https://example.com/api/v1/me', '//example.com/api/v1/me', '/api/../review-desk']) {
      await expect(firstValueFrom(session.get(path))).rejects.toThrow('same-origin API path');
    }
  });
});
