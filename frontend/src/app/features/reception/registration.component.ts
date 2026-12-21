import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { debounceTime, filter, switchMap } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { DuplicateCandidate, Patient } from '../../shared/models/api.models';
import { PatientService } from './patient.service';

/**
 * Patient registration.
 *
 * The duplicate panel is the point of this screen. Ethiopian naming repeats
 * often, so a match on phone number and date of birth is shown while the form
 * is still being filled in, and the receptionist decides.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-registration',
    imports: [CommonModule, ReactiveFormsModule, RouterLink],
    templateUrl: './registration.component.html'
})
export class RegistrationComponent {
  private readonly fb = inject(FormBuilder);
  private readonly patients = inject(PatientService);

  readonly duplicates = signal<DuplicateCandidate[]>([]);
  readonly saving = signal(false);
  readonly registered = signal<Patient | null>(null);
  readonly step = signal<'identity' | 'contact' | 'payer' | 'visit'>('identity');

  readonly form = this.fb.nonNullable.group({
    firstName: ['', [Validators.required, Validators.maxLength(100)]],
    middleName: [''],
    lastName: ['', [Validators.required, Validators.maxLength(100)]],
    dateOfBirth: [''],
    dateOfBirthEstimated: [false],
    sex: ['FEMALE'],
    phone: ['', Validators.pattern(/^\+?[0-9 ]{7,20}$/)],
    nationalIdentifier: [''],
    preferredLanguage: ['am'],
    payer: ['CBHI'],
    consentToShareAcrossBranches: [true],
    consentToSms: [false]
  });

  constructor() {
    this.form.valueChanges
      .pipe(
        debounceTime(400),
        filter(() => this.hasEnoughToMatch()),
        switchMap(() => this.patients.checkDuplicates(this.toRequest())),
        takeUntilDestroyed()
      )
      .subscribe((candidates) => this.duplicates.set(candidates));
  }

  /** A match needs a surname plus one of phone, date of birth or national identifier. */
  private hasEnoughToMatch(): boolean {
    const v = this.form.getRawValue();
    return !!v.lastName && (!!v.phone || !!v.dateOfBirth || !!v.nationalIdentifier);
  }

  get strongMatch(): boolean {
    return this.duplicates().some((d) => d.scorePercent >= 85);
  }

  submit(acceptPossibleDuplicate = false): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.patients.register(this.toRequest(), acceptPossibleDuplicate).subscribe({
      next: (patient) => {
        this.registered.set(patient);
        this.saving.set(false);
        this.form.reset();
        this.duplicates.set([]);
      },
      error: () => this.saving.set(false)
    });
  }

  private toRequest() {
    const v = this.form.getRawValue();
    return {
      firstName: v.firstName,
      middleName: v.middleName || undefined,
      lastName: v.lastName,
      dateOfBirth: v.dateOfBirth || undefined,
      dateOfBirthEstimated: v.dateOfBirthEstimated,
      sex: v.sex,
      phone: v.phone || undefined,
      nationalIdentifier: v.nationalIdentifier || undefined,
      preferredLanguage: v.preferredLanguage,
      consentToShareAcrossBranches: v.consentToShareAcrossBranches,
      consentToSms: v.consentToSms
    };
  }

  mrnOf(patient: Patient): string {
    return patient.identifiers.find((i) => i.type === 'MRN')?.value ?? 'No MRN';
  }
}
