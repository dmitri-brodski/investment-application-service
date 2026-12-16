import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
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
    const applicantList = http.expectOne(({ url, params }) => url === '/api/v1/applications' &&
      params.get('sort') === 'SUBMITTED_DESC' && params.get('page') === '0' && params.get('size') === '20');
    applicantList.flush({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
    await harness.navigateByUrl('/review-desk');
    expect(router.url).toBe('/investment-desk');

    harness.routeNativeElement?.querySelector('button')?.click();
    await fixture.whenStable();
    expect(router.url).toBe('/sign-in');
    expect(harness.routeNativeElement?.querySelector<HTMLInputElement>('#username')?.value).toBe('');
    submit('approver', 'valid');
    http.expectOne('/api/v1/me').flush({ role: 'APPROVER' });
    await fixture.whenStable();
    expect(router.url).toBe('/review-desk');
    expect(harness.routeNativeElement?.textContent).toContain('Review Desk');
    expect(harness.routeNativeElement?.textContent).not.toContain('My applications');
    await harness.navigateByUrl('/investment-desk');
    expect(router.url).toBe('/review-desk');
  });
});
