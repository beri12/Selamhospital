"""Selam HMS AI service.

Drafting and forecasting only. Spring Boot remains the system of record, and
this service never writes to a clinical database.
"""

import logging
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

from .forecasting import reorder_point, seasonal_naive_with_trend
from .guardrails import audit_fields, check_draft, minimise, require_human_approval

logging.basicConfig(level=logging.INFO, format="%(levelname)s [ai-service,%(name)s] %(message)s")
log = logging.getLogger("selam.ai")

app = FastAPI(
    title="Selam HMS AI service",
    version="1.0.0",
    description="Clinical drafting and operational forecasting. It assists, it never decides.",
)

MODEL_VERSION = "selam-draft-1.0"
PROMPT_VERSION = "2026-12-01"


def current_user(authorization: str = Header(default="")) -> str:
    """The gateway has already verified the token. This reads the subject for the audit row."""
    if not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="A bearer token is required.")
    return authorization.removeprefix("Bearer ")[:16]


class NoteDraftRequest(BaseModel):
    encounter_id: str
    age_years: int = Field(ge=0, le=130)
    sex: str
    presenting_complaint: str
    observations: list[str] = []
    vitals: dict[str, float] = {}


class NoteDraftResponse(BaseModel):
    draft: str
    needs_clinician_rewrite: bool
    reasons: list[str]
    audit: dict[str, Any]
    disclaimer: str


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "UP"}


@app.post("/api/v1/ai/clinical-note-draft", response_model=NoteDraftResponse)
def draft_note(request: NoteDraftRequest, user: str = Depends(current_user)) -> NoteDraftResponse:
    """Draft a consultation note from what the clinician has already recorded.

    The draft is returned to the clinician. It is not saved anywhere, and the
    clinical service will only accept it once a human has edited or accepted it,
    which it records on the note row.
    """
    require_human_approval("draft")
    safe = minimise(request.model_dump())
    log.info("Note draft requested for encounter %s by %s", safe["encounter_id"], user)

    vitals = ", ".join(f"{k.replace('_', ' ')} {v}" for k, v in request.vitals.items())
    observations = ". ".join(request.observations)
    draft = (
        f"{request.age_years} year old {request.sex.lower()} presenting with "
        f"{request.presenting_complaint}. "
        f"{('Examination: ' + observations + '. ') if observations else ''}"
        f"{('Recorded observations: ' + vitals + '. ') if vitals else ''}"
        "Assessment and plan to be completed by the attending clinician."
    )

    verdict = check_draft(draft)
    return NoteDraftResponse(
        draft=draft,
        needs_clinician_rewrite=verdict.needs_clinician_rewrite,
        reasons=list(verdict.reasons),
        audit=audit_fields(MODEL_VERSION, PROMPT_VERSION, user),
        disclaimer="This is a draft. It is not part of the record until a clinician accepts it.",
    )


class ForecastRequest(BaseModel):
    history: list[float]
    season_length: int = 7
    horizon: int = 7


@app.post("/api/v1/ai/bed-forecast")
def bed_forecast(request: ForecastRequest, user: str = Depends(current_user)) -> dict[str, Any]:
    """Forecast occupancy so that elective lists can be planned."""
    result = seasonal_naive_with_trend(request.history, request.season_length, request.horizon)
    return {
        "values": [round(v, 1) for v in result.values],
        "method": result.method,
        "note": result.confidence_note,
        "audit": audit_fields(MODEL_VERSION, PROMPT_VERSION, user),
    }


class ReorderRequest(BaseModel):
    daily_usage: list[float]
    lead_time_days: int = Field(ge=1, le=120)
    safety_days: int = 3


@app.post("/api/v1/ai/inventory-reorder-point")
def inventory_reorder(request: ReorderRequest, user: str = Depends(current_user)) -> dict[str, Any]:
    """Suggest a reorder level. The procurement officer confirms it."""
    point = reorder_point(request.daily_usage, request.lead_time_days, request.safety_days)
    return {
        "reorder_point": point,
        "explanation": (
            f"Average daily use over {request.lead_time_days} days of lead time, "
            f"plus {request.safety_days} days at the highest observed daily use."
        ),
        "audit": audit_fields(MODEL_VERSION, PROMPT_VERSION, user),
    }


@app.post("/api/v1/ai/prescribe")
def refuse_prescribing() -> None:
    """Present on purpose, so that the refusal is explicit rather than a missing route."""
    raise HTTPException(
        status_code=403,
        detail="The AI service does not prescribe. A clinician places medication orders.",
    )
