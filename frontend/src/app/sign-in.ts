import { HttpErrorResponse } from '@angular/common/http';
import {
  Component, DestroyRef, ElementRef, afterNextRender, inject, signal, viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { finalize } from 'rxjs';
import { PortalSession, deskPaths } from './portal-session';

@Component({
  imports: [ReactiveFormsModule],
  templateUrl: './sign-in.html',
  styleUrl: './sign-in.css',
})
export class SignInPage {
  private readonly session = inject(PortalSession);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly username = viewChild.required<ElementRef<HTMLInputElement>>('username');
  private readonly password = viewChild.required<ElementRef<HTMLInputElement>>('password');

  protected readonly form = new FormGroup({
    username: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    password: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
  });
  protected readonly pending = signal(false);
  protected readonly message = signal('');

  constructor() {
    afterNextRender(() => this.username().nativeElement.focus());
  }

  protected signIn(): void {
    if (this.pending() || this.form.invalid) {
      return;
    }
    const { username, password } = this.form.getRawValue();
    this.form.controls.password.reset();
    this.message.set('');
    this.pending.set(true);
    this.session.signIn(username, password).pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.pending.set(false)),
    ).subscribe({
      next: (role) => { void this.router.navigateByUrl(deskPaths[role], { replaceUrl: true }); },
      error: (error: unknown) => {
        this.message.set(error instanceof HttpErrorResponse && error.status === 401
          ? 'Check your username and password and try again.'
          : 'Sign-in is unavailable. Try again in a moment.');
        this.password().nativeElement.focus();
      },
    });
  }
}
