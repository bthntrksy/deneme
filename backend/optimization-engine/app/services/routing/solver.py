from collections import defaultdict
from dataclasses import dataclass, field

from ortools.constraint_solver import pywrapcp, routing_enums_pb2

from app.schemas.routing import (
    AccommodationNode,
    Coordinate,
    DayItinerary,
    DayRecalculationRequest,
    ExcludedPlace,
    MealWindow,
    PlaceNode,
    RouteOptimizationRequest,
    RouteOptimizationResponse,
    RouteWarning,
    ScheduledStop,
    VisitedStop,
    cost_in_cents,
)
from app.services.routing.clustering import (
    assign_restaurants_to_days,
    cluster_places_by_day,
    day_centers,
)
from app.services.routing.matrix_provider import get_route_polyline, get_travel_matrices

STAGE_STRICT = 0
STAGE_SOFT_WINDOWS = 1
STAGE_PRIZE_COLLECTING = 2
STAGE_MEAL_BREAKS = 3

SOFT_WINDOW_MINUTES = 30
ATTRACTION_PENALTY_UNIT = 100_000
MEAL_PENALTY = 10_000_000
SOLVER_TIME_LIMIT_SECONDS = 2

START_NODE = 0
END_NODE = 1
FIRST_VISIT_NODE = 2


class DayEndExceededError(RuntimeError):
    pass


@dataclass(frozen=True)
class _DaySettings:
    day_number: int
    day_start: int
    start_minute: int
    day_end: int
    transport_mode: str
    accommodation: AccommodationNode
    meal_windows: list[MealWindow]
    start_lat: float
    start_lng: float
    prefix: list[ScheduledStop] = field(default_factory=list)
    budget_cents: int | None = None


@dataclass(frozen=True)
class _VisitNode:
    place: PlaceNode
    matrix_index: int
    earliest: int
    latest: int
    meal_index: int | None
    soft: bool


@dataclass(frozen=True)
class _MealBreak:
    meal_index: int
    name: str
    window_start: int
    window_end: int
    duration: int

    @property
    def interval_name(self) -> str:
        return f"meal_break_{self.meal_index}"


@dataclass
class _Plan:
    nodes: list[_VisitNode]
    meal_groups: list[list[int]]
    infeasible: list[PlaceNode]


@dataclass
class _Solved:
    plan: _Plan
    meal_breaks: list[_MealBreak]
    manager: pywrapcp.RoutingIndexManager
    routing: pywrapcp.RoutingModel
    time_dimension: object
    solution: object


def _place_window(
    place: PlaceNode,
    settings: _DaySettings,
    soft: bool,
) -> tuple[int, int, bool]:
    widen = soft and place.hours_confidence == "AI_ESTIMATED"
    margin = SOFT_WINDOW_MINUTES if widen else 0
    open_minute = max(0, place.open_minute - margin)
    close_minute = min(1440, place.close_minute + margin)
    return max(settings.start_minute, open_minute), min(settings.day_end, close_minute), widen


def _build_plan(
    attractions: list[PlaceNode],
    restaurants: list[PlaceNode],
    settings: _DaySettings,
    soft: bool,
    break_meals: set[int],
) -> _Plan:
    nodes: list[_VisitNode] = []
    infeasible: list[PlaceNode] = []

    for idx, place in enumerate(attractions):
        earliest, close, widen = _place_window(place, settings, soft)
        latest = close - place.visit_duration_minutes
        if latest < earliest:
            infeasible.append(place)
        else:
            nodes.append(_VisitNode(place, FIRST_VISIT_NODE + idx, earliest, latest, None, widen))

    meal_groups: list[list[int]] = []
    for meal_index, meal in enumerate(settings.meal_windows):
        group: list[int] = []
        if meal_index not in break_meals:
            for idx, restaurant in enumerate(restaurants):
                earliest, close, widen = _place_window(restaurant, settings, soft)
                earliest = max(earliest, meal.start_minute)
                latest = min(close, meal.end_minute) - restaurant.visit_duration_minutes
                if latest >= earliest:
                    group.append(len(nodes) + FIRST_VISIT_NODE)
                    nodes.append(
                        _VisitNode(
                            restaurant,
                            FIRST_VISIT_NODE + len(attractions) + idx,
                            earliest,
                            latest,
                            meal_index,
                            widen,
                        )
                    )
        meal_groups.append(group)

    return _Plan(nodes=nodes, meal_groups=meal_groups, infeasible=infeasible)


