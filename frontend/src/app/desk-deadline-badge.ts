import { Component, computed, input, signal } from '@angular/core';

const minute = 60_000;
const hour = 60 * minute;

function deadlineHint(remaining: number): string {
  if (remaining <= 0) return 'Review deadline passed. Review is still open.';
  const totalMinutes = Math.ceil(remaining / minute);
  const totalHours = Math.floor(totalMinutes / 60);
  const days = totalHours >= 72 ? Math.floor(totalHours / 24) : 0;
  const hours = totalHours - days * 24;
  const minutes = totalMinutes % 60;
  const duration = [days && days + 'd', hours && hours + 'h', minutes && minutes + 'm'];
  return 'Expires in ' + duration.filter(Boolean).join(' ');
}

@Component({
  selector: 'portal-desk-deadline-badge',
  template: `
    <span class="deadline-container" [class.dismissed]="dismissed()"
          (mouseenter)="dismissed.set(false)">
      <time class="review-deadline" tabindex="0" [attr.datetime]="deadline()"
            [attr.data-urgency]="urgency()" [attr.aria-describedby]="hintId()"
            (focus)="dismissed.set(false)" (keydown.escape)="dismiss($event)">{{ date() }}</time>
      <span class="deadline-hint" [id]="hintId()" role="tooltip">{{ hint() }}</span>
    </span>
  `,
  styleUrl: './desk-deadline-badge.css',
})
export class DeskDeadlineBadge {
  readonly deadline = input.required<string>();
  readonly date = input.required<string>();
  readonly now = input.required<number>();
  readonly hintId = input.required<string>();
  private readonly remaining = computed(() => Date.parse(this.deadline()) - this.now());
  protected readonly urgency = computed(() => {
    const remaining = this.remaining();
    if (remaining < 24 * hour) return 'urgent';
    if (remaining <= 72 * hour) return 'soon';
    return 'normal';
  });
  protected readonly hint = computed(() => deadlineHint(this.remaining()));
  protected readonly dismissed = signal(false);

  protected dismiss(event: Event): void {
    if (!this.dismissed()) {
      this.dismissed.set(true);
      event.stopPropagation();
    }
  }
}
