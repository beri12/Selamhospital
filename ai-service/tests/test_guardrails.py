import pytest

from app.forecasting import reorder_point, seasonal_naive_with_trend
from app.guardrails import check_draft, minimise, require_human_approval


def test_identifiers_never_leave_the_hospital_boundary():
    payload = {
        "age_years": 34,
        "presenting_complaint": "fever and cough",
        "national_identifier": "3842 7719 0043",
        "phone": "+251 91 234 5678",
    }
    safe = minimise(payload)
    assert "national_identifier" not in safe
    assert "phone" not in safe
    assert safe["presenting_complaint"] == "fever and cough"


def test_directive_phrasing_is_flagged_for_a_clinician():
    verdict = check_draft("The diagnosis is pneumonia and you should take amoxicillin.")
    assert verdict.needs_clinician_rewrite is True
    assert verdict.reasons


def test_ordinary_draft_passes():
    verdict = check_draft("Three day history of fever with a productive cough.")
    assert verdict.needs_clinician_rewrite is False


@pytest.mark.parametrize("action", ["prescribe", "diagnose", "dispense", "sign_note"])
def test_autonomous_actions_are_refused(action):
    with pytest.raises(PermissionError):
        require_human_approval(action)


def test_forecast_says_so_when_history_is_thin():
    result = seasonal_naive_with_trend([80.0, 82.0], season_length=7, horizon=3)
    assert result.method == "flat mean"
    assert "placeholder" in result.confidence_note


def test_forecast_uses_two_seasons_when_available():
    history = [80, 84, 88, 90, 86, 70, 68] * 2
    result = seasonal_naive_with_trend([float(v) for v in history], season_length=7, horizon=7)
    assert result.method == "seasonal naive with trend"
    assert len(result.values) == 7


def test_reorder_point_accounts_for_the_busiest_day():
    point = reorder_point([10, 12, 40, 11, 9], lead_time_days=5, safety_days=3)
    assert point > 100
