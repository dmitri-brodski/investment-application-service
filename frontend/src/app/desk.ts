import { Component, inject, input } from '@angular/core';
import { ApplicantDesk } from './applicant-desk';
import { PortalRole, PortalSession } from './portal-session';
import { ReviewerDesk } from './reviewer-desk';

@Component({
  imports: [ApplicantDesk, ReviewerDesk],
  templateUrl: './desk.html',
  styleUrl: './desk.css',
})
export class DeskPage {
  protected readonly session = inject(PortalSession);
  readonly role = input.required<PortalRole>();
}
