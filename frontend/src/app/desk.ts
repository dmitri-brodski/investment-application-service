import { Component, computed, inject, input, viewChild } from '@angular/core';
import { ApplicantDesk } from './applicant-desk';
import { DeskInbox } from './desk-inbox';
import { PortalRole, PortalSession } from './portal-session';
import { ReviewerDesk } from './reviewer-desk';

@Component({
  imports: [ApplicantDesk, DeskInbox, ReviewerDesk],
  templateUrl: './desk.html',
  styleUrl: './desk.css',
})
export class DeskPage {
  protected readonly session = inject(PortalSession);
  readonly role = input.required<PortalRole>();
  // Give each sign-in its own desk, even when the previous account had the same role.
  protected readonly deskSessions = computed(() =>
    this.session.role() === this.role() ? [{ identity: this.session.identity() }] : [],
  );
  private readonly applicant = viewChild(ApplicantDesk);
  private readonly reviewer = viewChild(ReviewerDesk);
  protected readonly inboxLinkBlockReason = computed(() =>
    this.applicant()?.inboxLinkBlockReason() ?? this.reviewer()?.inboxLinkBlockReason() ?? '',
  );

  protected openInboxApplication(id: string): void {
    const desk = this.applicant() ?? this.reviewer();
    desk?.openInboxApplication(id);
  }
}
