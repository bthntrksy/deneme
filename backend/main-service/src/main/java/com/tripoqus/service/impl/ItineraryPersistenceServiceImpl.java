package com.tripoqus.service.impl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.ItineraryPersistenceService;
import com.tripoqus.service.PlaceCandidatePersistenceService;
import com.tripoqus.service.RoutePreferenceMapper;

@Service
public class ItineraryPersistenceServiceImpl
        implements ItineraryPersistenceService {

    private static final GeometryFactory GEOMETRY =
            new GeometryFactory(new PrecisionModel(), 4326);

    private static final BigDecimal MAX_STORED_COST =
            new BigDecimal("99999999.99");

    private final GroupRepository groupRepository;
    private final RouteGenerationJobRepository jobRepository;
    private final ItineraryRepository itineraryRepository;
    private final ItineraryDayRepository dayRepository;
    private final ItineraryStopRepository stopRepository;

    private final PlaceCandidatePersistenceService candidatePersistence;
    private final GroupPreferenceService preferenceService;
    private final RoutePreferenceMapper preferenceMapper;

    public ItineraryPersistenceServiceImpl(
            GroupRepository groupRepository,
            RouteGenerationJobRepository jobRepository,
            ItineraryRepository itineraryRepository,
            ItineraryDayRepository dayRepository,
            ItineraryStopRepository stopRepository,
            PlaceCandidatePersistenceService candidatePersistence,
            GroupPreferenceService preferenceService,
            RoutePreferenceMapper preferenceMapper) {

        this.groupRepository = groupRepository;
        this.jobRepository = jobRepository;
        this.itineraryRepository = itineraryRepository;
        this.dayRepository = dayRepository;
        this.stopRepository = stopRepository;
        this.candidatePersistence = candidatePersistence;
        this.preferenceService = preferenceService;
        this.preferenceMapper = preferenceMapper;
    }

    @Override
    @Transactional
    public void publishInitial(
            ClaimedRouteJob claimedJob,
            InitialRouteSnapshot snapshot,
            DiscoveryResult discovery,
            RoutePlanningRequest request,
            RoutePlanningResult result) {

        Group group = groupRepository
                .findActiveByIdForUpdate(claimedJob.groupId())
                .orElseThrow(() -> conflict("Group not found"));

        RouteGenerationJob job = jobRepository
                .findByIdForUpdate(claimedJob.jobId())
                .orElseThrow(() -> conflict("Route job not found"));

        validatePublication(group, job, claimedJob);

        if (job.getSourceVoteId() != null
                || !"INITIAL_GENERATE".equals(
                        job.getTriggerReason())) {

            throw conflict("Invalid initial route job");
        }

        validateSnapshot(group, job, snapshot);

        validateDays(request, result);

        Itinerary previous = findPreviousItinerary(group);

        if (previous != null) {

            requireNoVisitedStops(previous);

            previous.setStatus(ItineraryStatus.SUPERSEDED);

            itineraryRepository.saveAndFlush(previous);
        }

        Map<String, Place> places =
                candidatePersistence.persistCandidates(
                        group,
                        discovery,
                        request,
                        result
                );

        int newVersion =
                Math.addExact(group.getCurrentRouteVersion(), 1);

        Itinerary itinerary = new Itinerary();

        itinerary.setGroup(group);
        itinerary.setJob(job);
        itinerary.setRouteVersion(newVersion);

        itinerary.setStatus(ItineraryStatus.ACTIVE);

        itinerary.setChangedDays(
                IntStream.rangeClosed(1, request.days())
                        .boxed()
                        .toArray(Integer[]::new)
        );

        itinerary.setTransportMode(
                resolveTransportMode(request.transportMode())
        );

        itinerary.setRoutingProvider(
                resolveRoutingProvider(result)
        );

        itinerary.setRelaxationStageApplied(
                result.relaxationLevelReached()
        );

        itinerary.setSolverMetadata(
                buildMetadata(snapshot, request, result)
        );

        itineraryRepository.saveAndFlush(itinerary);

        for (var dayResult : result.days()) {

            ItineraryDay day = persistDay(
                    itinerary,
                    snapshot.startDate(),
                    dayResult
            );

            for (var stopResult : dayResult.stops()) {

                persistInitialStop(
                        day,
                        stopResult,
                        places
                );
            }
        }

        group.setCurrentRouteVersion(newVersion);

        groupRepository.save(group);

        completeJob(job, newVersion, result);

        jobRepository.flush();
    }

    @Override
    @Transactional
    public void publishRecalculatedDay(
            ClaimedRouteJob job,
            DayRecalculationOutcome outcome) {

        // Implemented in the next persistence step.
        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Day recalculation publication is not available"
        );
    }

    private void validatePublication(
            Group group,
            RouteGenerationJob job,
            ClaimedRouteJob claimedJob) {

        if (!group.getId().equals(job.getGroup().getId())
                || job.getStatus()
                        != RouteGenerationJobStatus.PROCESSING
                || !Objects.equals(
                        job.getSourceVoteId(),
                        claimedJob.sourceVoteId())) {

            throw conflict("Invalid route job");
        }

        if (group.getStatus() != GroupStatus.PLANNING
                && group.getStatus() != GroupStatus.ACTIVE) {

            throw conflict(
                    "Group is not open for route planning"
            );
        }

        if (!Objects.equals(
                group.getCurrentRouteVersion(),
                claimedJob.expectedRouteVersion())) {

            throw conflict("Route version has changed");
        }
    }

    private void validateSnapshot(
            Group group,
            RouteGenerationJob job,
            InitialRouteSnapshot snapshot) {

        if (!Objects.equals(
                    group.getStartDate(), snapshot.startDate())
                || !Objects.equals(
                    group.getEndDate(), snapshot.endDate())
                || !Objects.equals(
                    group.getTimezone(), snapshot.timezone())) {

            throw conflict(
                    "Group details changed during route generation"
            );
        }

        if (job.getTriggeredBy() == null) {
            throw conflict("Route job has no initiating user");
        }

        var currentPreferences =
                preferenceService.getGroupPreferenceSummary(
                        job.getTriggeredBy().getId(),
                        group.getId()
                );

        var currentContext = preferenceMapper.prepare(
                group,
                currentPreferences
        );

        if (!currentContext.equals(snapshot.context())) {

            throw conflict(
                    "Planning inputs changed during route generation"
            );
        }
    }

    private void validateDays(
            RoutePlanningRequest request,
            RoutePlanningResult result) {

        if (result.days().size() != request.days()) {

            throw invalidResult("Invalid number of route days");
        }

        for (int i = 0; i < result.days().size(); i++) {

            if (result.days().get(i).day() != i + 1) {

                throw invalidResult("Invalid route day order");
            }
        }
    }

    private Itinerary findPreviousItinerary(Group group) {

        if (group.getCurrentRouteVersion() == 0) {
            return null;
        }

        Itinerary itinerary = itineraryRepository
                .findByGroup_IdAndRouteVersionAndIsDeletedFalse(
                        group.getId(),
                        group.getCurrentRouteVersion()
                )
                .orElseThrow(() ->
                        conflict("Current itinerary not found")
                );

        if (itinerary.getStatus() != ItineraryStatus.ACTIVE) {

            throw conflict("Current itinerary is not active");
        }

        return itinerary;
    }

    private void requireNoVisitedStops(Itinerary itinerary) {

        var days = dayRepository
                .findAllByItinerary_IdOrderByDayNumberAsc(
                        itinerary.getId()
                );

        for (ItineraryDay day : days) {

            boolean hasVisitedStops = stopRepository
                    .findAllByItineraryDay_IdOrderByStopOrderAsc(
                            day.getId()
                    )
                    .stream()
                    .anyMatch(stop ->
                            Boolean.TRUE.equals(stop.getIsVisited())
                    );

            if (hasVisitedStops) {

                throw conflict(
                        "Full regeneration cannot replace visited stops"
                );
            }
        }
    }

    private ItineraryDay persistDay(
            Itinerary itinerary,
            LocalDate startDate,
            RoutePlanningResult.DayItinerary result) {

        ItineraryDay day = new ItineraryDay();

        day.setItinerary(itinerary);
        day.setDayNumber(result.day());

        day.setPlanDate(
                startDate.plusDays(result.day() - 1L)
        );

        day.setEncodedPolyline(
                result.encodedPolyline()
        );

        day.setRoutePolyline(
                decodePolyline(result.encodedPolyline())
        );

        day.setTotalDistanceMeters(
                kilometersToMeters(result.totalDistanceKm())
        );

        day.setTotalTravelTimeSec(
                Math.multiplyExact(
                        result.totalTravelMinutes(), 60)
        );

        if (result.clusterCentroid() != null) {

            day.setClusterCentroid(
                    GEOMETRY.createPoint(
                            new Coordinate(
                                    result.clusterCentroid().lng(),
                                    result.clusterCentroid().lat()
                            )
                    )
            );
        }

        return dayRepository.save(day);
    }

    private ItineraryStop persistInitialStop(
            ItineraryDay day,
            RoutePlanningResult.ScheduledStop result,
            Map<String, Place> places) {

        if (Boolean.TRUE.equals(result.isVisited())) {

            throw invalidResult(
                    "Initial route cannot contain visited stops"
            );
        }

        ItineraryStop stop = new ItineraryStop();

        stop.setItineraryDay(day);
        stop.setStopOrder(result.order());
        stop.setNodeType(result.nodeType());

        if (result.placeId() != null) {

            Place place = places.get(result.placeId());

            if (place == null) {

                throw invalidResult("Unknown scheduled place");
            }

            stop.setPlace(place);
        }

        stop.setPlannedArrivalTime(
                toLocalTime(result.arrivalMinute())
        );

        stop.setPlannedDepartureTime(
                toLocalTime(result.departureMinute())
        );

        stop.setVisitDurationMin(
                result.departureMinute() - result.arrivalMinute()
        );

        stop.setTimeWindowStart(
                toLocalTime(result.timeWindowStartMinute())
        );

        stop.setTimeWindowEnd(
                toLocalTime(result.timeWindowEndMinute())
        );

        HoursConfidence confidence = result.hoursConfidence();

        if (confidence == null) {

            confidence = isAccommodation(result.nodeType())
                    ? HoursConfidence.SOURCE_PROVIDED
                    : HoursConfidence.AI_ESTIMATED;
        }

        stop.setHoursConfidence(confidence);

        stop.setIsSoftWindowRelaxed(
                Boolean.TRUE.equals(result.isSoftWindowRelaxed())
        );

        stop.setTravelTimeFromPrevSec(
                Math.multiplyExact(
                        result.travelMinutesFromPrev(), 60)
        );

        stop.setDistanceFromPrevMeters(
                kilometersToMeters(result.distanceKmFromPrev())
        );

        BigDecimal cost = result.estimatedCost();

        if (cost == null
                || cost.signum() < 0
                || cost.compareTo(MAX_STORED_COST) > 0
                || cost.stripTrailingZeros().scale() > 2) {

            throw invalidResult("Stop cost exceeds storage limits");
        }

        stop.setEstimatedCost(cost);
        stop.setIsVisited(false);
        stop.setVisitedAt(null);

        return stopRepository.save(stop);
    }

    private boolean isAccommodation(ItineraryStopNodeType type) {

        return type == ItineraryStopNodeType.START_ACCOMMODATION
                || type == ItineraryStopNodeType.END_ACCOMMODATION;
    }

    private TransportMode resolveTransportMode(String mode) {

        return switch (mode) {

            case "walking" -> TransportMode.WALKING;

            case "driving" -> TransportMode.DRIVING;

            default -> throw invalidResult(
                    "Unsupported transport mode"
            );
        };
    }

    private String resolveRoutingProvider(
            RoutePlanningResult result) {

        Set<String> providers = new HashSet<>();

        for (var day : result.days()) {

            if (day.distanceSource() != null) {

                providers.add(day.distanceSource().name());
            }
        }

        if (providers.isEmpty()) {
            return "NONE";
        }

        if (providers.size() > 1) {
            return "MIXED";
        }

        return providers.iterator().next();
    }

    private Map<String, Object> buildMetadata(
            InitialRouteSnapshot snapshot,
            RoutePlanningRequest request,
            RoutePlanningResult result) {

        Map<String, Object> metadata = new LinkedHashMap<>();

        metadata.put(
                "max_budget_per_person",
                request.maxBudgetPerPerson()
        );

        metadata.put(
                "currency",
                snapshot.context().discoveryRequest()
                        .currency().name()
        );

        metadata.put("timezone", snapshot.timezone());

        metadata.put(
                "day_start_minute", request.dayStartMinute()
        );

        metadata.put(
                "day_end_minute", request.dayEndMinute()
        );

        metadata.put(
                "transport_mode", request.transportMode()
        );

        metadata.put("accommodation", Map.of(
                "name", request.accommodation().name(),
                "lat", request.accommodation().lat(),
                "lng", request.accommodation().lng()
        ));

        metadata.put(
                "meal_windows",
                request.mealWindows()
                        .stream()
                        .map(window -> Map.of(
                                "name", window.name(),
                                "start_minute", window.startMinute(),
                                "end_minute", window.endMinute(),
                                "duration_minutes",
                                window.durationMinutes()
                        ))
                        .toList()
        );

        Map<String, Object> dayDetails =
                new LinkedHashMap<>();

        for (var day : result.days()) {

            Map<String, Object> detail =
                    new LinkedHashMap<>();

            detail.put(
                    "distance_source",
                    day.distanceSource() == null
                            ? null
                            : day.distanceSource().name()
            );

            detail.put(
                    "polyline_source",
                    day.polylineSource() == null
                            ? null
                            : day.polylineSource().name()
            );

            detail.put(
                    "relaxation_stage",
                    day.relaxationStage()
            );

            Map<String, Object> stopSnapshots =
                    new LinkedHashMap<>();

            for (var stop : day.stops()) {

                Map<String, Object> stopDetail =
                        new LinkedHashMap<>();

                stopDetail.put("name", stop.name());
                stopDetail.put("lat", stop.lat());
                stopDetail.put("lng", stop.lng());

                stopSnapshots.put(
                        String.valueOf(stop.order()),
                        stopDetail
                );
            }

            detail.put("stop_snapshots", stopSnapshots);

            dayDetails.put(
                    String.valueOf(day.day()),
                    detail
            );
        }

        metadata.put("day_details", dayDetails);

        metadata.put(
                "excluded_places",
                result.excludedPlaces()
                        .stream()
                        .map(exclusion -> Map.of(
                                "place_id", exclusion.placeId(),
                                "day", exclusion.day(),
                                "reason_code",
                                exclusion.reasonCode().name(),
                                "reason", exclusion.reason()
                        ))
                        .toList()
        );

        return metadata;
    }

    private void completeJob(
            RouteGenerationJob job,
            int newVersion,
            RoutePlanningResult result) {

        List<Object> warnings = new ArrayList<>();

        for (var warning : result.warnings()) {

            Map<String, Object> warningData =
                    new LinkedHashMap<>();

            warningData.put("code", warning.code().name());
            warningData.put("day", warning.day());
            warningData.put("message", warning.message());
            warningData.put("place_id", warning.placeId());

            warnings.add(warningData);
        }

        job.setWarnings(warnings);

        job.setRelaxationLevelReached(
                result.relaxationLevelReached()
        );

        job.setResultRouteVersion(newVersion);
        job.setErrorMessage(null);
        job.setCompletedAt(OffsetDateTime.now());

        job.setStatus(RouteGenerationJobStatus.COMPLETED);

        jobRepository.save(job);
    }

    private LocalTime toLocalTime(Integer minute) {

        if (minute == null) {
            return null;
        }

        if (minute < 0 || minute > 1440) {

            throw invalidResult("Invalid time value");
        }

        if (minute == 1440) {

            return LocalTime.of(23, 59, 59);
        }

        return LocalTime.ofSecondOfDay(minute * 60L);
    }

    private int kilometersToMeters(double kilometers) {

        double meters = kilometers * 1000;

        if (!Double.isFinite(meters)
                || meters < 0
                || meters > Integer.MAX_VALUE) {

            throw invalidResult("Invalid route distance");
        }

        return (int) Math.round(meters);
    }

    private LineString decodePolyline(String encoded) {

        if (encoded == null) {
            return null;
        }

        List<Coordinate> coordinates =
                new ArrayList<>();

        long latitude = 0;
        long longitude = 0;
        long value = 0;

        int shift = 0;

        boolean readingLatitude = true;

        for (int i = 0; i < encoded.length(); i++) {

            int chunk = encoded.charAt(i) - 63;

            if (chunk < 0 || chunk > 63 || shift > 30) {

                throw invalidResult("Invalid encoded polyline");
            }

            value |= ((long) (chunk & 31)) << shift;

            if ((chunk & 32) != 0) {

                shift += 5;
                continue;
            }

            long delta = (value & 1) == 0
                    ? value >>> 1
                    : ~(value >>> 1);

            if (readingLatitude) {

                latitude += delta;

            } else {

                longitude += delta;

                double lat = latitude / 100000.0;
                double lng = longitude / 100000.0;

                if (lat < -90 || lat > 90
                        || lng < -180 || lng > 180) {

                    throw invalidResult(
                            "Invalid polyline coordinate"
                    );
                }

                coordinates.add(new Coordinate(lng, lat));
            }

            readingLatitude = !readingLatitude;

            value = 0;
            shift = 0;
        }

        if (shift != 0
                || !readingLatitude
                || coordinates.size() < 2) {

            throw invalidResult("Incomplete encoded polyline");
        }

        return GEOMETRY.createLineString(
                coordinates.toArray(Coordinate[]::new)
        );
    }

    private ResponseStatusException conflict(String message) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                message
        );
    }

    private ResponseStatusException invalidResult(String message) {

        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                message
        );
    }
}