"""
OliveSmart non-ISO 52-week calendar:
- Weeks 1..52 per calendar year
- week_start(year, week) = January 1 + 7 * (week - 1)
"""

import datetime as dt


def week_start_date(year: int, week: int) -> dt.date:
    if week < 1 or week > 52:
        raise ValueError(f"Week must be between 1 and 52, got {week}")
    return dt.date(year, 1, 1) + dt.timedelta(days=7 * (week - 1))


def build_year_calendar(years: list[int]) -> list[tuple[int, int, dt.date]]:
    """Returns ordered list of (year, week, week_start) for all 52 weeks of each year."""
    entries: list[tuple[int, int, dt.date]] = []
    for y in years:
        for w in range(1, 53):
            entries.append((y, w, week_start_date(y, w)))
    return entries
