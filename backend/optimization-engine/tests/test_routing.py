from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.schemas.routing import (
    AccommodationNode,
    PlaceNode,
    RouteOptimizationRequest,
)
from app.services.routing.geometry import encode_polyline
from app.services.routing.solver import optimize_itinerary

client = TestClient(app)

HOTEL = AccommodationNode(name="Otel", lat=39.9208, lng=32.8541)


def test_multi_day_kmeans_and_tsptw_splits_clusters_and_respects_windows():
    request = RouteOptimizationRequest(
        days=2,
        day_start_minute=540,   # 09:00
        day_end_minute=1140,    # 19:00
        transport_mode="driving",
        accommodation=AccommodationNode(
            name="Merkez Otel",
            lat=39.9208,
            lng=32.8541,
        ),
        places=[
            PlaceNode(
                place_id="p1",
                name="Anadolu Medeniyetleri Muzesi",
                lat=39.9383,
                lng=32.8619,
                visit_duration_minutes=90,
                open_minute=540,
                close_minute=1020,
            ),
            PlaceNode(
                place_id="p2",
                name="Ankara Kalesi",
                lat=39.9412,
                lng=32.8644,
                visit_duration_minutes=60,
                open_minute=540,
                close_minute=1080,
            ),
            PlaceNode(
                place_id="p3",
                name="Atakule",
                lat=39.8861,
                lng=32.8559,
                visit_duration_minutes=60,
                open_minute=600,
                close_minute=1140,
            ),
            PlaceNode(
                place_id="p4",
                name="Ogle Yemegi Restorani",
                lat=39.8895,
                lng=32.8580,
                node_type="MANDATORY_RESTAURANT",
                visit_duration_minutes=60,
                open_minute=720,   # 12:00
                close_minute=840,  # 14:00
            ),
        ],
    )

    result = optimize_itinerary(request)

    assert len(result.days) == 2
    assert result.unassigned_place_ids == []

    visited_ids = []
    for day in result.days:
        assert day.stops[0].node_type == "START_ACCOMMODATION"
        assert day.stops[-1].node_type == "END_ACCOMMODATION"
        for stop in day.stops:
            assert stop.arrival_minute <= stop.departure_minute
            if stop.place_id is not None:
                visited_ids.append(stop.place_id)
            if stop.place_id == "p4":
                assert 720 <= stop.arrival_minute <= 780

    assert sorted(visited_ids) == ["p1", "p2", "p3", "p4"]


def test_unfeasible_time_window_goes_to_unassigned():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1080,
        meal_windows=[],
        accommodation=AccommodationNode(name="Otel", lat=39.9208, lng=32.8541),
        places=[
            PlaceNode(
                place_id="late_place",
                name="Gece Mekan",
                lat=39.9250,
                lng=32.8600,
                visit_duration_minutes=120,
                open_minute=1200,  # 20:00 (gun bitisinden sonra)
                close_minute=1380,
            )
        ],
    )

    result = optimize_itinerary(request)

    assert result.unassigned_place_ids == ["late_place"]
    assert result.excluded_places[0].reason_code == "OUTSIDE_OPENING_HOURS"
    assert len(result.days[0].stops) == 2


def test_stops_carry_hours_confidence_and_cost():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1080,
        accommodation=HOTEL,
        places=[
            PlaceNode(
                place_id="src",
                name="Kaynakli Muze",
                lat=39.9383,
                lng=32.8619,
                open_minute=540,
                close_minute=1020,
                hours_confidence="SOURCE_PROVIDED",
                estimated_cost=Decimal("250.00"),
            ),
            PlaceNode(
                place_id="est",
                name="Tahmini Mekan",
                lat=39.9250,
                lng=32.8600,
            ),
        ],
    )

    result = optimize_itinerary(request)
    stops = {s.place_id: s for s in result.days[0].stops if s.place_id is not None}

    assert stops["src"].hours_confidence == "SOURCE_PROVIDED"
    assert stops["src"].estimated_cost == Decimal("250.00")
    assert stops["src"].time_window_start_minute == 540
    assert stops["src"].time_window_end_minute == 1020
    assert stops["est"].hours_confidence == "AI_ESTIMATED"
    assert stops["est"].estimated_cost == Decimal("0.00")
    assert result.days[0].stops[0].hours_confidence is None
    assert result.days[0].stops[-1].hours_confidence is None


