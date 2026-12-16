import { HttpParams } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { deskDateFormat } from './desk-format';
import { DeskPageResult } from './desk-navigation';
import { PortalSession } from './portal-session';

const path = '/api/v1/notifications';
const pageSize = 20;

interface InboxMessage {
  id: string;
  type: 'APPLICATION_ACCEPTED' | 'APPLICATION_REVIEW_REQUESTED' | 'APPLICATION_FINALIZED';
  applicationId: string;
  message: string;
  occurredAt: string;
  readAt: string | null;
  status?: 'APPROVED' | 'REJECTED';
  resolutionReason?: 'REVIEW_EXPIRED';
}

interface InboxPage extends DeskPageResult<InboxMessage> {
  hasUnread: boolean;
}

@Component({
  selector: 'portal-desk-inbox',
  templateUrl: './desk-inbox.html',
  styleUrl: './desk-inbox.css',
})
export class DeskInbox {
  protected readonly session = inject(PortalSession);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly inboxButton = viewChild.required<ElementRef<HTMLButtonElement>>('inboxButton');
  private readonly closeButton = viewChild.required<ElementRef<HTMLButtonElement>>('closeButton');
  private readonly dateFormat = deskDateFormat();
  private readonly signInCheck: Subscription;
  private listRequest?: Subscription;
  private requestedPage = 0;

  readonly linkBlockReason = input('');
  readonly applicationOpened = output<string>();
  protected readonly hasUnread = signal(false);
  protected readonly showNotice = signal(false);
  protected readonly list = signal<InboxPage | null>(null);
  protected readonly loading = signal(false);
  protected readonly loadFailed = signal(false);
  protected readonly refreshed = signal(false);
  protected readonly marking = signal<string | null>(null);
  protected readonly busy = computed(() => this.loading() || this.marking() !== null);
  protected readonly failedMarks = signal<ReadonlyMap<string, InboxMessage>>(new Map());

  constructor() {
    this.signInCheck = this.getPage(0, 1).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ({ hasUnread }) => {
        this.hasUnread.set(hasUnread);
        this.showNotice.set(hasUnread);
      },
      error: () => { /* The full inbox can still be opened manually. */ },
    });
  }

  protected title(message: InboxMessage): string {
    switch (message.type) {
      case 'APPLICATION_ACCEPTED': return 'Submission confirmation';
      case 'APPLICATION_REVIEW_REQUESTED': return 'Review requested';
      case 'APPLICATION_FINALIZED':
        if (message.resolutionReason === 'REVIEW_EXPIRED') return 'Review expired';
        if (message.status === 'APPROVED') return 'Application approved';
        if (message.status === 'REJECTED') return 'Application rejected';
        return 'Application finalized';
    }
  }

  protected date(value: string): string {
    return this.dateFormat.format(new Date(value));
  }

  protected open(): void {
    this.showNotice.set(false);
    this.dialog().nativeElement.showModal();
    this.closeButton().nativeElement.focus();
    this.load(0);
  }

  protected dismiss(): void {
    this.showNotice.set(false);
    this.inboxButton().nativeElement.focus();
  }

  protected close(): void {
    this.dialog().nativeElement.close();
    this.inboxButton().nativeElement.focus();
  }

  protected handleDialogKey(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      this.close();
    }
    if (event.key !== 'Tab') return;

    const dialog = this.dialog().nativeElement;
    const buttons = dialog.querySelectorAll<HTMLButtonElement>('button:not(:disabled)');
    const first = buttons[0];
    const last = buttons[buttons.length - 1];
    const active = dialog.ownerDocument.activeElement;
    if (!Array.from(buttons).some((button) => button === active) || active === (event.shiftKey ? first : last)) {
      event.preventDefault();
      (event.shiftKey ? last : first)?.focus();
    }
  }

  protected refresh(): void {
    if (!this.busy()) this.load(this.list()?.page ?? 0, true);
  }

  protected turnPage(direction: -1 | 1): void {
    const current = this.list();
    if (!current || this.busy()) return;
    const page = current.page + direction;
    if (page >= 0 && page < current.totalPages) this.load(page);
  }

  private load(page: number, manual = false): void {
    this.signInCheck.unsubscribe();
    this.listRequest?.unsubscribe();
    this.requestedPage = page;
    this.loading.set(true);
    this.loadFailed.set(false);
    this.refreshed.set(false);
    this.listRequest = this.getPage(page, pageSize).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (result) => {
        if (page > 0 && result.items.length === 0) {
          this.load(Math.min(page - 1, Math.max(0, result.totalPages - 1)), manual);
          return;
        }
        this.list.set(result);
        this.hasUnread.set(result.hasUnread);
        for (const message of result.items) {
          if (message.readAt) this.clearMarkError(message.id);
        }
        this.loading.set(false);
        this.refreshed.set(manual);
      },
      error: () => {
        this.loading.set(false);
        this.loadFailed.set(true);
      },
    });
  }

  protected retryLoad(): void {
    this.closeButton().nativeElement.focus();
    this.load(this.requestedPage);
  }

  protected openApplication(message: InboxMessage): void {
    if (this.linkBlockReason() || this.marking()) return;
    this.close();
    this.markRead(message);
    this.applicationOpened.emit(message.applicationId);
  }

  protected markRead(message: InboxMessage, nextFocus?: HTMLButtonElement): void {
    if (this.marking()) return;
    if (this.dialog().nativeElement.open) nextFocus?.focus();
    this.marking.set(message.id);
    this.session.write<void>('PATCH', `${path}/${encodeURIComponent(message.id)}`, { read: true }).pipe(
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: () => {
        this.clearMarkError(message.id);
        this.marking.set(null);
        this.load(this.requestedPage);
      },
      error: () => {
        this.marking.set(null);
        this.failedMarks.update((messages) => new Map(messages).set(message.id, message));
      },
    });
  }

  private getPage(page: number, size: number) {
    return this.session.get<InboxPage>(path, new HttpParams().set('page', page).set('size', size));
  }

  private clearMarkError(id: string): void {
    if (!this.failedMarks().has(id)) return;
    this.failedMarks.update((messages) => {
      const remaining = new Map(messages);
      remaining.delete(id);
      return remaining;
    });
  }
}
