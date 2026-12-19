"""Forecasting for beds, pharmacy consumption and appointment demand.

Deliberately simple and explainable. A bed manager has to be able to say why
the number on the screen is what it is, so the method is a seasonal moving
average with a visible trend term rather than something opaque.
"""

from dataclasses import dataclass
from statistics import mean
from typing import Sequence


@dataclass(frozen=True)
class Forecast:
    values: tuple[float, ...]
    method: str
    confidence_note: str


def seasonal_naive_with_trend(
    history: Sequence[float],
    season_length: int = 7,
    horizon: int = 7,
) -> Forecast:
    """Forecast the next `horizon` points.

    The last complete season sets the shape, and the difference between the
    last two seasons sets the trend. With less than two seasons of history the
    function says so rather than inventing precision.
    """
    if len(history) < season_length:
        flat = mean(history) if history else 0.0
        return Forecast(
            values=tuple(flat for _ in range(horizon)),
            method="flat mean",
            confidence_note="Less than one season of history. Treat this as a placeholder.",
        )

    last_season = list(history[-season_length:])

    if len(history) >= season_length * 2:
        previous_season = list(history[-season_length * 2 : -season_length])
        trend = (mean(last_season) - mean(previous_season)) / season_length
        note = "Two seasons of history. The trend term is included."
    else:
        trend = 0.0
        note = "One season of history. No trend term, the shape is repeated."

    values = tuple(
        max(0.0, last_season[i % season_length] + trend * (i + 1)) for i in range(horizon)
    )
    return Forecast(values=values, method="seasonal naive with trend", confidence_note=note)


def reorder_point(daily_usage: Sequence[float], lead_time_days: int, safety_days: int = 3) -> float:
    """How low stock can go before an order has to be raised.

    Lead times in Ethiopia vary a great deal between a local supplier and a
    central store, so the lead time is an input rather than a constant.
    """
    if not daily_usage:
        return 0.0
    average = mean(daily_usage)
    peak = max(daily_usage)
    return round(average * lead_time_days + peak * safety_days, 2)
