package com.tripoqus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DayRecalculationRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.ItineraryPersistenceService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteJobTransactionService;
import com.tripoqus.service.RoutePreferenceMapper;
import com.tripoqus.service.VotingService;
import com.tripoqus.service.RouteVisitService;
import com.tripoqus.service.RouteReadService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "tripoqus.route.jobs.enabled=false"
)
@Transactional
class ItineraryPersistenceIntegrationTest {

    @PersistenceContext
    private EntityManager em;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupPreferenceService preferenceService;

    @Autowired
    private RoutePreferenceMapper preferenceMapper;

    @Autowired
    private RouteJobService jobService;

    @Autowired
    private RouteJobTransactionService transactionService;

    @Autowired
    private ItineraryPersistenceService persistenceService;

    @Autowired
    private GroupRepository groups;

    @Autowired
    private RouteGenerationJobRepository jobs;

    @Autowired
    private ItineraryRepository itineraries;

    @Autowired
    private ItineraryDayRepository days;

    @Autowired
    private ItineraryStopRepository stops;

    @Autowired
    private VotingService votingService;

    @Autowired
    private TempRouteCandidateRepository candidates;

    @Autowired
    private RouteVisitService visitService;

    @Autowired
    private RouteReadService readService;

    private static final String POLYLINE =
            "sle`FcumzDkR{h@jRzh@";

