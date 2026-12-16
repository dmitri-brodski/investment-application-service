import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, Injector, afterNextRender, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DeskCardNavigation } from './desk-card-navigation';
import { DeskDeadlineBadge } from './desk-deadline-badge';
import { deskAmountFormat, deskDateFormat } from './desk-format';
import { DeskListReturn, DeskPageResult, DeskPageSize, DeskPaging, DeskReadingOrder, loadDeskPage, restoreDeskFocus } from './desk-navigation';
import { DeskPagination } from './desk-pagination';
import { ReviewOutcome, ReviewState, ReviewerApi, ReviewerDetails, ReviewerQuery, ReviewerRow } from './reviewer-api';

@Component({
  selector: 'portal-reviewer-desk',
  providers: [ReviewerApi],
  imports: [DeskCardNavigation, DeskDeadlineBadge, DeskPagination],
  templateUrl: './reviewer-desk.html',
  styleUrl: './reviewer-desk.css',
})
export class ReviewerDesk {
  private readonly api = inject(ReviewerApi);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly dateFormat = deskDateFormat();
  private readonly drafts = new Map<string, string>();
  private listRequest?: Subscription;
  private openingRequest?: Subscription;
  private detailRequest?: Subscription;
  private listReturn?: DeskListReturn;

  protected readonly filters = [
    { label: 'Waiting for your decision', state: 'WAITING' },
    { label: 'You approved', state: 'APPROVED' },
    { label: 'You rejected', state: 'REJECTED' },
  ] as const;
  private readonly sorts = signal({
    WAITING: 'DEADLINE_ASC' as 'DEADLINE_ASC' | 'DEADLINE_DESC',
    APPROVED: 'SUBMITTED_DESC' as 'SUBMITTED_ASC' | 'SUBMITTED_DESC',
    REJECTED: 'SUBMITTED_DESC' as 'SUBMITTED_ASC' | 'SUBMITTED_DESC',
  });
  protected readonly amount = deskAmountFormat();
  protected readonly filter = signal<ReviewState>('WAITING');
  protected readonly waiting = computed(() => this.filter() === 'WAITING');
  protected readonly sort = computed(() => this.sorts()[this.filter()]);
  protected readonly paging = new DeskPaging();
  protected readonly reading = new DeskReadingOrder();
  protected readonly list = signal<DeskPageResult<ReviewerRow> | null>(null);
  protected readonly listBusy = signal(false);
  protected readonly listError = signal('');
  protected readonly listNotice = signal('');
  protected readonly openingId = signal<string | null>(null);
  protected readonly detail = signal<ReviewerDetails | null>(null);
  protected readonly detailError = signal<'unavailable' | 'load' | null>(null);
  protected readonly now = signal(Date.now());
  protected readonly late = computed(() => {
    const application = this.detail();
    return !!application?.canDecide && !!application.reviewDeadline &&
      Date.parse(application.reviewDeadline) <= this.now();
  });
  protected readonly comment = signal('');
  protected readonly voteBusy = signal(false);
  protected readonly voteError = signal('');
  protected readonly needsVerification = signal(false);
  readonly inboxLinkBlockReason = computed(() => this.voteBusy() || this.needsVerification()
    ? 'Finish recording or checking your decision to open a linked application.' : '');

  constructor() {
    this.loadList();
    this.focusAfterRender('#review-heading');
    const timer = setInterval(() => this.now.set(Date.now()), 1_000);
    this.destroyRef.onDestroy(() => {
      clearInterval(timer);
      this.drafts.clear();
    });
  }

  protected date(value: string): string {
    return this.dateFormat.format(new Date(value));
  }

  protected changeFilter(state: ReviewState): void {
    if (state !== this.filter()) {
      this.filter.set(state);
      this.changePage(0);
    }
  }