def _meal_break(meal_index: int, meal: MealWindow, settings: _DaySettings) -> _MealBreak | None:
    start = max(meal.start_minute, settings.start_minute)
    end = min(meal.end_minute, settings.day_end)
    if end - start < meal.duration_minutes:
        return None
    return _MealBreak(meal_index, meal.name, start, end, meal.duration_minutes)


def _solve(
    plan: _Plan,
    meal_breaks: list[_MealBreak],
    duration_matrix: list[list[int]],
    settings: _DaySettings,
    optional_places: bool,
    optional_meals: bool,
) -> _Solved | None:
    nodes = plan.nodes
    matrix_of = [START_NODE, END_NODE] + [n.matrix_index for n in nodes]
    service = [0, 0] + [n.place.visit_duration_minutes for n in nodes]

    manager = pywrapcp.RoutingIndexManager(len(matrix_of), 1, [START_NODE], [END_NODE])
    routing = pywrapcp.RoutingModel(manager)

    def travel_cost_callback(from_index: int, to_index: int) -> int:
        return duration_matrix[matrix_of[manager.IndexToNode(from_index)]][
            matrix_of[manager.IndexToNode(to_index)]
        ]

    cost_callback_index = routing.RegisterTransitCallback(travel_cost_callback)
    routing.SetArcCostEvaluatorOfAllVehicles(cost_callback_index)

    def time_callback(from_index: int, to_index: int) -> int:
        from_node = manager.IndexToNode(from_index)
        to_node = manager.IndexToNode(to_index)
        return service[from_node] + duration_matrix[matrix_of[from_node]][matrix_of[to_node]]

    time_callback_index = routing.RegisterTransitCallback(time_callback)
    horizon = max(1440, settings.day_end + 60)
    routing.AddDimension(time_callback_index, horizon, horizon, False, "Time")
    time_dimension = routing.GetDimensionOrDie("Time")

    time_dimension.CumulVar(routing.Start(0)).SetRange(settings.start_minute, settings.start_minute)
    time_dimension.CumulVar(routing.End(0)).SetRange(settings.start_minute, settings.day_end)

    for node_idx, node in enumerate(nodes, start=FIRST_VISIT_NODE):
        index = manager.NodeToIndex(node_idx)
        time_dimension.CumulVar(index).SetRange(node.earliest, node.latest)
        if node.meal_index is None and optional_places:
            routing.AddDisjunction([index], ATTRACTION_PENALTY_UNIT * node.place.priority)

    for group in plan.meal_groups:
        if not group:
            continue
        indices = [manager.NodeToIndex(node_idx) for node_idx in group]
        if optional_meals:
            routing.AddDisjunction(indices, MEAL_PENALTY, 1)
        else:
            routing.AddDisjunction(indices)

    if settings.budget_cents is not None:
        cost_of = [0, 0] + [cost_in_cents(n.place.estimated_cost) for n in nodes]

        def cost_callback(from_index: int) -> int:
            return cost_of[manager.IndexToNode(from_index)]

        cost_index = routing.RegisterUnaryTransitCallback(cost_callback)
        routing.AddDimension(cost_index, 0, settings.budget_cents, True, "Budget")

    solver = routing.solver()
    copies_by_place: dict[str, list[int]] = defaultdict(list)
    for node_idx, node in enumerate(nodes, start=FIRST_VISIT_NODE):
        if node.meal_index is not None:
            copies_by_place[str(node.place.place_id)].append(node_idx)
    for copies in copies_by_place.values():
        if len(copies) > 1:
            solver.Add(
                solver.Sum([routing.ActiveVar(manager.NodeToIndex(i)) for i in copies]) <= 1
            )

    if meal_breaks:
        intervals = [
            solver.FixedDurationIntervalVar(
                b.window_start,
                b.window_end - b.duration,
                b.duration,
                False,
                b.interval_name,
            )
            for b in meal_breaks
        ]
        node_visit_transit = [
            service[manager.IndexToNode(index)] for index in range(routing.Size())
        ]
        time_dimension.SetBreakIntervalsOfVehicle(intervals, 0, node_visit_transit)
        for interval in intervals:
            solver.Add(time_dimension.CumulVar(routing.End(0)) >= interval.EndExpr())

    search_parameters = pywrapcp.DefaultRoutingSearchParameters()
    search_parameters.first_solution_strategy = (
        routing_enums_pb2.FirstSolutionStrategy.PATH_CHEAPEST_ARC
    )
    search_parameters.local_search_metaheuristic = (
        routing_enums_pb2.LocalSearchMetaheuristic.GUIDED_LOCAL_SEARCH
    )
    search_parameters.time_limit.seconds = SOLVER_TIME_LIMIT_SECONDS

    solution = routing.SolveWithParameters(search_parameters)
    if solution is None:
        return None
    return _Solved(plan, meal_breaks, manager, routing, time_dimension, solution)


