import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, Injector, afterNextRender, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable, Subscription, map, of, switchMap } from 'rxjs';
import { ApplicationCreate } from './application-create';
import { ApplicantApi, ApplicantDetails, ApplicantQuery, ApplicantRow, ApplicationStatus, SubmissionSort } from './applicant-api';
import { DeskCardNavigation } from './desk-card-navigation';
import { deskAmountFormat, deskDateFormat } from './desk-format';
import { DeskPageResult, DeskPageSize, DeskPaging, DeskReadingOrder, returnIndex } from './desk-navigation';
import { DeskPagination } from './desk-pagination';

type View = 'list' | 'detail' | 'create';
interface ListReturn { id: string; index: number }

const defaultSort: SubmissionSort = 'SUBMITTED_DESC';

@Component({
  selector: 'portal-applicant-desk',
  providers: [ApplicantApi],
  imports: [ApplicationCreate, DeskCardNavigation, DeskPagination],
  templateUrl: './applicant-desk.html',
})
export class ApplicantDesk {
  private readonly api = inject(ApplicantApi);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly dateFormat = deskDateFormat();
  private listRequest?: Subscription;
  private openingRequest?: Subscription;
  private detailRequest?: Subscription;
  private listReturn?: ListReturn;
  private formOrigin: 'list' | 'detail' = 'list';
  private formUncertain = false;

  protected readonly filters = [
    { label: 'All applications', status: undefined },
    { label: 'Pending', status: 'PENDING' },
    { label: 'Approved', status: 'APPROVED' },
    { label: 'Rejected', status: 'REJECTED' },
  ] as const;
  protected readonly statusLabels = { PENDING: 'Pending', APPROVED: 'Approved', REJECTED: 'Rejected' };
  protected readonly amount = deskAmountFormat();
  protected readonly view = signal<View>('list');
  protected readonly formMounted = signal(false);
  protected readonly filter = signal<ApplicationStatus | undefined>(undefined);
  protected readonly sort = signal<SubmissionSort>(defaultSort);
  protected readonly paging = new DeskPaging();
  protected readonly reading = new DeskReadingOrder();
  protected readonly list = signal<DeskPageResult<ApplicantRow> | null>(null);
  protected readonly listBusy = signal(false);
  protected readonly listError = signal('');
  protected readonly listNotice = signal('');
  protected readonly openingId = signal<string | null>(null);
  protected readonly detail = signal<ApplicantDetails | null>(null);
  protected readonly detailError = signal<'unavailable' | 'load' | null>(null);

  constructor() {
    this.loadList();
    this.focusAfterRender('#applications-heading');
  }

  protected date(value: string): string {
    return this.dateFormat.format(new Date(value));
  }

  protected changeFilter(status: ApplicationStatus | undefined): void {
    if (status !== this.filter()) {
      this.filter.set(status);
      this.changePage(0);
    }
  }

  protected changeSort(sort: string): void {
    if (sort === 'SUBMITTED_DESC' || sort === 'SUBMITTED_ASC') {
      this.sort.set(sort);
      this.changePage(0);
    }
  }

  protected changeSize(size: DeskPageSize): void {
    this.paging.changeSize(size);
    this.changePage(0);
  }

  protected changePage(page: number): void {
    this.openingRequest?.unsubscribe();
    this.openingId.set(null);
    this.listReturn = undefined;
    this.listNotice.set('');
    this.paging.page.set(page);
    this.loadList();
  }

