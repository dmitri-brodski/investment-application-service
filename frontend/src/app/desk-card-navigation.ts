import { Component, input, output } from '@angular/core';
import { DeskReadingOrder } from './desk-navigation';

@Component({
  selector: 'portal-desk-card-navigation',
  template: `
    <nav class="desk-card-navigation" aria-label="Browse application details">
      <button type="button" class="desk-button" [disabled]="!order().hasPrevious()"
              (click)="move.emit(-1)">Previous</button>
      <span aria-live="polite">{{ order().position() + 1 }} of {{ order().count() }}</span>
      <button type="button" class="desk-button" [disabled]="!order().hasNext()"
              (click)="move.emit(1)">Next</button>
    </nav>
  `,
})
export class DeskCardNavigation {
  readonly order = input.required<DeskReadingOrder>();
  readonly move = output<-1 | 1>();
}
