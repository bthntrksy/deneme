from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.schemas.routing import (
    AccommodationNode,
    DayRecalculationRequest,
    PlaceNode,
    RouteOptimizationRequest,
    VisitedStop,
)
from app.services.routing.solver import optimize_itinerary, recalculate_day

client = TestClient(app)

HOTEL = AccommodationNode(name="Otel", lat=39.9208, lng=32.8541)


def _place(place_id, cost, offset=0.0, priority=1, node_type="ATTRACTION"):
    return PlaceNode(
        place_id=place_id,
        name=f"Mekan {place_id}",
        lat=39.93 + offset,
        lng=32.86,
        node_type=node_type,
        priority=priority,
        estimated_cost=Decimal(cost),
        hours_confidence="SOURCE_PROVIDED",
    )


def _total_cost(result):
    return sum(
        (s.estimated_cost for day in result.days for s in day.stops if s.place_id is not None),
        Decimal("0"),
    )


def _visited_ids(result):
    return {s.place_id for day in result.days for s in day.stops if s.place_id is not None}


def _request(places, budget, days=1, meal_windows=None):
    return RouteOptimizationRequest(
        days=days,
        day_start_minute=540,
        day_end_minute=1200,
        accommodation=HOTEL,
        meal_windows=[] if meal_windows is None else meal_windows,
        places=places,
        max_budget_per_person=budget,
    )


def test_null_budget_means_unlimited():
    places = [_place(f"p{i}", "100.00", i * 0.002) for i in range(3)]

    result = optimize_itinerary(_request(places, None))

    assert _visited_ids(result) == {"p0", "p1", "p2"}
    assert result.excluded_places == []


def test_budget_exactly_equal_to_total_keeps_everything():
    places = [_place(f"p{i}", "100.00", i * 0.002) for i in range(3)]

    result = optimize_itinerary(_request(places, Decimal("300.00")))

    assert _visited_ids(result) == {"p0", "p1", "p2"}
    assert _total_cost(result) == Decimal("300.00")
    assert result.days[0].relaxation_stage == 0


def test_budget_drops_low_priority_place_with_budget_limit():
    places = [
        _place("keep1", "100.00", 0.000, priority=5),
        _place("keep2", "100.00", 0.002, priority=5),
        _place("drop", "100.00", 0.004, priority=1),
    ]

    result = optimize_itinerary(_request(places, Decimal("250.00")))

    assert _visited_ids(result) == {"keep1", "keep2"}
    assert _total_cost(result) <= Decimal("250.00")
    assert [(e.place_id, e.reason_code) for e in result.excluded_places] == [
        ("drop", "BUDGET_LIMIT")
    ]
    assert result.unassigned_place_ids == ["drop"]
    assert result.relaxation_level_reached == 2


def test_zero_budget_allows_only_free_places():
    places = [_place("free", "0.00", 0.0), _place("paid", "50.00", 0.002)]

    result = optimize_itinerary(_request(places, Decimal("0")))

    assert _visited_ids(result) == {"free"}
    assert _total_cost(result) == Decimal("0")
    assert result.excluded_places[0].reason_code == "BUDGET_LIMIT"


def test_fractional_costs_never_exceed_cap():
    places = [_place(f"p{i}", "33.333", i * 0.002) for i in range(3)]

    result = optimize_itinerary(_request(places, Decimal("99.99")))

    assert _total_cost(result) <= Decimal("99.99")
    assert len(_visited_ids(result)) == 2


def test_expensive_restaurant_becomes_free_meal_break():
    places = [
        _place("museum", "0.00", 0.0),
        PlaceNode(
            place_id="pricey",
            name="Pahali Restoran",
            lat=39.931,
            lng=32.861,
            node_type="MANDATORY_RESTAURANT",
            open_minute=660,
            close_minute=1380,
            estimated_cost=Decimal("80.00"),
        ),
    ]

    result = optimize_itinerary(
        _request(
            places,
            Decimal("10.00"),
            meal_windows=[{"name": "Ogle yemegi", "start_minute": 720, "end_minute": 840}],
        )
    )
    stops = result.days[0].stops

    assert all(s.place_id != "pricey" for s in stops)
    assert any(s.node_type == "TIME_WINDOW_BREAK" for s in stops)
    assert [w.code for w in result.warnings] == ["MEAL_REPLACED_BY_BREAK"]
    assert _total_cost(result) == Decimal("0")


