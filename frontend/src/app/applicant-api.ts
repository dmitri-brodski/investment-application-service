import { HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, throwError } from 'rxjs';
import { DeskPageResult, DeskPageSize } from './desk-navigation';
import { PortalSession } from './portal-session';

export type ApplicationStatus = 'PENDING' | 'APPROVED' | 'REJECTED';
export type SubmissionSort = 'SUBMITTED_DESC' | 'SUBMITTED_ASC';
export type ApplicationCurrency = 'EUR' | 'USD';

export interface ApplicantQuery {
  status?: ApplicationStatus;
  sort: SubmissionSort;
}

export interface ApplicationDraft {
  title: string;
  description: string;
  amount: string;
  currency: ApplicationCurrency;
  categoryId: string;
  costCenterId: string;
}

export interface ApplicantRow {
  id: string;
  title: string;
  amount: string;
  currency: ApplicationCurrency;
  status: ApplicationStatus;
  createdAt: string;
}

export interface ApplicantDetails extends ApplicantRow, ApplicationDraft {
  categoryName: string;
  costCenterName: string;
  reviewDeadline: string | null;
  finalizedAt: string | null;
  comments: string[];
  resolutionReason?: 'REVIEW_EXPIRED';
  resolutionMessage?: string;
}

export interface Category {
  id: string;
  name: string;
  costCenters: { id: string; name: string }[];
}

const applications = '/api/v1/applications';

@Injectable()
export class ApplicantApi {
  private readonly session = inject(PortalSession);

  list(query: ApplicantQuery, page: number, size: DeskPageSize): Observable<DeskPageResult<ApplicantRow>> {
    return this.request(() => this.session.get(applications, this.params(query).set('page', page).set('size', size)));
  }

  ids(query: ApplicantQuery): Observable<string[]> {
    return this.request(() => this.session.get(applications + '/ids', this.params(query)));
  }

  detail(id: string): Observable<ApplicantDetails> {
    return this.request(() => this.session.get(applications + '/' + encodeURIComponent(id)));
  }

  categories(): Observable<Category[]> {
    return this.request(() => this.session.get('/api/v1/categories'));
  }

  submit(draft: ApplicationDraft): Observable<ApplicantDetails> {
    return this.request(() => this.session.write('POST', applications, draft));
  }

  private params(query: ApplicantQuery): HttpParams {
    const params = new HttpParams().set('sort', query.sort);
    return query.status ? params.set('status', query.status) : params;
  }

  private request<T>(request: () => Observable<T>): Observable<T> {
    return this.session.role() === 'REQUESTER' ? request() :
      throwError(() => new Error('An Applicant account is required'));
  }
}
