import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { landingFor } from '../../core/auth/landing';

type Step = 'credentials' | 'code' | 'new-password';

/**
 * Sign in against the identity service. Three steps share one form:
 * credentials, then a six digit code when the account has one enrolled, or a
 * new password when an administrator issued a temporary one.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-sign-in',
    imports: [CommonModule, ReactiveFormsModule],
    template: `
    <div class="max-w-md mx-auto mt-10 bg-white border border-line rounded-[18px] p-9 flex flex-col gap-5">
      <h1 class="font-display text-2xl font-bold">
        {{ step() === 'new-password' ? 'Choose a new password' : 'Sign in' }}
      </h1>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">
          {{ error() }}
        </p>
      }
      @if (notice()) {
        <p role="status" class="text-sm text-verified">{{ notice() }}</p>
      }

      <form [formGroup]="form" (ngSubmit)="submit()" class="flex flex-col gap-4" novalidate>
        @if (step() !== 'new-password') {
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Organisation code</span>
            <input formControlName="organizationCode" autocomplete="organization" [readonly]="step() === 'code'"
                   class="min-h-[44px] px-3 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Username</span>
            <input formControlName="username" autocomplete="username" [readonly]="step() === 'code'"
                   class="min-h-[44px] px-3 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Password</span>
            <input formControlName="password" type="password" autocomplete="current-password" [readonly]="step() === 'code'"
                   class="min-h-[44px] px-3 border border-line rounded-field" />
          </label>
        }

        @if (step() === 'code') {
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Six digit code from your authenticator app</span>
            <input formControlName="totpCode" inputmode="numeric" autocomplete="one-time-code" maxlength="6"
                   class="min-h-[44px] px-3 border border-line rounded-field tabular-nums tracking-widest" />
          </label>
        }

        @if (step() === 'new-password') {
          <p class="text-sm text-slate">
            Your password was set by an administrator. Choose your own: at least twelve characters, not your username.
          </p>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">New password</span>
            <input formControlName="newPassword" type="password" autocomplete="new-password"
                   class="min-h-[44px] px-3 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">New password again</span>
            <input formControlName="confirmPassword" type="password" autocomplete="new-password"
                   class="min-h-[44px] px-3 border border-line rounded-field" />
          </label>
        }

        <button type="submit" [disabled]="busy()"
                class="min-h-[48px] rounded-control bg-brand text-white font-bold disabled:opacity-60">
          {{ busy() ? 'Please wait' : step() === 'new-password' ? 'Save and sign in' : 'Sign in' }}
        </button>
      </form>

      <p class="text-xs text-mute">Shared workstations sign out after ten idle minutes.</p>
    </div>
  `
})
export class SignInComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  readonly step = signal<Step>('credentials');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);

  readonly form = inject(FormBuilder).nonNullable.group({
    organizationCode: ['', Validators.required],
    username: ['', Validators.required],
    password: ['', Validators.required],
    totpCode: [''],
    newPassword: [''],
    confirmPassword: ['']
  });

  submit(): void {
    this.error.set(null);
    this.notice.set(null);
    if (this.step() === 'new-password') {
      this.saveNewPassword();
      return;
    }
    const v = this.form.getRawValue();
    if (!v.organizationCode.trim() || !v.username.trim() || !v.password) {
      this.error.set('Enter your organisation code, username and password.');
      return;
    }
    if (this.step() === 'code' && !/^\d{6}$/.test(v.totpCode)) {
      this.error.set('The code has six digits.');
      return;
    }
    this.signIn();
  }

  private signIn(): void {
    const v = this.form.getRawValue();
    this.busy.set(true);
    this.auth
      .login({
        organizationCode: v.organizationCode.trim(),
        username: v.username.trim(),
        password: v.password,
        totpCode: this.step() === 'code' ? v.totpCode : undefined
      })
      .subscribe({
        next: (user) => {
          this.busy.set(false);
          this.form.reset();
          const target = this.route.snapshot.queryParamMap.get('returnUrl');
          if (user.mfaEnrolmentOnly) {
            this.router.navigateByUrl('/account/authenticator');
            return;
          }
          this.router.navigateByUrl(target && target.startsWith('/') ? target : landingFor(user.roles));
        },
        error: (err: HttpErrorResponse) => {
          this.busy.set(false);
          const code = err.error?.error?.code as string | undefined;
          const message = err.error?.error?.message as string | undefined;
          if (code === 'MFA_REQUIRED') {
            this.step.set('code');
          } else if (code === 'PASSWORD_CHANGE_REQUIRED') {
            this.step.set('new-password');
          } else if (err.status === 0) {
            this.error.set('The server cannot be reached. Check the connection and try again.');
          } else {
            this.error.set(message ?? 'Sign in failed.');
          }
          this.form.controls.totpCode.reset();
        }
      });
  }

  private saveNewPassword(): void {
    const v = this.form.getRawValue();
    if (v.newPassword.length < 12) {
      this.error.set('The new password needs at least twelve characters.');
      return;
    }
    if (v.newPassword !== v.confirmPassword) {
      this.error.set('The two new passwords do not match.');
      return;
    }
    this.busy.set(true);
    this.auth
      .changeExpiredPassword(v.organizationCode.trim(), v.username.trim(), v.password, v.newPassword)
      .subscribe({
        next: () => {
          this.form.patchValue({ password: v.newPassword, newPassword: '', confirmPassword: '' });
          this.step.set('credentials');
          this.signIn();
        },
        error: (err: HttpErrorResponse) => {
          this.busy.set(false);
          this.error.set(err.error?.error?.message ?? 'The password could not be changed.');
        }
      });
  }
}