def test_affordable_restaurant_is_kept_within_budget():
    places = [
        _place("museum", "20.00", 0.0),
        PlaceNode(
            place_id="cheap",
            name="Uygun Restoran",
            lat=39.931,
            lng=32.861,
            node_type="MANDATORY_RESTAURANT",
            open_minute=660,
            close_minute=1380,
            estimated_cost=Decimal("30.00"),
        ),
    ]

    result = optimize_itinerary(
        _request(
            places,
            Decimal("50.00"),
            meal_windows=[{"name": "Ogle yemegi", "start_minute": 720, "end_minute": 840}],
        )
    )

    assert _visited_ids(result) == {"museum", "cheap"}
    assert result.warnings == []
    assert _total_cost(result) == Decimal("50.00")


def test_multi_day_budget_is_shared_across_trip():
    north = [_place(f"n{i}", "100.00", 0.05 + i * 0.002, priority=5 - i) for i in range(3)]
    south = [_place(f"s{i}", "100.00", -0.08 + i * 0.002, priority=5 - i) for i in range(3)]

    result = optimize_itinerary(_request(north + south, Decimal("400.00"), days=2))

    assert _total_cost(result) <= Decimal("400.00")
    assert len(_visited_ids(result)) == 4
    assert {e.reason_code for e in result.excluded_places} == {"BUDGET_LIMIT"}


def test_multi_day_affordable_budget_drops_nothing():
    north = [_place(f"n{i}", "50.00", 0.05 + i * 0.002) for i in range(2)]
    south = [_place(f"s{i}", "70.00", -0.08 + i * 0.002) for i in range(2)]

    result = optimize_itinerary(_request(north + south, Decimal("240.00"), days=2))

    assert result.excluded_places == []
    assert _total_cost(result) == Decimal("240.00")


@pytest.mark.parametrize("budget", ["-1", "10.005", "10000000000.00", "NaN"])
def test_invalid_budget_is_rejected(budget):
    with pytest.raises(ValidationError):
        _request([], Decimal(budget))


@pytest.mark.parametrize("budget", [150.5, "150.50", 0, None])
def test_endpoint_accepts_number_string_zero_and_null_budget(budget):
    payload = {
        "days": 1,
        "meal_windows": [],
        "accommodation": {"name": "Otel", "lat": HOTEL.lat, "lng": HOTEL.lng},
        "places": [],
        "max_budget_per_person": budget,
    }

    response = client.post("/internal/v1/optimize/routes/plan", json=payload)

    assert response.status_code == 200


def _visited(cost):
    return VisitedStop(
        place_id="v0",
        name="Ziyaret Edilen",
        node_type="ATTRACTION",
        lat=39.9383,
        lng=32.8619,
        arrival_minute=560,
        departure_minute=620,
        estimated_cost=Decimal(cost),
    )


def test_recalculation_budget_includes_visited_costs():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited("100.00")],
        places=[_place("a", "40.00", 0.0, priority=5), _place("b", "40.00", 0.002, priority=1)],
        max_budget_per_person=Decimal("150.00"),
    )

    result = recalculate_day(request)

    assert _total_cost(result) <= Decimal("150.00")
    assert _visited_ids(result) == {"v0", "a"}
    assert [(e.place_id, e.reason_code) for e in result.excluded_places] == [
        ("b", "BUDGET_LIMIT")
    ]


def test_recalculation_with_spent_budget_allows_only_free_places():
    request = DayRecalculationRequest(
        day_number=1,
        accommodation=HOTEL,
        meal_windows=[],
        visited_stops=[_visited("150.00")],
        places=[_place("free", "0.00", 0.0), _place("paid", "1.00", 0.002)],
        max_budget_per_person=Decimal("150.00"),
    )

    result = recalculate_day(request)

    assert _visited_ids(result) == {"v0", "free"}


def test_recalculation_rejects_visits_over_budget():
    with pytest.raises(ValidationError):
        DayRecalculationRequest(
            day_number=1,
            accommodation=HOTEL,
            visited_stops=[_visited("200.00")],
            max_budget_per_person=Decimal("150.00"),
        )


def test_recalculation_endpoint_returns_422_when_visits_exceed_budget():
    payload = {
        "day_number": 1,
        "accommodation": {"name": "Otel", "lat": HOTEL.lat, "lng": HOTEL.lng},
        "visited_stops": [
            {
                "place_id": "v0",
                "name": "Ziyaret Edilen",
                "node_type": "ATTRACTION",
                "lat": 39.9383,
                "lng": 32.8619,
                "arrival_minute": 560,
                "departure_minute": 620,
                "estimated_cost": "200.00",
            }
        ],
        "max_budget_per_person": "150.00",
    }

    response = client.post("/internal/v1/optimize/routes/recalculate-day", json=payload)

    assert response.status_code == 422
