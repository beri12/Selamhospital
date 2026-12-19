# 3. The AI service drafts, a clinician decides

Date: 2026-03-11
Status: Accepted

## Context

There is real value in drafting notes and summaries and in forecasting beds and
stock. There is real harm in a system that appears to diagnose.

## Decision

The AI service produces drafts and forecasts. It does not diagnose, prescribe,
approve treatment, dispense, or sign anything. Those routes do not exist, and
the one that might be mistaken for prescribing returns a refusal so that the
boundary is visible in the code rather than only in a policy document.

Every AI output is shown in a distinct violet frame that no other content uses,
and it cannot be saved into the record until a named clinician edits or accepts
it. The model version, prompt version and approver are written to the record and
to the audit trail.

Identifiers are stripped before anything leaves the hospital boundary.

## Consequences

A clinician can always tell a draft from a record at a glance.

An error in a model is a drafting error that a human catches, not a clinical
decision that reaches a patient.

Audit can answer, for any note, whether a model was involved and who approved
it.
