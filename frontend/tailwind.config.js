/**
 * The workstation's design tokens. Screens use these names, never raw brand hexes,
 * so the palette changes here and nowhere else.
 *
 * Status colours (critical, caution, verified) and triage colours keep their clinical
 * meaning whatever the brand colour is.
 */
module.exports = {
  content: ['./src/**/*.{html,ts}'],
  theme: {
    extend: {
      colors: {
        ink: '#101828',
        slate: '#475467',
        mute: '#667085',
        line: '#E4E9F2',
        canvas: '#F5F7FB',
        brand: { DEFAULT: '#1D63ED', deep: '#1747B8', soft: '#EAF1FE' },
        critical: '#B3261E',
        caution: '#B8651B',
        verified: '#1F7A43',
        assist: '#5B4B8A'
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', 'sans-serif'],
        display: ['"Plus Jakarta Sans"', 'Inter', 'sans-serif'],
        ethiopic: ['"Noto Sans Ethiopic"', 'Inter', 'sans-serif']
      },
      borderRadius: { card: '16px', control: '10px', field: '10px' },
      boxShadow: {
        card: '0 1px 2px rgba(16, 24, 40, 0.04), 0 4px 16px rgba(16, 24, 40, 0.04)'
      }
    }
  },
  plugins: []
};
