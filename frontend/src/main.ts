import { provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { RouterOutlet, provideRouter, withComponentInputBinding } from '@angular/router';
import { routes } from './app/routes';

@Component({
  selector: 'portal-root',
  imports: [RouterOutlet],
  template: '<router-outlet />',
})
class PortalApp {}

void bootstrapApplication(PortalApp, {
  providers: [
    provideHttpClient(withNoXsrfProtection()),
    provideRouter(routes, withComponentInputBinding()),
  ],
});
