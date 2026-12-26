package com.tripoqus.service.impl;

import com.tripoqus.cache.RouteReadCache;
import com.tripoqus.dto.response.ItineraryResponse;
import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.ItineraryStopResponse;
import com.tripoqus.dto.response.RouteCandidateResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.ActiveVoteQuery;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.RouteReadService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RouteReadServiceImpl implements RouteReadService {

    private final GroupRepository groups;
    private final GroupAccessService access;
    private final ItineraryRepository itineraries;
    private final ItineraryDayRepository days;
    private final ItineraryStopRepository stops;
    private final TempRouteCandidateRepository candidates;
    private final RouteGenerationJobRepository jobs;
    private final ActiveVoteQuery activeVotes;
    private final RouteReadCache routeCache;

    public RouteReadServiceImpl(GroupRepository groups,
                                GroupAccessService access,
                                ItineraryRepository itineraries,
                                ItineraryDayRepository days,
                                ItineraryStopRepository stops,
                                TempRouteCandidateRepository candidates,
                                RouteGenerationJobRepository jobs,
                                ActiveVoteQuery activeVotes,
                                RouteReadCache routeCache) {
        this.groups = groups;
        this.access = access;
        this.itineraries = itineraries;
        this.days = days;
        this.stops = stops;
        this.candidates = candidates;
        this.jobs = jobs;
        this.activeVotes = activeVotes;
        this.routeCache = routeCache;
    }

    @Override
    public ItineraryResponse getCurrentRoute(UUID actorUserId, UUID groupId) {
        Group group = requireGroup(actorUserId, groupId);
        Itinerary itinerary = currentItinerary(group);
        var metadata = itinerary.getSolverMetadata();

        List<ItineraryDayResponse> routeDays = routeCache.getDays(
                groupId, itinerary.getId(), visitedStops(group),
                () -> days.findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId())
                        .stream().map(day -> toDay(day, metadata)).toList());

        BigDecimal cost = routeDays.stream()
                .map(ItineraryDayResponse::estimatedCostPerPerson)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        boolean stale = jobs.findFirstByGroup_IdAndStatusInOrderByCreatedAtDescIdDesc(
                        groupId, List.of(RouteGenerationJobStatus.COMPLETED, RouteGenerationJobStatus.FAILED))
                .map(job -> job.getStatus() == RouteGenerationJobStatus.FAILED)
                .orElse(false);

        return new ItineraryResponse(groupId, itinerary.getId(),
                itinerary.getRouteVersion(), itinerary.getGeneratedAt(), stale,
                text(metadata.get("timezone"), group.getTimezone()),
                currency(group, metadata), itinerary.getTransportMode(),
                decimal(metadata.get("max_budget_per_person")), cost,
                itinerary.getRelaxationStageApplied(),
                List.copyOf(Arrays.asList(itinerary.getChangedDays())), routeDays);
    }

    @Override
    public ItineraryDayResponse getDay(UUID actorUserId, UUID groupId, int dayNumber) {
        Group group = requireGroup(actorUserId, groupId);
        long tripDays = ChronoUnit.DAYS.between(group.getStartDate(), group.getEndDate()) + 1;
        if (dayNumber < 1 || dayNumber > tripDays) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid route day number");
        }
        Itinerary itinerary = currentItinerary(group);
        return routeCache.getDay(groupId, itinerary.getId(), dayNumber, visitedStops(group), () -> {
            ItineraryDay day = days.findByItinerary_IdAndDayNumber(itinerary.getId(), dayNumber)
                    .orElseThrow(() -> notFound("Route day not found"));
            return toDay(day, itinerary.getSolverMetadata());
        });
    }

    @Override
    public List<RouteCandidateResponse> getCandidates(UUID actorUserId, UUID groupId) {
        Group group = requireGroup(actorUserId, groupId);
        if (group.getCurrentRouteVersion() == 0) {
            return List.of();
        }
        Itinerary itinerary = currentItinerary(group);
        Currency currency = currency(group, itinerary.getSolverMetadata());
        return candidates.findAllByGroup_Id(groupId).stream()
                .sorted(Comparator.comparing(TempRouteCandidate::getAiPriorityScore)
                        .reversed().thenComparing(TempRouteCandidate::getId))
                .map(candidate -> toCandidate(candidate, currency))
                .toList();
    }

    @Override
    public RouteSyncResponse sync(UUID actorUserId, UUID groupId, int sinceVersion) {
        Group group = requireGroup(actorUserId, groupId);
        int currentVersion = group.getCurrentRouteVersion();
        if (sinceVersion < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid route version");
        }
        if (sinceVersion > currentVersion) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Client route version is ahead");
        }
        var vote = activeVotes.findActive(groupId)
                .map(v -> new RouteSyncResponse.ActiveVote(v.voteId(), v.baseRouteVersion(),
                        v.dayNumber(), v.totalEligibleVoters(), v.approveCount(),
                        v.rejectCount(), v.expiresAt()))
                .orElse(null);
        List<RouteSyncResponse.VisitedStop> visitedStops = visitedStops(group);
        if (sinceVersion == currentVersion) {
            return new RouteSyncResponse(false, currentVersion, List.of(), vote, visitedStops);
        }

        var history = itineraries
                .findAllByGroup_IdAndRouteVersionGreaterThanAndRouteVersionLessThanEqualAndIsDeletedFalseOrderByRouteVersionAsc(
                        groupId, sinceVersion, currentVersion);
        var changedDays = new TreeSet<Integer>();
        int expected = sinceVersion;
        for (Itinerary version : history) {
            if (version.getRouteVersion() != ++expected) {
                throw incompleteHistory();
            }
            changedDays.addAll(Arrays.asList(version.getChangedDays()));
        }
        if (expected != currentVersion) {
            throw incompleteHistory();
        }
        return new RouteSyncResponse(true, currentVersion, List.copyOf(changedDays), vote, visitedStops);
    }

    private List<RouteSyncResponse.VisitedStop> visitedStops(Group group) {
        if (group.getCurrentRouteVersion() == 0) return List.of();
        return stops.findVisitedStops(group.getId(), group.getCurrentRouteVersion(), ItineraryStatus.ACTIVE)
                .stream()
                .map(stop -> new RouteSyncResponse.VisitedStop(
                        stop.getId(),
                        stop.getPlace() == null ? null : stop.getPlace().getId(),
                        stop.getItineraryDay().getDayNumber(),
                        stop.getVisitedAt()))
                .toList();
    }

    private Group requireGroup(UUID actorUserId, UUID groupId) {
        access.requireActiveMember(groupId, actorUserId);
        return groups.findActiveById(groupId)
                .orElseThrow(() -> notFound("Group not found"));
    }

    private Itinerary currentItinerary(Group group) {
        if (group.getCurrentRouteVersion() == 0) {
            throw notFound("No route has been generated");
        }
        return itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(
                        group.getId(), group.getCurrentRouteVersion())
                .filter(itinerary -> itinerary.getStatus() == ItineraryStatus.ACTIVE)
                .orElseThrow(() -> notFound("Current itinerary not found"));
    }

    private ItineraryDayResponse toDay(ItineraryDay day, Map<String, Object> metadata) {
        var details = object(object(metadata.get("day_details"))
                .get(String.valueOf(day.getDayNumber())));
        var snapshots = object(details.get("stop_snapshots"));
        List<ItineraryStopResponse> routeStops = stops
                .findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId())
                .stream().map(stop -> toStop(stop, snapshots, metadata)).toList();
        BigDecimal cost = routeStops.stream()
                .map(ItineraryStopResponse::estimatedCostPerPerson)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ItineraryDayResponse(day.getId(), day.getDayNumber(), day.getPlanDate(),
                day.getEncodedPolyline(), text(details.get("polyline_source"), null),
                text(details.get("distance_source"), null), day.getTotalDistanceMeters(),
                day.getTotalTravelTimeSec(), cost, routeStops);
    }

    private ItineraryStopResponse toStop(ItineraryStop stop, Map<?, ?> snapshots,
                                         Map<String, Object> metadata) {
        var snapshot = object(snapshots.get(String.valueOf(stop.getStopOrder())));
        var place = stop.getPlace();
        boolean accommodation = stop.getNodeType() == ItineraryStopNodeType.START_ACCOMMODATION
                || stop.getNodeType() == ItineraryStopNodeType.END_ACCOMMODATION;
        var lodging = object(metadata.get("accommodation"));
        String fallbackName = place != null ? place.getName()
                : accommodation ? text(lodging.get("name"), "Konaklama") : "Mola";
        Double fallbackLat = null;
        Double fallbackLng = null;
        if (place != null && place.getLocation() != null) {
            fallbackLat = place.getLocation().getY();
            fallbackLng = place.getLocation().getX();
        } else if (accommodation) {
            fallbackLat = number(lodging.get("lat"), null);
            fallbackLng = number(lodging.get("lng"), null);
        }
        return new ItineraryStopResponse(stop.getId(), place == null ? null : place.getId(),
                stop.getStopOrder(), stop.getNodeType(), text(snapshot.get("name"), fallbackName),
                number(snapshot.get("lat"), snapshot.containsKey("lat") ? null : fallbackLat),
                number(snapshot.get("lng"), snapshot.containsKey("lng") ? null : fallbackLng),
                minute(stop.getPlannedArrivalTime()), minute(stop.getPlannedDepartureTime()),
                stop.getVisitDurationMin(), minute(stop.getTimeWindowStart()),
                minute(stop.getTimeWindowEnd()), stop.getHoursConfidence(),
                Boolean.TRUE.equals(stop.getIsSoftWindowRelaxed()), stop.getTravelTimeFromPrevSec(),
                stop.getDistanceFromPrevMeters(), stop.getEstimatedCost(),
                Boolean.TRUE.equals(stop.getIsVisited()), stop.getVisitedAt());
    }

    private RouteCandidateResponse toCandidate(TempRouteCandidate candidate, Currency currency) {
        var place = candidate.getPlace();
        return new RouteCandidateResponse(candidate.getId(), place.getId(), place.getName(),
                place.getCategory(), place.getLocation().getY(), place.getLocation().getX(),
                candidate.getAiPriorityScore(), candidate.getRecommendedVisitDurationMin(),
                candidate.getEstimatedCostPerPerson(), currency,
                minute(candidate.getIdealTimeWindowStart()), minute(candidate.getIdealTimeWindowEnd()),
                candidate.getHoursConfidence(), candidate.getKmeansClusterDay(),
                Boolean.TRUE.equals(candidate.getIsSelectedInRoute()), candidate.getExclusionReason());
    }

    private Currency currency(Group group, Map<String, Object> metadata) {
        return Currency.valueOf(text(metadata.get("currency"), group.getBaseCurrency().name()));
    }

    private Integer minute(LocalTime time) {
        if (time == null) return null;
        return time.equals(LocalTime.of(23, 59, 59)) ? 1440 : time.toSecondOfDay() / 60;
    }

    private Map<?, ?> object(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private String text(Object value, String fallback) {
        return value instanceof String s ? s : fallback;
    }

    private Double number(Object value, Double fallback) {
        return value instanceof Number n ? Double.valueOf(n.doubleValue()) : fallback;
    }

    private BigDecimal decimal(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private ResponseStatusException incompleteHistory() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Route history is incomplete; reload current route");
    }
}