def _visited_nodes(solved: _Solved) -> set[int]:
    visited: set[int] = set()
    index = solved.routing.Start(0)
    while not solved.routing.IsEnd(index):
        node = solved.manager.IndexToNode(index)
        if node >= FIRST_VISIT_NODE:
            visited.add(node)
        index = solved.solution.Value(solved.routing.NextVar(index))
    return visited


def _unserved_meals(solved: _Solved) -> set[int]:
    visited = _visited_nodes(solved)
    return {
        meal_index
        for meal_index, group in enumerate(solved.plan.meal_groups)
        if group and not any(node_idx in visited for node_idx in group)
    }


def _minimum_mandatory_cost(plan: _Plan, optional_places: bool) -> int:
    total = 0
    if not optional_places:
        total += sum(
            cost_in_cents(n.place.estimated_cost) for n in plan.nodes if n.meal_index is None
        )
    used: set[str] = set()
    for group in plan.meal_groups:
        options = sorted(
            (cost_in_cents(plan.nodes[i - FIRST_VISIT_NODE].place.estimated_cost),
             str(plan.nodes[i - FIRST_VISIT_NODE].place.place_id))
            for i in group
        )
        for cost, place_id in options:
            if place_id not in used:
                used.add(place_id)
                total += cost
                break
    return total


def _search_stages(
    attractions: list[PlaceNode],
    restaurants: list[PlaceNode],
    settings: _DaySettings,
    duration_matrix: list[list[int]],
) -> tuple[int, _Solved | None, _Plan, set[int]]:
    for stage in (STAGE_STRICT, STAGE_SOFT_WINDOWS, STAGE_PRIZE_COLLECTING):
        soft = stage >= STAGE_SOFT_WINDOWS
        optional_places = stage >= STAGE_PRIZE_COLLECTING
        plan = _build_plan(attractions, restaurants, settings, soft, set())
        if plan.infeasible and not optional_places:
            continue
        if any(not group for group in plan.meal_groups) or not plan.nodes:
            continue
        if (
            settings.budget_cents is not None
            and _minimum_mandatory_cost(plan, optional_places) > settings.budget_cents
        ):
            continue
        solved = _solve(plan, [], duration_matrix, settings, optional_places, False)
        if solved is not None:
            return stage, solved, plan, set()

    plan = _build_plan(attractions, restaurants, settings, True, set())
    break_meals = {i for i, group in enumerate(plan.meal_groups) if not group}
    solved = None

    for _ in range(2):
        plan = _build_plan(attractions, restaurants, settings, True, break_meals)
        meal_breaks = [
            b
            for i in sorted(break_meals)
            if (b := _meal_break(i, settings.meal_windows[i], settings)) is not None
        ]
        if not plan.nodes:
            return STAGE_MEAL_BREAKS, None, plan, break_meals
        solved = _solve(plan, meal_breaks, duration_matrix, settings, True, True)
        if solved is None and meal_breaks:
            solved = _solve(plan, [], duration_matrix, settings, True, True)
        if solved is None:
            return STAGE_MEAL_BREAKS, None, plan, break_meals
        unserved = _unserved_meals(solved)
        if not unserved:
            return STAGE_MEAL_BREAKS, solved, plan, break_meals
        break_meals |= unserved

    return STAGE_MEAL_BREAKS, solved, plan, break_meals


def _accommodation_stop(
    accommodation: AccommodationNode,
    node_type: str,
    minute: int,
    travel_minutes: int = 0,
    distance_km: float = 0.0,
) -> ScheduledStop:
    return ScheduledStop(
        order=0,
        place_id=None,
        name=accommodation.name,
        node_type=node_type,
        lat=accommodation.lat,
        lng=accommodation.lng,
        arrival_minute=minute,
        departure_minute=minute,
        travel_minutes_from_prev=travel_minutes,
        distance_km_from_prev=distance_km,
    )


