import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { deskDateFormat } from './desk-format';
import { PortalSession } from './portal-session';
import { ReviewerDecision, ReviewerDetails } from './reviewer-api';
import { ReviewerDesk } from './reviewer-desk';

const path = '/api/v1/applications';
const now = Date.parse('2026-12-16T12:30:00Z');
const hour = 3_600_000;
const submitted = '2026-12-13T11:23:41Z';
const recordedAt = '2026-12-16T12:30:59Z';
const record = (id: string, remaining = 30 * hour): ReviewerDetails => ({
  id,
  title: 'Request ' + id,
  amount: '423.17',
  currency: 'USD',
  createdAt: submitted,
  reviewDeadline: new Date(now + remaining).toISOString(),
  description: 'Replacement equipment',
  categoryId: 'tech',
  categoryName: 'Technology',
  costCenterId: 'ops',
  costCenterName: 'Operations',
  canDecide: true,
});

describe('Reviewer desk', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<ReviewerDesk>;
  let root: HTMLElement;

  const render = () => fixture.detectChanges();
  const select = (selector: string) => root.querySelector<HTMLSelectElement>(selector)!;
  const comment = () => root.querySelector<HTMLTextAreaElement>('#review-comment')!;
  const button = (label: string, scope = root): HTMLButtonElement =>
    [...scope.querySelectorAll('button')].find((item) => item.textContent?.trim() === label)!;
  const navigation = () => root.querySelector<HTMLElement>('nav[aria-label="Browse application details"]')!;
  const choose = (selector: string, value: string) => {
    const field = select(selector);
    field.value = value;
    field.dispatchEvent(new Event('change', { bubbles: true }));
    render();
  };

  function list(page = 0, size = 20, state = 'WAITING', sort = 'DEADLINE_ASC') {
    return http.expectOne(({ url, params, method }) => method === 'GET' && url === path &&
      params.get('page') === String(page) && params.get('size') === String(size) &&
      params.get('reviewState') === state && params.get('sort') === sort && !params.has('status'));
  }

  function order(state = 'WAITING', sort = 'DEADLINE_ASC') {
    return http.expectOne(({ url, params, method }) => method === 'GET' && url === path + '/ids' &&
      params.get('reviewState') === state && params.get('sort') === sort && !params.has('status'));
  }

  function pageResult(items: ReviewerDetails[], page = 0, size = 20, totalElements = items.length) {
    return { items, page, size, totalElements, totalPages: Math.ceil(totalElements / size) };
  }

  function open(application: ReviewerDetails, ids = [application.id], state = 'WAITING', sort = 'DEADLINE_ASC') {
    button(application.title).click();
    order(state, sort).flush(ids);
    http.expectOne(path + '/' + application.id).flush(application);
    render();
  }

  function typeComment(value: string) {
    comment().value = value;
    comment().dispatchEvent(new Event('input', { bubbles: true }));
    render();
  }

  function beginVote(id: string, label = 'Approve') {
    button(label).click();
    button(label).click();
    http.expectOne('/api/v1/csrf').flush({ token: 'csrf-token', headerName: 'X-CSRF-TOKEN' });
    const post = http.expectOne({ method: 'POST', url: path + '/' + id + '/decisions' });
    expect(post.request.headers.get('X-CSRF-TOKEN')).toBe('csrf-token');
    render();
    expect(button(label).disabled).toBe(true);
    return post;
  }

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(now);
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withNoXsrfProtection()), provideHttpClientTesting(), provideRouter([]),
    ] });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(PortalSession).signIn('reviewer', 'password').subscribe();
    http.expectOne('/api/v1/me').flush({ role: 'APPROVER' });
    fixture = TestBed.createComponent(ReviewerDesk);
    root = fixture.nativeElement;
    render();
  });

  afterEach(() => {
    fixture.destroy();
    vi.useRealTimers();
    http.verify();
  });

  it('opens the deadline-ordered queue and refreshes the accessible badge without moving focus', () => {
    const rows = [
      record('under-24', 24 * hour - 1), record('24', 24 * hour),
      record('72', 72 * hour), record('over-72', 72 * hour + 1),
    ];
    list().flush(pageResult(rows));
    render();

    expect(root.querySelector('h1')?.textContent).toBe('Your Work');
    expect(button('Waiting for your decision').getAttribute('aria-pressed')).toBe('true');
    expect(select('.desk-order select').selectedOptions[0].textContent).toBe('Soonest first');
    expect(root.querySelector('.deadline-column')?.getAttribute('aria-sort')).toBe('ascending');
    const badges = [...root.querySelectorAll<HTMLElement>('.review-deadline')];
    expect(badges.map((badge) => badge.dataset['urgency'])).toEqual(['urgent', 'soon', 'soon', 'normal']);
    expect(badges[0].textContent).toBe(deskDateFormat().format(new Date(rows[0].reviewDeadline!)));

    const badge = badges[1];
    badge.focus();
    const hint = root.querySelector('[id="' + badge.getAttribute('aria-describedby') + '"]');
    expect(hint?.getAttribute('role')).toBe('tooltip');
    expect(hint?.textContent).toBe('Expires in 24h');
    vi.advanceTimersByTime(1_000);
    render();
    expect(badge.dataset['urgency']).toBe('urgent');
    expect(badges[3].dataset['urgency']).toBe('soon');
    expect(document.activeElement).toBe(badge);
    badge.click();
    http.expectNone(path + '/ids');

    choose('.desk-order select', 'DEADLINE_DESC');
    list(0, 20, 'WAITING', 'DEADLINE_DESC').flush(pageResult([...rows].reverse()));
    render();
    expect(root.querySelector('.deadline-column')?.getAttribute('aria-sort')).toBe('descending');
    expect(root.querySelector('.application-title')?.textContent).toBe(rows[3].title);

    choose('portal-desk-pagination select', '100');
    list(0, 100, 'WAITING', 'DEADLINE_DESC').flush(pageResult(rows, 0, 100));
    render();
    expect([...select('portal-desk-pagination select').options].map(({ value }) => value)).toEqual(['20', '50', '100']);
  });

  it('uses the captured IDs across pages, keeps drafts and restores focus after closures', () => {
    const rows = Array.from({ length: 23 }, (_, index) => record(String(index + 1)));
    list().flush(pageResult(rows.slice(0, 20), 0, 20, 23));
    render();
    open(rows[0], rows.map(({ id }) => id));
    expect(button('Previous', navigation()).disabled).toBe(true);
    button('Close details').click();
    order().flush(rows.map(({ id }) => id));
    list().flush(pageResult(rows.slice(0, 20), 0, 20, 23));
    render();

    open(rows[19], rows.map(({ id }) => id));
    typeComment('Private draft');
    button('Next', navigation()).click();
    http.expectOne(path + '/21').flush(null, { status: 404, statusText: 'Not Found' });
    render();
    expect(root.querySelector('h1')?.textContent).toBe('Application no longer available');
    expect(navigation().textContent).toContain('21 of 23');
    expect(button('Next', navigation()).disabled).toBe(false);

    button('Previous', navigation()).click();
    http.expectOne(path + '/20').flush(rows[19]);
    render();
    expect(comment().value).toBe('Private draft');
    button('Next', navigation()).click();
    http.expectOne(path + '/21').flush(null, { status: 404, statusText: 'Not Found' });
    render();
    button('Next', navigation()).click();
    http.expectOne(path + '/22').flush(rows[21]);
    render();
    expect(comment().value).toBe('');
    button('Next', navigation()).click();
    http.expectOne(path + '/23').flush(null, { status: 404, statusText: 'Not Found' });
    render();
    expect(button('Next', navigation()).disabled).toBe(true);

    button('Close details').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    order().flush(rows.filter(({ id }) => id !== '21' && id !== '23').map(({ id }) => id));
    list(1).flush(pageResult([rows[21]], 1, 20, 21));
    render();
    expect(document.activeElement?.textContent?.trim()).toBe('Request 22');
  });

  it('records a late decision and opens the personal history with its own comment and date', () => {
    const late = record('late', 500);
    const nearby = record('nearby');
    list().flush(pageResult([late, nearby]));
    render();
    open(late, [late.id, nearby.id]);

    const badge = root.querySelector<HTMLElement>('.review-deadline')!;
    badge.focus();
    vi.advanceTimersByTime(1_000);
    render();
    expect(document.activeElement).toBe(badge);
    expect(root.querySelector('[role=tooltip]')?.textContent).toContain('Review is still open');
    expect(root.querySelector('.review-late')?.textContent).toContain('You can still record a decision');
    expect(button('Approve').disabled).toBe(false);
    expect(button('Reject').disabled).toBe(false);
    const labels = () => [...root.querySelectorAll('.desk-dates dt')].map((item) => item.textContent);
    expect(labels()).toEqual(['Submitted', 'Review deadline', 'Your decision date']);
    expect(root.querySelector('[aria-label="Your decision date unavailable"]')?.textContent).toBe('—');

    typeComment('Keep <strong>this</strong> equipment');
    const post = beginVote(late.id);
    const decision: ReviewerDecision = { outcome: 'APPROVE', comment: comment().value, recordedAt };
    expect(post.request.body).toEqual({ outcome: 'APPROVE', comment: decision.comment });
    post.flush(decision, { status: 201, statusText: 'Created' });
    render();
    expect(labels()).toEqual(['Submitted', 'Review deadline', 'Your decision date']);
    expect(root.querySelector(`time[datetime="${recordedAt}"]`)?.textContent).toBe(deskDateFormat().format(new Date(recordedAt)));
    expect(root.querySelector('#recorded-decision')?.textContent).toContain('You approved');
    expect(document.activeElement?.id).toBe('recorded-decision');
    expect(root.querySelector('.decision-comment p')?.textContent).toBe(decision.comment);
    expect(root.querySelector('.decision-comment strong')).toBeNull();
    expect(root.querySelector('.review-deadline')).toBeNull();
    expect(navigation().textContent).toContain('1 of 2');

    button('Close details').click();
    order().flush([nearby.id]);
    list().flush(pageResult([nearby]));
    render();
    expect(document.activeElement?.textContent?.trim()).toBe(nearby.title);
    expect(root.textContent).not.toContain(late.title);

    const historical = { ...late, canDecide: false, decision };
    button('You approved').click();
    list(0, 20, 'APPROVED', 'SUBMITTED_DESC').flush(pageResult([historical]));
    render();
    expect(root.querySelector('th.deadline-column')).toBeNull();
    expect(root.querySelector('th.status-column')).toBeNull();
    choose('.desk-order select', 'SUBMITTED_ASC');
    list(0, 20, 'APPROVED', 'SUBMITTED_ASC').flush(pageResult([historical]));
    render();
    open(historical, [late.id], 'APPROVED', 'SUBMITTED_ASC');
    expect(root.querySelector('#recorded-decision')?.textContent).toContain('You approved');
    expect(root.textContent).not.toContain('Final decision');
    expect(root.textContent).not.toContain('Approver comments');
    expect(root.querySelector('#reject')).toBeNull();
  });

  it('checks a lost vote response before allowing another write', () => {
    const waiting = record('uncertain');
    list().flush(pageResult([waiting]));
    render();
    open(waiting);
    typeComment('Personal note');
    beginVote(waiting.id, 'Reject').error(new ProgressEvent('error'));
    http.expectOne({ method: 'GET', url: path + '/uncertain' })
      .flush(null, { status: 503, statusText: 'Unavailable' });
    render();
    expect(button('Check decision').disabled).toBe(false);
    expect(root.querySelector('#reject')).toBeNull();
    expect(comment().value).toBe('Personal note');

    button('Check decision').click();
    http.expectOne(path + '/uncertain').flush({
      ...waiting, canDecide: false, decision: { outcome: 'REJECT', comment: 'Personal note', recordedAt },
    });
    render();
    expect(root.querySelector('#recorded-decision')?.textContent).toContain('You rejected');
    expect(root.querySelector('.decision-comment p')?.textContent).toBe('Personal note');
    http.expectNone({ method: 'POST', url: path + '/uncertain/decisions' });
  });

  it.each([200, 409])('reconciles decision replay status %s to the stored personal decision', (status) => {
    const waiting = record('replay');
    const decision = { outcome: 'REJECT', comment: null, recordedAt } satisfies ReviewerDecision;
    list().flush(pageResult([waiting]));
    render();
    open(waiting);
    const post = beginVote(waiting.id, status === 200 ? 'Reject' : 'Approve');
    expect(post.request.body.comment).toBeNull();
    if (status === 200) {
      post.flush(decision);
    } else {
      post.flush({ code: 'DECISION_ALREADY_RECORDED' }, { status, statusText: 'Conflict' });
      http.expectOne(path + '/replay').flush({ ...waiting, canDecide: false, decision });
    }
    render();
    expect(root.querySelector('#recorded-decision')?.textContent).toContain('You rejected');
    expect(root.querySelector('.decision-comment')).toBeNull();
  });

  it('shows an unavailable card if closure wins the vote race', () => {
    const first = record('closed');
    const next = record('next');
    list().flush(pageResult([first, next]));
    render();
    open(first, [first.id, next.id]);
    beginVote(first.id).flush({ code: 'APPLICATION_UNAVAILABLE' }, { status: 404, statusText: 'Not Found' });
    render();
    expect(root.querySelector('h1')?.textContent).toBe('Application no longer available');
    expect(button('Next', navigation()).disabled).toBe(false);

    button('Next', navigation()).click();
    http.expectOne(path + '/' + next.id).flush(next);
    render();
    expect(root.querySelector('h1')?.textContent).toBe(next.title);
  });
});
