import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { refusal } from '../appointments/appointment.service';
import { MODALITIES, Procedure, ProcedureRequest, modalityName } from './radiology.models';
import { RadiologyService } from './radiology.service';

function blank(): ProcedureRequest {
  return { code: '', name: '', modality: 'CT', bodyPart: null, contrast: 'NONE', durationMinutes: 15, preparation: null, active: true, version: null };
}

const CONTRAST_TEXT: Record<string, string> = { NONE: 'No contrast', OPTIONAL: 'Contrast if needed', REQUIRED: 'With contrast' };

/**
 * The examinations radiology offers, which doctors order from. Nothing is
 * filled in for the department. An examination keeps its code once made,
 * because orders refer to it; one no longer offered is set not offered.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-imaging-procedures',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Examinations offered</h1>
        <a routerLink="/radiology" class="text-sm font-semibold underline">Back to the worklist</a>
      </div>
      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }
      @if (saved()) { <p role="status" class="text-sm text-brand-deep">{{ saved() }}</p> }

      <section class="bg-white border border-line rounded-card overflow-x-auto" aria-label="Examinations">
        <table class="w-full min-w-[600px] text-sm border-collapse">
          <thead>
            <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
              <th scope="col" class="px-4 py-3">Code</th><th scope="col" class="px-4 py-3">Examination</th>
              <th scope="col" class="px-4 py-3">Modality</th><th scope="col" class="px-4 py-3">Contrast</th><th scope="col" class="px-4 py-3"></th>
            </tr>
          </thead>
          <tbody>
            @for (p of procedures(); track p.id) {
              <tr class="border-t border-[#EEF3F5]" [class.text-mute]="!p.active">
                <td class="px-4 py-2 font-mono font-semibold">{{ p.code }}</td>
                <td class="px-4 py-2">{{ p.name }}{{ p.active ? '' : ' (not offered)' }}<div class="text-xs text-mute">{{ p.bodyPart }}{{ p.bodyPart ? ' · ' : '' }}{{ p.durationMinutes }} min</div></td>
                <td class="px-4 py-2">{{ modality(p.modality) }}</td>
                <td class="px-4 py-2">{{ contrastText[p.contrast] }}</td>
                <td class="px-4 py-2 text-right">
                  <button type="button" (click)="edit(p)" class="min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Change</button>
                </td>
              </tr>
            } @empty {
              <tr><td colspan="5" class="px-5 py-10 text-center text-slate">No examinations yet. Add the first below.</td></tr>
            }
          </tbody>
        </table>
      </section>

      <form (ngSubmit)="save()" class="bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Examination">
        <h2 class="text-lg font-bold">{{ editingId ? 'Change ' + draft.name : 'Add an examination' }}</h2>
        <div class="flex flex-wrap gap-3">
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Code</span>
            <input [(ngModel)]="draft.code" name="code" maxlength="60" [readonly]="!!editingId" placeholder="CT-HEAD"
                   (ngModelChange)="draft.code = $event.toUpperCase()"
                   class="min-h-[36px] w-40 px-3 border border-line rounded-field text-sm font-mono read-only:bg-canvas" />
          </label>
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Name</span>
            <input [(ngModel)]="draft.name" name="name" maxlength="255" placeholder="CT head without contrast"
                   class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Modality</span>
            <select [(ngModel)]="draft.modality" name="modality" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              @for (m of modalities; track m[0]) { <option [value]="m[0]">{{ m[1] }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Body part (optional)</span>
            <input [(ngModel)]="draft.bodyPart" name="bodyPart" maxlength="80" class="min-h-[36px] w-40 px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Contrast</span>
            <select [(ngModel)]="draft.contrast" name="contrast" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option value="NONE">No contrast</option><option value="OPTIONAL">If needed</option><option value="REQUIRED">Required</option>
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Minutes</span>
            <input type="number" [(ngModel)]="draft.durationMinutes" name="duration" min="1" max="600"
                   class="min-h-[36px] w-24 px-3 border border-line rounded-field text-sm tabular-nums" />
          </label>
        </div>
        <label class="flex flex-col gap-1">
          <span class="text-xs text-slate">Preparation for the patient (optional)</span>
          <textarea [(ngModel)]="draft.preparation" name="preparation" maxlength="1000" rows="2" placeholder="Nothing to eat for 4 hours before."
                    class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
        </label>
        <label class="flex items-center gap-2 text-sm">
          <input type="checkbox" [(ngModel)]="draft.active" name="active" /> Offered: doctors can order it
        </label>
        <div class="flex gap-2">
          <button type="submit" [disabled]="busy() || !draft.code.trim() || !draft.name.trim()"
                  class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
            {{ editingId ? 'Save changes' : 'Add examination' }}
          </button>
          @if (editingId) {
            <button type="button" (click)="reset()" class="min-h-[40px] px-4 rounded-control border border-line text-sm">Cancel</button>
          }
        </div>
      </form>
    </div>
  `
})
export class ProceduresComponent implements OnInit {
  private readonly radiology = inject(RadiologyService);

  readonly procedures = signal<Procedure[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly saved = signal<string | null>(null);
  readonly modalities = MODALITIES;
  readonly contrastText = CONTRAST_TEXT;

  draft: ProcedureRequest = blank();
  editingId: string | null = null;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.radiology.procedures().subscribe({ next: (p) => this.procedures.set(p), error: (e) => this.error.set(refusal(e)) });
  }

  edit(p: Procedure): void {
    this.saved.set(null);
    this.error.set(null);
    this.editingId = p.id;
    this.draft = { code: p.code, name: p.name, modality: p.modality, bodyPart: p.bodyPart, contrast: p.contrast,
      durationMinutes: p.durationMinutes, preparation: p.preparation, active: p.active, version: p.version };
  }

  reset(): void {
    this.editingId = null;
    this.draft = blank();
  }

  save(): void {
    const request: ProcedureRequest = { ...this.draft, code: this.draft.code.trim(), name: this.draft.name.trim(),
      bodyPart: this.draft.bodyPart?.trim() || null, preparation: this.draft.preparation?.trim() || null };
    this.busy.set(true);
    this.error.set(null);
    this.saved.set(null);
    const call = this.editingId ? this.radiology.updateProcedure(this.editingId, request) : this.radiology.createProcedure(request);
    call.subscribe({
      next: (p) => { this.busy.set(false); this.saved.set(`${p.name} saved.`); this.reset(); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  modality(code: string): string {
    return modalityName(code);
  }
}
