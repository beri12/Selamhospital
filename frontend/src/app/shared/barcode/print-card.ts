/** The card's page: ID-1 size, no margins. Added only while a card is printing, so other printouts keep their page. */
export const CARD_PAGE_CSS = '@page { size: 85.6mm 54mm; margin: 0; }';

/**
 * Prints one card and nothing else. A copy of the card is put in its own
 * element directly under the body, every other element is hidden for the
 * print, and the card page size is added for its duration. The browser's print
 * call returns once the dialog closes, and everything is then taken away.
 */
export function printCardOnly(card: HTMLElement): void {
  const root = document.createElement('div');
  root.id = 'print-root';
  root.appendChild(card.cloneNode(true));
  const page = document.createElement('style');
  page.id = 'selam-card-page';
  page.textContent = CARD_PAGE_CSS;
  document.head.appendChild(page);
  document.body.appendChild(root);
  document.body.classList.add('printing-card');
  try {
    window.print();
  } finally {
    document.body.classList.remove('printing-card');
    root.remove();
    page.remove();
  }
}
