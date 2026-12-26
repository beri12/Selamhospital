import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { refusal } from '../appointments/appointment.service';
import { Medicine, MedicineRequest, medicineName } from './pharmacy.models';
import { PharmacyService } from './pharmacy.service';

const FORMS = ['TABLET', 'CAPSULE', 'SYRUP', 'SUSPENSION', 'INJECTION', 'INFUSION', 'CREAM', 'OINTMENT', 'DROPS', 'INHALER', 'SUPPOSITORY'];

function blank(): MedicineRequest {
  return { code: '', genericName: '', brandName: null, strength: '', dosageForm: 'TABLET', unitOfIssue: 'TABLET',
    drugClass: null, controlled: false, active: true, version: null };
}

/**
 * The organisation's formulary. Doctors prescribe from it; its drug class is
 * what the allergy check matches against; a controlled medicine is dispensed
 * only with a second pharmacist. A medicine keeps its code: to replace one,
 * list the new one and set the old one inactive.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-formulary',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Formulary</h1>
          <p class="text-sm text-mute">{{ medicines().length }} {{ medicines().length === 1 ? 'medicine' : 'medicines' }} for the whole organisation</p>
        </div>
        <a routerLink="/pharmacy" class="text-sm font-semibold underline">Dispensing</a>
      </div>
      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }

      <form (ngSubmit)="save()" class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Medicine">
        <h2 class="text-sm font-bold">{{ editingId ? 'Change ' + form.genericName : 'List a medicine' }}</h2>
        <div class="flex flex-wrap items-end gap-3">
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Code</span>
            <input [(ngModel)]="form.code" name="code" maxlength="60" [readonly]="!!editingId" placeholder="AMOX500"
                   class="min-h-[36px] w-32 px-3 border border-line rounded-field text-sm font-mono uppercase read-only:bg-canvas" />
          </label>
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Generic name</span>
            <input [(ngModel)]="form.genericName" name="genericName" maxlength="255" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Brand (optional)</span>
            <input [(ngModel)]="form.brandName" name="brandName" maxlength="255" class="min-h-[36px] w-36 px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Strength</span>
            <input [(ngModel)]="form.strength" name="strength" maxlength="80" placeholder="500 mg" class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm" />
          </label>
        </div>
        <div class="flex flex-wrap items-end gap-3">
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Form</span>
            <select [(ngModel)]="form.dosageForm" name="dosageForm" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              @for (f of forms; track f) { <option [value]="f">{{ f.toLowerCase() }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Unit of issue</span>
            <select [(ngModel)]="form.unitOfIssue" name="unitOfIssue" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              @for (u of units; track u) { <option [value]="u">{{ u.toLowerCase() }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Drug class, for the allergy check</span>
            <input [(ngModel)]="form.drugClass" name="drugClass" maxlength="80" placeholder="PENICILLIN"
                   class="min-h-[36px] w-40 px-3 border border-line rounded-field text-sm uppercase" />
          </label>
          <label class="flex items-center gap-2 text-sm min-h-[36px]">
            <input type="checkbox" [(ngModel)]="form.controlled" name="controlled" /> Controlled
          </label>
          <label class="flex items-center gap-2 text-sm min-h-[36px]">
            <input type="checkbox" [(ngModel)]="form.active" name="active" /> Can be prescribed
          </label>
          <div class="ml-auto flex gap-2">
            @if (editingId) {
              <button type="button" (click)="reset()" class="min-h-[36px] px-4 rounded-control border border-line text-sm font-bold">Cancel</button>
            }
            <button type="submit" [disabled]="busy() || !form.code.trim() || !form.genericName.trim() || !form.strength.trim()"
                    class="min-h-[36px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">{{ editingId ? 'Save' : 'List' }}</button>
          </div>
        </div>
      </form>

      <div class="bg-white border border-line rounded-card overflow-x-auto">
        <table class="w-full min-w-[620px] border-collapse text-sm">
          <thead>
            <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
              <th scope="col" class="px-4 py-3 border-b border-line">Code</th>
              <th scope="col" class="px-4 py-3 border-b border-line">Medicine</th>
              <th scope="col" class="px-4 py-3 border-b border-line">Class</th>
              <th scope="col" class="px-4 py-3 border-b border-line">Status</th>
            </tr>
          </thead>
          <tbody>
            @for (m of medicines(); track m.id) {
              <tr class="cursor-pointer" (click)="edit(m)" [class.text-mute]="!m.active">
                <td class="px-4 py-3 border-b border-[#EEF3F5] font-mono">{{ m.code }}</td>
                <td class="px-4 py-3 border-b border-[#EEF3F5]">
                  <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="edit(m); $event.stopPropagation()">{{ name(m) }}</button>
                  @if (m.brandName) { <span class="text-mute"> ({{ m.brandName }})</span> }
                  @if (m.controlled) { <span class="ml-1 text-xs font-bold">Controlled</span> }
                </td>
                <td class="px-4 py-3 border-b border-[#EEF3F5]">{{ m.drugClass ?? '—' }}</td>
                <td class="px-4 py-3 border-b border-[#EEF3F5]">{{ m.active ? 'Listed' : 'Not prescribed' }}</td>
              </tr>
            } @empty {
              <tr><td colspan="4" class="px-5 py-12 text-center text-sm text-slate">No medicines listed yet.</td></tr>
            }
          </tbody>
        </table>
      </div>
    </div>
  `
})
export class MedicinesComponent implements OnInit {
  private readonly pharmacy = inject(PharmacyService);

  readonly forms = FORMS;
  readonly units = [...FORMS, 'VIAL', 'AMPOULE', 'BOTTLE', 'TUBE', 'SACHET'];
  readonly medicines = signal<Medicine[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  form: MedicineRequest = blank();
  editingId: string | null = null;

  ngOnInit(): void {
    this.load();
  }

  name(m: Medicine): string {
    return medicineName(m);
  }

  edit(m: Medicine): void {
    this.editingId = m.id;
    this.error.set(null);
    this.form = { code: m.code, genericName: m.genericName, brandName: m.brandName, strength: m.strength, dosageForm: m.dosageForm,
      unitOfIssue: m.unitOfIssue, drugClass: m.drugClass, controlled: m.controlled, active: m.active, version: m.version };
  }

  reset(): void {
    this.editingId = null;
    this.form = blank();
  }

  save(): void {
    const request: MedicineRequest = {
      ...this.form,
      code: this.form.code.trim().toUpperCase(),
      genericName: this.form.genericName.trim(),
      brandName: this.form.brandName?.trim() || null,
      strength: this.form.strength.trim(),
      drugClass: this.form.drugClass?.trim().toUpperCase().replace(/\s+/g, '_') || null
    };
    this.busy.set(true);
    this.error.set(null);
    const call = this.editingId ? this.pharmacy.updateMedicine(this.editingId, request) : this.pharmacy.createMedicine(request);
    call.subscribe({
      next: () => { this.busy.set(false); this.reset(); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  private load(): void {
    this.pharmacy.medicines().subscribe({ next: (m) => this.medicines.set(m), error: (e) => this.error.set(refusal(e)) });
  }
}