def test_routing_optimize_endpoint():
    payload = {
        "days": 1,
        "day_start_minute": 540,
        "day_end_minute": 1080,
        "transport_mode": "walking",
        "accommodation": {
            "name": "Butik Otel",
            "lat": 41.0082,
            "lng": 28.9784,
        },
        "places": [
            {
                "place_id": 101,
                "name": "Ayasofya",
                "lat": 41.0086,
                "lng": 28.9802,
                "visit_duration_minutes": 60,
                "open_minute": 540,
                "close_minute": 1020,
            }
        ],
    }

    response = client.post("/internal/v1/optimize/routes/plan", json=payload)

    assert response.status_code == 200
    data = response.json()
    assert len(data["days"]) == 1
    assert data["unassigned_place_ids"] == []
    assert data["days"][0]["distance_source"] == "HAVERSINE"
    assert data["days"][0]["polyline_source"] == "STRAIGHT_LINE"
    assert data["days"][0]["encoded_polyline"]
    assert data["relaxation_level_reached"] == 3
    assert [s["node_type"] for s in data["days"][0]["stops"]] == [
        "START_ACCOMMODATION",
        "ATTRACTION",
        "TIME_WINDOW_BREAK",
        "END_ACCOMMODATION",
    ]


def _assert_no_overlap(stops):
    for previous, current in zip(stops, stops[1:]):
        assert current.arrival_minute >= previous.departure_minute


def _restaurant(place_id, lat, lng, open_minute=660, close_minute=1380):
    return PlaceNode(
        place_id=place_id,
        name=f"Restoran {place_id}",
        lat=lat,
        lng=lng,
        node_type="MANDATORY_RESTAURANT",
        visit_duration_minutes=60,
        open_minute=open_minute,
        close_minute=close_minute,
    )


def test_strict_stage_when_everything_fits():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        accommodation=HOTEL,
        places=[
            PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619),
            _restaurant("r1", 39.9300, 32.8580),
        ],
    )

    result = optimize_itinerary(request)

    assert result.relaxation_level_reached == 0
    assert result.days[0].relaxation_stage == 0
    assert result.warnings == []
    assert result.excluded_places == []
    assert result.days[0].cluster_centroid is not None


def test_stage_one_relaxes_ai_estimated_window_by_thirty_minutes():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        meal_windows=[],
        accommodation=HOTEL,
        places=[
            PlaceNode(
                place_id="tight",
                name="Kisa Acik Mekan",
                lat=39.9383,
                lng=32.8619,
                visit_duration_minutes=90,
                open_minute=600,
                close_minute=660,
            ),
        ],
    )

    result = optimize_itinerary(request)
    stop = next(s for s in result.days[0].stops if s.place_id == "tight")

    assert result.days[0].relaxation_stage == 1
    assert stop.is_soft_window_relaxed is True
    assert 570 <= stop.arrival_minute <= 600
    assert [w.code for w in result.warnings] == ["SOFT_WINDOW_RELAXED"]
    assert result.warnings[0].place_id == "tight"


def test_source_provided_window_is_never_relaxed():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        meal_windows=[],
        accommodation=HOTEL,
        places=[
            PlaceNode(
                place_id="tight_src",
                name="Kaynakli Kisa Mekan",
                lat=39.9383,
                lng=32.8619,
                visit_duration_minutes=90,
                open_minute=600,
                close_minute=660,
                hours_confidence="SOURCE_PROVIDED",
            ),
        ],
    )

    result = optimize_itinerary(request)

    assert result.unassigned_place_ids == ["tight_src"]
    assert result.excluded_places[0].reason_code == "OUTSIDE_OPENING_HOURS"
    assert all(not s.is_soft_window_relaxed for s in result.days[0].stops)


