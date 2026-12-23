"""
Deterministic SHA-256 batch checksum compatible bit-for-bit with
Java com.olivesmart.analysis.service.BatchChecksumUtil.computeBatchChecksum().
"""

import hashlib
import math
from decimal import Decimal, ROUND_HALF_UP
from typing import Optional

from app.schemas.contracts import PixelWeekBatchItem

_SIX_PLACES = Decimal("0.000001")


def sanitize_float(value: Optional[float]) -> Optional[float]:
    """Converts NaN/Infinity to None (JSON null) and normalizes -0.0 to 0.0."""
    if value is None:
        return None
    f = float(value)
    if not math.isfinite(f):
        return None
    if f == 0.0:
        return 0.0
    return f


def fmt_double_java(value: Optional[float]) -> str:
    """
    Matches Java String.format(Locale.ROOT, "%.6f", Double):
    Java formats via shortest decimal representation (Double.toString) then ROUND_HALF_UP.
    """
    if value is None:
        return "null"
    f = float(value)
    if not math.isfinite(f):
        return "null"
    q = Decimal(str(f)).quantize(_SIX_PLACES, rounding=ROUND_HALF_UP)
    if q == 0:
        return "-0.000000" if math.copysign(1.0, f) < 0 else "0.000000"
    return f"{q:.6f}"


def fmt_bool_java(value: Optional[bool]) -> str:
    if value is None:
        return "null"
    return "true" if value else "false"


def fmt_str(value: Optional[str]) -> str:
    return "null" if value is None else value


def compute_batch_checksum(records: list[PixelWeekBatchItem]) -> str:
    """
    Matches Java BatchChecksumUtil.computeBatchChecksum:
    - Records sorted by (str(pixelId), year, week)
    - Scores sorted by modelId
    - Predictions sorted by predictorId
    """
    sorted_records = sorted(records, key=lambda r: (r.pixelId, r.year, r.week))
    parts: list[str] = []

    for r in sorted_records:
        scores_sorted = sorted(r.scores, key=lambda s: s.modelId or "")
        scores_str = ",".join(
            f"{fmt_str(s.modelId)}:{fmt_double_java(s.score)}:{fmt_double_java(s.threshold)}:{fmt_bool_java(s.flagged)}"
            for s in scores_sorted
        )
        preds_sorted = sorted(r.predictions, key=lambda p: p.predictorId or "")
        preds_str = ",".join(
            f"{fmt_str(p.predictorId)}:{fmt_double_java(p.ndviPredicted)}:{fmt_double_java(p.ndviObserved)}"
            for p in preds_sorted
        )
        consensus_str = "null" if r.consensus is None else str(r.consensus)
        parts.append(
            f"{r.pixelId}|{r.year}|{r.week}|{r.weekStart}|"
            f"{fmt_double_java(r.longitude)}|{fmt_double_java(r.latitude)}|"
            f"{fmt_bool_java(r.evaluable)}|{fmt_str(r.abstentionReason)}|"
            f"{consensus_str}|{fmt_str(r.priority)}|"
            f"S[{scores_str}]|P[{preds_str}]\n"
        )

    canonical = "".join(parts)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()
