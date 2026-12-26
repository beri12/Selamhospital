import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import { AnalyteDef, LabTest, RangeDef, TestRequest } from './laboratory.models';
import { LaboratoryService } from './laboratory.service';

function blankRange(): RangeDef {
  return { sex: null, ageFromYears: null, ageToYears: null, low: null, high: null, criticalLow: null, criticalHigh: null };
}

function blankAnalyte(): AnalyteDef {
  return { code: '', name: '', resultType: 'NUMERIC', unit: '', decimals: 1, ranges: [] };
}

function blankTest(): TestRequest {
  return { code: '', name: '', specimenType: '', department: '', turnaroundMinutes: 60, active: true, analytes: [blankAnalyte()], version: null };
}

/**
 * The laboratory's tests, what each measures, and the reference and critical
 * ranges by sex and age. Nothing is filled in for the laboratory: the ranges
 * are its own, from its analysers and its sign-off. A test keeps its code once
 * made, because orders refer to it; one no longer offered is set inactive.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-lab-tests',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Laboratory tests and ranges</h1>
        <a routerLink="/laboratory" class="text-sm font-semibold underline">Back to the worklist</a>
      </div>
      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }
      @if (saved()) { <p role="status" class="text-sm text-brand-deep">{{ saved() }}</p> }

      <section class="bg-white border border-line rounded-card overflow-x-auto" aria-label="Tests">
        <table class="w-full min-w-[600px] text-sm border-collapse">
          <thead>
            <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
              <th scope="col" class="px-4 py-3">Code</th><th scope="col" class="px-4 py-3">Test</th>
              <th scope="col" class="px-4 py-3">Specimen</th><th scope="col" class="px-4 py-3">Measures</th><th scope="col" class="px-4 py-3"></th>
            </tr>
          </thead>
          <tbody>
            @for (t of tests(); track t.id) {
              <tr class="border-t border-[#EEF3F5]" [class.text-mute]="!t.active">
                <td class="px-4 py-2 font-mono font-semibold">{{ t.code }}</td>
                <td class="px-4 py-2">{{ t.name }}{{ t.active ? '' : ' (not offered)' }}<div class="text-xs text-mute">{{ t.department }} · {{ t.turnaroundMinutes }} min</div></td>
                <td class="px-4 py-2">{{ t.specimenType }}</td>
                <td class="px-4 py-2 text-xs">{{ analyteNames(t) }}</td>
                <td class="px-4 py-2 text-right">
                  <button type="button" (click)="edit(t)" class="min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Change</button>
                </td>
              </tr>
            } @empty {
              <tr><td colspan="5" class="px-4 py-10 text-center text-slate">No tests yet. Doctors can order only the tests listed here.</td></tr>
            }
          </tbody>
        </table>
      </section>

      <form (ngSubmit)="save()" class="bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Test">
        <h2 class="text-sm font-bold">{{ editingId ? 'Change ' + draft.name : 'Add a test' }}</h2>
        <div class="flex flex-wrap gap-3">
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Code</span>
            <input [(ngModel)]="draft.code" name="code" maxlength="60" [readonly]="!!editingId"
                   class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm font-mono uppercase read-only:bg-canvas" />
          </label>
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Name</span>
            <input [(ngModel)]="draft.name" name="name" maxlength="255" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Specimen</span>
            <input [(ngModel)]="draft.specimenType" name="specimen" maxlength="60" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Department</span>
            <input [(ngModel)]="draft.department" name="department" maxlength="60" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Turnaround (minutes)</span>
            <input type="number" min="1" max="10080" [(ngModel)]="draft.turnaroundMinutes" name="turnaround"
                   class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex items-center gap-2 text-sm self-end min-h-[36px]">
            <input type="checkbox" [(ngModel)]="draft.active" name="active" /> Offered
          </label>
        </div>

        @for (a of draft.analytes; track $index; let ai = $index) {
          <fieldset class="border border-line rounded-field p-3 flex flex-col gap-3">
            <legend class="text-xs font-bold px-1">Measures {{ ai + 1 }}</legend>
            <div class="flex flex-wrap gap-3 items-end">
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Code</span>
                <input [(ngModel)]="a.code" [name]="'a-code-' + ai" [attr.name]="'a-code-' + ai" maxlength="60" class="min-h-[36px] w-24 px-3 border border-line rounded-field text-sm font-mono uppercase" />
              </label>
              <label class="flex flex-col gap-1 grow">
                <span class="text-xs text-slate">Name</span>
                <input [(ngModel)]="a.name" [name]="'a-name-' + ai" [attr.name]="'a-name-' + ai" maxlength="160" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
              </label>
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Result</span>
                <select [(ngModel)]="a.resultType" [name]="'a-type-' + ai" [attr.name]="'a-type-' + ai" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                  <option value="NUMERIC">A number</option>
                  <option value="TEXT">Words</option>
                </select>
              </label>
              @if (a.resultType === 'NUMERIC') {
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Unit</span>
                  <input [(ngModel)]="a.unit" [name]="'a-unit-' + ai" [attr.name]="'a-unit-' + ai" maxlength="40" class="min-h-[36px] w-24 px-3 border border-line rounded-field text-sm" />
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Decimals</span>
                  <input type="number" min="0" max="4" [(ngModel)]="a.decimals" [name]="'a-dec-' + ai" [attr.name]="'a-dec-' + ai" class="min-h-[36px] w-20 px-3 border border-line rounded-field text-sm" />
                </label>
              }
              @if (draft.analytes.length > 1) {
                <button type="button" (click)="draft.analytes.splice(ai, 1)" class="min-h-[36px] px-3 rounded-field border border-line text-xs">Remove</button>
              }
            </div>

            @if (a.resultType === 'NUMERIC') {
              @for (r of a.ranges; track $index; let ri = $index) {
                <div class="flex flex-wrap gap-2 items-end text-sm">
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Sex</span>
                    <select [(ngModel)]="r.sex" [name]="'r-sex-' + ai + '-' + ri" [attr.name]="'r-sex-' + ai + '-' + ri" class="min-h-[34px] px-2 border border-line rounded-field bg-white">
                      <option [ngValue]="null">Any</option><option value="FEMALE">Female</option><option value="MALE">Male</option>
                    </select>
                  </label>
                  @for (f of rangeFields; track f.key) {
                    <label class="flex flex-col gap-1">
                      <span class="text-xs text-slate">{{ f.label }}</span>
                      <input type="text" inputmode="decimal" [(ngModel)]="$any(r)[f.key]" [name]="'r-' + f.key + '-' + ai + '-' + ri" [attr.name]="'r-' + f.key + '-' + ai + '-' + ri"
                             class="min-h-[34px] w-20 px-2 border border-line rounded-field tabular-nums" />
                    </label>
                  }
                  <button type="button" (click)="a.ranges.splice(ri, 1)" class="min-h-[34px] px-2 rounded-field border border-line text-xs">Remove range</button>
                </div>
              }
              <button type="button" (click)="a.ranges.push(blankRange())" class="self-start min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Add a range</button>
              <p class="text-xs text-slate">Ages are in whole years: from, and up to but not including. A blank age covers everyone; a blank limit is not checked.</p>
            }
          </fieldset>
        }
        <button type="button" (click)="draft.analytes.push(blankAnalyte())" class="self-start min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Add something it measures</button>

        <div class="flex gap-2">
          <button type="submit" [disabled]="busy()" class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
            {{ editingId ? 'Save changes' : 'Add test' }}
          </button>
          @if (editingId) {
            <button type="button" (click)="reset()" class="min-h-[40px] px-4 rounded-control border border-line text-sm">Cancel</button>
          }
        </div>
      </form>
    </div>
  `
})
export class LabTestsComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);

  readonly tests = signal<LabTest[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly saved = signal<string | null>(null);
  readonly blankRange = blankRange;
  readonly blankAnalyte = blankAnalyte;
  readonly rangeFields: Array<{ key: keyof RangeDef; label: string }> = [
    { key: 'ageFromYears', label: 'Age from' }, { key: 'ageToYears', label: 'Under age' },
    { key: 'criticalLow', label: 'Critical low' }, { key: 'low', label: 'Low' },
    { key: 'high', label: 'High' }, { key: 'criticalHigh', label: 'Critical high' }
  ];

  draft: TestRequest = blankTest();
  editingId: string | null = null;

  ngOnInit(): void {
    this.load();
  }

  analyteNames(t: LabTest): string {
    return t.analytes.map((a) => a.name).join(', ');
  }

  edit(t: LabTest): void {
    this.editingId = t.id;
    this.saved.set(null);
    this.draft = {
      code: t.code, name: t.name, specimenType: t.specimenType, department: t.department,
      turnaroundMinutes: t.turnaroundMinutes, active: t.active, version: t.version,
      analytes: t.analytes.map((a) => ({ ...a, ranges: a.ranges.map((r) => ({ ...r })) }))
    };
  }

  reset(): void {
    this.editingId = null;
    this.draft = blankTest();
  }

  save(): void {
    const request = this.clean(this.draft);
    this.busy.set(true);
    this.error.set(null);
    this.saved.set(null);
    const call = this.editingId ? this.lab.updateTest(this.editingId, request) : this.lab.createTest(request);
    call.subscribe({
      next: (t) => { this.busy.set(false); this.saved.set(`${t.name} saved.`); this.reset(); this.load(); },
      error: (e) => {
        this.busy.set(false);
        this.error.set(refusalCode(e) === 'VALIDATION_FAILED'
          ? 'Some fields are missing or too long. Codes are capital letters and digits.' : refusal(e));
      }
    });
  }

  /** Empty fields become absent values; codes are upper case. */
  private clean(t: TestRequest): TestRequest {
    const num = (v: unknown) => (v === '' || v == null ? null : String(v).trim().replace(',', '.'));
    const int = (v: unknown) => (v === '' || v == null ? null : Number(v));
    return {
      ...t,
      code: t.code.trim().toUpperCase(),
      analytes: t.analytes.map((a) => ({
        code: a.code.trim().toUpperCase(), name: a.name.trim(), resultType: a.resultType,
        unit: a.resultType === 'NUMERIC' ? (a.unit?.trim() || null) : null,
        decimals: a.resultType === 'NUMERIC' ? int(a.decimals) : null,
        ranges: a.resultType === 'NUMERIC' ? a.ranges.map((r) => ({
          sex: r.sex, ageFromYears: int(r.ageFromYears), ageToYears: int(r.ageToYears),
          low: num(r.low), high: num(r.high), criticalLow: num(r.criticalLow), criticalHigh: num(r.criticalHigh)
        })) : []
      }))
    };
  }

  private load(): void {
    this.lab.tests().subscribe({ next: (t) => this.tests.set(t), error: (e) => this.error.set(refusal(e)) });
  }
}