def test_stage_two_drops_low_priority_place_with_reason():
    places = [
        PlaceNode(
            place_id=f"p{i}",
            name=f"Mekan {i}",
            lat=39.93 + i * 0.002,
            lng=32.86,
            visit_duration_minutes=180,
            open_minute=540,
            close_minute=1080,
            hours_confidence="SOURCE_PROVIDED",
            priority=5 if i < 2 else 1,
        )
        for i in range(4)
    ]
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1080,
        meal_windows=[],
        accommodation=HOTEL,
        places=places,
    )

    result = optimize_itinerary(request)
    visited = {s.place_id for s in result.days[0].stops if s.place_id is not None}

    assert result.days[0].relaxation_stage == 2
    assert {"p0", "p1"} <= visited
    assert result.excluded_places
    assert all(e.reason_code == "INSUFFICIENT_TIME" for e in result.excluded_places)
    assert set(result.unassigned_place_ids) == {"p0", "p1", "p2", "p3"} - visited


def test_each_day_gets_exactly_one_lunch_restaurant():
    request = RouteOptimizationRequest(
        days=2,
        day_start_minute=540,
        day_end_minute=1140,
        accommodation=HOTEL,
        places=[
            PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619),
            PlaceNode(place_id="a2", name="Kale", lat=39.9412, lng=32.8644),
            PlaceNode(place_id="a3", name="Atakule", lat=39.8861, lng=32.8559),
            PlaceNode(place_id="a4", name="Park", lat=39.8890, lng=32.8600),
            _restaurant("r1", 39.9400, 32.8630),
            _restaurant("r2", 39.8870, 32.8570),
            _restaurant("r3", 39.9395, 32.8625),
        ],
    )

    result = optimize_itinerary(request)

    assert result.warnings == []
    assert not any(pid.startswith("r") for pid in result.unassigned_place_ids)
    used_restaurants = []
    for day in result.days:
        meals = [s for s in day.stops if s.node_type == "MANDATORY_RESTAURANT"]
        assert len(meals) == 1
        assert 720 <= meals[0].arrival_minute <= 780
        used_restaurants.append(meals[0].place_id)
        _assert_no_overlap(day.stops)
    assert len(set(used_restaurants)) == 2


def test_restaurant_closed_at_lunch_is_replaced_by_meal_break():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        accommodation=HOTEL,
        places=[
            PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619),
            _restaurant("dinner_only", 39.9250, 32.8600, open_minute=1080, close_minute=1320),
        ],
    )

    result = optimize_itinerary(request)
    day = result.days[0]
    breaks = [s for s in day.stops if s.node_type == "TIME_WINDOW_BREAK"]

    assert day.relaxation_stage == 3
    assert [w.code for w in result.warnings] == ["MEAL_REPLACED_BY_BREAK"]
    assert "dinner_only" not in result.unassigned_place_ids
    assert all(s.place_id != "dinner_only" for s in day.stops)
    assert len(breaks) == 1
    assert breaks[0].name == "Ogle yemegi"
    assert breaks[0].place_id is None
    assert breaks[0].lat is None and breaks[0].lng is None
    assert 720 <= breaks[0].arrival_minute <= 780
    assert breaks[0].departure_minute == breaks[0].arrival_minute + 60
    assert [s.order for s in day.stops] == list(range(1, len(day.stops) + 1))
    _assert_no_overlap(day.stops)


def test_meal_break_keeps_travel_unchanged():
    base = {
        "days": 1,
        "day_start_minute": 540,
        "day_end_minute": 1200,
        "accommodation": HOTEL,
        "places": [PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619)],
    }
    without_meal = optimize_itinerary(RouteOptimizationRequest(**base, meal_windows=[]))
    with_meal_break = optimize_itinerary(RouteOptimizationRequest(**base))

    assert any(s.node_type == "TIME_WINDOW_BREAK" for s in with_meal_break.days[0].stops)
    assert (
        with_meal_break.days[0].total_travel_minutes
        == without_meal.days[0].total_travel_minutes
    )
    assert with_meal_break.days[0].total_distance_km == without_meal.days[0].total_distance_km


def test_lunch_and_dinner_use_different_restaurants():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1320,
        accommodation=HOTEL,
        meal_windows=[
            {"name": "Ogle yemegi", "start_minute": 720, "end_minute": 840},
            {"name": "Aksam yemegi", "start_minute": 1110, "end_minute": 1260},
        ],
        places=[
            PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619),
            _restaurant("r1", 39.9250, 32.8600),
            _restaurant("r2", 39.9300, 32.8580),
        ],
    )

    result = optimize_itinerary(request)
    meals = [s for s in result.days[0].stops if s.node_type == "MANDATORY_RESTAURANT"]

    assert result.warnings == []
    assert len(meals) == 2
    assert meals[0].place_id != meals[1].place_id
    assert 720 <= meals[0].arrival_minute <= 780
    assert 1110 <= meals[1].arrival_minute <= 1200