    @Test
    void shouldPersistVisitAndExposeItInSyncWithoutNewVersion() {
        Group group = createGroup(1, LocalDate.now(ZoneId.of("Europe/Istanbul")));
        UUID groupId = group.getId();
        UUID actorId = group.getCreatedBy().getId();
        generateAndPublish(groupId);
        var itinerary = findItinerary(groupId, 1);
        var day = days.findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId()).get(0);
        var attraction = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()).stream()
                .filter(s -> s.getNodeType() == ItineraryStopNodeType.ATTRACTION)
                .findFirst().orElseThrow();
        UUID stopId = attraction.getId();
        UUID placeId = attraction.getPlace().getId();

        visitService.markVisited(actorId, groupId, stopId, 1);
        em.flush();
        em.clear();
        var first = stops.findById(stopId).orElseThrow();
        assertTrue(first.getIsVisited());
        assertNotNull(first.getVisitedAt());
        var originalTime = first.getVisitedAt().toInstant();

        visitService.markVisited(actorId, groupId, stopId, 1);
        em.flush();
        em.clear();
        assertEquals(originalTime, stops.findById(stopId).orElseThrow().getVisitedAt().toInstant());
        assertEquals(1, groups.findById(groupId).orElseThrow().getCurrentRouteVersion());
        var sync = readService.sync(actorId, groupId, 1);
        assertFalse(sync.changed());
        assertTrue(sync.changedDays().isEmpty());
        assertEquals(1, sync.visitedStops().size());
        var visited = sync.visitedStops().get(0);
        assertEquals(stopId, visited.stopId());
        assertEquals(placeId, visited.placeId());
        assertEquals(1, visited.dayNumber());
        assertEquals(originalTime, visited.visitedAt().toInstant());
        var route = readService.getCurrentRoute(actorId, groupId);
        assertTrue(route.days().get(0).stops().stream()
                .anyMatch(s -> stopId.equals(s.stopId()) && s.isVisited()));
    }

    @Test
    void shouldPersistInitialRoute() {

        Group group = createGroup();

        UUID groupId = group.getId();
        LocalDate startDate = group.getStartDate();

        UUID jobId = generateAndPublish(groupId);

        em.flush();
        em.clear();

        Group savedGroup = groups.findById(groupId)
                .orElseThrow();

        assertEquals(
                1,
                savedGroup.getCurrentRouteVersion()
        );

        var savedJob = jobs.findById(jobId)
                .orElseThrow();

        assertEquals(
                RouteGenerationJobStatus.COMPLETED,
                savedJob.getStatus()
        );

        assertEquals(
                1,
                savedJob.getResultRouteVersion()
        );

        assertNotNull(savedJob.getCompletedAt());

        Itinerary itinerary = findItinerary(groupId, 1);

        assertEquals(
                ItineraryStatus.ACTIVE,
                itinerary.getStatus()
        );

        assertArrayEquals(
                new Integer[]{1},
                itinerary.getChangedDays()
        );

        assertEquals(
                "HAVERSINE",
                itinerary.getRoutingProvider()
        );

        assertEquals(
                "TRY",
                itinerary.getSolverMetadata().get("currency")
        );

        assertTrue(
                itinerary.getSolverMetadata()
                        .containsKey("day_details")
        );

        var savedDays = days
                .findAllByItinerary_IdOrderByDayNumberAsc(
                        itinerary.getId()
                );

        assertEquals(1, savedDays.size());

        var day = savedDays.get(0);

        assertEquals(startDate, day.getPlanDate());

        assertEquals(
                1000,
                day.getTotalDistanceMeters()
        );

        assertEquals(
                1200,
                day.getTotalTravelTimeSec()
        );

        assertEquals(POLYLINE, day.getEncodedPolyline());

        assertNotNull(day.getRoutePolyline());

        assertEquals(
                4326,
                day.getRoutePolyline().getSRID()
        );

        assertEquals(
                3,
                day.getRoutePolyline().getNumPoints()
        );

        assertEquals(
                30.7133,
                day.getRoutePolyline()
                        .getCoordinateN(0).x,
                0.000001
        );

        assertEquals(
                36.8969,
                day.getRoutePolyline()
                        .getCoordinateN(0).y,
                0.000001
        );

        var savedStops = stops
                .findAllByItineraryDay_IdOrderByStopOrderAsc(
                        day.getId()
                );

        assertEquals(3, savedStops.size());

        assertEquals(
                ItineraryStopNodeType.START_ACCOMMODATION,
                savedStops.get(0).getNodeType()
        );

        var attraction = savedStops.get(1);

        assertEquals(
                ItineraryStopNodeType.ATTRACTION,
                attraction.getNodeType()
        );

        assertNotNull(attraction.getPlace());

        assertEquals(
                LocalTime.of(9, 10),
                attraction.getPlannedArrivalTime()
        );

        assertEquals(
                60,
                attraction.getVisitDurationMin()
        );

        assertEquals(
                0,
                new BigDecimal("100.00")
                        .compareTo(attraction.getEstimatedCost())
        );

        assertFalse(attraction.getIsVisited());

        assertNull(attraction.getVisitedAt());

        assertEquals(
                ItineraryStopNodeType.END_ACCOMMODATION,
                savedStops.get(2).getNodeType()
        );
    }

    @Test
    void shouldSupersedePreviousRoute() {

        Group group = createGroup();

        UUID groupId = group.getId();

        UUID firstJobId = generateAndPublish(groupId);

        em.flush();
        em.clear();

        Itinerary first = findItinerary(groupId, 1);

        UUID firstItineraryId = first.getId();

        UUID secondJobId = generateAndPublish(groupId);

        em.flush();
        em.clear();

        Group updatedGroup = groups.findById(groupId)
                .orElseThrow();

        assertEquals(
                2,
                updatedGroup.getCurrentRouteVersion()
        );

        Itinerary previous = findItinerary(groupId, 1);
        Itinerary current = findItinerary(groupId, 2);

        assertEquals(
                firstItineraryId,
                previous.getId()
        );

        assertNotEquals(
                previous.getId(),
                current.getId()
        );

        assertEquals(
                ItineraryStatus.SUPERSEDED,
                previous.getStatus()
        );

        assertEquals(
                ItineraryStatus.ACTIVE,
                current.getStatus()
        );

        var previousDays = days
                .findAllByItinerary_IdOrderByDayNumberAsc(
                        previous.getId()
                );

        assertEquals(1, previousDays.size());

        assertEquals(
                3,
                stops.findAllByItineraryDay_IdOrderByStopOrderAsc(
                        previousDays.get(0).getId()
                ).size()
        );

        assertEquals(
                1,
                jobs.findById(firstJobId)
                        .orElseThrow()
                        .getResultRouteVersion()
        );

        assertEquals(
                2,
                jobs.findById(secondJobId)
                        .orElseThrow()
                        .getResultRouteVersion()
        );
    }

    @Test
    void shouldRejectFullRegenerationAfterVisit() {

        Group group = createGroup();

        UUID groupId = group.getId();

        generateAndPublish(groupId);

        Itinerary itinerary = findItinerary(groupId, 1);

        var day = days
                .findAllByItinerary_IdOrderByDayNumberAsc(
                        itinerary.getId()
                )
                .get(0);

        var attraction = stops
                .findAllByItineraryDay_IdOrderByStopOrderAsc(
                        day.getId()
                )
                .get(1);

        attraction.setIsVisited(true);
        attraction.setVisitedAt(OffsetDateTime.now());

        stops.saveAndFlush(attraction);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> generateAndPublish(groupId)
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        assertEquals(
                "Full regeneration cannot replace visited stops",
                exception.getReason()
        );
    }

    @Test
    void shouldPublishApprovedAddAndRemoveWithoutLosingVisits() {
        Group group = createGroup(2);
        UUID groupId = group.getId();
        UUID actor = group.getCreatedBy().getId();
        generateAndPublish(groupId);

        Itinerary original = findItinerary(groupId, 1);
        var originalDays = days.findAllByItinerary_IdOrderByDayNumberAsc(original.getId());
        var originalStops = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(originalDays.get(0).getId());
        var visited = originalStops.get(1);
        OffsetDateTime visitedAt = OffsetDateTime.parse("2026-01-01T10:00:00Z");
        visited.setIsVisited(true);
        visited.setVisitedAt(visitedAt);
        stops.saveAndFlush(visited);

        var candidate = candidates.findAllByGroup_Id(groupId).stream()
                .filter(c -> c.getPlace().getOsmId().startsWith("osm_extra_"))
                .findFirst().orElseThrow();
        UUID candidateId = candidate.getId();
        UUID extraPlaceId = candidate.getPlace().getId();
        String extraOsmId = candidate.getPlace().getOsmId();
        String visitedOsmId = visited.getPlace().getOsmId();
        UUID originalDay2Id = originalDays.get(1).getId();
        LocalDate originalDay2Date = originalDays.get(1).getPlanDate();

        ClaimedRouteJob addJob = approveVote(actor, groupId,
                new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, extraPlaceId, null));

        persistenceService.publishRecalculatedDay(addJob,
                recalculationOutcome(visitedOsmId, extraOsmId, true, true));
        em.flush();
        em.clear();

        Itinerary second = findItinerary(groupId, 2);
        assertEquals(ItineraryStatus.SUPERSEDED, findItinerary(groupId, 1).getStatus());
        assertEquals(ItineraryStatus.ACTIVE, second.getStatus());
        assertArrayEquals(new Integer[]{1}, second.getChangedDays());
        assertEquals(2, groups.findById(groupId).orElseThrow().getCurrentRouteVersion());
        assertEquals(RouteGenerationJobStatus.COMPLETED, jobs.findById(addJob.jobId()).orElseThrow().getStatus());
        assertEquals(2, jobs.findById(addJob.jobId()).orElseThrow().getResultRouteVersion());
        var secondDays = days.findAllByItinerary_IdOrderByDayNumberAsc(second.getId());
        assertEquals(2, secondDays.size());
        assertNotEquals(originalDay2Id, secondDays.get(1).getId());
        assertEquals(originalDay2Date, secondDays.get(1).getPlanDate());
        assertEquals(2, stops.findAllByItineraryDay_IdOrderByStopOrderAsc(secondDays.get(1).getId()).size());
        assertEquals(2, stops.findAllByItineraryDay_IdOrderByStopOrderAsc(originalDay2Id).size());
        assertEquals(((Map<?, ?>) findItinerary(groupId, 1).getSolverMetadata().get("day_details")).get("2"),
                ((Map<?, ?>) second.getSolverMetadata().get("day_details")).get("2"));
        var secondStops = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(secondDays.get(0).getId());
        assertEquals(4, secondStops.size());
        assertTrue(secondStops.get(1).getIsVisited());
        assertEquals(visitedAt.toInstant(), secondStops.get(1).getVisitedAt().toInstant());
        assertEquals(LocalTime.of(9, 10), secondStops.get(1).getPlannedArrivalTime());
        assertEquals(extraPlaceId, secondStops.get(2).getPlace().getId());
        assertTrue(candidates.findById(candidateId).orElseThrow().getIsSelectedInRoute());

        ClaimedRouteJob removeJob = approveVote(actor, groupId,
                new CreateVoteRequest(2, 1, VoteType.REMOVE_PLACE, extraPlaceId,
                        secondStops.get(2).getId()));
        persistenceService.publishRecalculatedDay(removeJob,
                recalculationOutcome(visitedOsmId, extraOsmId, false, false));
        em.flush();
        em.clear();

        Itinerary third = findItinerary(groupId, 3);
        assertEquals(ItineraryStatus.ACTIVE, third.getStatus());
        assertEquals(ItineraryStatus.SUPERSEDED, findItinerary(groupId, 2).getStatus());
        var thirdDay = days.findByItinerary_IdAndDayNumber(third.getId(), 1).orElseThrow();
        var thirdStops = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(thirdDay.getId());
        assertEquals(3, thirdStops.size());
        assertEquals(visitedAt.toInstant(), thirdStops.get(1).getVisitedAt().toInstant());
        assertFalse(candidates.findById(candidateId).orElseThrow().getIsSelectedInRoute());
        assertEquals("VOTE_REMOVED", candidates.findById(candidateId).orElseThrow().getExclusionReason());
        assertEquals(RouteGenerationJobStatus.COMPLETED, jobs.findById(removeJob.jobId()).orElseThrow().getStatus());
    }

    @Test
    void shouldRejectPublicationWhenApprovedAddIsMissing() {
        Group group = createGroup(2);
        UUID groupId = group.getId();
        UUID actor = group.getCreatedBy().getId();
        generateAndPublish(groupId);
        var day = days.findByItinerary_IdAndDayNumber(findItinerary(groupId, 1).getId(), 1).orElseThrow();
        var visited = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()).get(1);
        visited.setIsVisited(true);
        visited.setVisitedAt(OffsetDateTime.parse("2026-01-01T10:00:00Z"));
        stops.saveAndFlush(visited);
        var extra = candidates.findAllByGroup_Id(groupId).stream()
                .filter(c -> c.getPlace().getOsmId().startsWith("osm_extra_"))
                .findFirst().orElseThrow();
        ClaimedRouteJob job = approveVote(actor, groupId,
                new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, extra.getPlace().getId(), null));
        var outcome = recalculationOutcome(visited.getPlace().getOsmId(),
                extra.getPlace().getOsmId(), true, false);
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> persistenceService.publishRecalculatedDay(job, outcome));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals("Approved place could not be added", error.getReason());
    }

    private ClaimedRouteJob approveVote(UUID actor, UUID groupId, CreateVoteRequest request) {
        var vote = votingService.createVote(actor, groupId, request);
        var approved = votingService.castVote(actor, groupId, vote.id(), new CastVoteRequest(VoteChoice.APPROVE));
        assertEquals(VoteStatus.APPROVED, approved.status());
        assertNotNull(approved.recalculationJobId());
        return transactionService.claim(approved.recalculationJobId()).orElseThrow();
    }

    private DayRecalculationOutcome recalculationOutcome(String visitedId, String extraId,
                                                          boolean requestAdd, boolean returnAdd) {
        var history = new DayRecalculationRequest.VisitedStop(visitedId, "Test Museum",
                ItineraryStopNodeType.ATTRACTION, 36.90, 30.72, 550, 610, 10, 0.5,
                HoursConfidence.VERIFIED, new BigDecimal("100.00"));
        var extra = new RoutePlanningRequest.PlaceNode(extraId, "Test Park", 36.90, 30.72,
                ItineraryStopNodeType.ATTRACTION, 15, 540, 1440, 4,
                HoursConfidence.VERIFIED, new BigDecimal("20.00"));
        var request = new DayRecalculationRequest(1, 540, 660, null, "walking",
                new RoutePlanningRequest.Accommodation("Test Hotel", 36.8969, 30.7133),
                List.of(), List.of(history), requestAdd ? List.of(extra) : List.of(), null);
        var start = new RoutePlanningResult.ScheduledStop(1, null, "Test Hotel",
                ItineraryStopNodeType.START_ACCOMMODATION, 36.8969, 30.7133,
                540, 540, 0, 0.0, null, null, false, false, null, BigDecimal.ZERO);
        var old = new RoutePlanningResult.ScheduledStop(2, visitedId, "Test Museum",
                ItineraryStopNodeType.ATTRACTION, 36.90, 30.72, 550, 610, 10, 0.5,
                540, 1440, false, true, HoursConfidence.VERIFIED, new BigDecimal("100.00"));
        var added = new RoutePlanningResult.ScheduledStop(3, extraId, "Test Park",
                ItineraryStopNodeType.ATTRACTION, 36.90, 30.72, 610, 625, 0, 0.0,
                540, 1440, false, false, HoursConfidence.VERIFIED, new BigDecimal("20.00"));
        int endMinute = returnAdd ? 635 : 620;
        var end = new RoutePlanningResult.ScheduledStop(returnAdd ? 4 : 3, null, "Test Hotel",
                ItineraryStopNodeType.END_ACCOMMODATION, 36.8969, 30.7133,
                endMinute, endMinute, 10, 0.5, null, null, false, false, null, BigDecimal.ZERO);
        var day = new RoutePlanningResult.DayItinerary(1, 0, 20, 1.0,
                RoutePlanningResult.DistanceSource.HAVERSINE, null, POLYLINE,
                RoutePlanningResult.PolylineSource.STRAIGHT_LINE,
                returnAdd ? List.of(start, old, added, end) : List.of(start, old, end));
        var exclusions = requestAdd && !returnAdd ? List.of(new RoutePlanningResult.ExcludedPlace(
                extraId, 1, RoutePlanningResult.ExclusionCode.INSUFFICIENT_TIME, "Not scheduled"))
                : List.<RoutePlanningResult.ExcludedPlace>of();
        return new DayRecalculationOutcome(request, new RoutePlanningResult(List.of(day), 0,
                exclusions.stream().map(RoutePlanningResult.ExcludedPlace::placeId).toList(),
                exclusions, List.of()));
    }

    private UUID generateAndPublish(UUID groupId) {

        Group group = groups.findById(groupId)
                .orElseThrow();

        UUID actorId = group.getCreatedBy().getId();

        UUID jobId = jobService.reserveInitial(
                actorId,
                groupId
        ).jobId();

        ClaimedRouteJob claimedJob =
                transactionService.claim(jobId)
                        .orElseThrow();

        var preferences =
                preferenceService.getGroupPreferenceSummary(
                        actorId,
                        groupId
                );

        var context =
                preferenceMapper.prepare(group, preferences);

        var snapshot = new InitialRouteSnapshot(
                group.getStartDate(),
                group.getEndDate(),
                group.getTimezone(),
                context
        );

        String osmId = "osm_test_" + groupId;

        var place = new DiscoveryResult.DiscoveredPlace(
                osmId,
                "Test Museum",
                "museum",
                ItineraryStopNodeType.ATTRACTION,
                36.90,
                30.72,
                60,
                540,
                1440,
                null,
                HoursConfidence.VERIFIED,
                new BigDecimal("100.00"),
                Currency.TRY,
                0.90,
                "Matches group preferences"
        );

        var extraPlace = new DiscoveryResult.DiscoveredPlace(
                "osm_extra_" + groupId, "Test Park", "park",
                ItineraryStopNodeType.ATTRACTION, 36.90, 30.72,
                15, 540, 1440, null, HoursConfidence.VERIFIED,
                new BigDecimal("20.00"), Currency.TRY, 0.80,
                "Matches group preferences");

        var discovery = new DiscoveryResult(
                "Antalya",
                context.days() == 2 ? List.of(place, extraPlace) : List.of(place),
                "llm_curated"
        );

        var request =
                preferenceMapper.toRoutePlanningRequest(
                        context,
                        discovery
                );

        var start = new RoutePlanningResult.ScheduledStop(
                1,
                null,
                "Test Hotel",
                ItineraryStopNodeType.START_ACCOMMODATION,
                36.8969,
                30.7133,
                540,
                540,
                0,
                0.0,
                null,
                null,
                false,
                false,
                null,
                BigDecimal.ZERO
        );

        var attraction = new RoutePlanningResult.ScheduledStop(
                2,
                osmId,
                "Test Museum",
                ItineraryStopNodeType.ATTRACTION,
                36.90,
                30.72,
                550,
                610,
                10,
                0.5,
                540,
                1440,
                false,
                false,
                HoursConfidence.VERIFIED,
                new BigDecimal("100.00")
        );

        var end = new RoutePlanningResult.ScheduledStop(
                3,
                null,
                "Test Hotel",
                ItineraryStopNodeType.END_ACCOMMODATION,
                36.8969,
                30.7133,
                620,
                620,
                10,
                0.5,
                null,
                null,
                false,
                false,
                null,
                BigDecimal.ZERO
        );

        var day = new RoutePlanningResult.DayItinerary(
                1,
                0,
                20,
                1.0,
                RoutePlanningResult.DistanceSource.HAVERSINE,
                new RoutePlanningResult.Coordinate(
                        36.90,
                        30.72
                ),
                POLYLINE,
                RoutePlanningResult.PolylineSource.STRAIGHT_LINE,
                List.of(start, attraction, end)
        );

        var secondDay = new RoutePlanningResult.DayItinerary(
                2, 0, 0, 0.0, null, null, null, null,
                List.of(start, new RoutePlanningResult.ScheduledStop(
                        2, null, "Test Hotel", ItineraryStopNodeType.END_ACCOMMODATION,
                        36.8969, 30.7133, 540, 540, 0, 0.0,
                        null, null, false, false, null, BigDecimal.ZERO)));
        var exclusions = context.days() == 2 ? List.of(
                new RoutePlanningResult.ExcludedPlace(extraPlace.placeId(), 1,
                        RoutePlanningResult.ExclusionCode.INSUFFICIENT_TIME, "Not scheduled"))
                : List.<RoutePlanningResult.ExcludedPlace>of();
        var result = new RoutePlanningResult(
                context.days() == 2 ? List.of(day, secondDay) : List.of(day),
                0,
                exclusions.stream().map(RoutePlanningResult.ExcludedPlace::placeId).toList(),
                exclusions,
                List.of()
        );

        persistenceService.publishInitial(
                claimedJob,
                snapshot,
                discovery,
                request,
                result
        );

        return jobId;
    }

    private Itinerary findItinerary(
            UUID groupId,
            int version) {

        return itineraries
                .findByGroup_IdAndRouteVersionAndIsDeletedFalse(
                        groupId,
                        version
                )
                .orElseThrow();
    }

    private Group createGroup() {
        return createGroup(1);
    }

    private Group createGroup(int tripDays) {
        return createGroup(tripDays, LocalDate.now().plusDays(10));
    }

    private Group createGroup(int tripDays, LocalDate date) {

        User user = new User();

        user.setEmail(
                "itinerary-test-" + UUID.randomUUID()
                        + "@example.com"
        );

        user.setFullName("Itinerary Test");
        user.setPasswordHash("hashed-password");

        em.persist(user);
        em.flush();

        UUID groupId = groupService.createGroup(
                user.getId(),
                new CreateGroupRequest(
                        "Itinerary Test Group",
                        null,
                        "Antalya",
                        36.8969,
                        30.7133,
                        "Test Hotel",
                        36.8969,
                        30.7133,
                        date,
                        date.plusDays(tripDays - 1L),
                        LocalTime.of(9, 0),
                        LocalTime.of(11, 0),
                        "Europe/Istanbul",
                        Currency.TRY,
                        15
                )
        ).id();

        em.flush();

        return groups.findById(groupId)
                .orElseThrow();
    }
}