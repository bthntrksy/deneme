from ortools.constraint_solver import pywrapcp, routing_enums_pb2

from app.schemas.routing import (
    AccommodationNode,
    DayItinerary,
    PlaceId,
    PlaceNode,
    RouteOptimizationRequest,
    RouteOptimizationResponse,
    ScheduledStop,
)
from app.services.routing.clustering import cluster_places_by_day
from app.services.routing.distance import TransportMode, build_matrices


def _empty_day_itinerary(
    day_number: int,
    accommodation: AccommodationNode,
    day_start_minute: int,
) -> DayItinerary:
    return DayItinerary(
        day=day_number,
        total_travel_minutes=0,
        total_distance_km=0.0,
        stops=[
            ScheduledStop(
                order=1,
                place_id=None,
                name=accommodation.name,
                node_type="START_ACCOMMODATION",
                lat=accommodation.lat,
                lng=accommodation.lng,
                arrival_minute=day_start_minute,
                departure_minute=day_start_minute,
                travel_minutes_from_prev=0,
                distance_km_from_prev=0.0,
            ),
            ScheduledStop(
                order=2,
                place_id=None,
                name=accommodation.name,
                node_type="END_ACCOMMODATION",
                lat=accommodation.lat,
                lng=accommodation.lng,
                arrival_minute=day_start_minute,
                departure_minute=day_start_minute,
                travel_minutes_from_prev=0,
                distance_km_from_prev=0.0,
            ),
        ],
    )


