import { Component, computed, input, output } from '@angular/core';
import { DeskPageSize, deskPageSizes } from './desk-navigation';

@Component({
  selector: 'portal-desk-pagination',
  template: `
    <div class="desk-footer">
      <span aria-live="polite">{{ range() }}</span>
      <nav [attr.aria-label]="label()">
        <label>Rows per page
          <select #sizeSelect class="desk-select" [value]="size()"
                  (change)="changeSize(sizeSelect.value)">
            @for (option of sizes; track option) {
              <option [value]="option">{{ option }}</option>
            }
          </select>
        </label>
        <button type="button" class="desk-button" [disabled]="busy() || page() === 0"
                (click)="pageChange.emit(page() - 1)">Previous</button>
        <button type="button" class="desk-button" [disabled]="busy() || page() + 1 >= totalPages()"
                (click)="pageChange.emit(page() + 1)">Next</button>
      </nav>
    </div>
  `,
})
export class DeskPagination {
  readonly label = input('Application pages');
  readonly page = input.required<number>();
  readonly total = input.required<number>();
  readonly totalPages = input.required<number>();
  readonly size = input.required<DeskPageSize>();
  readonly busy = input(false);
  readonly pageChange = output<number>();
  readonly sizeChange = output<DeskPageSize>();

  protected readonly sizes = deskPageSizes;
  private readonly numbers = new Intl.NumberFormat();
  protected readonly range = computed(() => {
    if (this.busy()) return '';
    const format = (number: number) => this.numbers.format(number);
    const total = this.total();
    if (total === 0) return '0 applications';
    const start = this.page() * this.size();
    const end = Math.min(start + this.size(), total);
    const range = start + 1 === end ? format(end) : `${format(start + 1)}–${format(end)}`;
    const noun = total === 1 ? 'application' : 'applications';
    return `${range} of ${format(total)} ${noun}`;
  });

  protected changeSize(value: string): void {
    const size = this.sizes.find((option) => String(option) === value);
    if (size) this.sizeChange.emit(size);
  }
}
