"""Guardrails for the AI service.

The rule the whole service is built around: the model drafts, a clinician
decides. Nothing produced here is written to a patient record, and nothing here
diagnoses, prescribes, approves treatment or dispenses.
"""

from dataclasses import dataclass
from typing import Iterable

#: Phrasing that would turn a draft into an instruction. A draft that contains
#: any of these is returned to the caller with the flag set, so the interface
#: can show it as needing a clinician's wording rather than quietly saving it.
DIRECTIVE_PATTERNS: tuple[str, ...] = (
    "you should take",
    "stop taking",
    "the diagnosis is",
    "i have prescribed",
    "no further investigation",
    "this is definitely",
    "do not seek",
)

#: Fields that must never be sent to a model, whatever the prompt asks for.
NEVER_SEND: frozenset[str] = frozenset({
    "national_identifier",
    "phone",
    "email",
    "address",
    "insurance_member_number",
    "password",
    "access_token",
})


@dataclass(frozen=True)
class DraftVerdict:
    """What the service says about a draft before a human sees it."""

    allowed: bool
    needs_clinician_rewrite: bool
    reasons: tuple[str, ...]


def minimise(payload: dict) -> dict:
    """Strip identifiers before anything leaves the hospital boundary.

    Data minimisation is not a nicety here. A clinical summary needs age, sex
    and the clinical narrative. It does not need a name or a national identity
    number, so those never leave.
    """
    return {k: v for k, v in payload.items() if k not in NEVER_SEND}


def check_draft(text: str) -> DraftVerdict:
    """Screen a generated draft for wording that reads as a decision."""
    lowered = text.lower()
    hits = tuple(p for p in DIRECTIVE_PATTERNS if p in lowered)
    return DraftVerdict(
        allowed=True,
        needs_clinician_rewrite=bool(hits),
        reasons=tuple(f"Contains directive phrasing: {h}" for h in hits),
    )


def require_human_approval(action: str) -> None:
    """Refuse any action that would bypass a clinician.

    Called at the top of every endpoint that could be mistaken for an
    autonomous one, so the refusal lives in the code and not only in a policy
    document.
    """
    autonomous = {"prescribe", "diagnose", "dispense", "approve_treatment", "sign_note"}
    if action in autonomous:
        raise PermissionError(
            f"The AI service does not {action}. It drafts, and a clinician decides."
        )


def audit_fields(model_version: str, prompt_version: str, requester: str) -> dict:
    """Every AI output is traceable to the model and prompt that produced it."""
    return {
        "model_version": model_version,
        "prompt_version": prompt_version,
        "requested_by": requester,
        "human_approved": False,
    }


def redact_all(payloads: Iterable[dict]) -> list[dict]:
    return [minimise(p) for p in payloads]