  protected changeSort(sort: string): void {
    const filter = this.filter();
    if (filter === 'WAITING') {
      if (sort !== 'DEADLINE_ASC' && sort !== 'DEADLINE_DESC') return;
    } else if (sort !== 'SUBMITTED_ASC' && sort !== 'SUBMITTED_DESC') {
      return;
    }
    this.sorts.update((sorts) => ({ ...sorts, [filter]: sort }));
    this.changePage(0);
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
    const restore = this.listReturn;
    this.listRequest = loadDeskPage(
      this.paging, (page, size) => this.api.list(query, page, size), () => this.api.ids(query), restore,
    ).pipe(
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: ({ result, id }) => {
        this.paging.page.set(result.page);
        this.list.set(result);
        this.listBusy.set(false);
        this.listReturn = undefined;
        if (restore) restoreDeskFocus(this.element, this.injector, id, '#review-heading');
      },
      error: () => {
        this.listBusy.set(false);
        this.listError.set('Could not load your review queue.');
        if (restore) this.focusAfterRender('#retry-review-list');
      },
    });
  }

  protected open(id: string): void {
    if (this.openingId() || this.listBusy()) return;
    this.listNotice.set('');
    this.openingId.set(id);
    this.openingRequest = this.api.ids(this.query()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (ids) => {
        this.openingId.set(null);
        if (this.reading.open(ids, id)) {
          this.loadDetail();
          this.focusAfterRender('#close-details');
        } else {
          const index = this.list()?.items.findIndex((row) => row.id === id) ?? 0;
          this.listReturn = { id, index: this.paging.page() * this.paging.size() + Math.max(0, index) };
          this.listNotice.set('Application no longer available. The list has been refreshed.');
          this.loadList();
        }
      },
      error: () => {
        this.openingId.set(null);
        this.listNotice.set('Could not open this application. Select it again to retry.');
      },
    });
  }

  openInboxApplication(id: string): void {
    if (this.inboxLinkBlockReason()) return;
    this.openingRequest?.unsubscribe();
    this.openingId.set(null);
    this.reading.open([id], id);
    this.loadDetail(false, true);
    this.focusAfterRender('#close-details');
  }

  protected move(direction: -1 | 1): void {
    if (this.voteBusy()) return;
    this.openingRequest?.unsubscribe();
    this.reading.move(direction);
    this.loadDetail();
    const navigation = 'portal-desk-card-navigation button';
    if (direction === -1 && !this.reading.hasPrevious()) {
      this.focusAfterRender(navigation + ':last-child');
    } else if (direction === 1 && !this.reading.hasNext()) {
      this.focusAfterRender(navigation + ':first-child');
    }
  }

  protected loadDetail(verifyDecision = false, fromInbox = false): void {
    const id = this.reading.id();
    if (!id) return;
    this.detailRequest?.unsubscribe();
    if (!verifyDecision) {
      this.detail.set(null);
      this.detailError.set(null);
      this.needsVerification.set(false);
      this.voteError.set('');
      this.comment.set(this.drafts.get(id) ?? '');
    }
    this.detailRequest = this.api.detail(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (detail) => {
        this.voteBusy.set(false);
        this.needsVerification.set(false);
        this.detail.set(detail);
        if (fromInbox) {
          this.filter.set(detail.decision?.outcome === 'APPROVE' ? 'APPROVED' :
            detail.decision?.outcome === 'REJECT' ? 'REJECTED' : 'WAITING');
          this.openingRequest = this.api.ids(this.query()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: (ids) => { this.reading.open(ids, id); },
            error: () => { /* Keep the application available as a single card. */ },
          });
        }
        if (detail.decision) {
          this.drafts.delete(id);
          if (verifyDecision) this.focusAfterRender('#recorded-decision');
        } else if (verifyDecision) {
          this.voteError.set('No decision was found. You can try again.');
          this.focusAfterRender('#review-comment');
        }
      },
      error: (error: unknown) => {
        this.voteBusy.set(false);
        if (error instanceof HttpErrorResponse && error.status === 404) {
          this.showUnavailable(id);
          if (verifyDecision) this.focusAfterRender('#detail-heading');
        } else if (verifyDecision) {
          this.voteError.set('Could not check whether your decision was recorded.');
          this.focusAfterRender('#check-decision');
        } else {
          this.detailError.set('load');
        }
      },
    });
  }

  protected closeDetails(): void {
    if (this.voteBusy()) return;
    this.openingRequest?.unsubscribe();
    const id = this.reading.id();
    const index = this.reading.position();
    this.detailRequest?.unsubscribe();
    this.detail.set(null);
    this.reading.clear();
    this.listNotice.set('');
    this.listReturn = id ? { id, index } : undefined;
    this.loadList();
  }

  protected updateComment(value: string): void {
    const id = this.reading.id();
    if (id) {
      this.comment.set(value);
      this.drafts.set(id, value);
    }
  }

  protected decide(outcome: ReviewOutcome): void {
    const application = this.detail();
    if (!application?.canDecide || this.voteBusy() || this.needsVerification()) return;
    this.voteBusy.set(true);
    this.voteError.set('');
    const comment = this.comment();
    this.api.decide(application.id, outcome, comment.trim() ? comment : null)
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (decision) => {
          this.voteBusy.set(false);
          this.drafts.delete(application.id);
          this.detail.set({ ...application, canDecide: false, decision });
          this.focusAfterRender('#recorded-decision');
        },
        error: (error: unknown) => {
          const status = error instanceof HttpErrorResponse ? error.status : 0;
          if (status === 404) {
            this.voteBusy.set(false);
            this.showUnavailable(application.id);
            this.focusAfterRender('#detail-heading');
          } else if (status === 400 || status === 401 || status === 403) {
            this.voteBusy.set(false);
            this.voteError.set('Could not record your decision. Review your comment and try again.');
            this.focusAfterRender('#review-comment');
          } else {
            this.checkDecision();
          }
        },
      });
  }

  protected checkDecision(): void {
    this.voteBusy.set(true);
    this.needsVerification.set(true);
    this.voteError.set('');
    this.loadDetail(true);
  }

  private showUnavailable(id: string): void {
    this.detail.set(null);
    this.detailError.set('unavailable');
    this.drafts.delete(id);
  }

  private query(): ReviewerQuery {
    const filter = this.filter();
    const sorts = this.sorts();
    return filter === 'WAITING' ? { reviewState: filter, sort: sorts.WAITING } :
      { reviewState: filter, sort: sorts[filter] };
  }

  private focusAfterRender(selector: string): void {
    afterNextRender(() => this.element.querySelector<HTMLElement>(selector)?.focus(), { injector: this.injector });
  }
}
