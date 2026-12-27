/**
 * Code 128, code set B: printable ASCII, which covers card numbers such as
 * SLM-7K2Q-9MXD-4. One-dimensional USB scanners, the kind most reception desks
 * have, read it and type the value followed by Enter.
 *
 * Each symbol is six alternating bar and space widths in modules, starting with
 * a bar; they sum to eleven. The stop symbol has seven widths and sums to
 * thirteen.
 */
const PATTERNS = [
  '212222', '222122', '222221', '121223', '121322', '131222', '122213', '122312', '132212', '221213',
  '221312', '231212', '112232', '122132', '122231', '113222', '123122', '123221', '223211', '221132',
  '221231', '213212', '223112', '312131', '311222', '321122', '321221', '312212', '322112', '322211',
  '212123', '212321', '232121', '111323', '131123', '131321', '112313', '132113', '132311', '211313',
  '231113', '231311', '112133', '112331', '132131', '113123', '113321', '133121', '313121', '211331',
  '231131', '213113', '213311', '213131', '311123', '311321', '331121', '312113', '312311', '332111',
  '314111', '221411', '431111', '111224', '111422', '121124', '121421', '141122', '141221', '112214',
  '112412', '122114', '122411', '142112', '142211', '241211', '221114', '413111', '241112', '134111',
  '111242', '121142', '121241', '114212', '124112', '124211', '411212', '421112', '421211', '212141',
  '214121', '412121', '111143', '111341', '131141', '114113', '114311', '411113', '411311', '113141',
  '114131', '311141', '411131', '211412', '211214', '211232', '2331112'
];
const START_B = 104;
const STOP = 106;
const SWITCH_TO_C = 99;

export const CODE128_PATTERNS: readonly string[] = PATTERNS;

/**
 * The symbol values for a text: start B, the characters, the check symbol, stop.
 * Compact packs a trailing run of digits two to a symbol (code set C), for a
 * small label; every Code 128 reader reads both.
 */
export function code128Symbols(text: string, compact = false): number[] {
  if (text.length === 0) {
    throw new Error('Nothing to encode');
  }
  const digits = compact ? /\d*$/.exec(text)![0].length : 0;
  const packed = digits >= 4 ? digits - (digits % 2) : 0;
  const pairs = text.slice(text.length - packed).match(/\d\d/g) ?? [];
  const values = [...text.slice(0, text.length - packed)].map((ch) => {
    const code = ch.charCodeAt(0);
    if (code < 32 || code > 126) {
      throw new Error(`Code 128 B cannot encode ${JSON.stringify(ch)}`);
    }
    return code - 32;
  });
  if (packed) {
    values.push(SWITCH_TO_C, ...pairs.map(Number));
  }
  const check = values.reduce((sum, v, i) => sum + v * (i + 1), START_B) % 103;
  return [START_B, ...values, check, STOP];
}

/** Bar and space widths, in modules, from the first bar to the last. */
export function code128Widths(text: string, compact = false): number[] {
  return code128Symbols(text, compact).flatMap((s) => [...PATTERNS[s]].map(Number));
}

export interface Bars {
  /** Total width in modules, including a ten module quiet zone each side. */
  modules: number;
  /** Every bar as [x, width] in modules. */
  bars: Array<[number, number]>;
}

export function code128Bars(text: string, quietZone = 10, compact = false): Bars {
  const widths = code128Widths(text, compact);
  const bars: Array<[number, number]> = [];
  let x = quietZone;
  widths.forEach((w, i) => {
    if (i % 2 === 0) {
      bars.push([x, w]);
    }
    x += w;
  });
  return { modules: x + quietZone, bars };
}

/** One SVG path with a rectangle per bar, for a viewBox of modules wide by `height` tall. */
export function code128Path(text: string, height: number, quietZone = 10, compact = false): { modules: number; d: string } {
  const { modules, bars } = code128Bars(text, quietZone, compact);
  return { modules, d: bars.map(([x, w]) => `M${x} 0h${w}v${height}h${-w}z`).join('') };
}
