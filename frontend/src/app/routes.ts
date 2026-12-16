import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { DeskPage } from './desk';
import { PortalRole, PortalSession, deskPaths } from './portal-session';
import { SignInPage } from './sign-in';

const signedOut: CanActivateFn = () => {
  const role = inject(PortalSession).role();
  return role ? inject(Router).parseUrl(deskPaths[role]) : true;
};

const assignedRole: CanActivateFn = (route) => {
  const role = inject(PortalSession).role();
  if (role && role === route.data['role']) {
    return true;
  }
  return inject(Router).parseUrl(role ? deskPaths[role] : '/sign-in');
};

export const routes: Routes = [
  { path: 'sign-in', component: SignInPage, canActivate: [signedOut], title: 'Investment Portal' },
  {
    path: 'investment-desk', component: DeskPage, canActivate: [assignedRole],
    data: { role: 'REQUESTER' satisfies PortalRole }, title: 'Investment Desk · Investment Portal',
  },
  {
    path: 'review-desk', component: DeskPage, canActivate: [assignedRole],
    data: { role: 'APPROVER' satisfies PortalRole }, title: 'Review Desk · Investment Portal',
  },
  { path: '**', redirectTo: 'sign-in' },
];
