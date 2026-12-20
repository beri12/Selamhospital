# Fonts

Variable fonts from the Google Fonts repository (`github.com/google/fonts`,
`ofl/inter`, `ofl/spacegrotesk`, `ofl/notosansethiopic`), each under the SIL
Open Font License 1.1 (the `OFL-*.txt` beside them).

- `Inter.ttf`: body text.
- `SpaceGrotesk.ttf`: headings.
- `NotoSansEthiopic.ttf`: Amharic, Tigrinya and other Ge'ez-script text.
  Shipped with the apps because many phones have no Ethiopic font, and
  without one the script renders as empty boxes.

The apps use them through `selam_ui`'s theme, as `packages/selam_ui/<family>`.
