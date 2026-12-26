# Look and feel

The workstation (Angular) and the phone apps (Flutter) follow two reference designs the
product owner supplied: a light web dashboard with a white sidebar and blue accents, and a
light phone app with white rounded cards and teal accents.

## Rules that do not change with the look

- Every figure on a screen comes from a service. There are no sample statistics, charts or
  "AI" cards. Where the reference showed a figure Selam does not yet record, the screen leaves
  it out rather than inventing it.
- Clinical colours keep their meaning on every screen: red is critical, amber is caution,
  green is verified or low risk. Triage uses its own scale. The brand colour is never used to
  signal a clinical state, and colour is never the only cue (each chip also says what it means).
- Text meets 4.5 to 1 contrast. The lighter teal on the phone is used for shapes only.

## Workstation

| Token | Value | Use |
| --- | --- | --- |
| `brand` | `#1D63ED` | Active menu item, primary buttons, links |
| `brand-deep` | `#1747B8` | Hover, text on `brand-soft` |
| `brand-soft` | `#EAF1FE` | Selected rows, icon tiles |
| `canvas` | `#F5F7FB` | Page background |
| `line` | `#E4E9F2` | Borders |
| `ink` / `slate` / `mute` | `#101828` / `#475467` / `#667085` | Text |

The tokens live in `frontend/tailwind.config.js`; screens use the names, never the hex values.
Headings use Plus Jakarta Sans, body text Inter, Amharic Noto Sans Ethiopic. Panels are white
with a 16 px radius and a soft shadow.

The sidebar lists only the modules the signed-in person may open (`core/navigation.ts`); the
services check the same permissions on every call. Home greets the person by the branch's
clock and links to those modules.

![Home](screenshots/web-home.png)
![Queue](screenshots/web-queue.png)

## Phone apps

The theme is in `mobile/packages/selam_ui/lib/src/theme/`. Teal `#0E8196` on light grey
`#F3F4F6`, white cards with a 24 px radius, pill buttons and search fields, and large light
figures. The shared pieces are in `selam_ui`:

- `SelamAppHeader`, `SelamPageTitle`, `SelamSearchField`, `SelamSurface`, `SelamStatCard`;
- `WardOverview`: admitted patients broken down by their latest early warning score, and how
  many the score sends to a doctor now, counted from the clinical service's list;
- `InpatientCard` and `PatientHero`: the patient's initials (never a photo the record does not
  hold), age, sex, record number, and the latest vital signs with who took them and when.

The night theme (`SelamTheme.wardDark`) keeps the same layout on dark surfaces.

| Inpatients | Chart |
| --- | --- |
| ![Inpatients](screenshots/mobile-doctor-inpatients.png) | ![Chart](screenshots/mobile-doctor-chart.png) |
