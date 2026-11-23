import json
import re
import httpx

from app.core.key_rotator import APIKeyRotator, AllKeysExhaustedError, llm_key_rotator
from app.schemas.discovery import (
    CandidatePlace,
    DiscoveredPlace,
    DiscoveryRequest,
    DiscoveryResponse,
    PlaceNodeType,
)

OVERPASS_URL = "https://overpass-api.de/api/interpreter"
GEMINI_URL = (
    "https://generativelanguage.googleapis.com/v1beta/models/"
    "gemini-2.5-flash:generateContent"
)


def _infer_defaults(category: str, tags: list[str]) -> tuple[PlaceNodeType, int, int, int]:
    joined = f"{category} {' '.join(tags)}".lower()
    if any(k in joined for k in ("restaurant", "cafe", "food", "lokanta", "restoran")):
        return "MANDATORY_RESTAURANT", 60, 660, 1320
    if any(k in joined for k in ("park", "garden", "viewpoint", "beach")):
        return "TIME_WINDOW_BREAK", 45, 540, 1260
    return "ATTRACTION", 75, 540, 1080


async def _fetch_overpass_candidates(
    lat: float,
    lng: float,
    radius_meters: int,
    limit: int = 25,
) -> list[CandidatePlace]:
    query = f"""
    [out:json][timeout:10];
    (
      node["tourism"~"museum|attraction|viewpoint|gallery|artwork"](around:{radius_meters},{lat},{lng});
      node["historic"](around:{radius_meters},{lat},{lng});
      node["amenity"~"restaurant|cafe"](around:{radius_meters},{lat},{lng});
    );
    out body {limit};
    """
    try:
        async with httpx.AsyncClient(timeout=10.0) as client:
            resp = await client.post(OVERPASS_URL, data={"data": query})
            resp.raise_for_status()
            elements = resp.json().get("elements", [])
    except Exception:
        return []

    candidates: list[CandidatePlace] = []
    for el in elements:
        tags_dict = el.get("tags", {})
        name = tags_dict.get("name")
        if not name:
            continue
        category = (
            tags_dict.get("tourism")
            or tags_dict.get("historic")
            or tags_dict.get("amenity")
            or "attraction"
        )
        tag_list = [f"{k}:{v}" for k, v in list(tags_dict.items())[:6] if k != "name"]
        candidates.append(
            CandidatePlace(
                place_id=f"osm_{el.get('id')}",
                name=name,
                category=category,
                lat=float(el["lat"]),
                lng=float(el["lon"]),
                tags=tag_list,
            )
        )
    return candidates


def _rank_with_heuristic(
    request: DiscoveryRequest,
    candidates: list[CandidatePlace],
) -> list[DiscoveredPlace]:
    keywords = {
        w.strip().lower()
        for w in (request.interests + request.dietary_preferences)
        if w.strip()
    }
    scored: list[DiscoveredPlace] = []

    for c in candidates:
        haystack = f"{c.name} {c.category} {' '.join(c.tags)}".lower()
        matches = [kw for kw in keywords if kw in haystack]
        score = min(1.0, round(0.55 + 0.15 * len(matches), 2))
        node_type, duration, open_m, close_m = _infer_defaults(c.category, c.tags)
        reason = (
            f"Tercihlerle eslesti: {', '.join(matches)}"
            if matches
            else f"{request.city} bolgesinde one cikan {c.category} noktasi"
        )
        scored.append(
            DiscoveredPlace(
                place_id=c.place_id,
                name=c.name,
                category=c.category,
                node_type=node_type,
                lat=c.lat,
                lng=c.lng,
                visit_duration_minutes=duration,
                open_minute=open_m,
                close_minute=close_m,
                match_score=score,
                reason=reason,
            )
        )

    scored.sort(key=lambda p: p.match_score, reverse=True)
    return scored[: request.max_results]


def _extract_json_array(raw_text: str) -> list[dict]:
    cleaned = re.sub(r"```(?:json)?|```", "", raw_text).strip()
    data = json.loads(cleaned)
    if isinstance(data, list):
        return data
    raise ValueError("LLM yaniti JSON dizisi degil.")


