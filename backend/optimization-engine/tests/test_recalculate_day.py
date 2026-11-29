import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.schemas.routing import (
    AccommodationNode,
    DayRecalculationRequest,
    PlaceNode,
    VisitedStop,
)
from app.services.routing.distance import estimate_leg
from app.services.routing.solver import DayEndExceededError, recalculate_day

client = TestClient(app)

ENDPOINT = "/internal/v1/optimize/routes/recalculate-day"
HOTEL = AccommodationNode(name="Otel", lat=39.9208, lng=32.8541)
MUSEUM = (39.9383, 32.8619)
CASTLE = (39.9412, 32.8644)


def _visited_museum(arrival=560, departure=620) -> VisitedStop:
    return VisitedStop(
        place_id="a0",
        name="Muze",
        node_type="ATTRACTION",
        lat=MUSEUM[0],
        lng=MUSEUM[1],
        arrival_minute=arrival,
        departure_minute=departure,
        travel_minutes_from_prev=10,
        distance_km_from_prev=2.5,
    )


def _castle() -> PlaceNode:
    return PlaceNode(place_id="a1", name="Kale", lat=CASTLE[0], lng=CASTLE[1])


def _restaurant(place_id="r1", lat=39.9400, lng=32.8630) -> PlaceNode:
    return PlaceNode(
        place_id=place_id,
        name=f"Restoran {place_id}",
        lat=lat,
        lng=lng,
        node_type="MANDATORY_RESTAURANT",
        open_minute=660,
        close_minute=1380,
    )


def _assert_no_overlap(stops):
    for previous, current in zip(stops, stops[1:]):
        assert current.arrival_minute >= previous.departure_minute


def test_keeps_visited_prefix_and_plans_the_rest():
    request = DayRecalculationRequest(
        day_number=2,
        accommodation=HOTEL,
        visited_stops=[_visited_museum()],
        places=[_castle(), _restaurant()],
    )

    result = recalculate_day(request)
    day = result.days[0]
    stops = day.stops

    assert day.day == 2
    assert stops[0].node_type == "START_ACCOMMODATION"
    assert stops[0].arrival_minute == 540
    assert stops[1].place_id == "a0"
    assert stops[1].is_visited is True
    assert stops[1].arrival_minute == 560
    assert stops[-1].node_type == "END_ACCOMMODATION"
    new_stops = [s for s in stops[2:-1]]
    assert {s.place_id for s in new_stops} == {"a1", "r1"}
    assert all(not s.is_visited for s in new_stops)
    assert all(s.arrival_minute >= 620 for s in new_stops)
    restaurant = next(s for s in new_stops if s.place_id == "r1")
    assert 720 <= restaurant.arrival_minute <= 780
    assert [s.order for s in stops] == list(range(1, len(stops) + 1))
    assert day.total_travel_minutes >= 10
    assert result.warnings == []
    _assert_no_overlap(stops)


def test_first_new_leg_starts_from_last_visited_place():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited_museum()],
        places=[_castle()],
    )

    result = recalculate_day(request)
    castle = next(s for s in result.days[0].stops if s.place_id == "a1")
    expected_km, expected_minutes = estimate_leg(*MUSEUM, *CASTLE, mode="driving")

    assert castle.travel_minutes_from_prev == expected_minutes
    assert castle.distance_km_from_prev == expected_km
    assert castle.arrival_minute == 620 + expected_minutes


def test_current_minute_delays_remaining_plan():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        meal_windows=[],
        current_minute=900,
        places=[_castle()],
    )

    result = recalculate_day(request)
    stops = result.days[0].stops

    assert stops[0].arrival_minute == 540
    castle = next(s for s in stops if s.place_id == "a1")
    assert castle.arrival_minute >= 900


def test_meal_already_eaten_is_not_rescheduled():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        visited_stops=[
            _visited_museum(),
            VisitedStop(
                place_id="r0",
                name="Ogle Restorani",
                node_type="MANDATORY_RESTAURANT",
                lat=39.9300,
                lng=32.8580,
                arrival_minute=730,
                departure_minute=790,
            ),
        ],
        places=[_castle(), _restaurant()],
    )

    result = recalculate_day(request)
    new_stops = [s for s in result.days[0].stops if not s.is_visited]

    assert result.warnings == []
    assert all(s.node_type != "TIME_WINDOW_BREAK" for s in new_stops)
    assert all(s.place_id != "r1" for s in new_stops)
    assert "r1" not in result.unassigned_place_ids
    assert any(s.place_id == "a1" for s in new_stops)


