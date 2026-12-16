import { HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, throwError } from 'rxjs';
import { DeskPageResult, DeskPageSize } from './desk-navigation';
import { PortalSession } from './portal-session';

export type ReviewState = 'WAITING' | 'APPROVED' | 'REJECTED';
export type ReviewOutcome = 'APPROVE' | 'REJECT';

export type ReviewerQuery =
  | { reviewState: 'WAITING'; sort: 'DEADLINE_ASC' | 'DEADLINE_DESC' }
  | { reviewState: 'APPROVED' | 'REJECTED'; sort: 'SUBMITTED_ASC' | 'SUBMITTED_DESC' };

export interface ReviewerRow {
  id: string;
  title: string;
  amount: string;
  currency: 'EUR' | 'USD';
  createdAt: string;
  reviewDeadline: string | null;
}

export interface ReviewerDecision {
  outcome: ReviewOutcome;
  comment: string | null;
  recordedAt: string;
}

export interface ReviewerDetails extends ReviewerRow {
  description: string;
  categoryId: string;
  categoryName: string;
  costCenterId: string;
  costCenterName: string;
  canDecide: boolean;
  decision?: ReviewerDecision;
}

const applications = '/api/v1/applications';

@Injectable()
export class ReviewerApi {
  private readonly session = inject(PortalSession);

  list(query: ReviewerQuery, page: number, size: DeskPageSize): Observable<DeskPageResult<ReviewerRow>> {
    return this.request(() => this.session.get(applications, this.params(query).set('page', page).set('size', size)));
  }

  ids(query: ReviewerQuery): Observable<string[]> {
    return this.request(() => this.session.get(applications + '/ids', this.params(query)));
  }

  detail(id: string): Observable<ReviewerDetails> {
    return this.request(() => this.session.get(this.detailPath(id)));
  }

  decide(id: string, outcome: ReviewOutcome, comment: string | null): Observable<ReviewerDecision> {
    return this.request(() => this.session.write('POST', this.detailPath(id) + '/decisions', { outcome, comment }));
  }

  private params(query: ReviewerQuery): HttpParams {
    return new HttpParams().set('reviewState', query.reviewState).set('sort', query.sort);
  }

  private detailPath(id: string): string {
    return applications + '/' + encodeURIComponent(id);
  }

  private request<T>(request: () => Observable<T>): Observable<T> {
    return this.session.role() === 'APPROVER' ? request() :
      throwError(() => new Error('A Reviewer account is required'));
  }
}
