import { CommonModule } from '@angular/common';
import { Component, Input, signal } from '@angular/core';

/**
 * The consultation workspace. The AI draft lives in its own violet frame and
 * cannot reach the record until a clinician edits or accepts it, which is the
 * rule the whole assist feature rests on.
 */
@Component({
  selector: 'selam-consultation',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="flex flex-col gap-5">
      <h1 class="font-display text-3xl font-bold tracking-tight">Consultation</h1>

      @if (aiDraft(); as draft) {
        <section class="bg-[#EDE9F6] border border-dashed border-[#CFC6E6] rounded-card p-5 flex flex-col gap-2.5">
          <div class="flex items-center gap-2.5">
            <span class="px-2.5 py-1 rounded-full bg-assist text-white text-[11px] font-bold tracking-wide">AI DRAFT</span>
            <span class="text-[13px] font-semibold text-[#463771]">Not saved to the record</span>
          </div>
          <p class="text-sm leading-relaxed text-[#3B3058]">{{ draft }}</p>
          <div class="flex gap-2.5 flex-wrap">
            <button type="button" (click)="acceptDraft()"
                    class="min-h-[40px] px-4 rounded-field bg-assist text-white text-[13px] font-bold">
              Edit and accept
            </button>
            <button type="button" (click)="aiDraft.set(null)"
                    class="min-h-[40px] px-4 rounded-field border border-[#CFC6E6] bg-white text-[#463771] text-[13px] font-semibold">
              Discard
            </button>
            <span class="self-center text-xs text-assist">
              The model and prompt version reach the audit log either way
            </span>
          </div>
        </section>
      }

      <label class="flex flex-col gap-2">
        <span class="text-xs font-semibold text-slate">History of present illness</span>
        <textarea rows="6" [value]="note()" (input)="note.set($any($event.target).value)"
                  class="p-3.5 border border-line rounded-field text-[15px] leading-relaxed"></textarea>
      </label>

      <div class="flex gap-3 justify-end">
        <button type="button" class="min-h-[46px] px-5 rounded-control border border-line text-slate font-semibold">
          Save draft
        </button>
        <button type="button" class="min-h-[46px] px-6 rounded-control bg-teal text-white font-bold">
          Sign and close encounter
        </button>
      </div>
    </div>
  `
})
export class ConsultationComponent {
  @Input() encounterId = '';

  readonly note = signal('');
  readonly aiDraft = signal<string | null>(
    'Thirty four year old female with three days of fever and productive cough. ' +
      'Assessment and plan to be completed by the attending clinician.'
  );

  /** Accepting moves the text into the editable note. It is still the clinician who signs. */
  acceptDraft(): void {
    const draft = this.aiDraft();
    if (!draft) return;
    this.note.set(this.note() ? `${this.note()}\n\n${draft}` : draft);
    this.aiDraft.set(null);
  }
}
