import httpx
import pytest

from app.core.config import settings
from app.schemas.routing import AccommodationNode, PlaceNode, RouteOptimizationRequest
from app.services.routing.distance import build_matrices
from app.services.routing.geometry import encode_polyline
from app.services.routing.matrix_provider import (
    ORS_MAX_LOCATIONS,
    get_route_polyline,
    get_travel_matrices,
)
from app.services.routing.solver import optimize_itinerary

FAKE_KEY = "test-ors-key"
COORDS = [(39.9208, 32.8541), (39.9383, 32.8619)]


@pytest.fixture
def ors_enabled(monkeypatch):
    monkeypatch.setattr(settings, "routing_provider", "OPENROUTESERVICE")
    monkeypatch.setattr(settings, "ors_api_key", FAKE_KEY)


def _fake_ors(monkeypatch, body=None, status_code=200, calls=None):
    def fake_post(self, url, *args, **kwargs):
        if calls is not None:
            calls.append({"url": url, **kwargs})
        return httpx.Response(
            status_code=status_code,
            json=body if body is not None else {},
            request=httpx.Request("POST", url),
        )

    monkeypatch.setattr(httpx.Client, "post", fake_post)


def _forbid_network(monkeypatch):
    def fail_post(self, url, *args, **kwargs):
        raise AssertionError("Ag istegi yapilmamaliydi")

    monkeypatch.setattr(httpx.Client, "post", fail_post)


def test_without_api_key_uses_haversine_and_skips_network(monkeypatch):
    monkeypatch.setattr(settings, "routing_provider", "OPENROUTESERVICE")
    monkeypatch.setattr(settings, "ors_api_key", "")
    _forbid_network(monkeypatch)

    distances, durations, source = get_travel_matrices(COORDS, mode="driving")

    assert source == "HAVERSINE"
    assert (distances, durations) == build_matrices(COORDS, mode="driving")


def test_haversine_provider_setting_skips_network(monkeypatch):
    monkeypatch.setattr(settings, "routing_provider", "HAVERSINE")
    monkeypatch.setattr(settings, "ors_api_key", FAKE_KEY)
    _forbid_network(monkeypatch)

    _, _, source = get_travel_matrices(COORDS)

    assert source == "HAVERSINE"


def test_too_many_locations_skip_network(monkeypatch, ors_enabled):
    _forbid_network(monkeypatch)
    coords = [(39.9 + i * 0.001, 32.8) for i in range(ORS_MAX_LOCATIONS + 1)]

    _, _, source = get_travel_matrices(coords)

    assert source == "HAVERSINE"


def test_uses_ors_matrix_when_available(monkeypatch, ors_enabled):
    calls: list[dict] = []
    _fake_ors(
        monkeypatch,
        body={
            "distances": [[0.0, 3.456], [3.512, 0.0]],
            "durations": [[0.0, 601.0], [540.0, 0.0]],
        },
        calls=calls,
    )

    distances, durations, source = get_travel_matrices(COORDS, mode="walking")

    assert source == "OPENROUTESERVICE"
    assert distances == [[0.0, 3.46], [3.51, 0.0]]
    assert durations == [[0, 11], [9, 0]]
    assert len(calls) == 1
    assert calls[0]["url"].endswith("/v2/matrix/foot-walking")
    assert calls[0]["headers"]["Authorization"] == FAKE_KEY
    assert calls[0]["json"]["locations"] == [[32.8541, 39.9208], [32.8619, 39.9383]]


def test_falls_back_when_ors_returns_error(monkeypatch, ors_enabled):
    _fake_ors(monkeypatch, body={"error": "quota"}, status_code=429)

    _, _, source = get_travel_matrices(COORDS)

    assert source == "HAVERSINE"


def test_falls_back_when_ors_has_unroutable_pair(monkeypatch, ors_enabled):
    _fake_ors(
        monkeypatch,
        body={
            "distances": [[0.0, None], [3.5, 0.0]],
            "durations": [[0.0, None], [540.0, 0.0]],
        },
    )

    _, _, source = get_travel_matrices(COORDS)

    assert source == "HAVERSINE"


def test_falls_back_when_ors_matrix_has_wrong_shape(monkeypatch, ors_enabled):
    _fake_ors(monkeypatch, body={"distances": [[0.0]], "durations": [[0.0]]})

    _, _, source = get_travel_matrices(COORDS)

    assert source == "HAVERSINE"


def test_solver_uses_ors_travel_times(monkeypatch, ors_enabled):
    _fake_ors(
        monkeypatch,
        body={
            "distances": [[0.0, 0.0, 5.5], [0.0, 0.0, 5.5], [5.5, 5.5, 0.0]],
            "durations": [[0.0, 0.0, 1200.0], [0.0, 0.0, 1200.0], [1200.0, 1200.0, 0.0]],
        },
    )
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        meal_windows=[],
        accommodation=AccommodationNode(name="Otel", lat=COORDS[0][0], lng=COORDS[0][1]),
        places=[PlaceNode(place_id="a1", name="Muze", lat=COORDS[1][0], lng=COORDS[1][1])],
    )

    result = optimize_itinerary(request)
    day = result.days[0]

    assert day.distance_source == "OPENROUTESERVICE"
    assert day.total_travel_minutes == 40
    assert day.total_distance_km == 11.0
    assert day.stops[1].arrival_minute == 560


def test_route_polyline_uses_ors_directions(monkeypatch, ors_enabled):
    calls: list[dict] = []
    _fake_ors(monkeypatch, body={"routes": [{"geometry": "ors_encoded_line"}]}, calls=calls)

    polyline, source = get_route_polyline(COORDS, mode="driving")

    assert source == "OPENROUTESERVICE"
    assert polyline == "ors_encoded_line"
    assert calls[0]["url"].endswith("/v2/directions/driving-car")
    assert calls[0]["json"]["coordinates"] == [[32.8541, 39.9208], [32.8619, 39.9383]]


def test_route_polyline_falls_back_to_straight_line(monkeypatch, ors_enabled):
    _fake_ors(monkeypatch, body={"error": "down"}, status_code=503)

    polyline, source = get_route_polyline(COORDS)

    assert source == "STRAIGHT_LINE"
    assert polyline == encode_polyline(COORDS)


def test_route_polyline_without_key_skips_network(monkeypatch):
    monkeypatch.setattr(settings, "ors_api_key", "")
    _forbid_network(monkeypatch)

    polyline, source = get_route_polyline(COORDS)

    assert source == "STRAIGHT_LINE"
    assert polyline == encode_polyline(COORDS)
