import math
from typing import Literal

import httpx

from app.core.config import settings
from app.services.routing.distance import TransportMode, build_matrices
from app.services.routing.geometry import encode_polyline

DistanceSource = Literal["OPENROUTESERVICE", "HAVERSINE"]
PolylineSource = Literal["OPENROUTESERVICE", "STRAIGHT_LINE"]

ORS_MATRIX_URL = "https://api.heigit.org/openrouteservice/v2/matrix/{profile}"
ORS_DIRECTIONS_URL = "https://api.heigit.org/openrouteservice/v2/directions/{profile}"
ORS_MAX_LOCATIONS = 50
ORS_TIMEOUT_SECONDS = 10.0

ORS_PROFILES: dict[TransportMode, str] = {
    "driving": "driving-car",
    "walking": "foot-walking",
    "cycling": "cycling-regular",
}

Matrices = tuple[list[list[float]], list[list[int]], DistanceSource]


def _ors_api_key(location_count: int) -> str | None:
    api_key = settings.ors_api_key.strip()
    if (
        settings.routing_provider.upper() == "OPENROUTESERVICE"
        and api_key
        and 2 <= location_count <= ORS_MAX_LOCATIONS
    ):
        return api_key
    return None


def _post_ors(url: str, api_key: str, payload: dict) -> dict | None:
    try:
        with httpx.Client(timeout=ORS_TIMEOUT_SECONDS) as client:
            response = client.post(url, headers={"Authorization": api_key}, json=payload)
        response.raise_for_status()
        body = response.json()
    except Exception:
        return None
    return body if isinstance(body, dict) else None


def _fetch_ors_matrices(
    coords: list[tuple[float, float]],
    mode: TransportMode,
    api_key: str,
) -> tuple[list[list[float]], list[list[int]]] | None:
    body = _post_ors(
        ORS_MATRIX_URL.format(profile=ORS_PROFILES[mode]),
        api_key,
        {
            "locations": [[lng, lat] for lat, lng in coords],
            "metrics": ["distance", "duration"],
            "units": "km",
        },
    )
    if body is None:
        return None

    raw_distances = body.get("distances")
    raw_durations = body.get("durations")
    size = len(coords)
    if (
        not isinstance(raw_distances, list)
        or not isinstance(raw_durations, list)
        or len(raw_distances) != size
        or len(raw_durations) != size
    ):
        return None

    distances: list[list[float]] = []
    durations: list[list[int]] = []
    for i in range(size):
        if len(raw_distances[i]) != size or len(raw_durations[i]) != size:
            return None
        distance_row: list[float] = []
        duration_row: list[int] = []
        for j in range(size):
            distance = raw_distances[i][j]
            duration = raw_durations[i][j]
            if distance is None or duration is None or distance < 0 or duration < 0:
                return None
            distance_row.append(round(float(distance), 2))
            duration_row.append(0 if i == j else max(1, math.ceil(float(duration) / 60.0)))
        distances.append(distance_row)
        durations.append(duration_row)

    return distances, durations


def get_travel_matrices(
    coords: list[tuple[float, float]],
    mode: TransportMode = "driving",
) -> Matrices:
    api_key = _ors_api_key(len(coords))
    if api_key is not None:
        result = _fetch_ors_matrices(coords, mode, api_key)
        if result is not None:
            distances, durations = result
            return distances, durations, "OPENROUTESERVICE"

    distances, durations = build_matrices(coords, mode=mode)
    return distances, durations, "HAVERSINE"


def get_route_polyline(
    points: list[tuple[float, float]],
    mode: TransportMode = "driving",
) -> tuple[str, PolylineSource]:
    api_key = _ors_api_key(len(points))
    if api_key is not None:
        body = _post_ors(
            ORS_DIRECTIONS_URL.format(profile=ORS_PROFILES[mode]),
            api_key,
            {"coordinates": [[lng, lat] for lat, lng in points]},
        )
        routes = body.get("routes") if body else None
        if isinstance(routes, list) and routes:
            geometry = routes[0].get("geometry") if isinstance(routes[0], dict) else None
            if isinstance(geometry, str) and geometry:
                return geometry, "OPENROUTESERVICE"

    return encode_polyline(points), "STRAIGHT_LINE"
