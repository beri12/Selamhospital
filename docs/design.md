# Look and feel

The workstation (Angular) and the phone apps (Flutter) follow two reference designs the
product owner supplied: a light three-column web dashboard with a white sidebar and blue accents, and a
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
| `brand` | `#1677E8` | Active menu item, primary buttons, charts, icons, large headings |
| `brand-deep` / `brand-soft` | `#0F5CB8` / `#EDF6FF` | Links and small text / selected rows, icon tiles |
| `teal` / `teal-deep` / `teal-soft` | `#16A6A0` / `#0B716D` / `#EAF9F7` | Accents and shapes / text / tiles |
| `navy` | `#17324F` | Name and greeting |
| `canvas` / `line` | `#F7F9FC` / `#E8EDF3` | Page background / borders |
| `ink` / `slate` / `mute` | `#202D3D` / `#4F5D70` / `#637084` | Text |
| `success` / `warning` / `danger` | `#20A77A` / `#EBAE38` / `#E65B62` | Shapes, and tinted panels with `-soft` |
| `verified` / `caution` / `critical` | `#17704F` / `#94530F` / `#B3261E` | The same three meanings as text |

Three values differ slightly from the reference palette so that small text reaches 4.5 to 1:
secondary text is `#637084` rather than `#738092`, a button with white text is `#146FDB` rather
than `#1677E8`, and links use `brand-deep`.

The tokens live in `frontend/tailwind.config.js`; screens use the names, never the hex values.
Text is Inter, Amharic Noto Sans Ethiopic. Panels are white with a 16 px radius and a soft shadow.

### Shell

- **Sidebar** (`shell/sidebar.component.ts`), 220 px. It lists only the modules the signed-in
  person may open (`core/navigation.ts`); the services check the same permissions on every call.
  Groups fold, and the whole sidebar folds to icons; both are remembered on the workstation. Under
  1024 px it is a drawer. The numbers beside modules are waiting work.
- **Top bar** (`shell/top-bar.component.ts`): one search field, the facility switch for people who
  work at several, what the person may create, notifications, and the account menu.
- **Search** (Ctrl K) finds patients, today's appointments, results to review and modules. A patient
  card scanned into it opens the record.

### Dashboard

Everyone lands on the dashboard. Its first button opens the screen their role works on
(`core/auth/landing.ts`). All of its numbers, the notifications and the sidebar counters come from
`core/work/work.service.ts`, which asks only the services the person's permissions open. A list that
fails says so; it never shows an old count or a zero. It reloads every two minutes while it is open
and in view, and otherwise when someone moves between screens, because each load is an audited read.

- The panels depend on the role: bookings, queue and consultations for a doctor, the worklist by
  stage for the laboratory, invoices for a cashier, beds for an administrator.
- "Patient risk alerts" are rules, not predictions: red or orange triage, a critical result not yet
  reviewed, and a medium or high early warning score.
- "Average wait now" counts the people still waiting. Past waits are not reported.
- At 1400 px and wider the calendar, the day's schedule and the latest notices form a right column;
  below that they follow the other panels.

The reference also shows an AI assistant, messages, tasks, treatment plans, telemedicine and
analytics. Selam has no service behind these yet, so they are not in the menu.

![Dashboard of a doctor](screenshots/web-home.png)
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
