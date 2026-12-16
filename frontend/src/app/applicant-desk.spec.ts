import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApplicantDetails, ApplicationStatus } from './applicant-api';
import { ApplicantDesk } from './applicant-desk';
import { deskAmountFormat, deskDateFormat } from './desk-format';
import { PortalSession } from './portal-session';

const path = '/api/v1/applications';
const catalogue = [
  { id: 'ops', name: 'Operations', costCenters: [{ id: 'north', name: 'North' }] },
  { id: 'tech', name: 'Technology', costCenters: [{ id: 'platform', name: 'Platform' }] },
];
const submitted = '2026-12-06T12:12:01Z';
const deadline = '2026-12-13T12:13:00Z';
const closed = '2026-12-13T12:16:54Z';
const record = (id: string, status: ApplicationStatus = 'PENDING'): ApplicantDetails => ({
  id, status, title: 'Request ' + id, description: 'Replacement equipment',
  amount: '98765432109876543210.01', currency: 'USD',
  categoryId: 'tech', categoryName: 'Technology', costCenterId: 'platform', costCenterName: 'Platform',
  createdAt: submitted, reviewDeadline: deadline, finalizedAt: null, comments: [],
});

describe('Applicant desk', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<ApplicantDesk>;
  let root: HTMLElement;

  const select = (selector: string) => root.querySelector<HTMLSelectElement>(selector)!;
  const button = (label: string, scope = root): HTMLButtonElement =>
    [...scope.querySelectorAll('button')].find((item) => item.textContent?.trim() === label)!;
  const nav = (label: string): HTMLElement => root.querySelector(`nav[aria-label="${label}"]`)!;
  const ids = (status: string | null = null, sort = 'SUBMITTED_DESC') =>
    http.expectOne(({ url, params, method }) => method === 'GET' && url === path + '/ids' &&
      params.get('sort') === sort && params.get('status') === status);
  const render = () => fixture.detectChanges();

  function list(page: number, size: number, status: string | null = null, sort = 'SUBMITTED_DESC') {
    return http.expectOne(({ url, params, method }) => method === 'GET' && url === path &&
      params.get('page') === String(page) && params.get('size') === String(size) &&
      params.get('sort') === sort && params.get('status') === status);
  }

  function result(items: ApplicantDetails[], page = 0, size = 20, totalElements = items.length) {
    return { items, page, size, totalElements, totalPages: Math.ceil(totalElements / size) };
  }

  function choose(selector: string, value: string) {
    const field = select(selector);
    field.value = value;
    field.dispatchEvent(new Event('change', { bubbles: true }));
    render();
  }

  function enter(selector: string, value: string) {
    const field = root.querySelector<HTMLInputElement | HTMLTextAreaElement>(selector)!;
    field.value = value;
    field.dispatchEvent(new Event('input', { bubbles: true }));
    render();
  }

  function openForm() {
    button('New application').click();
    render();
    http.expectOne('/api/v1/categories').flush(catalogue);
    render();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withNoXsrfProtection()), provideHttpClientTesting(), provideRouter([]),
    ] });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(PortalSession).signIn('requester', 'password').subscribe();
    http.expectOne('/api/v1/me').flush({ role: 'REQUESTER' });
    fixture = TestBed.createComponent(ApplicantDesk);
    root = fixture.nativeElement;
    render();
  });

  afterEach(() => http.verify());

  it('uses the entire filtered order across pages and restores focus on Escape after refreshing', () => {
    const rows = Array.from({ length: 23 }, (_, index) => record(String(index + 1)));
    list(0, 20).flush(result(rows.slice(0, 20), 0, 20, 23));
    render();
    expect(root.querySelector('th.status-column')?.textContent).toBe('Status');
    expect(root.querySelector('td.amount-column')?.textContent).toContain(deskAmountFormat()(rows[0].amount, 'USD'));

    button('Pending').click();
    list(0, 20, 'PENDING').flush(result(rows.slice(0, 20), 0, 20, 23));
    render();
    expect(root.querySelector('th.status-column')).toBeNull();

    choose('select', 'SUBMITTED_ASC');
    list(0, 20, 'PENDING', 'SUBMITTED_ASC').flush(result(rows.slice(0, 20), 0, 20, 23));
    render();

    button('Request 20').click();
    ids('PENDING', 'SUBMITTED_ASC').flush(rows.map(({ id }) => id));
    http.expectOne(path + '/20').flush(rows[19]);
    render();
    expect(root.textContent).toContain('20 of 23');
    expect(root.textContent).not.toContain('Approver comments');
    expect(root.querySelector('[aria-label="Decision date unavailable"]')?.textContent).toBe('—');

    button('Next', nav('Browse application details')).click();
    http.expectOne(path + '/21').flush(rows[20]);
    render();
    expect(root.textContent).toContain('21 of 23');
    button('Close details').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    ids('PENDING', 'SUBMITTED_ASC').flush(rows.map(({ id }) => id));
    list(1, 20, 'PENDING', 'SUBMITTED_ASC').flush(result(rows.slice(20), 1, 20, 23));
    render();
    expect(root.querySelector('h1')?.textContent).toBe('My applications');
    expect(document.activeElement?.textContent?.trim()).toBe('Request 21');

    choose('portal-desk-pagination select', '50');
    list(0, 50, 'PENDING', 'SUBMITTED_ASC').flush(result(rows, 0, 50));
    render();
    expect(button('Next', nav('Application pages')).disabled).toBe(true);
    expect(select('portal-desk-pagination select').value).toBe('50');
    expect(select('.desk-order select').value).toBe('SUBMITTED_ASC');
  });

  it('shows actual expiry, anonymous ordered comments and the form from details', () => {
    const expired = {
      ...record('expired', 'REJECTED'), finalizedAt: closed, resolutionReason: 'REVIEW_EXPIRED' as const,
      resolutionMessage: 'The review was not completed in time. You can submit a new application.',
      comments: ['First review comment', '<b>Second review comment</b>'],
    };
    list(0, 20).flush(result([expired]));
    render();
    button('Request expired').click();
    ids().flush([expired.id]);
    http.expectOne(path + '/expired').flush(expired);
    render();

    expect(button('Previous', nav('Browse application details')).disabled).toBe(true);
    expect(button('Next', nav('Browse application details')).disabled).toBe(true);
    expect(root.querySelector('.desk-dates time[datetime="' + closed + '"]')).toBeTruthy();
    expect(root.querySelector('.desk-dates time[datetime="' + deadline + '"]')).toBeTruthy();
    expect(root.querySelector('.expiry-note')?.textContent).toContain(expired.resolutionMessage);
    expect([...root.querySelectorAll('.approver-comments li')].map((item) => item.textContent)).toEqual(expired.comments);
    expect(root.querySelector('.approver-comments b')).toBeNull();

    openForm();
    expect(document.activeElement?.id).toBe('create-title');
    button('Cancel').click();
    render();
    expect(root.querySelector('h1')?.textContent).toBe('Request expired');
    expect(document.activeElement?.id).toBe('new-from-details');
  });

  it('preserves form values and recovers a successful write after its response is lost', () => {
    list(0, 20).flush(result([]));
    render();
    openForm();
    const description = '🚲'.repeat(500);
    enter('#create-description', description + 'a');
    enter('#create-title', 'New project');
    enter('#create-amount', '0');
    choose('#create-currency', 'USD');
    choose('#create-categoryId', 'ops');
    choose('#create-costCenterId', 'north');
    choose('#create-categoryId', 'tech');
    expect(select('#create-costCenterId').value).toBe('');
    choose('#create-costCenterId', 'platform');

    button('Submit application').click();
    render();
    expect(root.querySelector('#error-description')?.textContent).toContain('1,000');
    expect(root.querySelector('#error-amount')?.textContent).toContain('positive amount');
    expect(http.match(({ url }) => url === path || url === path + '/ids')).toHaveLength(0);

    const draft = record('created');
    enter('#create-description', description);
    expect(root.querySelector('#description-count')?.textContent).toBe('0 characters left');
    enter('#create-amount', draft.amount);
    button('Submit application').click();
    render();
    expect(button('Submit application').disabled).toBe(true);
    ids().flush(['old']);
    http.expectOne('/api/v1/csrf').flush({ token: 'token', headerName: 'X-CSRF-TOKEN' });
    const post = http.expectOne({ method: 'POST', url: path });
    expect(post.request.body).toEqual({
      title: 'New project', description, amount: draft.amount, currency: 'USD',
      categoryId: 'tech', costCenterId: 'platform',
    });
    post.error(new ProgressEvent('network-error'));
    render();
    expect(root.textContent).toContain('Submission could not be confirmed');
    expect(root.querySelector<HTMLInputElement>('#create-title')?.value).toBe('New project');
    expect(button('Submit again')).toBeUndefined();

    const saved = { ...draft, title: 'New project', description };
    button('Check application list').click();
    ids().flush(['created', 'old']);
    http.expectOne(path + '/created').flush(saved);
    ids().flush(['created', 'old']);
    http.expectOne(path + '/created').flush(saved);
    render();
    expect(root.querySelector('h1')?.textContent).toBe('New project');
    expect(root.textContent).toContain('1 of 2');
    http.expectNone({ method: 'POST', url: path });
  });

  it('requires an explicit second submit and rechecks the list before sending it', () => {
    list(0, 20).flush(result([]));
    render();
    openForm();
    enter('#create-title', 'New project');
    enter('#create-description', 'Description');
    enter('#create-amount', '.5');
    choose('#create-categoryId', 'tech');
    choose('#create-costCenterId', 'platform');
    button('Submit application').click();
    ids().flush([]);
    http.expectOne('/api/v1/csrf').flush({ token: 'token', headerName: 'X-CSRF-TOKEN' });
    http.expectOne({ method: 'POST', url: path }).error(new ProgressEvent('network-error'));
    render();

    button('Check application list').click();
    ids().flush([]);
    render();
    expect(root.textContent).toContain('No matching application was found');
    http.expectNone({ method: 'POST', url: path });

    button('Submit again').click();
    http.expectNone({ method: 'POST', url: path });
    ids().flush(['late']);
    const late = { ...record('late'), title: 'New project', description: 'Description', amount: '0.50', currency: 'EUR' as const };
    http.expectOne(path + '/late').flush(late);
    ids().flush(['late']);
    http.expectOne(path + '/late').flush(late);
    render();
    expect(root.querySelector('h1')?.textContent).toBe('New project');
    http.expectNone({ method: 'POST', url: path });
  });
});

