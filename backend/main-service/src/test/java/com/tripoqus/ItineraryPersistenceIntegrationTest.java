package com.tripoqus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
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
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.ItineraryPersistenceService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteJobTransactionService;
import com.tripoqus.service.RoutePreferenceMapper;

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

    private static final String POLYLINE =
            "sle`FcumzDkR{h@jRzh@";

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

        var discovery = new DiscoveryResult(
                "Antalya",
                List.of(place),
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

        var result = new RoutePlanningResult(
                List.of(day),
                0,
                List.of(),
                List.of(),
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

        User user = new User();

        user.setEmail(
                "itinerary-test-" + UUID.randomUUID()
                        + "@example.com"
        );

        user.setFullName("Itinerary Test");
        user.setPasswordHash("hashed-password");

        em.persist(user);
        em.flush();

        LocalDate date = LocalDate.now().plusDays(10);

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
                        date,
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