async def _rank_with_gemini(
    request: DiscoveryRequest,
    candidates: list[CandidatePlace],
    rotator: APIKeyRotator,
) -> list[DiscoveredPlace] | None:
    candidate_map = {str(c.place_id): c for c in candidates}
    compact_candidates = [
        {
            "place_id": str(c.place_id),
            "name": c.name,
            "category": c.category,
            "tags": c.tags,
        }
        for c in candidates[:25]
    ]

    prompt = (
        f"Sehir: {request.city}. Ilgi alanlari: {request.interests}. "
        f"Beslenme tercihleri: {request.dietary_preferences}. "
        f"Butce: {request.budget_level}. En fazla {request.max_results} mekan sec.\n"
        "Sadece gecerli bir JSON dizisi dondur. Her eleman su alanlari icermeli:\n"
        '{"place_id": "...", "node_type": "ATTRACTION|MANDATORY_RESTAURANT|TIME_WINDOW_BREAK", '
        '"visit_duration_minutes": 60, "open_minute": 540, "close_minute": 1080, '
        '"match_score": 0.85, "reason": "kisa Turkce aciklama"}\n'
        f"Aday mekanlar: {json.dumps(compact_candidates, ensure_ascii=False)}"
    )

    max_attempts = max(1, rotator.get_status()["total_keys"])
    for _ in range(max_attempts):
        try:
            api_key = rotator.get_key()
        except AllKeysExhaustedError:
            return None

        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                resp = await client.post(
                    GEMINI_URL,
                    headers={"x-goog-api-key": api_key},
                    json={"contents": [{"parts": [{"text": prompt}]}]},
                )
            if resp.status_code == 429:
                rotator.mark_key_exhausted(api_key)
                continue
            resp.raise_for_status()

            body = resp.json()
            text = body["candidates"][0]["content"]["parts"][0]["text"]
            items = _extract_json_array(text)

            results: list[DiscoveredPlace] = []
            for item in items:
                pid = str(item.get("place_id", ""))
                cand = candidate_map.get(pid)
                if not cand:
                    continue
                node_type = item.get("node_type", "ATTRACTION")
                if node_type not in ("ATTRACTION", "MANDATORY_RESTAURANT", "TIME_WINDOW_BREAK"):
                    node_type = "ATTRACTION"
                results.append(
                    DiscoveredPlace(
                        place_id=cand.place_id,
                        name=cand.name,
                        category=cand.category,
                        node_type=node_type,
                        lat=cand.lat,
                        lng=cand.lng,
                        visit_duration_minutes=int(item.get("visit_duration_minutes", 60)),
                        open_minute=int(item.get("open_minute", 540)),
                        close_minute=int(item.get("close_minute", 1080)),
                        match_score=min(1.0, max(0.0, float(item.get("match_score", 0.75)))),
                        reason=str(item.get("reason", "Grup tercihlerine uygun")),
                    )
                )

            if results:
                results.sort(key=lambda p: p.match_score, reverse=True)
                return results[: request.max_results]
        except Exception:
            continue

    return None


async def discover_places(
    request: DiscoveryRequest,
    rotator: APIKeyRotator = llm_key_rotator,
) -> DiscoveryResponse:
    candidates = list(request.candidate_places)
    if not candidates:
        candidates = await _fetch_overpass_candidates(
            lat=request.lat,
            lng=request.lng,
            radius_meters=request.radius_meters,
        )

    if not candidates:
        return DiscoveryResponse(
            city=request.city,
            places=[],
            strategy_used="heuristic_fallback",
        )

    llm_ranked = await _rank_with_gemini(request, candidates, rotator)
    if llm_ranked is not None:
        return DiscoveryResponse(
            city=request.city,
            places=llm_ranked,
            strategy_used="llm_curated",
        )

    return DiscoveryResponse(
        city=request.city,
        places=_rank_with_heuristic(request, candidates),
        strategy_used="heuristic_fallback",
    )