describe('Desk display', () => {
  it('uses local minute precision and the usual clock in New York and Tallinn', () => {
    const instant = new Date('2026-12-06T23:12:57Z');
    const ny = deskDateFormat('en-US', 'America/New_York').formatToParts(instant);
    const ee = deskDateFormat('et-EE', 'Europe/Tallinn').formatToParts(instant);
    const fields = (parts: Intl.DateTimeFormatPart[]) => Object.fromEntries(parts.map(({ type, value }) => [type, value]));
    expect(fields(ny)).toMatchObject({ day: '6', hour: '6', minute: '12', dayPeriod: 'PM', timeZoneName: 'EST' });
    expect(fields(ee)).toMatchObject({ day: '7', hour: '01', minute: '12' });
    expect(fields(ee).timeZoneName).toBeTruthy();
    expect(fields(ny).second ?? fields(ee).second).toBeUndefined();
    expect(fields(ee).dayPeriod).toBeUndefined();
    expect(ny.findIndex(({ type }) => type === 'month')).toBeLessThan(ny.findIndex(({ type }) => type === 'day'));
    expect(ee.findIndex(({ type }) => type === 'day')).toBeLessThan(ee.findIndex(({ type }) => type === 'month'));
  });

  it('displays the exact cents outside the safe JavaScript number range in both locales', () => {
    expect(deskAmountFormat('en-US')('98765432109876543210.01', 'USD')).toBe('98,765,432,109,876,543,210.01 USD');
    expect(deskAmountFormat('et-EE')('98765432109876543210.01', 'EUR').replace(/\s/g, ' ')).toBe('98 765 432 109 876 543 210,01 EUR');
  });
});
