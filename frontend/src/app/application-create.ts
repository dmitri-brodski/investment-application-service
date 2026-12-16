import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  Component, DestroyRef, ElementRef, Injector, afterNextRender, computed, inject, output, signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { from, map, mergeMap, switchMap, toArray } from 'rxjs';
import { ApplicantApi, ApplicantDetails, ApplicationDraft, Category } from './applicant-api';

const descriptionLimit = 1000;
const allApplications = { sort: 'SUBMITTED_DESC' } as const;

type DraftField = keyof ApplicationDraft;
type FieldErrors = Partial<Record<DraftField, string>>;

const fieldNames: readonly DraftField[] = ['title', 'description', 'amount', 'currency', 'categoryId', 'costCenterId'];
const emptyDraft: ApplicationDraft = {
  title: '', description: '', amount: '', currency: 'EUR', categoryId: '', costCenterId: '',
};

interface SubmissionAttempt {
  draft: ApplicationDraft;
  baseline: ReadonlySet<string>;
}

function exactAmount(amount: string): string {
  const [whole, fraction = ''] = amount.split('.');
  return (whole || '0').replace(/^0+(?=[0-9])/, '') + '.' + fraction.padEnd(2, '0');
}

@Component({
  selector: 'portal-application-create',
  imports: [NgTemplateOutlet],
  templateUrl: './application-create.html',
  styles: ':host([hidden]) { display: none; }',
})
export class ApplicationCreate {
  private readonly api = inject(ApplicantApi);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly numbers = new Intl.NumberFormat();
  private readonly decimal = this.numbers.formatToParts(1.5).find(({ type }) => type === 'decimal')?.value ?? '.';

  readonly created = output<string>();
  readonly canceled = output<boolean>();

  protected readonly draft = signal(emptyDraft);
  protected readonly categories = signal<Category[]>([]);
  protected readonly catalogueState = signal<'loading' | 'ready' | 'error'>('loading');
  protected readonly centers = computed(() =>
    this.categories().find(({ id }) => id === this.draft().categoryId)?.costCenters ?? [],
  );
  protected readonly limit = descriptionLimit;
  protected readonly counter = computed(() => {
    const left = this.limit - this.draft().description.length;
    return this.numbers.format(Math.max(left, 0)) + (left === 1 ? ' character left' : ' characters left');
  });
  protected readonly errors = signal<FieldErrors>({});
  protected readonly message = signal('');
  protected readonly work = signal<'submitting' | 'checking' | null>(null);
  readonly busy = computed(() => this.work() !== null);
  protected readonly attempt = signal<SubmissionAttempt | null>(null);
  protected readonly checked = signal(false);

  constructor() {
    this.loadCatalogue();
  }

  cancel(): void {
    if (!this.work()) this.canceled.emit(this.attempt() !== null);
  }

