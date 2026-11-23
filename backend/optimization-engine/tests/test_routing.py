from fastapi.testclient import TestClient

from app.main import app
from app.schemas.routing import (
    AccommodationNode,
    PlaceNode,
    RouteOptimizationRequest,
)
from app.services.routing.solver import optimize_itinerary

client = TestClient(app)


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
    assert len(result.days[0].stops) == 2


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

    response = client.post("/internal/v1/routing/optimize", json=payload)

    assert response.status_code == 200
    data = response.json()
    assert len(data["days"]) == 1
    assert data["unassigned_place_ids"] == []
    assert [s["node_type"] for s in data["days"][0]["stops"]] == [
        "START_ACCOMMODATION",
        "ATTRACTION",
        "END_ACCOMMODATION",
    ]