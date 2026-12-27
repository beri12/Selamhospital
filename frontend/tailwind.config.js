/**
 * The workstation's design tokens. Screens use these names, never raw brand hexes,
 * so the palette changes here and nowhere else.
 *
 * Status text colours (critical, caution, verified) and triage colours keep their clinical
 * meaning whatever the brand colour is. danger, warning and success are the lighter tones of
 * the same three, for shapes and tinted panels: they are too light to be read as small text.
 */
module.exports = {
  content: ['./src/**/*.{html,ts}'],
  theme: {
    extend: {
      colors: {
        ink: '#202D3D',
        navy: '#17324F',
        slate: '#4F5D70',
        // The reference's secondary text, #738092, darkened until small text meets 4.5 to 1.
        mute: '#637084',
        line: '#E8EDF3',
        canvas: '#F7F9FC',
        brand: { DEFAULT: '#1677E8', deep: '#0F5CB8', soft: '#EDF6FF' },
        teal: { DEFAULT: '#16A6A0', deep: '#0B716D', soft: '#EAF9F7' },
        success: { DEFAULT: '#20A77A', soft: '#E9F8F2' },
        warning: { DEFAULT: '#EBAE38', soft: '#FEF6E7' },
        danger: { DEFAULT: '#E65B62', soft: '#FDEEEF' },
        critical: '#B3261E',
        caution: '#94530F',
        verified: '#17704F',
        assist: '#5B4B8A'
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', 'sans-serif'],
        display: ['Inter', 'system-ui', 'sans-serif'],
        ethiopic: ['"Noto Sans Ethiopic"', 'Inter', 'sans-serif']
      },
      borderRadius: { card: '16px', control: '10px', field: '10px' },
      boxShadow: {
        card: '0 1px 2px rgba(23, 50, 79, 0.03), 0 6px 20px rgba(23, 50, 79, 0.04)',
        pop: '0 12px 40px rgba(23, 50, 79, 0.16)'
      }
    }
  },
  plugins: []
};