def _solve_single_day(
    day_number: int,
    accommodation: AccommodationNode,
    places: list[PlaceNode],
    day_start_minute: int,
    day_end_minute: int,
    transport_mode: TransportMode,
) -> tuple[DayItinerary, list[PlaceId]]:
    feasible_places: list[PlaceNode] = []
    unassigned_ids: list[PlaceId] = []

    for place in places:
        earliest = max(day_start_minute, place.open_minute)
        latest = min(day_end_minute, place.close_minute) - place.visit_duration_minutes
        if latest < earliest:
            unassigned_ids.append(place.place_id)
        else:
            feasible_places.append(place)

    if not feasible_places:
        return (
            _empty_day_itinerary(day_number, accommodation, day_start_minute),
            unassigned_ids,
        )

    coords = [(accommodation.lat, accommodation.lng)] + [
        (p.lat, p.lng) for p in feasible_places
    ]
    distance_matrix, duration_matrix = build_matrices(coords, mode=transport_mode)
    num_nodes = len(feasible_places) + 1

    manager = pywrapcp.RoutingIndexManager(num_nodes, 1, 0)
    routing = pywrapcp.RoutingModel(manager)

    def travel_cost_callback(from_index: int, to_index: int) -> int:
        from_node = manager.IndexToNode(from_index)
        to_node = manager.IndexToNode(to_index)
        return duration_matrix[from_node][to_node]

    cost_callback_index = routing.RegisterTransitCallback(travel_cost_callback)
    routing.SetArcCostEvaluatorOfAllVehicles(cost_callback_index)

    def time_callback(from_index: int, to_index: int) -> int:
        from_node = manager.IndexToNode(from_index)
        to_node = manager.IndexToNode(to_index)
        service_time = (
            0 if from_node == 0 else feasible_places[from_node - 1].visit_duration_minutes
        )
        return service_time + duration_matrix[from_node][to_node]

    time_callback_index = routing.RegisterTransitCallback(time_callback)
    horizon = max(1440, day_end_minute + 60)
    routing.AddDimension(
        time_callback_index,
        horizon,
        horizon,
        False,
        "Time",
    )
    time_dimension = routing.GetDimensionOrDie("Time")

    time_dimension.CumulVar(routing.Start(0)).SetRange(day_start_minute, day_start_minute)
    time_dimension.CumulVar(routing.End(0)).SetRange(day_start_minute, day_end_minute)

    for node_idx, place in enumerate(feasible_places, start=1):
        index = manager.NodeToIndex(node_idx)
        earliest = max(day_start_minute, place.open_minute)
        latest = min(day_end_minute, place.close_minute) - place.visit_duration_minutes
        time_dimension.CumulVar(index).SetRange(earliest, latest)
        penalty = 100_000 * place.priority
        routing.AddDisjunction([index], penalty)

    search_parameters = pywrapcp.DefaultRoutingSearchParameters()
    search_parameters.first_solution_strategy = (
        routing_enums_pb2.FirstSolutionStrategy.PATH_CHEAPEST_ARC
    )
    search_parameters.local_search_metaheuristic = (
        routing_enums_pb2.LocalSearchMetaheuristic.GUIDED_LOCAL_SEARCH
    )
    search_parameters.time_limit.seconds = 2

    solution = routing.SolveWithParameters(search_parameters)
    if solution is None:
        unassigned_ids.extend(p.place_id for p in feasible_places)
        return (
            _empty_day_itinerary(day_number, accommodation, day_start_minute),
            unassigned_ids,
        )

    stops: list[ScheduledStop] = []
    visited_nodes: set[int] = set()
    total_travel_minutes = 0
    total_distance_km = 0.0
    order = 1
    prev_node = 0

    index = routing.Start(0)
    while not routing.IsEnd(index):
        node = manager.IndexToNode(index)
        arrival = int(solution.Min(time_dimension.CumulVar(index)))

        if node == 0:
            stops.append(
                ScheduledStop(
                    order=order,
                    place_id=None,
                    name=accommodation.name,
                    node_type="START_ACCOMMODATION",
                    lat=accommodation.lat,
                    lng=accommodation.lng,
                    arrival_minute=arrival,
                    departure_minute=arrival,
                    travel_minutes_from_prev=0,
                    distance_km_from_prev=0.0,
                )
            )
        else:
            visited_nodes.add(node)
            place = feasible_places[node - 1]
            leg_min = duration_matrix[prev_node][node]
            leg_km = distance_matrix[prev_node][node]
            total_travel_minutes += leg_min
            total_distance_km += leg_km
            stops.append(
                ScheduledStop(
                    order=order,
                    place_id=place.place_id,
                    name=place.name,
                    node_type=place.node_type,
                    lat=place.lat,
                    lng=place.lng,
                    arrival_minute=arrival,
                    departure_minute=arrival + place.visit_duration_minutes,
                    travel_minutes_from_prev=leg_min,
                    distance_km_from_prev=leg_km,
                )
            )

        order += 1
        prev_node = node
        index = solution.Value(routing.NextVar(index))

    end_arrival = int(solution.Min(time_dimension.CumulVar(index)))
    return_min = duration_matrix[prev_node][0]
    return_km = distance_matrix[prev_node][0]
    total_travel_minutes += return_min
    total_distance_km += return_km

    stops.append(
        ScheduledStop(
            order=order,
            place_id=None,
            name=accommodation.name,
            node_type="END_ACCOMMODATION",
            lat=accommodation.lat,
            lng=accommodation.lng,
            arrival_minute=end_arrival,
            departure_minute=end_arrival,
            travel_minutes_from_prev=return_min,
            distance_km_from_prev=return_km,
        )
    )

    for node_idx, place in enumerate(feasible_places, start=1):
        if node_idx not in visited_nodes:
            unassigned_ids.append(place.place_id)

    itinerary = DayItinerary(
        day=day_number,
        total_travel_minutes=total_travel_minutes,
        total_distance_km=round(total_distance_km, 2),
        stops=stops,
    )
    return itinerary, unassigned_ids


def optimize_itinerary(request: RouteOptimizationRequest) -> RouteOptimizationResponse:
    day_clusters = cluster_places_by_day(
        places=request.places,
        days=request.days,
        accommodation=request.accommodation,
    )

    day_itineraries: list[DayItinerary] = []
    all_unassigned: list[PlaceId] = []

    for day_idx, day_places in enumerate(day_clusters, start=1):
        itinerary, unassigned = _solve_single_day(
            day_number=day_idx,
            accommodation=request.accommodation,
            places=day_places,
            day_start_minute=request.day_start_minute,
            day_end_minute=request.day_end_minute,
            transport_mode=request.transport_mode,
        )
        day_itineraries.append(itinerary)
        all_unassigned.extend(unassigned)

    return RouteOptimizationResponse(
        days=day_itineraries,
        unassigned_place_ids=all_unassigned,
    )