def test_nothing_left_returns_to_hotel_from_last_place():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited_museum()],
    )

    result = recalculate_day(request)
    stops = result.days[0].stops
    expected_km, expected_minutes = estimate_leg(*MUSEUM, HOTEL.lat, HOTEL.lng, mode="driving")

    assert [s.node_type for s in stops] == [
        "START_ACCOMMODATION",
        "ATTRACTION",
        "END_ACCOMMODATION",
    ]
    assert stops[-1].travel_minutes_from_prev == expected_minutes
    assert stops[-1].arrival_minute == 620 + expected_minutes
    assert result.days[0].total_travel_minutes == 10 + expected_minutes


def test_rejects_visited_place_in_remaining_places():
    with pytest.raises(ValidationError):
        DayRecalculationRequest(
            day_number=1,
            accommodation=HOTEL,
            visited_stops=[_visited_museum()],
            places=[PlaceNode(place_id="a0", name="Muze", lat=MUSEUM[0], lng=MUSEUM[1])],
        )


def test_rejects_overlapping_visited_stops():
    with pytest.raises(ValidationError):
        DayRecalculationRequest(
            day_number=1,
            accommodation=HOTEL,
            visited_stops=[
                _visited_museum(560, 620),
                VisitedStop(
                    place_id="a5",
                    name="Galeri",
                    node_type="ATTRACTION",
                    lat=39.93,
                    lng=32.86,
                    arrival_minute=600,
                    departure_minute=650,
                ),
            ],
        )


def test_visited_break_cannot_have_coordinates():
    with pytest.raises(ValidationError):
        VisitedStop(
            name="Ogle yemegi",
            node_type="TIME_WINDOW_BREAK",
            lat=39.93,
            lng=32.86,
            arrival_minute=720,
            departure_minute=780,
        )


def test_visited_place_requires_coordinates():
    with pytest.raises(ValidationError):
        VisitedStop(
            place_id="r9",
            name="Restoran",
            node_type="MANDATORY_RESTAURANT",
            arrival_minute=720,
            departure_minute=780,
        )


def test_recalculate_day_endpoint():
    payload = {
        "day_number": 3,
        "accommodation": {"name": "Otel", "lat": HOTEL.lat, "lng": HOTEL.lng},
        "meal_windows": [],
        "visited_stops": [
            {
                "place_id": "a0",
                "name": "Muze",
                "node_type": "ATTRACTION",
                "lat": MUSEUM[0],
                "lng": MUSEUM[1],
                "arrival_minute": 560,
                "departure_minute": 620,
            }
        ],
        "places": [
            {"place_id": "a1", "name": "Kale", "lat": CASTLE[0], "lng": CASTLE[1]},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 200
    data = response.json()
    assert data["days"][0]["day"] == 3
    assert [s["place_id"] for s in data["days"][0]["stops"]] == [None, "a0", "a1", None]
    assert data["days"][0]["stops"][1]["is_visited"] is True


def test_recalculate_day_endpoint_rejects_duplicate_place():
    payload = {
        "day_number": 1,
        "accommodation": {"name": "Otel", "lat": HOTEL.lat, "lng": HOTEL.lng},
        "places": [
            {"place_id": "a1", "name": "Kale", "lat": CASTLE[0], "lng": CASTLE[1]},
            {"place_id": "a1", "name": "Kale", "lat": CASTLE[0], "lng": CASTLE[1]},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 422


FAR_PLACE = (40.12, 32.86)


def _visited_far(departure):
    return VisitedStop(
        place_id="far",
        name="Uzak Mekan",
        node_type="ATTRACTION",
        lat=FAR_PLACE[0],
        lng=FAR_PLACE[1],
        arrival_minute=departure - 60,
        departure_minute=departure,
    )


def test_recalculation_fails_clearly_when_return_exceeds_day_end():
    request = DayRecalculationRequest(
        day_number=1,
        day_end_minute=1200,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited_far(1190)],
        places=[_castle()],
    )

    with pytest.raises(DayEndExceededError):
        recalculate_day(request)


def test_recalculation_endpoint_returns_422_when_return_exceeds_day_end():
    payload = {
        "day_number": 1,
        "day_end_minute": 1200,
        "meal_windows": [],
        "accommodation": {"name": "Otel", "lat": HOTEL.lat, "lng": HOTEL.lng},
        "visited_stops": [
            {
                "place_id": "far",
                "name": "Uzak Mekan",
                "node_type": "ATTRACTION",
                "lat": FAR_PLACE[0],
                "lng": FAR_PLACE[1],
                "arrival_minute": 1130,
                "departure_minute": 1190,
            }
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 422


def test_recalculation_never_plans_past_day_end():
    request = DayRecalculationRequest(
        day_number=1,
        day_end_minute=1200,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited_far(1080)],
        places=[_castle(), PlaceNode(place_id="a2", name="Atakule", lat=39.8861, lng=32.8559)],
    )

    result = recalculate_day(request)

    for stop in result.days[0].stops:
        assert stop.departure_minute <= 1200
    assert result.days[0].stops[-1].node_type == "END_ACCOMMODATION"