  protected loadList(): void {
    this.listRequest?.unsubscribe();
    this.listBusy.set(true);
    this.listError.set('');
    const query = this.query();
    const size = this.paging.size();
    const restore = this.listReturn;
    const target: Observable<{ id: string | undefined; index: number; page: number }> = restore
      ? this.api.ids(query).pipe(map((ids) => {
        const index = returnIndex(ids, restore.id, restore.index);
        return { id: ids[index], index, page: this.paging.pageFor(index) };
      }))
      : of({ id: undefined, index: 0, page: this.paging.page() });

    this.listRequest = target.pipe(
      switchMap(({ id, index, page }) => this.api.list(query, page, size).pipe(
        switchMap((result) => {
          if (page > 0 && result.items.length === 0) {
            return this.api.list(query, Math.max(0, result.totalPages - 1), size).pipe(
              map((last) => ({ result: last, id: last.items.at(-1)?.id })),
            );
          }
          const nearest = Math.min(index % size, result.items.length - 1);
          const focused = result.items.find((row) => row.id === id) ?? result.items[nearest];
          return of({ result, id: focused?.id });
        }),
      )),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: ({ result, id }) => {
        this.paging.page.set(result.page);
        this.list.set(result);
        this.listBusy.set(false);
        this.listReturn = undefined;
        if (restore) this.focusAfterRender(id ? this.rowSelector(id) : '#applications-heading');
      },
      error: () => {
        this.listBusy.set(false);
        this.listError.set('Could not load your applications.');
        if (restore) this.focusAfterRender('#retry-list');
      },
    });
  }

  protected open(id: string): void {
    if (this.openingId() || this.listBusy()) return;
    this.listNotice.set('');
    this.openingId.set(id);
    this.captureOrder(id);
  }

  private captureOrder(id: string, created = false): void {
    this.openingRequest = this.api.ids(this.query()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (ids) => {
        this.openingId.set(null);
        if (this.reading.open(ids, id) || (created && this.reading.open([id], id))) {
          this.view.set('detail');
          this.loadDetail();
          this.focusAfterRender('#close-details');
        } else {
          const index = this.list()?.items.findIndex((row) => row.id === id) ?? 0;
          this.listReturn = { id, index: this.paging.page() * this.paging.size() + Math.max(0, index) };
          this.listNotice.set('This application is no longer in these results. The list has been refreshed.');
          this.loadList();
        }
      },
      error: () => {
        this.openingId.set(null);
        if (created) {
          this.reading.open([id], id);
          this.loadDetail();
          this.focusAfterRender('#close-details');
        } else {
          this.listNotice.set('Could not open this application. Select it again to retry.');
        }
      },
    });
  }

  protected move(direction: -1 | 1): void {
    this.reading.move(direction);
    this.loadDetail();
    const navigation = 'portal-desk-card-navigation button';
    if (direction === -1 && !this.reading.hasPrevious()) {
      this.focusAfterRender(navigation + ':last-child');
    } else if (direction === 1 && !this.reading.hasNext()) {
      this.focusAfterRender(navigation + ':first-child');
    }
  }

  protected loadDetail(): void {
    const id = this.reading.id();
    if (!id) return;
    this.detailRequest?.unsubscribe();
    this.detail.set(null);
    this.detailError.set(null);
    this.detailRequest = this.api.detail(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (detail) => this.detail.set(detail),
      error: (error: unknown) =>
        this.detailError.set(error instanceof HttpErrorResponse && error.status === 404 ? 'unavailable' : 'load'),
    });
  }

  protected closeDetails(): void {
    const id = this.reading.id();
    const index = this.reading.position();
    this.openingRequest?.unsubscribe();
    this.openingId.set(null);
    this.detailRequest?.unsubscribe();
    this.reading.clear();
    this.view.set('list');
    this.listNotice.set('');
    this.listReturn = id ? { id, index } : undefined;
    this.loadList();
    if (!id) this.focusAfterRender('#applications-heading');
  }

  protected createFrom(origin: 'list' | 'detail'): void {
    this.openingRequest?.unsubscribe();
    this.openingId.set(null);
    this.formOrigin = origin;
    this.formMounted.set(true);
    this.view.set('create');
    this.focusAfterRender(this.formUncertain ? '#check-submission' : '#create-title');
  }

  protected cancelCreate(uncertain: boolean): void {
    this.formUncertain = uncertain;
    this.formMounted.set(uncertain);
    this.view.set(this.formOrigin);
    if (uncertain && this.formOrigin === 'list') this.loadList();
    this.focusAfterRender(this.formOrigin === 'list' ? '#new-application' : '#new-from-details');
  }

  protected showCreated(id: string): void {
    this.detailRequest?.unsubscribe();
    this.formUncertain = false;
    this.formMounted.set(false);
    this.filter.set(undefined);
    this.sort.set(defaultSort);
    this.paging.page.set(0);
    this.listReturn = undefined;
    this.reading.clear();
    this.detail.set(null);
    this.detailError.set(null);
    this.openingId.set(id);
    this.view.set('detail');
    this.captureOrder(id, true);
  }

  private query(): ApplicantQuery {
    return { status: this.filter(), sort: this.sort() };
  }

  private rowSelector(id: string): string {
    return `tr[data-id="${id}"] .application-title`;
  }

  private focusAfterRender(selector: string): void {
    afterNextRender(() => this.element.querySelector<HTMLElement>(selector)?.focus(), { injector: this.injector });
  }
}
