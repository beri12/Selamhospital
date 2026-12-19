import { CommonModule } from '@angular/common';
import { Component } from '@angular/core';

@Component({
  selector: 'selam-sign-in',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="max-w-md mx-auto bg-white border border-line rounded-[18px] p-9 flex flex-col gap-5">
      <h1 class="font-display text-2xl font-bold">Sign in</h1>
      <p class="text-sm text-mute">
        You will be taken to the identity provider. Shared workstations sign out after ten idle minutes.
      </p>
      <button type="button" class="min-h-[48px] rounded-control bg-teal text-white font-bold">
        Continue
      </button>
    </div>
  `
})
export class SignInComponent {}
