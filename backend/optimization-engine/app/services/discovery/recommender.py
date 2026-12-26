import json
import re
from decimal import Decimal, InvalidOperation

import httpx

from app.core.key_rotator import APIKeyRotator, AllKeysExhaustedError, llm_key_rotator
from app.schemas.common import Currency, HoursConfidence
from app.schemas.discovery import (
    CandidatePlace,
    DiscoveredPlace,
    DiscoveryRequest,
    DiscoveryResponse,
    PlaceNodeType,
)
from app.services.discovery.opening_hours import parse_opening_hours

OVERPASS_URL = "https://overpass-api.de/api/interpreter"
GEMINI_URL = (
    "https://generativelanguage.googleapis.com/v1beta/models/"
    "gemini-3.5-flash-lite:generateContent"
)

CENT = Decimal("0.01")


class PlaceProviderUnavailableError(RuntimeError):
    pass

VALID_NODE_TYPES = ("ATTRACTION", "MANDATORY_RESTAURANT")

FREE_KEYWORDS = ("park", "garden", "viewpoint", "beach", "artwork")

FALLBACK_COST_TABLE: dict[str, dict[str, dict[str, int]]] = {
    "TRY": {
        "MANDATORY_RESTAURANT": {"low": 400, "medium": 800, "high": 1600},
        "ATTRACTION": {"low": 200, "medium": 400, "high": 800},
    },
    "EUR": {
        "MANDATORY_RESTAURANT": {"low": 10, "medium": 20, "high": 40},
        "ATTRACTION": {"low": 5, "medium": 10, "high": 20},
    },
    "USD": {
        "MANDATORY_RESTAURANT": {"low": 12, "medium": 22, "high": 45},
        "ATTRACTION": {"low": 6, "medium": 12, "high": 25},
    },
}


def _infer_defaults(category: str, tags: list[str]) -> tuple[PlaceNodeType, int, int, int]:
    joined = f"{category} {' '.join(tags)}".lower()
    if any(k in joined for k in ("restaurant", "cafe", "food", "lokanta", "restoran")):
        return "MANDATORY_RESTAURANT", 60, 660, 1320
    if any(k in joined for k in FREE_KEYWORDS):
        return "ATTRACTION", 45, 540, 1260
    return "ATTRACTION", 75, 540, 1080


def _known_hours(candidate: CandidatePlace) -> tuple[int, int, HoursConfidence] | None:
    if candidate.open_minute is not None and candidate.close_minute is not None:
        return (
            candidate.open_minute,
            candidate.close_minute,
            candidate.hours_confidence or "SOURCE_PROVIDED",
        )
    parsed = parse_opening_hours(candidate.opening_hours_raw)
    if parsed is not None:
        return parsed.open_minute, parsed.close_minute, "SOURCE_PROVIDED"
    return None


def _fallback_cost(
    node_type: PlaceNodeType,
    candidate: CandidatePlace,
    budget_level: str,
    currency: Currency,
) -> Decimal:
    joined = f"{candidate.category} {' '.join(candidate.tags)}".lower()
    if node_type == "ATTRACTION" and any(k in joined for k in FREE_KEYWORDS):
        return Decimal("0.00")
    key = "MANDATORY_RESTAURANT" if node_type == "MANDATORY_RESTAURANT" else "ATTRACTION"
    return Decimal(FALLBACK_COST_TABLE[currency][key][budget_level]).quantize(CENT)


def _parse_cost(value: object) -> Decimal | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        cost = Decimal(str(value))
    except (InvalidOperation, ValueError):
        return None
    if not cost.is_finite() or cost < 0:
        return None
    return cost.quantize(CENT)


def _parse_minute(value: object) -> int | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        minute = int(value)
    except (TypeError, ValueError):
        return None
    if minute < 0 or minute > 1440:
        return None
    return minute


def _clamp_duration(value: object, default: int) -> int:
    try:
        duration = int(value)
    except (TypeError, ValueError):
        return default
    return min(480, max(15, duration))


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
        async with httpx.AsyncClient(
            timeout=10.0,
            headers={
                "User-Agent": "Tripoqus/1.0 (University Graduation Project)",
                "Accept": "application/json"
            }
        ) as client:
            resp = await client.post(
                OVERPASS_URL,
                data={"data": query}
            )
            resp.raise_for_status()
            elements = resp.json().get("elements", [])

    except Exception as exc:
        raise PlaceProviderUnavailableError(
            "Overpass API'ye ulasilamadi."
        ) from exc

    if not isinstance(elements, list):
        raise PlaceProviderUnavailableError(
            "Overpass API gecersiz yanit dondurdu."
        )

    candidates: list[CandidatePlace] = []
    for el in elements:
        if not isinstance(el, dict) or el.get("lat") is None or el.get("lon") is None:
            continue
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
        tag_list = [
            f"{k}:{v}"
            for k, v in list(tags_dict.items())[:6]
            if k not in ("name", "opening_hours")
        ]

        raw_hours = tags_dict.get("opening_hours")
        if raw_hours is not None:
            raw_hours = str(raw_hours)[:255]
        parsed = parse_opening_hours(raw_hours)

        estimated_cost = (
            Decimal("0.00") if str(tags_dict.get("fee", "")).lower() == "no" else None
        )

        candidates.append(
            CandidatePlace(
                place_id=f"osm_{el.get('id')}",
                name=name,
                category=category,
                lat=float(el["lat"]),
                lng=float(el["lon"]),
                tags=tag_list,
                opening_hours_raw=raw_hours,
                open_minute=parsed.open_minute if parsed else None,
                close_minute=parsed.close_minute if parsed else None,
                hours_confidence="SOURCE_PROVIDED" if parsed else None,
                estimated_cost=estimated_cost,
            )
        )
    return candidates


