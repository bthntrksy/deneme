import math
from typing import Literal

TransportMode = Literal["driving", "walking", "cycling"]

# Ortalama sehir ici hizlar (km/saat) ve kus ucusu -> gercek yol sapma katsayilari
_SPEED_KMH: dict[TransportMode, float] = {
    "driving": 35.0,
    "cycling": 15.0,
    "walking": 4.8,
}

_DETOUR_FACTOR: dict[TransportMode, float] = {
    "driving": 1.30,
    "cycling": 1.25,
    "walking": 1.20,
}


def haversine_km(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    if lat1 == lat2 and lng1 == lng2:
        return 0.0

    radius_km = 6371.0
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    d_phi = math.radians(lat2 - lat1)
    d_lambda = math.radians(lng2 - lng1)

    a = (
        math.sin(d_phi / 2.0) ** 2
        + math.cos(phi1) * math.cos(phi2) * math.sin(d_lambda / 2.0) ** 2
    )
    c = 2.0 * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))
    return radius_km * c


def estimate_leg(
    lat1: float,
    lng1: float,
    lat2: float,
    lng2: float,
    mode: TransportMode = "driving",
) -> tuple[float, int]:
    """Iki koordinat arasi tahmini yol mesafesini (km) ve suresini (dakika) dondurur."""
    raw_km = haversine_km(lat1, lng1, lat2, lng2)
    if raw_km == 0.0:
        return 0.0, 0

    road_km = round(raw_km * _DETOUR_FACTOR[mode], 2)
    hours = road_km / _SPEED_KMH[mode]
    minutes = max(1, round(hours * 60.0))
    return road_km, minutes


def build_matrices(
    coords: list[tuple[float, float]],
    mode: TransportMode = "driving",
) -> tuple[list[list[float]], list[list[int]]]:
    """Koordinat listesi icin NxN mesafe (km) ve sure (dakika) matrislerini uretir."""
    n = len(coords)
    distance_matrix: list[list[float]] = [[0.0] * n for _ in range(n)]
    duration_matrix: list[list[int]] = [[0] * n for _ in range(n)]

    for i in range(n):
        lat1, lng1 = coords[i]
        for j in range(i + 1, n):
            lat2, lng2 = coords[j]
            dist_km, dur_min = estimate_leg(lat1, lng1, lat2, lng2, mode=mode)
            distance_matrix[i][j] = dist_km
            distance_matrix[j][i] = dist_km
            duration_matrix[i][j] = dur_min
            duration_matrix[j][i] = dur_min

    return distance_matrix, duration_matrix