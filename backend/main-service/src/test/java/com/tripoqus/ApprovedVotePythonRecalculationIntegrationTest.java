package com.tripoqus;

import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.PlaceRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.DayRecalculationService;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.VotingService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ApprovedVotePythonRecalculationIntegrationTest {

    private static final GeometryFactory GEOMETRY = new GeometryFactory(new PrecisionModel(), 4326);

    @Value("${optimization.base-url}")
    private String optimizationBaseUrl;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private VotingService votingService;

    @Autowired
    private DayRecalculationService dayRecalculationService;

    @Autowired
    private GroupRepository groupRepository;

    @Autowired
    private ItineraryRepository itineraryRepository;

    @Autowired
    private ItineraryDayRepository itineraryDayRepository;

    @Autowired
    private ItineraryStopRepository itineraryStopRepository;

    @Autowired
    private PlaceRepository placeRepository;

    @Autowired
    private TempRouteCandidateRepository tempRouteCandidateRepository;

    @Autowired
    private RouteGenerationJobRepository routeGenerationJobRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TransactionTemplate transactionTemplate;
    private final List<UUID> cleanableGroupIds = new ArrayList<>();
    private final List<UUID> cleanableUserIds = new ArrayList<>();
    private final List<UUID> cleanablePlaceIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(
            isOptimizationEngineReachable(),
            "Optimization engine is not reachable at " + optimizationBaseUrl
        );
        transactionTemplate = new TransactionTemplate(transactionManager);
        cleanableGroupIds.clear();
        cleanableUserIds.clear();
        cleanablePlaceIds.clear();
    }

    @AfterEach
    void cleanUp() {
        if (transactionTemplate == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (UUID groupId : cleanableGroupIds) {
                jdbcTemplate.update("DELETE FROM route_generation_jobs WHERE group_id = ?", groupId);
                jdbcTemplate.update(
                    "DELETE FROM vote_ballots WHERE vote_id IN (SELECT id FROM votes WHERE group_id = ?)",
                    groupId
                );
                jdbcTemplate.update("DELETE FROM votes WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM temp_route_candidates WHERE group_id = ?", groupId);
                jdbcTemplate.update(
                    "DELETE FROM itinerary_stops WHERE itinerary_day_id IN (SELECT id FROM itinerary_days WHERE itinerary_id IN (SELECT id FROM itineraries WHERE group_id = ?))",
                    groupId
                );
                jdbcTemplate.update(
                    "DELETE FROM itinerary_days WHERE itinerary_id IN (SELECT id FROM itineraries WHERE group_id = ?)",
                    groupId
                );
                jdbcTemplate.update("DELETE FROM itineraries WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM group_invites WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM group_members WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM groups WHERE id = ?", groupId);
            }
            for (UUID placeId : cleanablePlaceIds) {
                jdbcTemplate.update("DELETE FROM places WHERE id = ?", placeId);
            }
            for (UUID userId : cleanableUserIds) {
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
        });
    }

    @Test
    void approvedAddPlaceVoteShouldRecalculateDayWithRealPythonEngine() {
        Fixture fixture = createFixture();

        VoteResponse vote = votingService.createVote(
            fixture.userAId(),
            fixture.groupId(),
            new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, fixture.addCandidatePlaceId(), null)
        );
        votingService.castVote(fixture.userAId(), fixture.groupId(), vote.id(), new CastVoteRequest(VoteChoice.APPROVE));
        VoteResponse approved = votingService.castVote(
            fixture.userBId(),
            fixture.groupId(),
            vote.id(),
            new CastVoteRequest(VoteChoice.APPROVE)
        );

        assertEquals(VoteStatus.APPROVED, approved.status());
        assertNotNull(approved.recalculationJobId());

        var job = routeGenerationJobRepository.findBySourceVoteId(vote.id()).orElseThrow();
        assertEquals(RouteGenerationJobStatus.PENDING, job.getStatus());

        DayRecalculationOutcome outcome = dayRecalculationService.recalculate(fixture.groupId(), vote.id(), 1);

        // tripCap (200.00) - day2Cost (50.00) = 150.00
        assertEquals(0, new BigDecimal("150.00").compareTo(outcome.request().maxBudgetPerPerson()));
        assertNull(outcome.request().currentMinute());
        assertEquals(1, outcome.result().days().size());

        RoutePlanningResult.DayItinerary recalculatedDay = outcome.result().days().get(0);
        assertEquals(1, recalculatedDay.day());

        boolean visitedPreserved = recalculatedDay.stops().stream()
            .anyMatch(s -> fixture.visitedOsmId().equals(s.placeId())
                && Boolean.TRUE.equals(s.isVisited())
                && Integer.valueOf(555).equals(s.arrivalMinute())
                && Integer.valueOf(615).equals(s.departureMinute()));
        assertTrue(visitedPreserved);

        boolean addedScheduled = recalculatedDay.stops().stream()
            .anyMatch(s -> fixture.addCandidateOsmId().equals(s.placeId())
                && Boolean.FALSE.equals(s.isVisited()));
        assertTrue(addedScheduled);

        boolean day2Leaked = recalculatedDay.stops().stream()
            .anyMatch(s -> fixture.day2OsmId().equals(s.placeId()));
        assertFalse(day2Leaked);

        // DayRecalculationService must not mutate group version or itinerary records
        Group persistedGroup = groupRepository.findById(fixture.groupId()).orElseThrow();
        assertEquals(1, persistedGroup.getCurrentRouteVersion());
    }

    @Test
    void approvedRemovePlaceVoteShouldRecalculateDayWithRealPythonEngine() {
        Fixture fixture = createFixture();

        VoteResponse vote = votingService.createVote(
            fixture.userAId(),
            fixture.groupId(),
            new CreateVoteRequest(
                1,
                1,
                VoteType.REMOVE_PLACE,
                fixture.removablePlaceId(),
                fixture.removableStopId()
            )
        );
        votingService.castVote(fixture.userAId(), fixture.groupId(), vote.id(), new CastVoteRequest(VoteChoice.APPROVE));
        VoteResponse approved = votingService.castVote(
            fixture.userBId(),
            fixture.groupId(),
            vote.id(),
            new CastVoteRequest(VoteChoice.APPROVE)
        );

        assertEquals(VoteStatus.APPROVED, approved.status());
        assertNotNull(approved.recalculationJobId());

        DayRecalculationOutcome outcome = dayRecalculationService.recalculate(fixture.groupId(), vote.id(), 1);

        assertEquals(1, outcome.result().days().size());
        RoutePlanningResult.DayItinerary recalculatedDay = outcome.result().days().get(0);

        boolean visitedPreserved = recalculatedDay.stops().stream()
            .anyMatch(s -> fixture.visitedOsmId().equals(s.placeId()) && Boolean.TRUE.equals(s.isVisited()));
        assertTrue(visitedPreserved);

        boolean removedPresent = recalculatedDay.stops().stream()
            .anyMatch(s -> fixture.removableOsmId().equals(s.placeId()));
        assertFalse(removedPresent);

        Group persistedGroup = groupRepository.findById(fixture.groupId()).orElseThrow();
        assertEquals(1, persistedGroup.getCurrentRouteVersion());
    }

    private boolean isOptimizationEngineReachable() {
        try {
            URI uri = URI.create(optimizationBaseUrl);
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(uri.getHost(), port), 1500);
                return true;
            }
        } catch (Exception ex) {
            return false;
        }
    }

    private Fixture createFixture() {
        UUID userAId = persistUser("Py Recalc User A");
        UUID userBId = persistUser("Py Recalc User B");

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String visitedOsmId = "osm-py-vis-" + suffix;
        String removableOsmId = "osm-py-rem-" + suffix;
        String addCandidateOsmId = "osm-py-add-" + suffix;
        String day2OsmId = "osm-py-d2-" + suffix;

        return transactionTemplate.execute(status -> {
            LocalDate start = LocalDate.now().plusDays(5);
            GroupResponse created = groupService.createGroup(
                userAId,
                new CreateGroupRequest(
                    "Python Recalc Group",
                    null,
                    "Istanbul",
                    41.0082,
                    28.9784,
                    "Sultanahmet Hotel",
                    41.0054,
                    28.9768,
                    start,
                    start.plusDays(1),
                    LocalTime.of(9, 0),
                    LocalTime.of(20, 0),
                    "Europe/Istanbul",
                    Currency.EUR,
                    15
                )
            );
            GroupInviteResponse invite = groupInviteService.createInvite(
                userAId,
                created.id(),
                new CreateInviteRequest(48, 15)
            );
            groupInviteService.joinGroup(userBId, new JoinGroupRequest(invite.inviteCode()));

            Group group = groupRepository.findById(created.id()).orElseThrow();
            group.setCurrentRouteVersion(1);
            groupRepository.saveAndFlush(group);
            cleanableGroupIds.add(group.getId());

            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("max_budget_per_person", new BigDecimal("200.00"));
            metadata.put("currency", "EUR");
            metadata.put("timezone", "Europe/Istanbul");
            metadata.put("day_start_minute", 540);
            metadata.put("day_end_minute", 1200);
            metadata.put("transport_mode", "walking");
            metadata.put("accommodation", Map.of("name", "Sultanahmet Hotel", "lat", 41.0054, "lng", 28.9768));
            metadata.put("meal_windows", List.of());

            Itinerary itinerary = new Itinerary();
            itinerary.setGroup(group);
            itinerary.setRouteVersion(1);
            itinerary.setStatus(ItineraryStatus.ACTIVE);
            itinerary.setChangedDays(new Integer[]{1, 2});
            itinerary.setTransportMode(TransportMode.WALKING);
            itinerary.setRoutingProvider("HAVERSINE");
            itinerary.setRelaxationStageApplied(0);
            itinerary.setSolverMetadata(metadata);
            itineraryRepository.saveAndFlush(itinerary);

            ItineraryDay day1 = new ItineraryDay();
            day1.setItinerary(itinerary);
            day1.setDayNumber(1);
            day1.setPlanDate(start);
            itineraryDayRepository.saveAndFlush(day1);

            ItineraryDay day2 = new ItineraryDay();
            day2.setItinerary(itinerary);
            day2.setDayNumber(2);
            day2.setPlanDate(start.plusDays(1));
            itineraryDayRepository.saveAndFlush(day2);

            Place visitedPlace = persistPlace(visitedOsmId, "Ayasofya", 41.0086, 28.9802, new BigDecimal("25.00"));
            Place removablePlace = persistPlace(removableOsmId, "Yerebatan Sarnici", 41.0084, 28.9779, new BigDecimal("30.00"));
            Place addCandidatePlace = persistPlace(addCandidateOsmId, "Topkapi Sarayi", 41.0115, 28.9833, new BigDecimal("40.00"));
            Place day2Place = persistPlace(day2OsmId, "Galata Kulesi", 41.0256, 28.9744, new BigDecimal("50.00"));

            persistStop(day1, null, 1, ItineraryStopNodeType.START_ACCOMMODATION,
                LocalTime.of(9, 0), LocalTime.of(9, 0), 0, 0, 0, BigDecimal.ZERO, false);
            persistStop(day1, visitedPlace, 2, ItineraryStopNodeType.ATTRACTION,
                LocalTime.of(9, 15), LocalTime.of(10, 15), 60, 900, 500, new BigDecimal("25.00"), true);
            ItineraryStop removableStop = persistStop(day1, removablePlace, 3, ItineraryStopNodeType.ATTRACTION,
                LocalTime.of(10, 30), LocalTime.of(11, 30), 60, 300, 250, new BigDecimal("30.00"), false);
            persistStop(day1, null, 4, ItineraryStopNodeType.END_ACCOMMODATION,
                LocalTime.of(11, 45), LocalTime.of(11, 45), 0, 600, 450, BigDecimal.ZERO, false);

            persistStop(day2, day2Place, 1, ItineraryStopNodeType.ATTRACTION,
                LocalTime.of(10, 0), LocalTime.of(11, 0), 60, 600, 500, new BigDecimal("50.00"), false);

            persistCandidate(group, visitedPlace, new BigDecimal("25.00"), true);
            persistCandidate(group, removablePlace, new BigDecimal("30.00"), true);
            persistCandidate(group, addCandidatePlace, new BigDecimal("40.00"), false);
            persistCandidate(group, day2Place, new BigDecimal("50.00"), true);

            return new Fixture(
                group.getId(),
                userAId,
                userBId,
                visitedOsmId,
                removablePlace.getId(),
                removableStop.getId(),
                removableOsmId,
                addCandidatePlace.getId(),
                addCandidateOsmId,
                day2OsmId
            );
        });
    }

    private Place persistPlace(String osmId, String name, double lat, double lng, BigDecimal cost) {
        Place place = new Place();
        place.setOsmId(osmId);
        place.setName(name);
        place.setCategory("museum");
        place.setLocation(GEOMETRY.createPoint(new Coordinate(lng, lat)));
        place.setOpeningTime(LocalTime.of(9, 0));
        place.setClosingTime(LocalTime.of(19, 0));
        place.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        place.setDefaultVisitDurationMin(60);
        place.setEstimatedCost(cost);
        place.setCurrency(Currency.EUR);
        Place saved = placeRepository.saveAndFlush(place);
        cleanablePlaceIds.add(saved.getId());
        return saved;
    }

    private ItineraryStop persistStop(
        ItineraryDay day,
        Place place,
        int order,
        ItineraryStopNodeType nodeType,
        LocalTime arrival,
        LocalTime departure,
        int durationMin,
        int travelSec,
        int distanceMeters,
        BigDecimal cost,
        boolean visited
    ) {
        ItineraryStop stop = new ItineraryStop();
        stop.setItineraryDay(day);
        stop.setPlace(place);
        stop.setStopOrder(order);
        stop.setNodeType(nodeType);
        stop.setPlannedArrivalTime(arrival);
        stop.setPlannedDepartureTime(departure);
        stop.setVisitDurationMin(durationMin);
        stop.setTimeWindowStart(LocalTime.of(9, 0));
        stop.setTimeWindowEnd(LocalTime.of(19, 0));
        stop.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        stop.setIsSoftWindowRelaxed(false);
        stop.setTravelTimeFromPrevSec(travelSec);
        stop.setDistanceFromPrevMeters(distanceMeters);
        stop.setEstimatedCost(cost);
        stop.setIsVisited(visited);
        stop.setVisitedAt(visited ? OffsetDateTime.now() : null);
        return itineraryStopRepository.saveAndFlush(stop);
    }

    private void persistCandidate(Group group, Place place, BigDecimal cost, boolean selected) {
        TempRouteCandidate candidate = new TempRouteCandidate();
        candidate.setGroup(group);
        candidate.setPlace(place);
        candidate.setAiPriorityScore(new BigDecimal("85.00"));
        candidate.setRecommendedVisitDurationMin(60);
        candidate.setEstimatedCostPerPerson(cost);
        candidate.setIdealTimeWindowStart(LocalTime.of(9, 0));
        candidate.setIdealTimeWindowEnd(LocalTime.of(19, 0));
        candidate.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        candidate.setNodeType(ItineraryStopNodeType.ATTRACTION);
        candidate.setIsSelectedInRoute(selected);
        tempRouteCandidateRepository.saveAndFlush(candidate);
    }

    private UUID persistUser(String fullName) {
        UUID id = transactionTemplate.execute(status -> {
            User user = new User();
            user.setEmail("py-recalc-" + UUID.randomUUID() + "@example.com");
            user.setFullName(fullName);
            user.setPasswordHash("hashed-password");
            entityManager.persist(user);
            entityManager.flush();
            return user.getId();
        });
        cleanableUserIds.add(id);
        return id;
    }

    private record Fixture(
        UUID groupId,
        UUID userAId,
        UUID userBId,
        String visitedOsmId,
        UUID removablePlaceId,
        UUID removableStopId,
        String removableOsmId,
        UUID addCandidatePlaceId,
        String addCandidateOsmId,
        String day2OsmId
    ) {
    }
}