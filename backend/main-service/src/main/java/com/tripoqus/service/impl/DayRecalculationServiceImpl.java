package com.tripoqus.service.impl;

import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DayRecalculationRequest;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.DayRecalculationService;
import com.tripoqus.service.OptimizationEngineClient;
import org.locationtech.jts.geom.Point;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DayRecalculationServiceImpl implements DayRecalculationService {

    private static final String DEFAULT_ACCOMMODATION_NAME = "Konaklama";
    private static final String DEFAULT_BREAK_NAME = "Meal break";
    private static final int MIN_PRIORITY = 1;
    private static final int MAX_PRIORITY = 5;
    private static final int DEFAULT_PRIORITY = 3;
    private static final BigDecimal PRIORITY_DIVISOR = new BigDecimal("20");

    private final GroupRepository groupRepository;
    private final VoteRepository voteRepository;
    private final ItineraryRepository itineraryRepository;
    private final ItineraryDayRepository itineraryDayRepository;
    private final ItineraryStopRepository itineraryStopRepository;
    private final TempRouteCandidateRepository tempRouteCandidateRepository;
    private final OptimizationEngineClient optimizationEngineClient;
    private final TransactionTemplate snapshotTransaction;
    private final Clock clock;

    @Autowired
    public DayRecalculationServiceImpl(
        GroupRepository groupRepository,
        VoteRepository voteRepository,
        ItineraryRepository itineraryRepository,
        ItineraryDayRepository itineraryDayRepository,
        ItineraryStopRepository itineraryStopRepository,
        TempRouteCandidateRepository tempRouteCandidateRepository,
        OptimizationEngineClient optimizationEngineClient,
        PlatformTransactionManager transactionManager
    ) {
        this(
            groupRepository,
            voteRepository,
            itineraryRepository,
            itineraryDayRepository,
            itineraryStopRepository,
            tempRouteCandidateRepository,
            optimizationEngineClient,
            transactionManager,
            Clock.systemUTC()
        );
    }

    public DayRecalculationServiceImpl(
        GroupRepository groupRepository,
        VoteRepository voteRepository,
        ItineraryRepository itineraryRepository,
        ItineraryDayRepository itineraryDayRepository,
        ItineraryStopRepository itineraryStopRepository,
        TempRouteCandidateRepository tempRouteCandidateRepository,
        OptimizationEngineClient optimizationEngineClient,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.groupRepository = groupRepository;
        this.voteRepository = voteRepository;
        this.itineraryRepository = itineraryRepository;
        this.itineraryDayRepository = itineraryDayRepository;
        this.itineraryStopRepository = itineraryStopRepository;
        this.tempRouteCandidateRepository = tempRouteCandidateRepository;
        this.optimizationEngineClient = optimizationEngineClient;
        this.snapshotTransaction = new TransactionTemplate(transactionManager);
        this.snapshotTransaction.setReadOnly(true);
        this.snapshotTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.clock = clock;
    }

    @Override
    public DayRecalculationOutcome recalculate(UUID groupId, UUID voteId, int expectedRouteVersion) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Day recalculation must run outside a transaction");
        }
        if (groupId == null || voteId == null || expectedRouteVersion < 1) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Group ID, vote ID and positive expected route version are required"
            );
        }

        RecalculationSnapshot snapshot = Objects.requireNonNull(
            snapshotTransaction.execute(status -> loadSnapshot(groupId, voteId, expectedRouteVersion))
        );

        RoutePlanningResult result = optimizationEngineClient.recalculateDay(snapshot.request());
        validateRecalculationResult(snapshot, result);

        return new DayRecalculationOutcome(snapshot.request(), result);
    }

    private RecalculationSnapshot loadSnapshot(UUID groupId, UUID voteId, int expectedRouteVersion) {
        Group group = groupRepository.findActiveById(groupId)
            .orElseThrow(() -> conflict("Group not found"));

        if (group.getStatus() != GroupStatus.PLANNING && group.getStatus() != GroupStatus.ACTIVE) {
            throw conflict("Group is not open for route recalculation");
        }

        if (!Objects.equals(group.getCurrentRouteVersion(), expectedRouteVersion)) {
            throw conflict("Route version has changed");
        }

        Vote vote = voteRepository.findById(voteId)
            .orElseThrow(() -> conflict("Vote not found"));

        if (!groupId.equals(vote.getGroup().getId())
            || vote.getStatus() != VoteStatus.APPROVED
            || !Objects.equals(vote.getBaseRouteVersion(), expectedRouteVersion)
            || vote.getVoteType() == null
            || vote.getDayNumber() == null
            || vote.getTargetPlace() == null) {
            throw conflict("Invalid approved vote for day recalculation");
        }

        Itinerary itinerary = itineraryRepository
            .findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, expectedRouteVersion)
            .filter(it -> it.getStatus() == ItineraryStatus.ACTIVE)
            .orElseThrow(() -> conflict("Active itinerary not found for expected route version"));

        if (vote.getItinerary() == null || !itinerary.getId().equals(vote.getItinerary().getId())) {
            throw conflict("Vote does not match active itinerary");
        }

        List<ItineraryDay> allDays = itineraryDayRepository
            .findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId());
        if (allDays.isEmpty()) {
            throw conflict("Itinerary has no days");
        }

        ItineraryDay targetDay = allDays.stream()
            .filter(day -> Objects.equals(day.getDayNumber(), vote.getDayNumber()))
            .findFirst()
            .orElseThrow(() -> conflict("Target itinerary day not found"));

        Map<Integer, List<ItineraryStop>> stopsByDayNumber = new HashMap<>();
        for (ItineraryDay day : allDays) {
            stopsByDayNumber.put(
                day.getDayNumber(),
                itineraryStopRepository.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId())
            );
        }

        Map<UUID, TempRouteCandidate> candidatesByPlaceId = tempRouteCandidateRepository
            .findAllByGroup_Id(groupId)
            .stream()
            .collect(Collectors.toMap(
                candidate -> candidate.getPlace().getId(),
                Function.identity(),
                (first, second) -> first
            ));

        Map<String, Object> metadata = itinerary.getSolverMetadata() != null
            ? itinerary.getSolverMetadata()
            : Map.of();

        int dayStartMinute = extractInt(metadata, "day_start_minute", toMinute(group.getDailyStartTime()));
        int dayEndMinute = extractInt(metadata, "day_end_minute", toMinute(group.getDailyEndTime()));
        if (dayStartMinute >= dayEndMinute) {
            throw conflict("Invalid daily time window");
        }

        String timezone = extractString(metadata, "timezone", group.getTimezone());
        ZoneId zoneId = resolveZoneId(timezone);
        ZonedDateTime nowZoned = ZonedDateTime.now(clock).withZoneSameInstant(zoneId);
        LocalDate today = nowZoned.toLocalDate();

        if (targetDay.getPlanDate().isBefore(today)) {
            throw conflict("Cannot recalculate a past itinerary day");
        }

        Integer currentMinute = null;
        boolean dayEnded = false;
        if (targetDay.getPlanDate().isEqual(today)) {
            int nowMinute = nowZoned.getHour() * 60 + nowZoned.getMinute();
            if (nowMinute >= dayEndMinute) {
                dayEnded = true;
                currentMinute = dayEndMinute;
            } else {
                currentMinute = nowMinute;
            }
        }

        if (dayEnded && vote.getVoteType() == VoteType.ADD_PLACE) {
            throw conflict("Day has already ended; cannot schedule a new place");
        }

        String transportMode = extractTransportMode(metadata, itinerary.getTransportMode());
        RoutePlanningRequest.Accommodation accommodation = extractAccommodation(metadata, group);
        List<RoutePlanningRequest.MealWindow> mealWindows = extractMealWindows(metadata);
        Map<Integer, Map<String, Object>> targetStopSnapshots =
            extractStopSnapshots(metadata, targetDay.getDayNumber());

        List<ItineraryStop> targetDayStops = stopsByDayNumber.getOrDefault(targetDay.getDayNumber(), List.of());

        String targetPlaceOsmId;
        UUID removedStopId = null;
        TempRouteCandidate addedCandidate = null;

        if (vote.getVoteType() == VoteType.ADD_PLACE) {
            if (vote.getTargetStop() != null) {
                throw conflict("ADD_PLACE vote cannot reference a target stop");
            }
            UUID targetPlaceId = vote.getTargetPlace().getId();
            addedCandidate = candidatesByPlaceId.get(targetPlaceId);
            if (addedCandidate == null) {
                throw conflict("Target place is not in the group's candidate pool");
            }
            if (addedCandidate.getNodeType() != ItineraryStopNodeType.ATTRACTION
                && addedCandidate.getNodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {
                throw conflict("Invalid candidate node type for ADD_PLACE");
            }
            ensureNotScheduledInAnyDay(stopsByDayNumber, targetPlaceId);
            targetPlaceOsmId = requireOsmId(addedCandidate.getPlace());
        } else {
            if (vote.getTargetStop() == null) {
                throw conflict("REMOVE_PLACE vote requires a target stop");
            }
            UUID targetStopId = vote.getTargetStop().getId();
            ItineraryStop targetStop = targetDayStops.stream()
                .filter(stop -> targetStopId.equals(stop.getId()))
                .findFirst()
                .orElseThrow(() -> conflict("Target stop not found in the specified day"));

            if (targetStop.getNodeType() != ItineraryStopNodeType.ATTRACTION
                && targetStop.getNodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {
                throw conflict("Only ATTRACTION or MANDATORY_RESTAURANT stops can be removed");
            }
            if (Boolean.TRUE.equals(targetStop.getIsVisited())) {
                throw conflict("Visited stop cannot be removed");
            }
            if (targetStop.getPlace() == null
                || !vote.getTargetPlace().getId().equals(targetStop.getPlace().getId())) {
                throw conflict("Target stop does not match target place");
            }
            removedStopId = targetStop.getId();
            targetPlaceOsmId = requireOsmId(targetStop.getPlace());
        }

        List<DayRecalculationRequest.VisitedStop> visitedStops = new ArrayList<>();
        List<RoutePlanningRequest.PlaceNode> candidatePlaces = new ArrayList<>();
        Set<String> seenOsmIds = new HashSet<>();

        for (ItineraryStop stop : targetDayStops) {
            ItineraryStopNodeType nodeType = stop.getNodeType();
            if (Boolean.TRUE.equals(stop.getIsVisited())) {
                if (nodeType == ItineraryStopNodeType.ATTRACTION
                    || nodeType == ItineraryStopNodeType.MANDATORY_RESTAURANT
                    || nodeType == ItineraryStopNodeType.TIME_WINDOW_BREAK) {
                    DayRecalculationRequest.VisitedStop visitedStop = toVisitedStop(
                        stop,
                        targetStopSnapshots.get(stop.getStopOrder())
                    );
                    if (visitedStop.placeId() != null) {
                        seenOsmIds.add(visitedStop.placeId());
                    }
                    visitedStops.add(visitedStop);
                }
                continue;
            }

            if (dayEnded) {
                continue;
            }

            if (nodeType != ItineraryStopNodeType.ATTRACTION
                && nodeType != ItineraryStopNodeType.MANDATORY_RESTAURANT) {
                continue;
            }

            if (removedStopId != null && removedStopId.equals(stop.getId())) {
                continue;
            }

            TempRouteCandidate candidate = stop.getPlace() != null
                ? candidatesByPlaceId.get(stop.getPlace().getId())
                : null;

            RoutePlanningRequest.PlaceNode node = toPlaceNodeFromStop(
                stop,
                candidate,
                targetStopSnapshots.get(stop.getStopOrder()),
                dayStartMinute,
                dayEndMinute
            );
            if (seenOsmIds.add(node.placeId())) {
                candidatePlaces.add(node);
            }
        }

        if (addedCandidate != null) {
            RoutePlanningRequest.PlaceNode addedNode = toPlaceNodeFromCandidate(
                addedCandidate,
                dayStartMinute,
                dayEndMinute
            );
            if (!seenOsmIds.add(addedNode.placeId())) {
                throw conflict("Target place is already included in the day");
            }
            candidatePlaces.add(addedNode);
        }

        BigDecimal dayCap = computeDayBudgetCap(
            metadata,
            stopsByDayNumber,
            targetDay.getDayNumber(),
            visitedStops
        );

        DayRecalculationRequest request = new DayRecalculationRequest(
            targetDay.getDayNumber(),
            dayStartMinute,
            dayEndMinute,
            currentMinute,
            transportMode,
            accommodation,
            mealWindows,
            List.copyOf(visitedStops),
            List.copyOf(candidatePlaces),
            dayCap
        );

        return new RecalculationSnapshot(
            request,
            vote.getVoteType(),
            targetDay.getDayNumber(),
            targetPlaceOsmId
        );
    }

    private void validateRecalculationResult(RecalculationSnapshot snapshot, RoutePlanningResult result) {
        if (result == null || result.days() == null || result.days().size() != 1) {
            throw badGateway("Recalculation result must contain exactly one day");
        }

        RoutePlanningResult.DayItinerary day = result.days().get(0);
        if (day == null || !Objects.equals(day.day(), snapshot.targetDayNumber()) || day.stops() == null) {
            throw badGateway("Recalculation result day does not match target day");
        }

        Set<String> allReturnedPlaceIds = new HashSet<>();
        Set<String> scheduledNewPlaceIds = new HashSet<>();

        for (RoutePlanningResult.ScheduledStop stop : day.stops()) {
            if (stop.placeId() != null) {
                allReturnedPlaceIds.add(stop.placeId());
                if (!Boolean.TRUE.equals(stop.isVisited())) {
                    scheduledNewPlaceIds.add(stop.placeId());
                }
            }
        }

        if (snapshot.voteType() == VoteType.ADD_PLACE) {
            if (!scheduledNewPlaceIds.contains(snapshot.targetPlaceOsmId())) {
                throw conflict("Approved place could not be scheduled in the recalculated day");
            }
        } else {
            if (allReturnedPlaceIds.contains(snapshot.targetPlaceOsmId())) {
                throw badGateway("Removed place was unexpectedly returned in the recalculated day");
            }
        }
    }

    private BigDecimal computeDayBudgetCap(
        Map<String, Object> metadata,
        Map<Integer, List<ItineraryStop>> stopsByDayNumber,
        int targetDayNumber,
        List<DayRecalculationRequest.VisitedStop> visitedStops
    ) {
        BigDecimal tripCap = extractNullableBigDecimal(metadata, "max_budget_per_person");
        if (tripCap == null) {
            return null;
        }

        BigDecimal otherDaysCost = BigDecimal.ZERO;
        for (Map.Entry<Integer, List<ItineraryStop>> entry : stopsByDayNumber.entrySet()) {
            if (entry.getKey() == targetDayNumber) {
                continue;
            }
            for (ItineraryStop stop : entry.getValue()) {
                if (stop.getEstimatedCost() != null) {
                    otherDaysCost = otherDaysCost.add(stop.getEstimatedCost());
                }
            }
        }

        BigDecimal dayCap = tripCap.subtract(otherDaysCost);
        if (dayCap.signum() < 0) {
            throw conflict("Remaining day budget cap is negative");
        }

        BigDecimal visitedCost = visitedStops.stream()
            .map(DayRecalculationRequest.VisitedStop::estimatedCost)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (visitedCost.compareTo(dayCap) > 0) {
            throw conflict("Visited stops cost already exceeds remaining day budget cap");
        }

        return dayCap;
    }

    private void ensureNotScheduledInAnyDay(
        Map<Integer, List<ItineraryStop>> stopsByDayNumber,
        UUID targetPlaceId
    ) {
        for (List<ItineraryStop> stops : stopsByDayNumber.values()) {
            boolean exists = stops.stream()
                .anyMatch(stop -> stop.getPlace() != null && targetPlaceId.equals(stop.getPlace().getId()));
            if (exists) {
                throw conflict("Target place is already scheduled in the current itinerary");
            }
        }
    }

    private DayRecalculationRequest.VisitedStop toVisitedStop(
        ItineraryStop stop,
        Map<String, Object> stopSnapshot
    ) {
        int arrivalMinute = toMinute(stop.getPlannedArrivalTime());
        int departureMinute = toMinute(stop.getPlannedDepartureTime());
        BigDecimal cost = stop.getEstimatedCost() != null ? stop.getEstimatedCost() : BigDecimal.ZERO;

        if (stop.getNodeType() == ItineraryStopNodeType.TIME_WINDOW_BREAK) {
            String breakName = extractString(stopSnapshot, "name", DEFAULT_BREAK_NAME);
            return new DayRecalculationRequest.VisitedStop(
                null,
                breakName,
                ItineraryStopNodeType.TIME_WINDOW_BREAK,
                null,
                null,
                arrivalMinute,
                departureMinute,
                0,
                0.0,
                stop.getHoursConfidence(),
                cost
            );
        }

        Place place = stop.getPlace();
        if (place == null || place.getLocation() == null) {
            throw conflict("Visited place data is incomplete");
        }

        String osmId = requireOsmId(place);
        String name = extractString(stopSnapshot, "name", place.getName());
        Point location = place.getLocation();
        double lat = extractDouble(stopSnapshot, "lat", location.getY());
        double lng = extractDouble(stopSnapshot, "lng", location.getX());
        int travelMinutes = stop.getTravelTimeFromPrevSec() != null
            ? Math.toIntExact(Math.round(stop.getTravelTimeFromPrevSec() / 60.0))
            : 0;
        double distanceKm = stop.getDistanceFromPrevMeters() != null
            ? stop.getDistanceFromPrevMeters() / 1000.0
            : 0.0;

        return new DayRecalculationRequest.VisitedStop(
            osmId,
            name,
            stop.getNodeType(),
            lat,
            lng,
            arrivalMinute,
            departureMinute,
            travelMinutes,
            distanceKm,
            stop.getHoursConfidence(),
            cost
        );
    }

    private RoutePlanningRequest.PlaceNode toPlaceNodeFromStop(
        ItineraryStop stop,
        TempRouteCandidate candidate,
        Map<String, Object> stopSnapshot,
        int dayStartMinute,
        int dayEndMinute
    ) {
        Place place = stop.getPlace();
        if (place == null || place.getLocation() == null) {
            throw conflict("Scheduled stop place data is incomplete");
        }

        String osmId = requireOsmId(place);
        String name = extractString(stopSnapshot, "name", place.getName());
        Point location = place.getLocation();
        double lat = extractDouble(stopSnapshot, "lat", location.getY());
        double lng = extractDouble(stopSnapshot, "lng", location.getX());

        Integer candidateDuration = candidate != null ? candidate.getRecommendedVisitDurationMin() : null;
        int duration = stop.getVisitDurationMin() != null
            ? stop.getVisitDurationMin()
            : (candidateDuration != null
                ? candidateDuration
                : (place.getDefaultVisitDurationMin() != null ? place.getDefaultVisitDurationMin() : 60));

        int openMinute = resolveTimeWindowMinute(
            stop.getTimeWindowStart(),
            candidate != null ? candidate.getIdealTimeWindowStart() : null,
            place.getOpeningTime(),
            dayStartMinute
        );
        int closeMinute = resolveTimeWindowMinute(
            stop.getTimeWindowEnd(),
            candidate != null ? candidate.getIdealTimeWindowEnd() : null,
            place.getClosingTime(),
            dayEndMinute
        );
        if (openMinute > closeMinute) {
            openMinute = dayStartMinute;
            closeMinute = dayEndMinute;
        }

        int priority = candidate != null
            ? toPriority(candidate.getAiPriorityScore())
            : DEFAULT_PRIORITY;

        HoursConfidence confidence = stop.getHoursConfidence() != null
            ? stop.getHoursConfidence()
            : (candidate != null && candidate.getHoursConfidence() != null
                ? candidate.getHoursConfidence()
                : HoursConfidence.AI_ESTIMATED);

        BigDecimal estimatedCost = stop.getEstimatedCost() != null
            ? stop.getEstimatedCost()
            : (candidate != null && candidate.getEstimatedCostPerPerson() != null
                ? candidate.getEstimatedCostPerPerson()
                : BigDecimal.ZERO);

        return new RoutePlanningRequest.PlaceNode(
            osmId,
            name,
            lat,
            lng,
            stop.getNodeType(),
            duration,
            openMinute,
            closeMinute,
            priority,
            confidence,
            estimatedCost
        );
    }

    private RoutePlanningRequest.PlaceNode toPlaceNodeFromCandidate(
        TempRouteCandidate candidate,
        int dayStartMinute,
        int dayEndMinute
    ) {
        Place place = candidate.getPlace();
        if (place == null || place.getLocation() == null) {
            throw conflict("Candidate place data is incomplete");
        }

        String osmId = requireOsmId(place);
        Point location = place.getLocation();

        int openMinute = resolveTimeWindowMinute(
            candidate.getIdealTimeWindowStart(),
            place.getOpeningTime(),
            null,
            dayStartMinute
        );
        int closeMinute = resolveTimeWindowMinute(
            candidate.getIdealTimeWindowEnd(),
            place.getClosingTime(),
            null,
            dayEndMinute
        );
        if (openMinute > closeMinute) {
            openMinute = dayStartMinute;
            closeMinute = dayEndMinute;
        }

        HoursConfidence confidence = candidate.getHoursConfidence() != null
            ? candidate.getHoursConfidence()
            : (place.getHoursConfidence() != null ? place.getHoursConfidence() : HoursConfidence.AI_ESTIMATED);

        BigDecimal estimatedCost = candidate.getEstimatedCostPerPerson() != null
            ? candidate.getEstimatedCostPerPerson()
            : BigDecimal.ZERO;

        int duration = candidate.getRecommendedVisitDurationMin() != null
            ? candidate.getRecommendedVisitDurationMin()
            : (place.getDefaultVisitDurationMin() != null ? place.getDefaultVisitDurationMin() : 60);

        return new RoutePlanningRequest.PlaceNode(
            osmId,
            place.getName(),
            location.getY(),
            location.getX(),
            candidate.getNodeType(),
            duration,
            openMinute,
            closeMinute,
            toPriority(candidate.getAiPriorityScore()),
            confidence,
            estimatedCost
        );
    }

    private String requireOsmId(Place place) {
        if (place == null || place.getOsmId() == null || place.getOsmId().isBlank()) {
            throw conflict("Place is missing OSM identifier");
        }
        return place.getOsmId();
    }

    private int resolveTimeWindowMinute(
        LocalTime primary,
        LocalTime secondary,
        LocalTime tertiary,
        int fallback
    ) {
        if (primary != null) {
            return toMinute(primary);
        }
        if (secondary != null) {
            return toMinute(secondary);
        }
        if (tertiary != null) {
            return toMinute(tertiary);
        }
        return fallback;
    }

    private int toMinute(LocalTime time) {
        if (time == null) {
            throw conflict("Time value is missing");
        }
        if (time.equals(LocalTime.of(23, 59, 59))) {
            return 1440;
        }
        return time.getHour() * 60 + time.getMinute();
    }

    private int toPriority(BigDecimal aiPriorityScore) {
        if (aiPriorityScore == null) {
            return DEFAULT_PRIORITY;
        }
        int raw = aiPriorityScore.divide(PRIORITY_DIVISOR, 0, RoundingMode.CEILING).intValue();
        return Math.max(MIN_PRIORITY, Math.min(MAX_PRIORITY, raw));
    }

    private ZoneId resolveZoneId(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return ZoneId.of("Europe/Istanbul");
        }
        try {
            return ZoneId.of(timezone.trim());
        } catch (Exception ex) {
            throw conflict("Invalid group timezone");
        }
    }

    private String extractTransportMode(Map<String, Object> metadata, TransportMode fallbackMode) {
        String raw = extractString(metadata, "transport_mode", null);
        if ("walking".equals(raw) || "driving".equals(raw)) {
            return raw;
        }
        if (fallbackMode == TransportMode.DRIVING) {
            return "driving";
        }
        if (fallbackMode == TransportMode.WALKING || fallbackMode == null) {
            return "walking";
        }
        throw conflict("Unsupported transport mode for recalculation");
    }

    private RoutePlanningRequest.Accommodation extractAccommodation(
        Map<String, Object> metadata,
        Group group
    ) {
        Object accObj = metadata.get("accommodation");
        if (accObj instanceof Map<?, ?> accMap) {
            String name = asNonBlankString(accMap.get("name"), DEFAULT_ACCOMMODATION_NAME);
            Double lat = asDouble(accMap.get("lat"));
            Double lng = asDouble(accMap.get("lng"));
            if (lat != null && lng != null) {
                return new RoutePlanningRequest.Accommodation(name, lat, lng);
            }
        }

        Point location = group.getAccommodationLocation();
        if (location == null) {
            throw conflict("Accommodation coordinates are missing");
        }
        String name = group.getAccommodationName() != null && !group.getAccommodationName().isBlank()
            ? group.getAccommodationName().trim()
            : DEFAULT_ACCOMMODATION_NAME;
        return new RoutePlanningRequest.Accommodation(name, location.getY(), location.getX());
    }

    private List<RoutePlanningRequest.MealWindow> extractMealWindows(Map<String, Object> metadata) {
        Object windowsObj = metadata.get("meal_windows");
        if (!(windowsObj instanceof List<?> rawList)) {
            return List.of();
        }
        List<RoutePlanningRequest.MealWindow> windows = new ArrayList<>();
        for (Object item : rawList) {
            if (item instanceof Map<?, ?> map) {
                String name = asNonBlankString(map.get("name"), "Ogle yemegi");
                Integer start = asInteger(map.get("start_minute"));
                Integer end = asInteger(map.get("end_minute"));
                Integer duration = asInteger(map.get("duration_minutes"));
                if (start != null && end != null && duration != null) {
                    windows.add(new RoutePlanningRequest.MealWindow(name, start, end, duration));
                }
            }
        }
        return List.copyOf(windows);
    }

    @SuppressWarnings("unchecked")
    private Map<Integer, Map<String, Object>> extractStopSnapshots(
        Map<String, Object> metadata,
        int dayNumber
    ) {
        Object dayDetailsObj = metadata.get("day_details");
        if (!(dayDetailsObj instanceof Map<?, ?> dayDetails)) {
            return Map.of();
        }
        Object dayObj = dayDetails.get(String.valueOf(dayNumber));
        if (!(dayObj instanceof Map<?, ?> dayMap)) {
            return Map.of();
        }
        Object snapshotsObj = dayMap.get("stop_snapshots");
        if (!(snapshotsObj instanceof Map<?, ?> snapshotsMap)) {
            return Map.of();
        }
        Map<Integer, Map<String, Object>> result = new HashMap<>();
        for (Map.Entry<?, ?> entry : snapshotsMap.entrySet()) {
            if (entry.getKey() != null && entry.getValue() instanceof Map<?, ?> stopMap) {
                try {
                    int order = Integer.parseInt(entry.getKey().toString());
                    result.put(order, (Map<String, Object>) stopMap);
                } catch (NumberFormatException ignored) {
                    // ignore malformed keys
                }
            }
        }
        return result;
    }

    private BigDecimal extractNullableBigDecimal(Map<String, Object> metadata, String key) {
        Object val = metadata.get(key);
        if (val == null) {
            return null;
        }
        if (val instanceof BigDecimal bd) {
            return bd;
        }
        if (val instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (val instanceof String str && !str.isBlank()) {
            try {
                return new BigDecimal(str.trim());
            } catch (NumberFormatException ex) {
                throw conflict("Invalid budget value in solver metadata");
            }
        }
        throw conflict("Invalid budget value in solver metadata");
    }

    private int extractInt(Map<String, Object> metadata, String key, int fallback) {
        Integer value = asInteger(metadata.get(key));
        return value != null ? value : fallback;
    }

    private String extractString(Map<String, Object> map, String key, String fallback) {
        if (map == null) {
            return fallback;
        }
        return asNonBlankString(map.get(key), fallback);
    }

    private double extractDouble(Map<String, Object> map, String key, double fallback) {
        if (map == null) {
            return fallback;
        }
        Double value = asDouble(map.get(key));
        return value != null ? value : fallback;
    }

    private Integer asInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String str && !str.isBlank()) {
            try {
                return Integer.parseInt(str.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Double asDouble(Object value) {
        if (value instanceof Number number) {
            double d = number.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        if (value instanceof String str && !str.isBlank()) {
            try {
                double d = Double.parseDouble(str.trim());
                return Double.isFinite(d) ? d : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String asNonBlankString(Object value, String fallback) {
        if (value instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        return fallback;
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private ResponseStatusException badGateway(String message) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, message);
    }

    private record RecalculationSnapshot(
        DayRecalculationRequest request,
        VoteType voteType,
        int targetDayNumber,
        String targetPlaceOsmId
    ) {
    }
}