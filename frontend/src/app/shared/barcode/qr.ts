import { create } from 'qrcode';

/**
 * A QR code as one SVG path, a square per dark module, with a four module
 * quiet zone. Phone cameras and the Flutter apps read it. It is drawn here
 * rather than by the library's renderer, so the page never inserts markup.
 */
export function qrPath(text: string, quietZone = 4): { modules: number; d: string } {
  const qr = create(text, { errorCorrectionLevel: 'M' });
  const size = qr.modules.size;
  const parts: string[] = [];
  for (let row = 0; row < size; row++) {
    for (let col = 0; col < size; col++) {
      if (qr.modules.get(row, col)) {
        parts.push(`M${col + quietZone} ${row + quietZone}h1v1h-1z`);
      }
    }
  }
  return { modules: size + 2 * quietZone, d: parts.join('') };
}
