/** Tokens here match the design canvas exactly. Changing one changes both. */
module.exports = {
  content: ['./src/**/*.{html,ts}'],
  theme: {
    extend: {
      colors: {
        ink: '#0C1B22',
        slate: '#46606C',
        mute: '#5E7682',
        line: '#DDE5E9',
        canvas: '#F2F6F7',
        teal: { DEFAULT: '#0B6E6A', deep: '#084F4C', soft: '#E6F2F1' },
        critical: '#B3261E',
        caution: '#B8651B',
        verified: '#1F7A43',
        assist: '#5B4B8A'
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', 'sans-serif'],
        display: ['"Space Grotesk"', 'Inter', 'sans-serif'],
        ethiopic: ['"Noto Sans Ethiopic"', 'Inter', 'sans-serif']
      },
      borderRadius: { card: '14px', control: '10px', field: '8px' }
    }
  },
  plugins: []
};
