import { computed, signal } from '@angular/core';

export const deskPageSizes = [20, 50, 100] as const;
export type DeskPageSize = (typeof deskPageSizes)[number];

export interface DeskPageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export class DeskPaging {
  readonly size = signal<DeskPageSize>(20);
  readonly page = signal(0);

  changeSize(size: DeskPageSize): void {
    this.size.set(size);
    this.page.set(0);
  }

  pageFor(index: number): number {
    return Math.floor(index / this.size());
  }
}

/** A card keeps its opening order even when the underlying list changes. */
export class DeskReadingOrder {
  private readonly ids = signal<readonly string[]>([]);
  private readonly index = signal(0);
  readonly position = this.index.asReadonly();
  readonly count = computed(() => this.ids().length);
  readonly id = computed(() => this.ids()[this.index()]);
  readonly hasPrevious = computed(() => this.index() > 0);
  readonly hasNext = computed(() => this.index() + 1 < this.count());

  open(ids: readonly string[], id: string): boolean {
    const index = ids.indexOf(id);
    if (index === -1) return false;
    this.ids.set(ids);
    this.index.set(index);
    return true;
  }

  move(direction: -1 | 1): void {
    if (direction === -1 ? this.hasPrevious() : this.hasNext()) {
      this.index.update((index) => index + direction);
    }
  }

  clear(): void {
    this.ids.set([]);
    this.index.set(0);
  }
}

/** Use the last viewed ID or the row now nearest its previous position. */
export function returnIndex(ids: readonly string[], id: string, previousIndex: number): number {
  const index = ids.indexOf(id);
  return index < 0 ? Math.max(0, Math.min(previousIndex, ids.length - 1)) : index;
}
