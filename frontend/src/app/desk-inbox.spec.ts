import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { deskPaths, PortalRole, PortalSession } from './portal-session';
import { routes } from './routes';

const inbox = '/api/v1/notifications';
const applications = '/api/v1/applications';
const occurredAt = '2026-12-16T12:00:00Z';
const reviewDeadline = '2026-12-23T12:00:00Z';
const submission = {
  id: 'confirmation', applicationId: 'equipment', type: 'APPLICATION_ACCEPTED',
  message: 'Your application has been accepted.', occurredAt, readAt: occurredAt,
};
const outcome = {
  id: 'outcome', applicationId: 'equipment', type: 'APPLICATION_FINALIZED', status: 'APPROVED',
  message: 'Your application has been approved.', occurredAt, readAt: null,
};
const review = {
  id: 'review', applicationId: 'warehouse', type: 'APPLICATION_REVIEW_REQUESTED',
  message: 'A new application is available for review.', occurredAt, readAt: null,
};
const card = {
  title: 'Equipment purchase', amount: '10.00', currency: 'EUR', createdAt: occurredAt, reviewDeadline,
  description: 'Replacement equipment', categoryName: 'Technology', costCenterName: 'Manufacturing',
};
const failure = { status: 500, statusText: 'Service error' };
const notFound = { status: 404, statusText: 'Not Found' };

function page(items: unknown[] = [], { hasUnread = false, number = 0, size = 20, total = items.length } = {}) {
  return { items, page: number, size, totalElements: total, totalPages: Math.ceil(total / size), hasUnread };
}