def _break_stop(meal_break: _MealBreak, start_minute: int) -> ScheduledStop:
    return ScheduledStop(
        order=0,
        place_id=None,
        name=meal_break.name,
        node_type="TIME_WINDOW_BREAK",
        lat=None,
        lng=None,
        arrival_minute=start_minute,
        departure_minute=start_minute + meal_break.duration,
        travel_minutes_from_prev=0,
        distance_km_from_prev=0.0,
        time_window_start_minute=meal_break.window_start,
        time_window_end_minute=meal_break.window_end,
    )


def _insert_break_stops(stops: list[ScheduledStop], breaks: list[ScheduledStop]) -> None:
    for break_stop in sorted(breaks, key=lambda s: s.arrival_minute):
        position = len(stops) - 1
        for idx in range(1, len(stops)):
            if stops[idx].arrival_minute >= break_stop.departure_minute and not stops[idx].is_visited:
                position = idx
                break
        stops.insert(position, break_stop)


def _renumber(stops: list[ScheduledStop]) -> list[ScheduledStop]:
    return [stop.model_copy(update={"order": idx}) for idx, stop in enumerate(stops, start=1)]


def _place_stop(
    visit: _VisitNode,
    arrival: int,
    leg_minutes: int,
    leg_km: float,
    settings: _DaySettings,
) -> ScheduledStop:
    place = visit.place
    original_earliest = max(settings.start_minute, place.open_minute)
    original_latest = min(settings.day_end, place.close_minute) - place.visit_duration_minutes
    relaxed = visit.soft and not (original_earliest <= arrival <= original_latest)
    return ScheduledStop(
        order=0,
        place_id=place.place_id,
        name=place.name,
        node_type=place.node_type,
        lat=place.lat,
        lng=place.lng,
        arrival_minute=arrival,
        departure_minute=arrival + place.visit_duration_minutes,
        travel_minutes_from_prev=leg_minutes,
        distance_km_from_prev=leg_km,
        time_window_start_minute=place.open_minute,
        time_window_end_minute=place.close_minute,
        is_soft_window_relaxed=relaxed,
        hours_confidence=place.hours_confidence,
        estimated_cost=place.estimated_cost,
    )


def _excluded(place: PlaceNode, day: int, code: str) -> ExcludedPlace:
    reasons = {
        "OUTSIDE_OPENING_HOURS": "Calisma saatleri gunun plan saatleriyle ortusmuyor.",
        "INSUFFICIENT_TIME": "Gunun suresi bu mekani rotaya eklemeye yetmedi.",
        "NO_FEASIBLE_ROUTE": "Bu gun icin uygun bir rota bulunamadi.",
        "BUDGET_LIMIT": "Kisi basi butce bu mekani eklemeye yetmedi.",
    }
    return ExcludedPlace(place_id=place.place_id, day=day, reason_code=code, reason=reasons[code])


