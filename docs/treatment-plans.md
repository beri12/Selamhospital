# Treatment plans

A treatment plan says what is being treated, the goals, the steps towards them, and when a doctor
looks at it again. It spans visits, so it stands beside consultations. It lives in the clinical
service (`backend/clinical-service`, package `plans`, migration V11). In Angular it is under
`frontend/src/app/features/plans`: a panel on the consultation, the ward chart and the patient's
record, a page per plan, and **Treatment plans** in the menu for the plans a doctor leads.

## Rules

- A doctor (`encounter.sign`) starts a plan with a problem, a review date, and at least one goal and
  one step. It may name the consultation it came from.
- A patient has one active plan per problem at a branch. Capital letters do not make another problem;
  a different spelling does.
- The doctor who starts it leads it. Another doctor of the care team can take over, and says why.
- Any doctor of the care team adds goals and steps, settles them, and records reviews. A goal is met,
  not met or dropped; a step is done or stopped. Not met, dropped and stopped need a reason.
- Nurses (`encounter.document`) add progress and mark steps done. They cannot change the plan.
- Only the lead closes it, as completed or stopped, with the outcome. Completing needs an answer to
  every goal. A closed plan cannot change.
- A review sets the next review date: today or later in the branch's own time zone, and at most a
  year ahead. A plan whose date has come is marked, counted in the menu and shown on the dashboard.
- Nothing in a plan is edited or deleted, and the database refuses it. A goal or step written wrongly
  is dropped or stopped, and a new one added.
- **A plan is not an order.** "Give amlodipine" as a step prescribes nothing: medicines, tests and
  imaging are ordered in the consultation, with their own checks.

## Who can open one

The care team at the branch, or someone with emergency access, as for the rest of the record
(`docs/security.md`). One addition: the lead can open and change their own **active** plan when the
patient is not attending, to follow it up. This opens the plan alone, not the notes or other plans,
and ends when the plan is closed or someone takes it over. Another branch gets `PLAN_NOT_FOUND`.

Opening and every change are in the audit trail. Listing the plans one leads is not. The events
`TreatmentPlanStarted`, `TreatmentPlanReviewed` and `TreatmentPlanClosed` on `selam.clinical` carry
identifiers and the status, no clinical text. No service uses them yet.

## API

- `GET /api/v1/treatment-plans?patientId=`, `GET /mine`, `GET /{id}` with goals, steps and history
- `POST /api/v1/treatment-plans`
- `POST /{id}/goals`, `/{id}/goals/{goalId}/settle`
- `POST /{id}/steps`, `/{id}/steps/{stepId}/settle`
- `POST /{id}/progress`, `/review`, `/take-over`, `/close`

## Not built

- The separate nurse and doctor apps do not show plans; Selam Staff does (`docs/mobile.md`).
- A step is not linked to an order, an appointment or a task, and measurements are not compared with
  a goal's target: people say whether it was met.
- No templates, no printed copy for the patient, and no plan shared between branches.
- A review date sends no message. The dashboard shows it when the lead signs in; if the lead has
  left, another doctor finds the plan only on the patient's record.

## Tests

`TreatmentPlanIT` (rules, access, two doctors at once, database guards, events),
`plan.component.spec.ts`, and `frontend/e2e/treatment-plans.spec.ts` on the whole stack.
