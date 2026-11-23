import json
import httpx
import pytest
from fastapi.testclient import TestClient

from app.core.key_rotator import APIKeyRotator
from app.main import app
from app.schemas.discovery import CandidatePlace, DiscoveryRequest
from app.services.discovery import recommender

client = TestClient(app)


@pytest.mark.anyio
async def test_discovery_falls_back_to_heuristic_without_keys():
    empty_rotator = APIKeyRotator(keys=[], max_requests_per_key=19)
    request = DiscoveryRequest(
        city="Ankara",
        lat=39.9208,
        lng=32.8541,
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


@pytest.mark.anyio
async def test_discovery_uses_llm_and_increments_rotator(monkeypatch):
    rotator = APIKeyRotator(keys=["dummy-key-1", "dummy-key-2"], max_requests_per_key=19)

    fake_llm_items = [
        {
            "place_id": "c2",
            "node_type": "MANDATORY_RESTAURANT",
            "visit_duration_minutes": 60,
            "open_minute": 660,
            "close_minute": 1320,
            "match_score": 0.94,
            "reason": "Vegan secenekleri ve merkeze yakinligi ile uygun.",
        }
    ]

    async def fake_post(self, url, *args, **kwargs):
        assert kwargs["headers"]["x-goog-api-key"] == "dummy-key-1"
        payload = {
            "candidates": [
                {
                    "content": {
                        "parts": [{"text": json.dumps(fake_llm_items)}]
                    }
                }
            ]
        }
        return httpx.Response(
            status_code=200,
            json=payload,
            request=httpx.Request("POST", url),
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)

    request = DiscoveryRequest(
        city="Ankara",
        lat=39.9208,
        lng=32.8541,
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
    assert result.places[0].place_id == "c2"
    assert result.places[0].node_type == "MANDATORY_RESTAURANT"
    assert rotator.get_status()["used_requests"] == 1


def test_discovery_endpoint_with_candidates():
    payload = {
        "city": "Istanbul",
        "lat": 41.0082,
        "lng": 28.9784,
        "interests": ["historic"],
        "candidate_places": [
            {
                "place_id": "ist_1",
                "name": "Topkapi Sarayi",
                "category": "historic",
                "lat": 41.0115,
                "lng": 28.9833,
                "tags": ["historic", "palace"],
            }
        ],
    }

    response = client.post("/internal/v1/discovery/places", json=payload)

    assert response.status_code == 200
    data = response.json()
    assert data["city"] == "Istanbul"
    assert len(data["places"]) == 1
    assert data["places"][0]["place_id"] == "ist_1"