def _solve_single_day(
    settings: _DaySettings,
    attractions: list[PlaceNode],
    restaurants: list[PlaceNode],
    centroid: tuple[float, float] | None,
) -> tuple[DayItinerary, list[ExcludedPlace], list[RouteWarning]]:
    accommodation = settings.accommodation
    day_number = settings.day_number
    warnings: list[RouteWarning] = []
    excluded: list[ExcludedPlace] = []
    places = attractions + restaurants

    coords = [
        (settings.start_lat, settings.start_lng),
        (accommodation.lat, accommodation.lng),
    ] + [(p.lat, p.lng) for p in places]
    starts_at_hotel = coords[0] == coords[1]
    distance_matrix: list[list[float]] = [[0.0, 0.0], [0.0, 0.0]]
    duration_matrix: list[list[int]] = [[0, 0], [0, 0]]
    distance_source = None
    if places or not starts_at_hotel:
        distance_matrix, duration_matrix, distance_source = get_travel_matrices(
            coords, mode=settings.transport_mode
        )

    if places or settings.meal_windows:
        stage, solved, plan, break_meals = _search_stages(
            attractions, restaurants, settings, duration_matrix
        )
    else:
        stage, solved, plan, break_meals = STAGE_STRICT, None, _Plan([], [], []), set()

    for place in plan.infeasible:
        excluded.append(_excluded(place, day_number, "OUTSIDE_OPENING_HOURS"))

    stops: list[ScheduledStop] = [
        _accommodation_stop(accommodation, "START_ACCOMMODATION", settings.day_start)
    ] + list(settings.prefix)
    new_stops: list[ScheduledStop] = []
    break_stops: list[ScheduledStop] = []
    total_travel_minutes = sum(s.travel_minutes_from_prev for s in settings.prefix)
    total_distance_km = sum(s.distance_km_from_prev for s in settings.prefix)
    visited_nodes: set[int] = set()
    scheduled_meal_breaks: set[int] = set()

    if solved is not None:
        manager = solved.manager
        routing = solved.routing
        solution = solved.solution
        time_dimension = solved.time_dimension
        matrix_of = [START_NODE, END_NODE] + [n.matrix_index for n in plan.nodes]

        prev_node = START_NODE
        index = solution.Value(routing.NextVar(routing.Start(0)))
        while not routing.IsEnd(index):
            node = manager.IndexToNode(index)
            arrival = int(solution.Min(time_dimension.CumulVar(index)))
            visited_nodes.add(node)
            leg_min = duration_matrix[matrix_of[prev_node]][matrix_of[node]]
            leg_km = distance_matrix[matrix_of[prev_node]][matrix_of[node]]
            total_travel_minutes += leg_min
            total_distance_km += leg_km
            new_stops.append(
                _place_stop(plan.nodes[node - FIRST_VISIT_NODE], arrival, leg_min, leg_km, settings)
            )
            prev_node = node
            index = solution.Value(routing.NextVar(index))

        end_arrival = int(solution.Min(time_dimension.CumulVar(index)))
        return_min = duration_matrix[matrix_of[prev_node]][END_NODE]
        return_km = distance_matrix[matrix_of[prev_node]][END_NODE]

        if solved.meal_breaks:
            starts: dict[str, int] = {}
            container = solution.IntervalVarContainer()
            for element_idx in range(container.Size()):
                element = container.Element(element_idx)
                if element.PerformedValue():
                    starts[element.Var().Name()] = int(element.StartValue())
            for meal_break in solved.meal_breaks:
                start_minute = starts.get(meal_break.interval_name)
                if start_minute is not None:
                    break_stops.append(_break_stop(meal_break, start_minute))
                    scheduled_meal_breaks.add(meal_break.meal_index)

        spent = sum(cost_in_cents(s.estimated_cost) for s in new_stops)
        for node_idx, visit in enumerate(plan.nodes, start=FIRST_VISIT_NODE):
            if visit.meal_index is None and node_idx not in visited_nodes:
                over_budget = (
                    settings.budget_cents is not None
                    and spent + cost_in_cents(visit.place.estimated_cost) > settings.budget_cents
                )
                code = "BUDGET_LIMIT" if over_budget else "INSUFFICIENT_TIME"
                excluded.append(_excluded(visit.place, day_number, code))
    else:
        for visit in plan.nodes:
            if visit.meal_index is None:
                over_budget = (
                    settings.budget_cents is not None
                    and cost_in_cents(visit.place.estimated_cost) > settings.budget_cents
                )
                code = "BUDGET_LIMIT" if over_budget else "NO_FEASIBLE_ROUTE"
                excluded.append(_excluded(visit.place, day_number, code))
        cursor = settings.start_minute
        for meal_index in sorted(break_meals):
            meal_break = _meal_break(meal_index, settings.meal_windows[meal_index], settings)
            if meal_break is None:
                continue
            start_minute = max(cursor, meal_break.window_start)
            if start_minute + meal_break.duration > meal_break.window_end:
                continue
            break_stops.append(_break_stop(meal_break, start_minute))
            scheduled_meal_breaks.add(meal_index)
            cursor = start_minute + meal_break.duration
        return_min = duration_matrix[START_NODE][END_NODE]
        return_km = distance_matrix[START_NODE][END_NODE]
        end_arrival = cursor + return_min
        if end_arrival > settings.day_end:
            raise DayEndExceededError(
                f"{day_number}. gun icin kalan sure konaklamaya donmeye yetmiyor; "
                "gunluk bitis saati asilir."
            )

    total_travel_minutes += return_min
    total_distance_km += return_km
    stops.extend(new_stops)
    stops.append(
        _accommodation_stop(accommodation, "END_ACCOMMODATION", end_arrival, return_min, return_km)
    )
    _insert_break_stops(stops, break_stops)

    served_meals = {
        plan.nodes[node - FIRST_VISIT_NODE].meal_index
        for node in visited_nodes
        if plan.nodes[node - FIRST_VISIT_NODE].meal_index is not None
    }
    for meal_index, meal in enumerate(settings.meal_windows):
        if meal_index in served_meals:
            continue
        if meal_index in scheduled_meal_breaks:
            warnings.append(
                RouteWarning(
                    code="MEAL_REPLACED_BY_BREAK",
                    day=day_number,
                    message=(
                        f"{meal.name} icin uygun restoran bulunamadi; "
                        "koordinatsiz yemek molasi eklendi."
                    ),
                )
            )
        else:
            warnings.append(
                RouteWarning(
                    code="MEAL_NOT_SCHEDULED",
                    day=day_number,
                    message=f"{meal.name} gunun planina yerlestirilemedi.",
                )
            )

    for stop in new_stops:
        if stop.is_soft_window_relaxed:
            warnings.append(
                RouteWarning(
                    code="SOFT_WINDOW_RELAXED",
                    day=day_number,
                    place_id=stop.place_id,
                    message=(
                        f"{stop.name} icin tahmini calisma saatleri "
                        f"{SOFT_WINDOW_MINUTES} dakika esnetildi."
                    ),
                )
            )

    encoded_polyline = None
    polyline_source = None
    if any(s.place_id is not None for s in stops):
        route_points = [(s.lat, s.lng) for s in stops if s.lat is not None and s.lng is not None]
        encoded_polyline, polyline_source = get_route_polyline(
            route_points, mode=settings.transport_mode
        )

    itinerary = DayItinerary(
        day=day_number,
        relaxation_stage=stage,
        total_travel_minutes=total_travel_minutes,
        total_distance_km=round(total_distance_km, 2),
        distance_source=distance_source,
        cluster_centroid=Coordinate(lat=centroid[0], lng=centroid[1]) if centroid else None,
        encoded_polyline=encoded_polyline,
        polyline_source=polyline_source,
        stops=_renumber(stops),
    )
    return itinerary, excluded, warnings


