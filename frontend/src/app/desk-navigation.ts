import { Injector, afterNextRender, computed, signal } from '@angular/core';
import { Observable, map, of, switchMap } from 'rxjs';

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

export interface DeskListReturn {
  id: string;
  index: number;
}

export function loadDeskPage<T extends { id: string }>(
  paging: DeskPaging,
  getPage: (page: number, size: DeskPageSize) => Observable<DeskPageResult<T>>,
  getIds: () => Observable<string[]>,
  restore?: DeskListReturn,
): Observable<{ result: DeskPageResult<T>; id?: string }> {
  const size = paging.size();
  const target: Observable<{ id?: string; index: number; page: number }> = restore
    ? getIds().pipe(map((ids) => {
      const index = returnIndex(ids, restore.id, restore.index);
      return { id: ids[index], index, page: paging.pageFor(index) };
    }))
    : of({ index: 0, page: paging.page() });

  return target.pipe(
    switchMap(({ id, index, page }) => getPage(page, size).pipe(
      switchMap((result) => {
        if (page > 0 && result.items.length === 0) {
          return getPage(Math.max(0, result.totalPages - 1), size).pipe(
            map((last) => ({ result: last, id: last.items.at(-1)?.id })),
          );
        }
        const nearest = Math.min(index % size, result.items.length - 1);
        const focused = result.items.find((row) => row.id === id) ?? result.items[nearest];
        return of({ result, id: focused?.id });
      }),
    )),
  );
}

export function restoreDeskFocus(root: HTMLElement, injector: Injector, id: string | undefined, heading: string): void {
  afterNextRender(() => {
    const row = id && [...root.querySelectorAll<HTMLTableRowElement>('tr[data-id]')]
      .find((candidate) => candidate.dataset['id'] === id);
    const target = row ? row.querySelector<HTMLButtonElement>('.application-title') : root.querySelector<HTMLElement>(heading);
    target?.focus();
  }, { injector });
}