def test_single_restaurant_serves_one_meal_and_other_becomes_break():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1320,
        accommodation=HOTEL,
        meal_windows=[
            {"name": "Ogle yemegi", "start_minute": 720, "end_minute": 840},
            {"name": "Aksam yemegi", "start_minute": 1110, "end_minute": 1260},
        ],
        places=[_restaurant("r1", 39.9250, 32.8600)],
    )

    result = optimize_itinerary(request)
    stops = result.days[0].stops

    assert len([s for s in stops if s.node_type == "MANDATORY_RESTAURANT"]) == 1
    assert len([s for s in stops if s.node_type == "TIME_WINDOW_BREAK"]) == 1
    assert [w.code for w in result.warnings] == ["MEAL_REPLACED_BY_BREAK"]
    _assert_no_overlap(stops)


def test_meal_break_on_day_without_places():
    request = RouteOptimizationRequest(days=1, accommodation=HOTEL)

    result = optimize_itinerary(request)

    assert [s.node_type for s in result.days[0].stops] == [
        "START_ACCOMMODATION",
        "TIME_WINDOW_BREAK",
        "END_ACCOMMODATION",
    ]
    assert result.days[0].encoded_polyline is None
    _assert_no_overlap(result.days[0].stops)


def test_meal_outside_day_window_is_not_scheduled():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=900,
        day_end_minute=1200,
        accommodation=HOTEL,
        places=[PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619)],
    )

    result = optimize_itinerary(request)

    assert [w.code for w in result.warnings] == ["MEAL_NOT_SCHEDULED"]
    assert all(s.node_type != "TIME_WINDOW_BREAK" for s in result.days[0].stops)


def test_empty_day_without_meals_stays_strict():
    request = RouteOptimizationRequest(days=1, meal_windows=[], accommodation=HOTEL)

    result = optimize_itinerary(request)

    assert result.relaxation_level_reached == 0
    assert [s.node_type for s in result.days[0].stops] == [
        "START_ACCOMMODATION",
        "END_ACCOMMODATION",
    ]


def test_without_meal_windows_restaurant_is_optional_stop():
    request = RouteOptimizationRequest(
        days=1,
        day_start_minute=540,
        day_end_minute=1200,
        accommodation=HOTEL,
        meal_windows=[],
        places=[_restaurant("r1", 39.9250, 32.8600)],
    )

    result = optimize_itinerary(request)

    assert result.warnings == []
    assert [s.node_type for s in result.days[0].stops] == [
        "START_ACCOMMODATION",
        "MANDATORY_RESTAURANT",
        "END_ACCOMMODATION",
    ]


def test_straight_line_polyline_follows_stop_order():
    request = RouteOptimizationRequest(
        days=1,
        meal_windows=[],
        accommodation=HOTEL,
        places=[PlaceNode(place_id="a1", name="Muze", lat=39.9383, lng=32.8619)],
    )

    result = optimize_itinerary(request)
    day = result.days[0]

    assert day.polyline_source == "STRAIGHT_LINE"
    assert day.encoded_polyline == encode_polyline(
        [(HOTEL.lat, HOTEL.lng), (39.9383, 32.8619), (HOTEL.lat, HOTEL.lng)]
    )


def test_place_node_rejects_time_window_break_type():
    with pytest.raises(ValidationError):
        PlaceNode(place_id="x", name="Mola", lat=39.9, lng=32.8, node_type="TIME_WINDOW_BREAK")


def test_overlapping_meal_windows_are_rejected():
    with pytest.raises(ValidationError):
        RouteOptimizationRequest(
            days=1,
            accommodation=HOTEL,
            meal_windows=[
                {"start_minute": 720, "end_minute": 840},
                {"start_minute": 800, "end_minute": 900},
            ],
        )


def test_meal_window_shorter_than_duration_is_rejected():
    with pytest.raises(ValidationError):
        RouteOptimizationRequest(
            days=1,
            accommodation=HOTEL,
            meal_windows=[{"start_minute": 720, "end_minute": 750, "duration_minutes": 60}],
        )