def _build_place(
    request: DiscoveryRequest,
    candidate: CandidatePlace,
    node_type: PlaceNodeType,
    visit_duration_minutes: int,
    estimated_hours: tuple[int, int],
    estimated_cost: Decimal | None,
    match_score: float,
    reason: str,
) -> DiscoveredPlace:
    known = _known_hours(candidate)
    if known is not None:
        open_minute, close_minute, confidence = known
    else:
        open_minute, close_minute = estimated_hours
        confidence = "AI_ESTIMATED"

    if candidate.estimated_cost is not None:
        cost = candidate.estimated_cost.quantize(CENT)
    elif estimated_cost is not None:
        cost = estimated_cost
    else:
        cost = _fallback_cost(node_type, candidate, request.budget_level, request.currency)

    return DiscoveredPlace(
        place_id=candidate.place_id,
        name=candidate.name,
        category=candidate.category,
        node_type=node_type,
        lat=candidate.lat,
        lng=candidate.lng,
        visit_duration_minutes=visit_duration_minutes,
        open_minute=open_minute,
        close_minute=close_minute,
        opening_hours_raw=candidate.opening_hours_raw,
        hours_confidence=confidence,
        estimated_cost=cost,
        currency=request.currency,
        match_score=match_score,
        reason=reason,
    )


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
            _build_place(
                request=request,
                candidate=c,
                node_type=node_type,
                visit_duration_minutes=duration,
                estimated_hours=(open_m, close_m),
                estimated_cost=None,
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


def _llm_candidate_view(candidate: CandidatePlace) -> dict:
    return {
        "place_id": str(candidate.place_id),
        "name": candidate.name,
        "category": candidate.category,
        "tags": candidate.tags,
        "hours_known": _known_hours(candidate) is not None,
        "cost_known": candidate.estimated_cost is not None,
    }


def _place_from_llm_item(
    request: DiscoveryRequest,
    candidate: CandidatePlace,
    item: dict,
) -> DiscoveredPlace:
    default_type, default_duration, default_open, default_close = _infer_defaults(
        candidate.category, candidate.tags
    )

    node_type = item.get("node_type", default_type)
    if node_type not in VALID_NODE_TYPES:
        node_type = default_type

    open_minute = _parse_minute(item.get("open_minute"))
    close_minute = _parse_minute(item.get("close_minute"))
    if open_minute is None or close_minute is None or close_minute <= open_minute:
        open_minute, close_minute = default_open, default_close

    try:
        score = float(item.get("match_score", 0.75))
    except (TypeError, ValueError):
        score = 0.75

    return _build_place(
        request=request,
        candidate=candidate,
        node_type=node_type,
        visit_duration_minutes=_clamp_duration(
            item.get("visit_duration_minutes", default_duration), default_duration
        ),
        estimated_hours=(open_minute, close_minute),
        estimated_cost=_parse_cost(item.get("estimated_cost")),
        match_score=min(1.0, max(0.0, score)),
        reason=str(item.get("reason", "Grup tercihlerine uygun")),
    )


async def _rank_with_gemini(
    request: DiscoveryRequest,
    candidates: list[CandidatePlace],
    rotator: APIKeyRotator,
) -> list[DiscoveredPlace] | None:
    candidate_map = {str(c.place_id): c for c in candidates}
    compact_candidates = [_llm_candidate_view(c) for c in candidates[:25]]

    prompt = (
        f"Sehir: {request.city}. Ilgi alanlari: {request.interests}. "
        f"Beslenme tercihleri: {request.dietary_preferences}. "
        f"Butce: {request.budget_level}. Para birimi: {request.currency}. "
        f"En fazla {request.max_results} mekan sec.\n"
        "Sadece gecerli bir JSON dizisi dondur. Her eleman su alanlari icermeli:\n"
        '{"place_id": "...", "node_type": "ATTRACTION|MANDATORY_RESTAURANT", '
        '"visit_duration_minutes": 60, "open_minute": 540, "close_minute": 1080, '
        '"estimated_cost": 12.50, "match_score": 0.85, "reason": "kisa Turkce aciklama"}\n'
        "hours_known true olan mekanlar icin open_minute ve close_minute gonderme; "
        "bu saatler kaynaktan biliniyor. cost_known true olan mekanlar icin "
        "estimated_cost gonderme. estimated_cost kisi basi tahmini maliyettir ve "
        f"{request.currency} cinsindendir.\n"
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
            returned_ids: set[str] = set()
            for item in items:
                if not isinstance(item, dict):
                    continue
                place_id = str(item.get("place_id", ""))
                cand = candidate_map.get(place_id)
                if not cand or place_id in returned_ids:
                    continue
                returned_ids.add(place_id)
                results.append(_place_from_llm_item(request, cand, item))

            if results:
                results.sort(key=lambda p: p.match_score, reverse=True)
                return results[: request.max_results]
        except Exception:
            continue

    return None


def _unique_candidates(candidates: list[CandidatePlace]) -> list[CandidatePlace]:
    seen: set[str] = set()
    unique: list[CandidatePlace] = []
    for candidate in candidates:
        key = str(candidate.place_id)
        if key in seen:
            continue
        seen.add(key)
        unique.append(candidate)
    return unique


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
    candidates = _unique_candidates(candidates)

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
