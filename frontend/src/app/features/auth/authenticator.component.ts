import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService, TotpEnrolment } from '../../core/auth/auth.service';
import { landingFor } from '../../core/auth/landing';

/**
 * Authenticator set-up. Clinical, financial and administrative roles must use
 * one; after the grace period a password alone opens only this screen. The
 * key is shown for typing into the app, grouped in fours; it is not stored
 * here and is not shown again.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-authenticator',
    imports: [CommonModule, FormsModule],
    template: `
    <section class="max-w-xl mx-auto bg-white border border-line rounded-card p-7 flex flex-col gap-4"
             aria-labelledby="authenticator-title">
      <h1 id="authenticator-title" class="text-lg font-bold">Authenticator app</h1>
      @if (auth.currentUser(); as user) {
        @if (user.mfaEnrolmentOnly && user.mfaEnrolled) {
          <p class="text-sm leading-relaxed">
            An authenticator is set up for your account, but this session was opened without it.
            Sign out and sign in again with the six digit code.
          </p>
          <button type="button" (click)="signOut()" class="self-start min-h-[44px] px-4 rounded-field bg-brand text-white font-bold">
            Sign out
          </button>
        } @else if (user.mfaEnrolled) {
          <p class="text-sm leading-relaxed">An authenticator is set up. Every sign-in asks for its code.</p>
        } @else {
          @if (user.mfaEnrolmentOnly) {
            <p role="alert" class="text-sm leading-relaxed text-[#8A4A12] bg-[#FBEEE1] border border-[#EBD3B8] rounded-field px-4 py-3">
              Your role needs an authenticator app, and the time to set one up has passed.
              Nothing else opens until it is set up.
            </p>
          }
          @if (!enrolment()) {
            <p class="text-sm leading-relaxed">
              Install an authenticator app on your phone (any app that supports time-based codes), then start the set-up.
            </p>
            <button type="button" (click)="start()" [disabled]="busy()"
                    class="self-start min-h-[44px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">
              Start set-up
            </button>
          } @else {
            <p class="text-sm leading-relaxed">In the app, add an account and type this key:</p>
            <p class="font-mono text-base tracking-wider bg-canvas border border-line rounded-field px-4 py-3"
               aria-label="Set-up key">{{ grouped() }}</p>
            <p class="text-xs text-slate">
              On a phone with the app installed, <a [href]="enrolment()!.otpauthUri" class="underline">open the set-up link</a> instead.
            </p>
            <label for="totp" class="text-sm font-semibold">Code shown in the app</label>
            <input id="totp" name="totp" [(ngModel)]="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6"
                   class="min-h-[44px] px-3 border border-line rounded-field text-base w-40 tracking-widest" />
            <button type="button" (click)="confirm()" [disabled]="busy() || !validCode()"
                    class="self-start min-h-[44px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">
              Confirm
            </button>
          }
        }
        @if (error()) {
          <p role="alert" class="text-sm text-critical">{{ error() }}</p>
        }
      }
    </section>
  `
})
export class AuthenticatorComponent {
  readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  readonly enrolment = signal<TotpEnrolment | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  code = '';

  grouped(): string {
    return (this.enrolment()?.secret ?? '').replace(/(.{4})/g, '$1 ').trim();
  }

  validCode(): boolean {
    return /^\d{6}$/.test(this.code);
  }

  start(): void {
    this.busy.set(true);
    this.error.set(null);
    this.auth.startTotp().subscribe({
      next: (e) => {
        this.busy.set(false);
        this.enrolment.set(e);
      },
      error: (err: HttpErrorResponse) => this.fail(err, 'The set-up could not be started.')
    });
  }

  confirm(): void {
    this.busy.set(true);
    this.error.set(null);
    this.auth.confirmTotp(this.code).subscribe({
      next: (user) => {
        this.busy.set(false);
        this.enrolment.set(null);
        this.code = '';
        this.router.navigateByUrl(landingFor(user.roles));
      },
      error: (err: HttpErrorResponse) => this.fail(err, 'The code was not accepted.')
    });
  }

  signOut(): void {
    this.auth.logout().subscribe(() => this.router.navigate(['/sign-in']));
  }

  private fail(err: HttpErrorResponse, fallback: string): void {
    this.busy.set(false);
    this.error.set((err.error?.error?.message as string | undefined) ?? fallback);
  }
}