  protected loadCatalogue(): void {
    this.catalogueState.set('loading');
    this.api.categories().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (categories) => {
        this.categories.set(categories);
        this.catalogueState.set('ready');
      },
      error: () => this.catalogueState.set('error'),
    });
  }

  protected update<K extends DraftField>(field: K, value: ApplicationDraft[K]): void {
    const current = this.draft();
    this.draft.set({
      ...current, [field]: value,
      costCenterId: field === 'categoryId' ? '' : field === 'costCenterId' ? value : current.costCenterId,
    });
    this.errors.update((errors) => {
      const updated = { ...errors };
      delete updated[field];
      if (field === 'categoryId') delete updated.costCenterId;
      return updated;
    });
  }

  protected submit(event: Event): void {
    event.preventDefault();
    if (this.work() || this.attempt() || this.catalogueState() !== 'ready') return;
    this.message.set('');

    const draft = this.draft();
    const amount = draft.amount.trim().replace(this.decimal, '.');
    const errors: FieldErrors = {};
    if (!draft.title.trim()) errors.title = 'Enter a title.';
    if (!draft.description.trim()) errors.description = 'Enter a description.';
    if (draft.description.length > this.limit) errors.description = 'Use no more than 1,000 characters.';
    if (!/^(?:[0-9]+(?:\.[0-9]{1,2})?|\.[0-9]{1,2})$/.test(amount) || !/[1-9]/.test(amount)) {
      errors.amount = 'Enter a positive amount with up to two decimal places.';
    }
    if (!this.categories().some(({ id }) => id === draft.categoryId)) errors.categoryId = 'Select a category.';
    if (!this.centers().some(({ id }) => id === draft.costCenterId)) errors.costCenterId = 'Select a cost center.';
    if (draft.currency !== 'EUR' && draft.currency !== 'USD') errors.currency = 'Select EUR or USD.';
    this.showErrors(errors);
    if (Object.keys(errors).length) return;

    const payload = { ...draft, title: draft.title.trim(), description: draft.description.trim(), amount };
    this.work.set('submitting');
    this.api.ids(allApplications).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (ids) => this.post(payload, ids),
      error: () => {
        this.work.set(null);
        this.message.set('Could not check your application list. Your application was not submitted. Try again.');
        this.focusAfterRender('#submit-application');
      },
    });
  }

  protected reconcile(resubmit = false): void {
    const attempt = this.attempt();
    if (!attempt || this.work() || (resubmit && !this.checked())) return;

    this.work.set('checking');
    this.checked.set(false);
    this.message.set('');
    this.api.ids(allApplications).pipe(
      switchMap((ids) => from(ids.filter((id) => !attempt.baseline.has(id))).pipe(
        mergeMap((id) => this.api.detail(id), 4),
        toArray(),
        map((details) => ({
          ids,
          match: details.find((detail) => this.matches(detail, attempt.draft)),
        })),
      )),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: ({ ids, match }) => {
        this.work.set(null);
        if (match) {
          this.created.emit(match.id);
        } else if (resubmit) {
          this.post(attempt.draft, ids);
        } else {
          this.checked.set(true);
          this.message.set('No matching application was found in your list. You can check again or submit again.');
          this.focusAfterRender('#check-submission');
        }
      },
      error: () => {
        this.work.set(null);
        this.message.set('Could not check your application list. Try the check again before resubmitting.');
        this.focusAfterRender('#check-submission');
      },
    });
  }

  private post(draft: ApplicationDraft, ids: readonly string[]): void {
    this.work.set('submitting');
    this.api.submit(draft).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (detail) => {
        this.work.set(null);
        if (detail?.id) {
          this.created.emit(detail.id);
        } else {
          this.uncertain(draft, ids);
        }
      },
      error: (error: unknown) => {
        this.work.set(null);
        if (error instanceof HttpErrorResponse && error.status === 400 && error.error?.code === 'VALIDATION_FAILED') {
          this.attempt.set(null);
          const fields: FieldErrors = {};
          for (const field of fieldNames) {
            const message = error.error.fields?.[field];
            if (typeof message === 'string') fields[field] = message;
          }
          this.showErrors(fields);
          this.message.set('Check the application fields and try again.');
        } else if (error instanceof HttpErrorResponse && error.status === 403) {
          this.attempt.set(null);
          this.message.set('The service rejected this submission. Try again.');
          this.focusAfterRender('#submit-application');
        } else {
          this.uncertain(draft, ids);
        }
      },
    });
  }

  private uncertain(draft: ApplicationDraft, ids: readonly string[]): void {
    this.attempt.set({ draft, baseline: new Set(ids) });
    this.checked.set(false);
    this.message.set('Submission could not be confirmed. Check your application list before submitting again.');
    this.focusAfterRender('#check-submission');
  }

  private matches(detail: ApplicantDetails, draft: ApplicationDraft): boolean {
    return detail.title === draft.title && detail.description === draft.description &&
      detail.currency === draft.currency && exactAmount(detail.amount) === exactAmount(draft.amount) &&
      detail.categoryId === draft.categoryId && detail.costCenterId === draft.costCenterId;
  }

  private showErrors(errors: FieldErrors): void {
    this.errors.set(errors);
    const first = fieldNames.find((field) => errors[field]);
    if (first) this.focusAfterRender('#create-' + first);
  }

  private focusAfterRender(selector: string): void {
    afterNextRender(() => this.element.querySelector<HTMLElement>(selector)?.focus(), { injector: this.injector });
  }
}
