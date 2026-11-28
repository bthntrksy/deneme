import pytest

from app.services.discovery.opening_hours import ParsedHours, parse_opening_hours


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("24/7", ParsedHours(0, 1440)),
        ("09:00-18:00", ParsedHours(540, 1080)),
        ("Mo-Su 10:00-17:30", ParsedHours(600, 1050)),
        ("Mo-Su,PH 08:30-20:00", ParsedHours(510, 1200)),
        ("mo-su 9:00 - 17:00;", ParsedHours(540, 1020)),
        ("Mo-Su 00:00-24:00", ParsedHours(0, 1440)),
        ("18:00-02:00", ParsedHours(1080, 1440)),
    ],
)
def test_parses_supported_formats(raw, expected):
    assert parse_opening_hours(raw) == expected


@pytest.mark.parametrize(
    "raw",
    [
        None,
        "",
        "Mo-Fr 09:00-17:00",
        "Mo-Fr 09:00-17:00; Sa 10:00-14:00",
        "09:00-12:00,13:00-18:00",
        "sunrise-sunset",
        "25:00-26:00",
        "09:75-18:00",
        "24:00-02:00",
        "by appointment",
    ],
)
def test_returns_none_for_unsupported_formats(raw):
    assert parse_opening_hours(raw) is None