def _split_places(
    places: list[PlaceNode],
    meal_windows: list[MealWindow],
) -> tuple[list[PlaceNode], list[PlaceNode]]:
    if not meal_windows:
        return list(places), []
    attractions = [p for p in places if p.node_type == "ATTRACTION"]
    restaurants = [p for p in places if p.node_type == "MANDATORY_RESTAURANT"]
    return attractions, restaurants


def _build_response(
    days: list[tuple[DayItinerary, list[ExcludedPlace], list[RouteWarning]]],
) -> RouteOptimizationResponse:
    all_excluded = [e for _, excluded, _ in days for e in excluded]
    return RouteOptimizationResponse(
        days=[itinerary for itinerary, _, _ in days],
        relaxation_level_reached=max((d.relaxation_stage for d, _, _ in days), default=0),
        unassigned_place_ids=[e.place_id for e in all_excluded],
        excluded_places=all_excluded,
        warnings=[w for _, _, warnings in days for w in warnings],
    )


def optimize_itinerary(request: RouteOptimizationRequest) -> RouteOptimizationResponse:
    attractions, restaurants = _split_places(request.places, request.meal_windows)

    day_clusters = cluster_places_by_day(
        places=attractions,
        days=request.days,
        accommodation=request.accommodation,
    )
    centers = day_centers(day_clusters, request.accommodation)
    restaurant_groups = assign_restaurants_to_days(
        restaurants,
        centers,
        len(request.meal_windows),
    )

    remaining_budget = (
        cost_in_cents(request.max_budget_per_person)
        if request.max_budget_per_person is not None
        else None
    )
    demands = [
        _day_demand(day_places, day_restaurants, len(request.meal_windows))
        for day_places, day_restaurants in zip(day_clusters, restaurant_groups)
    ]

    results = []
    for day_idx, (day_places, day_restaurants) in enumerate(
        zip(day_clusters, restaurant_groups), start=1
    ):
        day_budget = None
        if remaining_budget is not None:
            day_budget = _day_budget(remaining_budget, demands[day_idx - 1:])
        settings = _DaySettings(
            day_number=day_idx,
            day_start=request.day_start_minute,
            start_minute=request.day_start_minute,
            day_end=request.day_end_minute,
            transport_mode=request.transport_mode,
            accommodation=request.accommodation,
            meal_windows=list(request.meal_windows),
            start_lat=request.accommodation.lat,
            start_lng=request.accommodation.lng,
            budget_cents=day_budget,
        )
        centroid = centers[day_idx - 1] if day_places else None
        result = _solve_single_day(settings, day_places, day_restaurants, centroid)
        results.append(result)
        if remaining_budget is not None:
            remaining_budget -= _planned_cost(result[0])

    return _build_response(results)