describe('Private inbox on the role desks', () => {
  let harness: RouterTestingHarness;
  let http: HttpTestingController;
  let session: PortalSession;

  beforeEach(async () => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withNoXsrfProtection()),
      provideHttpClientTesting(),
      provideRouter(routes, withComponentInputBinding()),
    ] });
    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(PortalSession);
    harness = await RouterTestingHarness.create('/');
  });

  afterEach(() => http.verify());

  function root(): HTMLElement {
    return harness.routeNativeElement!;
  }

  function dialog(): HTMLDialogElement {
    return root().querySelector<HTMLDialogElement>('#inbox-dialog')!;
  }

  function button(label: string, scope: ParentNode = dialog()): HTMLButtonElement {
    return [...scope.querySelectorAll<HTMLButtonElement>('button')].find((item) => item.textContent?.trim() === label)!;
  }

  function inboxRequest(number = 0, size = 20) {
    const request = http.expectOne(`${inbox}?page=${number}&size=${size}`);
    expect(request.request.method).toBe('GET');
    expect(request.request.headers.has('Authorization')).toBe(true);
    return request;
  }

  function markRequest(id: string) {
    const request = http.expectOne(`${inbox}/${id}`);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ read: true });
    expect(request.request.headers.get('X-CSRF-TOKEN')).toBe('token');
    return request;
  }

  function csrf(): void {
    http.expectOne('/api/v1/csrf').flush({ token: 'token', headerName: 'X-CSRF-TOKEN' });
  }

  async function signIn(role: PortalRole, username = role.toLowerCase(), items: unknown[] = []): Promise<void> {
    session.signIn(username, 'password').subscribe();
    http.expectOne('/api/v1/me').flush({ role });
    await harness.navigateByUrl(deskPaths[role]);
    // jsdom does not implement native modal methods.
    Object.assign(dialog(), {
      showModal(this: HTMLDialogElement) { this.setAttribute('open', ''); },
      close(this: HTMLDialogElement) { this.removeAttribute('open'); },
    });
    http.expectOne(({ url, params }) => url === applications && params.get('page') === '0').flush(page(items));
    harness.detectChanges();
  }

  function openInbox(): void {
    root().querySelector<HTMLButtonElement>('#inbox-open')!.click();
    harness.detectChanges();
  }

  it('uses the account-wide flag and preserves read state on notice dismissal, paging, refresh and Escape', async () => {
    await signIn('REQUESTER');
    expect(root().querySelector('h1')?.textContent).toBe('My applications');
    document.body.append(harness.fixture.nativeElement);
    const heading = root().querySelector<HTMLElement>('h1')!;
    heading.focus();
    inboxRequest(0, 1).flush(page([submission], { size: 1, total: 21, hasUnread: true }));
    harness.detectChanges();
    expect(document.activeElement).toBe(heading);
    expect(root().textContent).toContain('You have new messages in your inbox.');
    expect(root().textContent).not.toContain(submission.message);
    button('Dismiss', root()).click();
    harness.detectChanges();
    expect(root().textContent).not.toContain('You have new messages in your inbox.');
    expect(root().querySelector('#inbox-open')?.textContent).toContain('New');

    openInbox();
    expect(dialog().open).toBe(true);
    expect(document.activeElement).toBe(button('Close'));
    inboxRequest().flush(page([submission], { total: 21, hasUnread: true }));
    harness.detectChanges();
    expect(dialog().textContent).toContain('Submission confirmation');
    expect(dialog().querySelector('time')?.dateTime).toBe(occurredAt);
    expect(dialog().textContent).toContain('Page 1 of 2');
    button('Next').click();
    inboxRequest(1).flush(page([outcome], { number: 1, total: 21, hasUnread: true }));
    harness.detectChanges();
    expect(dialog().textContent).toContain('Application approved');
    expect(dialog().textContent).toContain('Unread');
    expect(dialog().textContent).toContain('Page 2 of 2');
    button('Refresh').click();
    inboxRequest(1).flush(page([outcome], { number: 1, total: 21, hasUnread: true }));
    harness.detectChanges();
    expect(dialog().textContent).toContain('Inbox is up to date.');
    expect(button('Mark as read')).toBeDefined();
    http.expectNone(({ method }) => method === 'PATCH');

    button('Next').focus();
    button('Next').dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, cancelable: true, key: 'Tab' }));
    expect(document.activeElement).toBe(button('Refresh'));
    button('Refresh').dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, cancelable: true, key: 'Tab', shiftKey: true }));
    expect(document.activeElement).toBe(button('Next'));
    button('Next').dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, cancelable: true, key: 'Escape' }));
    expect(dialog().open).toBe(false);
    expect(document.activeElement).toBe(root().querySelector('#inbox-open'));
    expect(root().querySelector('h1')).toBe(heading);
    harness.fixture.nativeElement.remove();
  });

  it('keeps Inbox usable after a failed sign-in check and retries failed list requests', async () => {
    await signIn('APPROVER');
    inboxRequest(0, 1).flush(null, failure);
    harness.detectChanges();
    expect(root().textContent).not.toContain('You have new messages in your inbox.');
    openInbox();
    inboxRequest().flush(null, failure);
    harness.detectChanges();
    expect(dialog().textContent).toContain('Could not load your inbox.');
    button('Retry').click();
    inboxRequest().flush(page());
    harness.detectChanges();
    expect(dialog().textContent).toContain('Your inbox is empty.');
    expect(root().querySelector('#inbox-open')?.textContent).not.toContain('New');
  });

  it('keeps an unconfirmed mark unread and refreshes the current page and indicator after retry', async () => {
    await signIn('REQUESTER');
    inboxRequest(0, 1).flush(page([outcome], { size: 1, hasUnread: true }));
    harness.detectChanges();
    button('Open inbox', root()).click();
    inboxRequest().flush(page([outcome], { hasUnread: true }));
    harness.detectChanges();
    button('Mark as read').click();
    csrf();
    markRequest(outcome.id).flush(null, failure);
    harness.detectChanges();
    expect(dialog().textContent).toContain('Could not confirm read status');
    expect(dialog().textContent).toContain('Unread');
    button('Retry').click();
    markRequest(outcome.id).flush(null);
    inboxRequest().flush(page([{ ...outcome, readAt: occurredAt }]));
    harness.detectChanges();
    expect(dialog().textContent).not.toContain('Could not confirm read status');
    expect(dialog().textContent).not.toContain('Unread');
    expect(dialog().textContent).toContain('Read');
    expect(root().querySelector('#inbox-open')?.textContent).not.toContain('New');
  });

  it('opens a fresh Applicant card independently of a failed notification write', async () => {
    await signIn('REQUESTER');
    inboxRequest(0, 1).flush(page([submission], { size: 1 }));
    harness.detectChanges();
    expect(root().textContent).not.toContain('You have new messages in your inbox.');
    openInbox();
    inboxRequest().flush(page([submission]));
    harness.detectChanges();
    button('Open application').click();
    expect(dialog().open).toBe(false);
    http.expectOne(`${applications}/${submission.applicationId}`).flush({
      ...card, id: submission.applicationId, status: 'APPROVED', comments: ['Approved comment'],
    });
    http.expectOne(`${applications}/ids?sort=SUBMITTED_DESC`).flush([submission.applicationId, 'older']);
    csrf();
    markRequest(submission.id).flush(null, failure);
    harness.detectChanges();
    expect(root().querySelector('h1')?.textContent).toBe(card.title);
    expect(root().textContent).toContain('Approved comment');
    openInbox();
    inboxRequest().flush(page([submission]));
    harness.detectChanges();
    expect(root().querySelector('h1')?.textContent).toBe(card.title);
    expect(dialog().textContent).toContain('Submission confirmation');
  });

  it('opens a stale Reviewer link through the current scoped API while marking independently', async () => {
    await signIn('APPROVER');
    inboxRequest(0, 1).flush(page([review], { size: 1, hasUnread: true }));
    openInbox();
    inboxRequest().flush(page([review], { hasUnread: true }));
    harness.detectChanges();
    expect(dialog().textContent).toContain('Review requested');
    button('Open application').click();
    http.expectOne(`${applications}/${review.applicationId}`).flush(null, notFound);
    csrf();
    markRequest(review.id).flush(null);
    inboxRequest().flush(page([{ ...review, readAt: occurredAt }]));
    harness.detectChanges();
    expect(root().querySelector('h1')?.textContent).toBe('Application no longer available');
    expect(root().textContent).not.toContain('Your decision');
    expect(root().querySelector('#inbox-open')?.textContent).not.toContain('New');
  });

  it('opens a linked card from an idle Applicant form and resumes its draft', async () => {
    await signIn('REQUESTER');
    inboxRequest(0, 1).flush(page([outcome], { size: 1, hasUnread: true }));
    root().querySelector<HTMLButtonElement>('#new-application')!.click();
    harness.detectChanges();
    http.expectOne('/api/v1/categories').flush([]);
    const title = root().querySelector<HTMLInputElement>('#create-title')!;
    title.value = 'Draft application';
    title.dispatchEvent(new Event('input'));
    openInbox();
    inboxRequest().flush(page([outcome], { hasUnread: true }));
    harness.detectChanges();
    expect(button('Open application').getAttribute('aria-disabled')).toBe('false');
    button('Open application').click();
    http.expectOne(`${applications}/${outcome.applicationId}`).flush({
      ...card, id: outcome.applicationId, status: 'APPROVED', comments: [],
    });
    http.expectOne(`${applications}/ids?sort=SUBMITTED_DESC`).flush([outcome.applicationId]);
    csrf();
    markRequest(outcome.id).flush(null);
    inboxRequest().flush(page([{ ...outcome, readAt: occurredAt }]));
    harness.detectChanges();
    expect(root().querySelector('h1')?.textContent).toBe(card.title);
    expect(root().querySelector('portal-application-create')?.hasAttribute('hidden')).toBe(true);
    root().querySelector<HTMLButtonElement>('#new-from-details')!.click();
    harness.detectChanges();
    expect(root().querySelector<HTMLInputElement>('#create-title')).toBe(title);
    expect(title.value).toBe('Draft application');
    expect(root().querySelector('portal-application-create')?.hasAttribute('hidden')).toBe(false);
    http.expectNone('/api/v1/categories');
  });

  it('keeps an in-progress Applicant submission and Reviewer vote in place', async () => {
    await signIn('REQUESTER');
    inboxRequest(0, 1).flush(page([outcome], { size: 1, hasUnread: true }));
    root().querySelector<HTMLButtonElement>('#new-application')!.click();
    harness.detectChanges();
    http.expectOne('/api/v1/categories').flush([
      { id: 'tech', name: 'Technology', costCenters: [{ id: 'platform', name: 'Platform' }] },
    ]);
    harness.detectChanges();
    for (const [field, value, event] of [
      ['title', 'Draft application', 'input'], ['description', 'Replacement equipment', 'input'],
      ['amount', '10', 'input'], ['categoryId', 'tech', 'change'], ['costCenterId', 'platform', 'change'],
    ]) {
      const input = root().querySelector<HTMLInputElement>(`#create-${field}`)!;
      input.value = value;
      input.dispatchEvent(new Event(event));
      harness.detectChanges();
    }
    button('Submit application', root()).click();
    http.expectOne(({ url }) => url === `${applications}/ids`).flush([]);
    csrf();
    const submissionWrite = http.expectOne({ method: 'POST', url: applications });
    openInbox();
    inboxRequest().flush(page([outcome], { hasUnread: true }));
    harness.detectChanges();
    expect(button('Open application').getAttribute('aria-disabled')).toBe('true');
    button('Open application').click();
    button('Close').click();
    expect(root().querySelector<HTMLInputElement>('#create-title')?.value).toBe('Draft application');
    expect(submissionWrite.cancelled).toBe(false);
    submissionWrite.flush({ ...card, id: 'submitted', status: 'PENDING', comments: [] });
    http.expectOne(({ url }) => url === `${applications}/ids`).flush(['submitted']);
    http.expectOne(`${applications}/submitted`).flush({ ...card, id: 'submitted', status: 'PENDING', comments: [] });
    harness.detectChanges();
    expect(root().querySelector('h1')?.textContent).toBe(card.title);
    http.expectNone(`${applications}/${outcome.applicationId}`);
    http.expectNone(({ method }) => method === 'PATCH');

    session.signOut();
    await harness.fixture.whenStable();
    await signIn('APPROVER', 'reviewer', [{ ...card, id: 'active' }]);
    inboxRequest(0, 1).flush(page([review], { size: 1, hasUnread: true }));
    button(card.title, root()).click();
    http.expectOne(({ url }) => url === `${applications}/ids`).flush(['active']);
    http.expectOne(`${applications}/active`).flush({ ...card, id: 'active', canDecide: true });
    harness.detectChanges();
    button('Approve', root()).click();
    csrf();
    const vote = http.expectOne(`${applications}/active/decisions`);
    openInbox();
    inboxRequest().flush(page([review], { hasUnread: true }));
    harness.detectChanges();
    expect(button('Open application').getAttribute('aria-disabled')).toBe('true');
    button('Open application').click();
    http.expectNone(`${applications}/${review.applicationId}`);
    button('Close').click();
    vote.flush({ outcome: 'APPROVE', recordedAt: occurredAt });
    harness.detectChanges();
    expect(root().textContent).toContain('You approved');
  });

  it('cancels previous account requests and discards private inbox state on a same-role identity change', async () => {
    await signIn('REQUESTER', 'first-applicant');
    const firstCheck = inboxRequest(0, 1);
    openInbox();
    expect(firstCheck.cancelled).toBe(true);
    inboxRequest().flush(page([outcome], { hasUnread: true }));
    harness.detectChanges();
    button('Mark as read').click();
    csrf();
    const oldMark = markRequest(outcome.id);
    session.signIn('second-applicant', 'password').subscribe();
    expect(oldMark.cancelled).toBe(true);
    const newLogin = http.expectOne('/api/v1/me');
    newLogin.flush({ role: 'REQUESTER' });
    harness.detectChanges();
    http.expectOne(({ url, params }) => url === applications && params.get('page') === '0').flush(page());
    const newCheck = inboxRequest(0, 1);
    expect(newCheck.request.headers.get('Authorization')).toBe(newLogin.request.headers.get('Authorization'));
    newCheck.flush(page());
    harness.detectChanges();
    expect(dialog().open).toBe(false);
    expect(dialog().textContent).not.toContain(outcome.message);
    expect(root().querySelector('#inbox-open')?.textContent).not.toContain('New');
  });
});
