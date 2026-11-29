import json
from decimal import Decimal

import httpx
import pytest
from fastapi.testclient import TestClient

from app.core.key_rotator import APIKeyRotator
from app.main import app
from app.schemas.discovery import CandidatePlace, DiscoveryRequest
from app.services.discovery import recommender

client = TestClient(app)


def _fake_gemini(monkeypatch, items: list[dict], expected_key: str = "dummy-key-1") -> None:
    async def fake_post(self, url, *args, **kwargs):
        assert kwargs["headers"]["x-goog-api-key"] == expected_key
        payload = {"candidates": [{"content": {"parts": [{"text": json.dumps(items)}]}}]}
        return httpx.Response(
            status_code=200,
            json=payload,
            request=httpx.Request("POST", url),
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)


@pytest.mark.anyio
async def test_discovery_falls_back_to_heuristic_without_keys():
    empty_rotator = APIKeyRotator(keys=[], max_requests_per_key=19)
    request = DiscoveryRequest(
        city="Ankara",
        lat=39.9208,
        lng=32.8541,
        currency="TRY",
        interests=["museum", "history"],
        dietary_preferences=["vegan"],
        max_results=2,
        candidate_places=[
            CandidatePlace(
                place_id="c1",
                name="Anadolu Medeniyetleri Museum",
                category="museum",
                lat=39.9383,
                lng=32.8619,
                tags=["history", "culture"],
            ),
            CandidatePlace(
                place_id="c2",
                name="Sade Kafe",
                category="cafe",
                lat=39.9210,
                lng=32.8550,
                tags=["coffee"],
            ),
        ],
    )

    result = await recommender.discover_places(request, rotator=empty_rotator)

    assert result.strategy_used == "heuristic_fallback"
    assert len(result.places) == 2
    assert result.places[0].place_id == "c1"
    assert result.places[0].match_score > result.places[1].match_score
    for place in result.places:
        assert place.hours_confidence == "AI_ESTIMATED"
        assert place.currency == "TRY"
        assert place.estimated_cost > 0


@pytest.mark.anyio
async def test_heuristic_keeps_source_hours_and_known_cost():
    empty_rotator = APIKeyRotator(keys=[], max_requests_per_key=19)
    request = DiscoveryRequest(
        city="Roma",
        lat=41.9028,
        lng=12.4964,
        currency="EUR",
        budget_level="high",
        candidate_places=[
            CandidatePlace(
                place_id="osm_1",
                name="Musei Capitolini",
                category="museum",
                lat=41.8933,
                lng=12.4828,
                opening_hours_raw="Mo-Su 09:30-19:30",
            ),
            CandidatePlace(
                place_id="db_2",
                name="Galleria Borghese",
                category="museum",
                lat=41.9142,
                lng=12.4923,
                open_minute=540,
                close_minute=1140,
                hours_confidence="VERIFIED",
                estimated_cost=Decimal("15.00"),
            ),
            CandidatePlace(
                place_id="osm_3",
                name="Villa Borghese",
                category="park",
                lat=41.9128,
                lng=12.4852,
                opening_hours_raw="Mo-Fr 07:00-21:00",
            ),
        ],
    )

    result = await recommender.discover_places(request, rotator=empty_rotator)
    places = {p.place_id: p for p in result.places}

    assert places["osm_1"].open_minute == 570
    assert places["osm_1"].close_minute == 1170
    assert places["osm_1"].hours_confidence == "SOURCE_PROVIDED"
    assert places["osm_1"].opening_hours_raw == "Mo-Su 09:30-19:30"
    assert places["osm_1"].estimated_cost == Decimal("20.00")

    assert places["db_2"].open_minute == 540
    assert places["db_2"].close_minute == 1140
    assert places["db_2"].hours_confidence == "VERIFIED"
    assert places["db_2"].estimated_cost == Decimal("15.00")

    assert places["osm_3"].node_type == "ATTRACTION"
    assert places["osm_3"].hours_confidence == "AI_ESTIMATED"
    assert places["osm_3"].opening_hours_raw == "Mo-Fr 07:00-21:00"
    assert places["osm_3"].estimated_cost == Decimal("0.00")
    assert all(p.currency == "EUR" for p in result.places)


