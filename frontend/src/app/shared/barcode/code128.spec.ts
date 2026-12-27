import { CODE128_PATTERNS, code128Bars, code128Symbols, code128Widths } from './code128';
import { qrPath } from './qr';

describe('Code 128', () => {
  it('has 107 distinct patterns of the right widths', () => {
    expect(CODE128_PATTERNS.length).toBe(107);
    expect(new Set(CODE128_PATTERNS).size).toBe(107);
    CODE128_PATTERNS.slice(0, 106).forEach((p) => {
      expect(p.length).toBe(6);
      expect([...p].reduce((s, w) => s + Number(w), 0)).toBe(11);
    });
    expect([...CODE128_PATTERNS[106]].reduce((s, w) => s + Number(w), 0)).toBe(13);
  });

  it('computes the check symbol', () => {
    // By hand: 104 + 48·1 + 42·2 + 42·3 + 17·4 + 18·5 + 19·6 + 35·7 = 879, and 879 mod 103 = 55.
    const symbols = code128Symbols('PJJ123C');
    expect(symbols[0]).toBe(104);
    expect(symbols[symbols.length - 2]).toBe(55);
    expect(symbols[symbols.length - 1]).toBe(106);
  });

  it('packs the digits of a specimen barcode two to a symbol', () => {
    const symbols = code128Symbols('BOLE27010400015', true);
    expect(symbols.slice(0, -2)).toEqual([104, 34, 47, 44, 37, 18, 99, 70, 10, 40, 0, 15]);
    expect(symbols.at(-2)).toBe([34, 47, 44, 37, 18, 99, 70, 10, 40, 0, 15].reduce((s, v, i) => s + v * (i + 1), 104) % 103);
    expect(code128Symbols('PJJ123C', true)).toEqual(code128Symbols('PJJ123C'));
  });

  it('lays out a card number with quiet zones', () => {
    const text = 'SLM-7K2Q-9MXD-4';
    const widths = code128Widths(text);
    expect(widths.reduce((s, w) => s + w, 0)).toBe(11 * (text.length + 2) + 13);
    const { modules, bars } = code128Bars(text);
    expect(modules).toBe(11 * (text.length + 2) + 13 + 20);
    expect(bars[0][0]).toBe(10);
  });

  it('refuses characters outside code set B', () => {
    expect(() => code128Symbols('é')).toThrow();
    expect(() => code128Symbols('')).toThrow();
  });
});

describe('QR', () => {
  it('draws a version 1 symbol for a card number', () => {
    const { modules, d } = qrPath('SLM-7K2Q-9MXD-4');
    expect(modules).toBe(21 + 8);
    expect(d.length).toBeGreaterThan(100);
  });
});
