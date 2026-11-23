import numpy as np
from sklearn.cluster import KMeans

from app.schemas.routing import AccommodationNode, PlaceNode
from app.services.routing.distance import haversine_km


def cluster_places_by_day(
    places: list[PlaceNode],
    days: int,
    accommodation: AccommodationNode | None = None,
) -> list[list[PlaceNode]]:
    """Mekanlari koordinat yakinligina gore K-Means ile gunlere boler."""
    if not places:
        return [[] for _ in range(days)]

    if days == 1:
        return [list(places)]

    if len(places) <= days:
        clusters: list[list[PlaceNode]] = [[place] for place in places]
        clusters.extend([] for _ in range(days - len(places)))
        return clusters

    unique_coords = {(p.lat, p.lng) for p in places}
    k = min(days, len(unique_coords))

    if k == 1:
        clusters = [list(places)]
        clusters.extend([] for _ in range(days - 1))
        return clusters

    coords = np.array([[p.lat, p.lng] for p in places], dtype=float)
    model = KMeans(n_clusters=k, random_state=42, n_init=10)
    labels = model.fit_predict(coords)

    grouped: dict[int, list[PlaceNode]] = {i: [] for i in range(k)}
    for place, label in zip(places, labels):
        grouped[int(label)].append(place)

    non_empty_clusters = [group for group in grouped.values() if group]

    def _cluster_sort_key(group: list[PlaceNode]) -> tuple[float, float]:
        center_lat = sum(p.lat for p in group) / len(group)
        center_lng = sum(p.lng for p in group) / len(group)
        if accommodation is not None:
            dist = haversine_km(
                accommodation.lat,
                accommodation.lng,
                center_lat,
                center_lng,
            )
            return (dist, center_lat)
        return (center_lat, center_lng)

    non_empty_clusters.sort(key=_cluster_sort_key)

    while len(non_empty_clusters) < days:
        non_empty_clusters.append([])

    return non_empty_clusters[:days]