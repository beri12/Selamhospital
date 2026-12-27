import { Directive, ElementRef, inject, model } from '@angular/core';

/**
 * A panel under a button. It closes on Escape, giving the focus back to its
 * button, and when the person clicks or tabs anywhere else.
 */
@Directive({
  selector: '[selamPopover]',
  exportAs: 'popover',
  host: {
    class: 'relative',
    '(document:click)': 'outside($event)',
    '(focusout)': 'left($event)',
    '(keydown.escape)': 'escape()'
  }
})
export class PopoverDirective {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly open = model(false, { alias: 'selamPopover' });

  toggle(): void {
    this.open.set(!this.open());
  }

  close(): void {
    this.open.set(false);
  }

  outside(event: Event): void {
    if (this.open() && !event.composedPath().includes(this.host.nativeElement)) this.close();
  }

  left(event: FocusEvent): void {
    const to = event.relatedTarget as Node | null;
    if (this.open() && to && !this.host.nativeElement.contains(to)) this.close();
  }

  escape(): void {
    if (!this.open()) return;
    this.close();
    this.host.nativeElement.querySelector<HTMLElement>('button')?.focus();
  }
}