@pytest.mark.anyio
async def test_discovery_uses_llm_and_increments_rotator(monkeypatch):
    rotator = APIKeyRotator(keys=["dummy-key-1", "dummy-key-2"], max_requests_per_key=19)
    _fake_gemini(
        monkeypatch,
        [
            {
                "place_id": "c2",
                "node_type": "MANDATORY_RESTAURANT",
                "visit_duration_minutes": 60,
                "open_minute": 660,
                "close_minute": 1320,
                "estimated_cost": 350,
                "match_score": 0.94,
                "reason": "Vegan secenekleri ve merkeze yakinligi ile uygun.",
            }
        ],
    )

    request = DiscoveryRequest(
        city="Ankara",
        lat=39.9208,
        lng=32.8541,
        currency="TRY",
        interests=["food"],
        dietary_preferences=["vegan"],
        candidate_places=[
            CandidatePlace(
                place_id="c2",
                name="Yesil Lokanta",
                category="restaurant",
                lat=39.9215,
                lng=32.8560,
                tags=["vegan", "local"],
            )
        ],
    )

    result = await recommender.discover_places(request, rotator=rotator)

    assert result.strategy_used == "llm_curated"
    assert len(result.places) == 1
    place = result.places[0]
    assert place.place_id == "c2"
    assert place.node_type == "MANDATORY_RESTAURANT"
    assert place.open_minute == 660
    assert place.close_minute == 1320
    assert place.hours_confidence == "AI_ESTIMATED"
    assert place.estimated_cost == Decimal("350.00")
    assert place.currency == "TRY"
    assert rotator.get_status()["used_requests"] == 1


@pytest.mark.anyio
async def test_llm_cannot_override_source_hours_or_known_cost(monkeypatch):
    rotator = APIKeyRotator(keys=["dummy-key-1"], max_requests_per_key=19)
    _fake_gemini(
        monkeypatch,
        [
            {
                "place_id": "osm_10",
                "node_type": "ATTRACTION",
                "visit_duration_minutes": 90,
                "open_minute": 480,
                "close_minute": 1380,
                "estimated_cost": 99,
                "match_score": 0.9,
                "reason": "Tarihi doku",
            },
            {
                "place_id": "osm_11",
                "node_type": "TIME_WINDOW_BREAK",
                "visit_duration_minutes": 5000,
                "open_minute": 900,
                "close_minute": 600,
                "estimated_cost": -5,
                "match_score": 0.8,
                "reason": "Gecersiz LLM degerleri",
            },
        ],
    )

    request = DiscoveryRequest(
        city="Istanbul",
        lat=41.0082,
        lng=28.9784,
        currency="TRY",
        candidate_places=[
            CandidatePlace(
                place_id="osm_10",
                name="Topkapi Sarayi",
                category="museum",
                lat=41.0115,
                lng=28.9833,
                opening_hours_raw="Mo-Su 09:00-18:00",
                estimated_cost=Decimal("1500.00"),
            ),
            CandidatePlace(
                place_id="osm_11",
                name="Galata Kulesi",
                category="attraction",
                lat=41.0256,
                lng=28.9744,
            ),
        ],
    )

    result = await recommender.discover_places(request, rotator=rotator)
    places = {p.place_id: p for p in result.places}

    assert result.strategy_used == "llm_curated"
    assert places["osm_10"].open_minute == 540
    assert places["osm_10"].close_minute == 1080
    assert places["osm_10"].hours_confidence == "SOURCE_PROVIDED"
    assert places["osm_10"].estimated_cost == Decimal("1500.00")
    assert places["osm_10"].visit_duration_minutes == 90

    assert places["osm_11"].node_type == "ATTRACTION"
    assert places["osm_11"].open_minute == 540
    assert places["osm_11"].close_minute == 1080
    assert places["osm_11"].hours_confidence == "AI_ESTIMATED"
    assert places["osm_11"].visit_duration_minutes == 480
    assert places["osm_11"].estimated_cost == Decimal("400.00")


@pytest.mark.anyio
async def test_overpass_candidates_keep_opening_hours_and_free_fee(monkeypatch):
    elements = [
        {
            "id": 1,
            "lat": 41.0086,
            "lon": 28.9802,
            "tags": {
                "name": "Ayasofya",
                "tourism": "attraction",
                "opening_hours": "Mo-Su 09:00-19:00",
                "fee": "no",
            },
        },
        {
            "id": 2,
            "lat": 41.0054,
            "lon": 28.9768,
            "tags": {
                "name": "Sultanahmet Koftecisi",
                "amenity": "restaurant",
                "opening_hours": "Mo-Sa 11:00-22:00",
            },
        },
        {"id": 3, "lat": 41.0, "lon": 28.9, "tags": {"tourism": "artwork"}},
    ]

    async def fake_post(self, url, *args, **kwargs):
        return httpx.Response(
            status_code=200,
            json={"elements": elements},
            request=httpx.Request("POST", url),
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)

    candidates = await recommender._fetch_overpass_candidates(41.0082, 28.9784, 2000)

    assert [c.place_id for c in candidates] == ["osm_1", "osm_2"]
    assert candidates[0].open_minute == 540
    assert candidates[0].close_minute == 1140
    assert candidates[0].hours_confidence == "SOURCE_PROVIDED"
    assert candidates[0].estimated_cost == Decimal("0.00")
    assert candidates[1].opening_hours_raw == "Mo-Sa 11:00-22:00"
    assert candidates[1].open_minute is None
    assert candidates[1].hours_confidence is None
    assert candidates[1].estimated_cost is None


def test_candidate_rejects_half_given_hours():
    with pytest.raises(ValueError):
        CandidatePlace(
            place_id="x",
            name="Yarim Saat",
            lat=41.0,
            lng=29.0,
            open_minute=540,
        )


