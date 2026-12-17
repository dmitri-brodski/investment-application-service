import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { PortalSession } from './portal-session';
import { routes } from './routes';

describe('Portal routes', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withNoXsrfProtection()),
      provideHttpClientTesting(),
      provideRouter(routes, withComponentInputBinding()),
    ] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function finishInboxCheck(): void {
    http.expectOne('/api/v1/notifications?page=0&size=1').flush({
      items: [], page: 0, size: 1, totalElements: 0, totalPages: 0, hasUnread: false,
    });
  }

  it.each(['/investment-desk', '/review-desk'])('prompts for sign-in at %s in a fresh tab', async (path) => {
    const harness = await RouterTestingHarness.create(path);
    expect(harness.routeNativeElement?.querySelector('h1')?.textContent).toBe('Sign in to Investment Portal');
    expect(TestBed.inject(Router).url).toBe('/sign-in');
    http.expectNone('/api/v1/me');
  });

  it('clears the password after failure and protects both desks while switching accounts', async () => {
    const harness = await RouterTestingHarness.create('/');
    const fixture = harness.fixture;
    const router = TestBed.inject(Router);

    function submit(username: string, password: string): HTMLInputElement {
      const page = harness.routeNativeElement!;
      const user = page.querySelector<HTMLInputElement>('#username')!;
      const secret = page.querySelector<HTMLInputElement>('#password')!;
      for (const [field, value] of [[user, username], [secret, password]] as const) {
        field.value = value;
        field.dispatchEvent(new Event('input'));
      }
      page.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
      return secret;
    }

    const failedPassword = submit('requester', 'wrong');
    expect(failedPassword.value).toBe('');
    http.expectOne('/api/v1/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    harness.detectChanges();
    expect(harness.routeNativeElement?.querySelector('[role=alert]')?.textContent).toContain('Check your username');
    expect(router.url).toBe('/sign-in');

    submit('requester', 'valid');
    http.expectOne('/api/v1/me').flush({ role: 'REQUESTER' });
    await fixture.whenStable();
    expect(router.url).toBe('/investment-desk');
    expect(harness.routeNativeElement?.textContent).toContain('Investment Desk');
    finishInboxCheck();
    const applicantList = http.expectOne(({ url, params }) => url === '/api/v1/applications' &&
      params.get('sort') === 'SUBMITTED_DESC' && params.get('page') === '0' && params.get('size') === '20');
    applicantList.flush({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
    await harness.navigateByUrl('/review-desk');
    expect(router.url).toBe('/investment-desk');

    harness.routeNativeElement?.querySelector<HTMLButtonElement>('#sign-out')?.click();
    await fixture.whenStable();
    expect(router.url).toBe('/sign-in');
    expect(harness.routeNativeElement?.querySelector<HTMLInputElement>('#username')?.value).toBe('');
    submit('approver', 'valid');
    http.expectOne('/api/v1/me').flush({ role: 'APPROVER' });
    await fixture.whenStable();
    expect(router.url).toBe('/review-desk');
    expect(harness.routeNativeElement?.textContent).toContain('Review Desk');
    finishInboxCheck();
    expect(harness.routeNativeElement?.textContent).not.toContain('My applications');
    const reviewerList = http.expectOne(({ url, params }) => url === '/api/v1/applications' &&
      params.get('reviewState') === 'WAITING' && params.get('sort') === 'DEADLINE_ASC' &&
      params.get('page') === '0' && params.get('size') === '20');
    reviewerList.flush({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
    await harness.navigateByUrl('/investment-desk');
    expect(router.url).toBe('/review-desk');
  });

  it('discards drafts and cancels outstanding reads when a different reviewer signs in', async () => {
    const path = '/api/v1/applications';
    const application = {
      id: 'shared', title: 'Shared request', amount: '10.00', currency: 'EUR',
      createdAt: '2026-12-16T12:00:00Z', reviewDeadline: '2026-12-23T12:00:00Z',
      description: 'Replacement equipment', categoryName: 'Technology',
      costCenterName: 'Manufacturing', canDecide: true,
    };
    const harness = await RouterTestingHarness.create('/');
    const session = TestBed.inject(PortalSession);

    async function signIn(username: string) {
      session.signIn(username, 'password').subscribe();
      const request = http.expectOne('/api/v1/me');
      request.flush({ role: 'APPROVER' });
      await harness.navigateByUrl('/review-desk');
      finishInboxCheck();
      const list = http.expectOne(({ url, params }) => url === path && params.get('reviewState') === 'WAITING');
      expect(list.request.headers.get('Authorization')).toBe(request.request.headers.get('Authorization'));
      list.flush({ items: [application], page: 0, size: 20, totalElements: 1, totalPages: 1 });
      harness.detectChanges();
    }

    function open() {
      harness.routeNativeElement?.querySelector<HTMLButtonElement>('.application-title')?.click();
      http.expectOne(({ url }) => url === path + '/ids').flush([application.id, 'next']);
      http.expectOne(path + '/' + application.id).flush(application);
      harness.detectChanges();
      return harness.routeNativeElement!.querySelector<HTMLTextAreaElement>('#review-comment')!;
    }

    await signIn('reviewer-one');
    const first = open();
    first.value = 'Reviewer one draft';
    first.dispatchEvent(new Event('input'));
    harness.routeNativeElement?.querySelector<HTMLButtonElement>('portal-desk-card-navigation button:last-child')?.click();
    const pending = http.expectOne(path + '/next');
    session.signOut();
    expect(pending.cancelled).toBe(true);
    await harness.fixture.whenStable();
    expect(TestBed.inject(Router).url).toBe('/sign-in');

    await signIn('reviewer-two');
    expect(open().value).toBe('');
    expect(harness.routeNativeElement?.textContent).not.toContain('Reviewer one draft');
  });
});
