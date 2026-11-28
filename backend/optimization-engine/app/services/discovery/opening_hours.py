import re
from typing import NamedTuple


class ParsedHours(NamedTuple):
    open_minute: int
    close_minute: int


_ALL_DAYS_PREFIXES = ("mo-su", "mo-su,ph", "mo-su, ph")
_TIME_RANGE = re.compile(r"^(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})$")


def _to_minute(hour_text: str, minute_text: str) -> int | None:
    hour = int(hour_text)
    minute = int(minute_text)
    if minute >= 60 or hour > 24 or (hour == 24 and minute != 0):
        return None
    return hour * 60 + minute


def parse_opening_hours(raw: str | None) -> ParsedHours | None:
    if not raw:
        return None

    text = raw.strip().rstrip(";").strip()
    lowered = text.lower()

    if lowered == "24/7":
        return ParsedHours(0, 1440)

    for prefix in _ALL_DAYS_PREFIXES:
        if lowered.startswith(prefix + " "):
            text = text[len(prefix):].strip()
            break

    match = _TIME_RANGE.match(text)
    if not match:
        return None

    open_minute = _to_minute(match.group(1), match.group(2))
    close_minute = _to_minute(match.group(3), match.group(4))
    if open_minute is None or close_minute is None or open_minute >= 1440:
        return None

    if close_minute <= open_minute:
        close_minute = 1440

    return ParsedHours(open_minute, close_minute)
