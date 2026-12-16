import { Component, ElementRef, afterNextRender, inject, input, viewChild } from '@angular/core';
import { ApplicantDesk } from './applicant-desk';
import { PortalRole, PortalSession } from './portal-session';

@Component({
  imports: [ApplicantDesk],
  templateUrl: './desk.html',
  styleUrl: './desk.css',
})
export class DeskPage {
  protected readonly session = inject(PortalSession);
  private readonly heading = viewChild<ElementRef<HTMLHeadingElement>>('heading');
  readonly role = input.required<PortalRole>();

  constructor() {
    afterNextRender(() => this.heading()?.nativeElement.focus());
  }
}