def _day_demand(
    attractions: list[PlaceNode],
    restaurants: list[PlaceNode],
    meal_count: int,
) -> int:
    attraction_cost = sum(cost_in_cents(p.estimated_cost) for p in attractions)
    cheapest_meals = sorted(cost_in_cents(r.estimated_cost) for r in restaurants)[:meal_count]
    return attraction_cost + sum(cheapest_meals)


def _day_budget(remaining: int, demands: list[int]) -> int:
    if len(demands) == 1:
        return remaining
    total_demand = sum(demands)
    if total_demand == 0:
        return remaining // len(demands)
    return remaining * demands[0] // total_demand


def _planned_cost(itinerary: DayItinerary) -> int:
    return sum(
        cost_in_cents(s.estimated_cost)
        for s in itinerary.stops
        if s.place_id is not None and not s.is_visited
    )


def _visited_to_stop(stop: VisitedStop) -> ScheduledStop:
    return ScheduledStop(
        order=0,
        place_id=stop.place_id,
        name=stop.name,
        node_type=stop.node_type,
        lat=stop.lat,
        lng=stop.lng,
        arrival_minute=stop.arrival_minute,
        departure_minute=stop.departure_minute,
        travel_minutes_from_prev=stop.travel_minutes_from_prev,
        distance_km_from_prev=stop.distance_km_from_prev,
        is_visited=True,
        hours_confidence=stop.hours_confidence,
        estimated_cost=stop.estimated_cost,
    )


def _meal_covered(meal: MealWindow, visited: list[VisitedStop]) -> bool:
    return any(
        stop.node_type in ("MANDATORY_RESTAURANT", "TIME_WINDOW_BREAK")
        and meal.start_minute <= stop.arrival_minute <= meal.end_minute
        for stop in visited
    )


def recalculate_day(request: DayRecalculationRequest) -> RouteOptimizationResponse:
    visited = sorted(request.visited_stops, key=lambda s: s.arrival_minute)
    remaining_meals = [m for m in request.meal_windows if not _meal_covered(m, visited)]

    start_minute = request.day_start_minute
    if visited:
        start_minute = max(start_minute, visited[-1].departure_minute)
    if request.current_minute is not None:
        start_minute = max(start_minute, request.current_minute)
    start_minute = min(start_minute, request.day_end_minute)

    located = [s for s in visited if s.lat is not None and s.lng is not None]
    start_lat, start_lng = (
        (located[-1].lat, located[-1].lng)
        if located
        else (request.accommodation.lat, request.accommodation.lng)
    )

    attractions, restaurants = _split_places(request.places, request.meal_windows)
    if not remaining_meals:
        restaurants = []

    settings = _DaySettings(
        day_number=request.day_number,
        day_start=request.day_start_minute,
        start_minute=start_minute,
        day_end=request.day_end_minute,
        transport_mode=request.transport_mode,
        accommodation=request.accommodation,
        meal_windows=remaining_meals,
        start_lat=start_lat,
        start_lng=start_lng,
        prefix=[_visited_to_stop(s) for s in visited],
        budget_cents=(
            cost_in_cents(request.max_budget_per_person)
            - sum(cost_in_cents(s.estimated_cost) for s in visited)
            if request.max_budget_per_person is not None
            else None
        ),
    )

    place_coords = [(p.lat, p.lng) for p in attractions] + [
        (s.lat, s.lng) for s in located if s.node_type == "ATTRACTION"
    ]
    centroid = (
        (
            sum(lat for lat, _ in place_coords) / len(place_coords),
            sum(lng for _, lng in place_coords) / len(place_coords),
        )
        if place_coords
        else None
    )

    return _build_response([_solve_single_day(settings, attractions, restaurants, centroid)])
