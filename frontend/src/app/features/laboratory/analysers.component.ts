import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import { Analyser, AnalyserCode, AnalyserRequest, AnalyserRun, AnalyteDef, LabTest, RUN_STATE_TEXT } from './laboratory.models';
import { LaboratoryService } from './laboratory.service';

function blankAnalyser(): AnalyserRequest {
  return { name: '', protocol: 'HL7_V2', sender: '', address: '', active: true, codes: [], version: null };
}

/**
 * The branch's analysers: who they are, what their codes mean, and what they
 * sent lately. Messages whose specimen could not be found show first, because
 * those results reach nobody until someone looks.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-analysers',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Laboratory analysers</h1>
        <a routerLink="/laboratory" class="text-sm font-semibold underline">Back to the worklist</a>
      </div>
      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }
      @if (saved()) { <p role="status" class="text-sm text-brand-deep">{{ saved() }}</p> }

      <section class="bg-white border border-line rounded-card overflow-x-auto" aria-label="Analysers">
        <table class="w-full min-w-[600px] text-sm border-collapse">
          <thead>
            <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
              <th scope="col" class="px-4 py-3">Analyser</th><th scope="col" class="px-4 py-3">Connects as</th>
              <th scope="col" class="px-4 py-3">Measures</th><th scope="col" class="px-4 py-3">Last heard from</th><th scope="col" class="px-4 py-3"></th>
            </tr>
          </thead>
          <tbody>
            @for (a of analysers(); track a.id) {
              <tr class="border-t border-[#EEF3F5]" [class.text-mute]="!a.active">
                <td class="px-4 py-2 font-semibold">{{ a.name }}{{ a.active ? '' : ' (not in use)' }}</td>
                <td class="px-4 py-2"><span class="font-mono">{{ a.sender }}</span>
                  <div class="text-xs text-mute">{{ a.protocol === 'ASTM' ? 'ASTM' : 'HL7 v2' }}{{ a.address ? ' from ' + a.address : ', any address' }}</div></td>
                <td class="px-4 py-2 text-xs">{{ measures(a) || 'No codes set up' }}</td>
                <td class="px-4 py-2 text-slate tabular-nums">{{ a.lastMessageAt ? when(a.lastMessageAt) : 'Never' }}</td>
                <td class="px-4 py-2 text-right">
                  @if (canManage) {
                    <button type="button" (click)="edit(a)" [attr.aria-label]="'Change ' + a.name" class="min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Change</button>
                  }
                </td>
              </tr>
            } @empty {
              <tr><td colspan="5" class="px-4 py-10 text-center text-slate">No analysers yet. Results are typed in by hand.</td></tr>
            }
          </tbody>
        </table>
      </section>

      <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-3" aria-label="Messages">
        <div class="flex flex-wrap items-center gap-3">
          <h2 class="text-sm font-bold mr-auto">{{ unmatchedOnly() ? 'Results with no usable specimen' : 'Everything received' }}, last seven days</h2>
          <button type="button" (click)="toggleRuns()" class="text-xs font-semibold underline">{{ unmatchedOnly() ? 'Show everything' : 'Show only those needing attention' }}</button>
        </div>
        <ul class="flex flex-col text-sm">
          @for (r of runs(); track r.id) {
            <li class="border-t border-[#EEF3F5] py-2">
              <div class="flex flex-wrap gap-x-3">
                <span class="tabular-nums text-slate">{{ when(r.receivedAt) }}</span>
                <span class="font-semibold">{{ r.analyserName }}</span>
                <span>specimen <span class="font-mono">{{ r.specimenIds || 'not given' }}</span></span>
                <span [class]="r.state.startsWith('SPECIMEN') ? 'text-[#8A4B00] font-semibold' : 'text-slate'">{{ stateText[r.state] }}</span>
              </div>
              <div class="text-xs text-slate">
                @for (x of r.readings; track $index) {
                  <span class="mr-3"><span class="font-mono">{{ x.code }}</span> {{ x.value }} {{ x.unit }}{{ x.flags ? ' (' + x.flags + ')' : '' }}</span>
                }
              </div>
            </li>
          } @empty {
            <li class="text-slate py-2">{{ unmatchedOnly() ? 'Nothing needs attention.' : 'Nothing has been received.' }}</li>
          }
        </ul>
      </section>

      @if (canManage) {
        <form (ngSubmit)="save()" class="bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Analyser">
          <h2 class="text-sm font-bold">{{ editingId ? 'Change ' + draft.name : 'Add an analyser' }}</h2>
          <div class="flex flex-wrap gap-3">
            <label class="flex flex-col gap-1 grow">
              <span class="text-xs text-slate">Name</span>
              <input [(ngModel)]="draft.name" name="name" maxlength="160" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Protocol</span>
              <select [(ngModel)]="draft.protocol" name="protocol" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                <option value="HL7_V2">HL7 v2</option><option value="ASTM">ASTM</option>
              </select>
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Name it sends ({{ draft.protocol === 'ASTM' ? 'H-5' : 'MSH-3' }})</span>
              <input [(ngModel)]="draft.sender" name="sender" maxlength="80" class="min-h-[36px] px-3 border border-line rounded-field text-sm font-mono" />
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Its IP address, if fixed</span>
              <input [(ngModel)]="draft.address" name="address" maxlength="45" class="min-h-[36px] w-40 px-3 border border-line rounded-field text-sm font-mono" />
            </label>
            <label class="flex items-center gap-2 text-sm self-end min-h-[36px]">
              <input type="checkbox" [(ngModel)]="draft.active" name="active" /> In use
            </label>
          </div>

          <fieldset class="border border-line rounded-field p-3 flex flex-col gap-3">
            <legend class="text-xs font-bold px-1">What its codes mean</legend>
            @for (c of draft.codes; track $index; let i = $index) {
              <div class="flex flex-wrap gap-2 items-end text-sm">
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Analyser's code</span>
                  <input [(ngModel)]="c.code" [name]="'c-code-' + i" [attr.name]="'c-code-' + i" maxlength="60" class="min-h-[34px] w-32 px-2 border border-line rounded-field font-mono" />
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Test</span>
                  <select [ngModel]="c.testCode" (ngModelChange)="chooseTest(c, $event)" [name]="'c-test-' + i" [attr.name]="'c-test-' + i" class="min-h-[34px] px-2 border border-line rounded-field bg-white">
                    <option value="">Choose</option>
                    @for (t of tests(); track t.id) { <option [value]="t.code">{{ t.name }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Measures</span>
                  <select [(ngModel)]="c.analyteCode" [name]="'c-analyte-' + i" [attr.name]="'c-analyte-' + i" class="min-h-[34px] px-2 border border-line rounded-field bg-white">
                    <option value="">Choose</option>
                    @for (a of analytes(c.testCode); track a.code) { <option [value]="a.code">{{ a.name }}{{ a.unit ? ' (' + a.unit + ')' : '' }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Its unit, if written differently</span>
                  <input [(ngModel)]="c.unit" [name]="'c-unit-' + i" [attr.name]="'c-unit-' + i" maxlength="40" class="min-h-[34px] w-32 px-2 border border-line rounded-field" />
                </label>
                <button type="button" (click)="draft.codes.splice(i, 1)" class="min-h-[34px] px-2 rounded-field border border-line text-xs">Remove</button>
              </div>
            }
            <button type="button" (click)="addCode()" class="self-start min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold">Add a code</button>
            <p class="text-xs text-slate">
              Values are never converted. Fill in the unit only when the analyser writes the same unit another way, such as 10*9/L for 10^9/L.
            </p>
          </fieldset>

          <div class="flex gap-2">
            <button type="submit" [disabled]="busy()" class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
              {{ editingId ? 'Save changes' : 'Add analyser' }}
            </button>
            @if (editingId) {
              <button type="button" (click)="reset()" class="min-h-[40px] px-4 rounded-control border border-line text-sm">Cancel</button>
            }
          </div>
        </form>
      }
    </div>
  `
})
export class AnalysersComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly canManage = this.auth.hasPermission('lab.catalogue.manage');
  readonly stateText = RUN_STATE_TEXT;
  readonly analysers = signal<Analyser[]>([]);
  readonly runs = signal<AnalyserRun[]>([]);
  readonly tests = signal<LabTest[]>([]);
  readonly unmatchedOnly = signal(true);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly saved = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  draft: AnalyserRequest = blankAnalyser();
  editingId: string | null = null;

  ngOnInit(): void {
    this.load();
    this.loadRuns();
    if (this.canManage) {
      this.lab.tests().subscribe({ next: (t) => this.tests.set(t), error: (e) => this.error.set(refusal(e)) });
    }
  }

  measures(a: Analyser): string {
    return a.codes.map((c) => c.analyteName ?? `${c.analyteCode} (no longer in ${c.testName})`).join(', ');
  }

  when(instant: string): string {
    return dayAndTime(instant, this.zone());
  }

  analytes(testCode: string): AnalyteDef[] {
    return this.tests().find((t) => t.code === testCode)?.analytes ?? [];
  }

  chooseTest(c: AnalyserCode, testCode: string): void {
    c.testCode = testCode;
    const analytes = this.analytes(testCode);
    c.analyteCode = analytes.length === 1 ? analytes[0].code : '';
  }

  addCode(): void {
    const last = this.draft.codes[this.draft.codes.length - 1];
    this.draft.codes.push({ code: '', testCode: last?.testCode ?? '', analyteCode: '', unit: '' });
  }

  toggleRuns(): void {
    this.unmatchedOnly.update((v) => !v);
    this.loadRuns();
  }

  edit(a: Analyser): void {
    this.editingId = a.id;
    this.saved.set(null);
    this.draft = { name: a.name, protocol: a.protocol, sender: a.sender, address: a.address ?? '', active: a.active,
      version: a.version, codes: a.codes.map((c) => ({ ...c })) };
  }

  reset(): void {
    this.editingId = null;
    this.draft = blankAnalyser();
  }

  save(): void {
    const d = this.draft;
    const request: AnalyserRequest = {
      ...d, name: d.name.trim(), sender: d.sender.trim(), address: d.address?.trim() || null,
      codes: d.codes.map((c) => ({ code: c.code.trim(), testCode: c.testCode, analyteCode: c.analyteCode, unit: c.unit?.trim() || null }))
    };
    this.busy.set(true);
    this.error.set(null);
    this.saved.set(null);
    this.lab.saveAnalyser(this.editingId, request).subscribe({
      next: (a) => { this.busy.set(false); this.saved.set(`${a.name} saved.`); this.reset(); this.load(); },
      error: (e) => {
        this.busy.set(false);
        this.error.set(refusalCode(e) === 'VALIDATION_FAILED'
          ? 'Give the analyser a name and the name it sends, and choose a test and measure for every code.' : refusal(e));
      }
    });
  }

  private load(): void {
    this.lab.analysers().subscribe({ next: (a) => this.analysers.set(a), error: (e) => this.error.set(refusal(e)) });
  }

  private loadRuns(): void {
    this.lab.analyserRuns(this.unmatchedOnly()).subscribe({ next: (r) => this.runs.set(r), error: (e) => this.error.set(refusal(e)) });
  }
}