def test_discovery_endpoint_with_candidates():
    payload = {
        "city": "Istanbul",
        "lat": 41.0082,
        "lng": 28.9784,
        "currency": "USD",
        "interests": ["historic"],
        "candidate_places": [
            {
                "place_id": "ist_1",
                "name": "Topkapi Sarayi",
                "category": "historic",
                "lat": 41.0115,
                "lng": 28.9833,
                "tags": ["historic", "palace"],
                "opening_hours_raw": "Mo-Su 09:00-18:00",
            }
        ],
    }

    response = client.post("/internal/v1/optimize/places/discover", json=payload)

    assert response.status_code == 200
    data = response.json()
    assert data["city"] == "Istanbul"
    assert len(data["places"]) == 1
    place = data["places"][0]
    assert place["place_id"] == "ist_1"
    assert place["hours_confidence"] == "SOURCE_PROVIDED"
    assert place["currency"] == "USD"
    assert Decimal(str(place["estimated_cost"])) >= 0


def test_discovery_endpoint_requires_supported_currency():
    payload = {
        "city": "Istanbul",
        "lat": 41.0082,
        "lng": 28.9784,
        "currency": "GBP",
    }

    response = client.post("/internal/v1/optimize/places/discover", json=payload)

    assert response.status_code == 422


def _overpass_payload():
    return {
        "city": "Istanbul",
        "lat": 41.0082,
        "lng": 28.9784,
        "currency": "TRY",
    }


def test_overpass_connection_error_returns_503(monkeypatch):
    async def failing_post(self, url, *args, **kwargs):
        raise httpx.ConnectError("baglanti yok", request=httpx.Request("POST", url))

    monkeypatch.setattr(httpx.AsyncClient, "post", failing_post)

    response = client.post("/internal/v1/optimize/places/discover", json=_overpass_payload())

    assert response.status_code == 503


def test_overpass_server_error_returns_503(monkeypatch):
    async def server_error(self, url, *args, **kwargs):
        return httpx.Response(status_code=504, text="timeout", request=httpx.Request("POST", url))

    monkeypatch.setattr(httpx.AsyncClient, "post", server_error)

    response = client.post("/internal/v1/optimize/places/discover", json=_overpass_payload())

    assert response.status_code == 503


def test_overpass_invalid_payload_returns_503(monkeypatch):
    async def invalid_body(self, url, *args, **kwargs):
        return httpx.Response(
            status_code=200, json={"elements": "bozuk"}, request=httpx.Request("POST", url)
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", invalid_body)

    response = client.post("/internal/v1/optimize/places/discover", json=_overpass_payload())

    assert response.status_code == 503


def test_overpass_with_no_places_returns_empty_list(monkeypatch):
    async def empty_result(self, url, *args, **kwargs):
        return httpx.Response(
            status_code=200, json={"elements": []}, request=httpx.Request("POST", url)
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", empty_result)

    response = client.post("/internal/v1/optimize/places/discover", json=_overpass_payload())

    assert response.status_code == 200
    assert response.json()["places"] == []


@pytest.mark.anyio
async def test_duplicate_candidate_ids_are_returned_once():
    empty_rotator = APIKeyRotator(keys=[], max_requests_per_key=19)
    duplicate = {
        "place_id": "dup",
        "name": "Ayni Mekan",
        "category": "museum",
        "lat": 41.0,
        "lng": 29.0,
    }
    request = DiscoveryRequest(
        city="Istanbul",
        lat=41.0082,
        lng=28.9784,
        currency="TRY",
        candidate_places=[
            CandidatePlace(**duplicate),
            CandidatePlace(**{**duplicate, "name": "Ayni Mekan Kopya"}),
            CandidatePlace(place_id="other", name="Baska", category="museum", lat=41.01, lng=29.01),
        ],
    )

    result = await recommender.discover_places(request, rotator=empty_rotator)

    assert sorted(p.place_id for p in result.places) == ["dup", "other"]
    assert next(p for p in result.places if p.place_id == "dup").name == "Ayni Mekan"


@pytest.mark.anyio
async def test_llm_duplicate_place_ids_are_returned_once(monkeypatch):
    rotator = APIKeyRotator(keys=["dummy-key-1"], max_requests_per_key=19)
    item = {
        "place_id": "c1",
        "node_type": "ATTRACTION",
        "visit_duration_minutes": 60,
        "open_minute": 540,
        "close_minute": 1080,
        "match_score": 0.9,
        "reason": "ilk",
    }
    _fake_gemini(monkeypatch, [item, {**item, "match_score": 0.95, "reason": "tekrar"}])

    request = DiscoveryRequest(
        city="Ankara",
        lat=39.9208,
        lng=32.8541,
        currency="TRY",
        candidate_places=[
            CandidatePlace(place_id="c1", name="Muze", category="museum", lat=39.93, lng=32.86)
        ],
    )

    result = await recommender.discover_places(request, rotator=rotator)

    assert [p.place_id for p in result.places] == ["c1"]
    assert result.places[0].reason == "ilk"
