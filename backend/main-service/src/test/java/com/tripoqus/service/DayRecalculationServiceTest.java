package com.tripoqus.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.Mock;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DayRecalculationRequest;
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
import com.tripoqus.service.impl.DayRecalculationServiceImpl;

@ExtendWith(MockitoExtension.class)
class DayRecalculationServiceTest {

    private static final GeometryFactory GEOMETRY = new GeometryFactory(new PrecisionModel(), 4326);

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private VoteRepository voteRepository;

    @Mock
    private ItineraryRepository itineraryRepository;

    @Mock
    private ItineraryDayRepository itineraryDayRepository;

    @Mock
    private ItineraryStopRepository itineraryStopRepository;

    @Mock
    private TempRouteCandidateRepository tempRouteCandidateRepository;

    @Mock
    private OptimizationEngineClient optimizationEngineClient;

    @Mock
    private PlatformTransactionManager transactionManager;

    private DayRecalculationService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        Clock fixedClock = Clock.fixed(Instant.parse("2026-07-10T09:00:00Z"), ZoneOffset.UTC);
        service = new DayRecalculationServiceImpl(
            groupRepository,
            voteRepository,
            itineraryRepository,
            itineraryDayRepository,
            itineraryStopRepository,
            tempRouteCandidateRepository,
            optimizationEngineClient,
            transactionManager,
            fixedClock
        );
    }

    @Test
    void recalculateAddPlaceShouldSendOnlyTargetDayCandidatesAndPreservedVisitedStops() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate day1Date = LocalDate.of(2026, 7, 10);
        LocalDate day2Date = LocalDate.of(2026, 7, 11);

        Group group = buildGroup(groupId, 1, day1Date, day2Date, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(new BigDecimal("500.00")));
        ItineraryDay day1 = buildDay(itinerary, 1, day1Date);
        ItineraryDay day2 = buildDay(itinerary, 2, day2Date);

        Place visitedPlace = buildPlace("osm-visited", "Visited Museum");
        Place remainingPlace = buildPlace("osm-rem", "Remaining Park");
        Place otherDayPlace = buildPlace("osm-day2", "Day 2 Tower");
        Place addedPlace = buildPlace("osm-new", "New Gallery");

        ItineraryStop visitedStop = buildStop(
            day1, visitedPlace, 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(8, 0), LocalTime.of(8, 45), true, new BigDecimal("50.00")
        );
        ItineraryStop remainingStop = buildStop(
            day1, remainingPlace, 2, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("70.00")
        );
        ItineraryStop day2Stop = buildStop(
            day2, otherDayPlace, 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("150.00")
        );

        TempRouteCandidate addedCandidate = buildCandidate(group, addedPlace, new BigDecimal("80.00"));
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, addedPlace, null);

        stubSnapshot(group, vote, itinerary, List.of(day1, day2),
            Map.of(1, List.of(visitedStop, remainingStop), 2, List.of(day2Stop)),
            List.of(addedCandidate));

        RoutePlanningResult mockResult = singleDayResult(
            1,
            List.of(
                scheduledStop(1, null, "Hotel", ItineraryStopNodeType.START_ACCOMMODATION, 540, 540, false, BigDecimal.ZERO),
                scheduledStop(2, "osm-visited", "Visited Museum", ItineraryStopNodeType.ATTRACTION, 480, 525, true, new BigDecimal("50.00")),
                scheduledStop(3, "osm-new", "New Gallery", ItineraryStopNodeType.ATTRACTION, 600, 660, false, new BigDecimal("80.00")),
                scheduledStop(4, null, "Hotel", ItineraryStopNodeType.END_ACCOMMODATION, 680, 680, false, BigDecimal.ZERO)
            )
        );
        when(optimizationEngineClient.recalculateDay(any())).thenReturn(mockResult);

        DayRecalculationOutcome outcome = service.recalculate(groupId, voteId, 1);

        ArgumentCaptor<DayRecalculationRequest> reqCaptor = ArgumentCaptor.forClass(DayRecalculationRequest.class);
        verify(optimizationEngineClient).recalculateDay(reqCaptor.capture());

        DayRecalculationRequest sent = reqCaptor.getValue();
        assertEquals(1, sent.dayNumber());
        assertEquals(540, sent.currentMinute());
        assertEquals(1, sent.visitedStops().size());
        assertEquals("osm-visited", sent.visitedStops().get(0).placeId());
        assertEquals(List.of("osm-rem", "osm-new"), sent.places().stream().map(p -> p.placeId()).toList());
        // dayCap = tripCap (500) - day2 (150) = 350; visited (50) is NOT subtracted again
        assertEquals(0, new BigDecimal("350.00").compareTo(sent.maxBudgetPerPerson()));
        assertSame(sent, outcome.request());
        assertSame(mockResult, outcome.result());
        verifyNoMoreInteractions(groupRepository, voteRepository, itineraryRepository,
            itineraryDayRepository, itineraryStopRepository, tempRouteCandidateRepository);
    }

    @Test
    void budgetCapExactBoundaryShouldSucceed() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate d1 = LocalDate.of(2026, 7, 12);
        LocalDate d2 = LocalDate.of(2026, 7, 13);

        Group group = buildGroup(groupId, 1, d1, d2, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(new BigDecimal("250.00")));
        ItineraryDay day1 = buildDay(itinerary, 1, d1);
        ItineraryDay day2 = buildDay(itinerary, 2, d2);

        Place added = buildPlace("osm-new", "Gallery");
        ItineraryStop day2Stop = buildStop(
            day2, buildPlace("osm-d2", "D2"), 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("100.00")
        );
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, added, null);

        stubSnapshot(group, vote, itinerary, List.of(day1, day2),
            Map.of(1, List.of(), 2, List.of(day2Stop)),
            List.of(buildCandidate(group, added, new BigDecimal("150.00"))));

        when(optimizationEngineClient.recalculateDay(any())).thenReturn(singleDayResult(
            1,
            List.of(
                scheduledStop(1, null, "Hotel", ItineraryStopNodeType.START_ACCOMMODATION, 540, 540, false, BigDecimal.ZERO),
                scheduledStop(2, "osm-new", "Gallery", ItineraryStopNodeType.ATTRACTION, 600, 660, false, new BigDecimal("150.00")),
                scheduledStop(3, null, "Hotel", ItineraryStopNodeType.END_ACCOMMODATION, 680, 680, false, BigDecimal.ZERO)
            )
        ));

        DayRecalculationOutcome outcome = service.recalculate(groupId, voteId, 1);
        assertEquals(0, new BigDecimal("150.00").compareTo(outcome.request().maxBudgetPerPerson()));
    }

    @Test
    void budgetCapNegativeRemainingShouldFailBeforeCallingClient() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate d1 = LocalDate.of(2026, 7, 12);
        LocalDate d2 = LocalDate.of(2026, 7, 13);

        Group group = buildGroup(groupId, 1, d1, d2, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(new BigDecimal("100.00")));
        ItineraryDay day1 = buildDay(itinerary, 1, d1);
        ItineraryDay day2 = buildDay(itinerary, 2, d2);

        Place added = buildPlace("osm-new", "Gallery");
        ItineraryStop day2Stop = buildStop(
            day2, buildPlace("osm-d2", "D2"), 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("150.00")
        );
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, added, null);

        stubSnapshot(group, vote, itinerary, List.of(day1, day2),
            Map.of(1, List.of(), 2, List.of(day2Stop)),
            List.of(buildCandidate(group, added, new BigDecimal("20.00"))));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> service.recalculate(groupId, voteId, 1)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(optimizationEngineClient);
    }

    @Test
    void budgetCapExceededByVisitedStopsShouldFailBeforeCallingClient() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate d1 = LocalDate.of(2026, 7, 10);
        LocalDate d2 = LocalDate.of(2026, 7, 11);

        Group group = buildGroup(groupId, 1, d1, d2, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(new BigDecimal("200.00")));
        ItineraryDay day1 = buildDay(itinerary, 1, d1);
        ItineraryDay day2 = buildDay(itinerary, 2, d2);

        Place added = buildPlace("osm-new", "Gallery");
        ItineraryStop visitedExpensive = buildStop(
            day1, buildPlace("osm-v", "Expensive"), 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(8, 0), LocalTime.of(8, 45), true, new BigDecimal("180.00")
        );
        ItineraryStop day2Stop = buildStop(
            day2, buildPlace("osm-d2", "D2"), 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("100.00")
        );
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, added, null);

        stubSnapshot(group, vote, itinerary, List.of(day1, day2),
            Map.of(1, List.of(visitedExpensive), 2, List.of(day2Stop)),
            List.of(buildCandidate(group, added, new BigDecimal("20.00"))));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> service.recalculate(groupId, voteId, 1)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(optimizationEngineClient);
    }

    @Test
    void budgetCapOverflowInResultShouldBeReportedAsFailureWhenClientReturnsOverCap() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate d1 = LocalDate.of(2026, 7, 12);

        Group group = buildGroup(groupId, 1, d1, d1, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(new BigDecimal("100.00")));
        ItineraryDay day1 = buildDay(itinerary, 1, d1);

        Place added = buildPlace("osm-new", "Gallery");
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, added, null);

        stubSnapshot(group, vote, itinerary, List.of(day1),
            Map.of(1, List.of()),
            List.of(buildCandidate(group, added, new BigDecimal("120.00"))));

        when(optimizationEngineClient.recalculateDay(any())).thenReturn(singleDayResult(
            1,
            List.of(
                scheduledStop(1, null, "Hotel", ItineraryStopNodeType.START_ACCOMMODATION, 540, 540, false, BigDecimal.ZERO),
                scheduledStop(2, "osm-other", "Other", ItineraryStopNodeType.ATTRACTION, 600, 660, false, new BigDecimal("50.00")),
                scheduledStop(3, null, "Hotel", ItineraryStopNodeType.END_ACCOMMODATION, 680, 680, false, BigDecimal.ZERO)
            )
        ));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> service.recalculate(groupId, voteId, 1)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void recalculateRemovePlaceShouldRejectIfRemovedPlaceReturnedInResult() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate d1 = LocalDate.of(2026, 7, 12);

        Group group = buildGroup(groupId, 1, d1, d1, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(null));
        ItineraryDay day1 = buildDay(itinerary, 1, d1);

        Place targetPlace = buildPlace("osm-rm", "Remove Me");
        ItineraryStop targetStop = buildStop(
            day1, targetPlace, 1, ItineraryStopNodeType.ATTRACTION,
            LocalTime.of(10, 0), LocalTime.of(11, 0), false, new BigDecimal("20.00")
        );
        Vote vote = buildVote(voteId, group, itinerary, 1, 1, VoteType.REMOVE_PLACE, targetPlace, targetStop);

        stubSnapshot(group, vote, itinerary, List.of(day1),
            Map.of(1, List.of(targetStop)),
            List.of());

        when(optimizationEngineClient.recalculateDay(any())).thenReturn(singleDayResult(
            1,
            List.of(
                scheduledStop(1, null, "Hotel", ItineraryStopNodeType.START_ACCOMMODATION, 540, 540, false, BigDecimal.ZERO),
                scheduledStop(2, "osm-rm", "Remove Me", ItineraryStopNodeType.ATTRACTION, 600, 660, false, new BigDecimal("20.00")),
                scheduledStop(3, null, "Hotel", ItineraryStopNodeType.END_ACCOMMODATION, 680, 680, false, BigDecimal.ZERO)
            )
        ));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> service.recalculate(groupId, voteId, 1)
        );
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
    }

    @Test
    void recalculateShouldRejectPastDayAndSetNullCurrentMinuteForFutureDay() {
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        LocalDate pastDate = LocalDate.of(2026, 7, 9);
        LocalDate futureDate = LocalDate.of(2026, 7, 15);

        Group group = buildGroup(groupId, 1, pastDate, futureDate, "UTC");
        Itinerary itinerary = buildItinerary(group, 1, metadataWithBudget(null));
        ItineraryDay day1 = buildDay(itinerary, 1, pastDate);
        ItineraryDay day2 = buildDay(itinerary, 2, futureDate);

        Place added = buildPlace("osm-new", "Gallery");
        Vote pastVote = buildVote(voteId, group, itinerary, 1, 1, VoteType.ADD_PLACE, added, null);

        stubSnapshot(group, pastVote, itinerary, List.of(day1, day2),
            Map.of(1, List.of(), 2, List.of()),
            List.of(buildCandidate(group, added, BigDecimal.ZERO)));

        ResponseStatusException pastEx = assertThrows(
            ResponseStatusException.class,
            () -> service.recalculate(groupId, voteId, 1)
        );
        assertEquals(HttpStatus.CONFLICT, pastEx.getStatusCode());

        UUID futureVoteId = UUID.randomUUID();
        Vote futureVote = buildVote(futureVoteId, group, itinerary, 1, 2, VoteType.ADD_PLACE, added, null);
        when(voteRepository.findById(futureVoteId)).thenReturn(Optional.of(futureVote));
        when(optimizationEngineClient.recalculateDay(any())).thenReturn(singleDayResult(
            2,
            List.of(
                scheduledStop(1, null, "Hotel", ItineraryStopNodeType.START_ACCOMMODATION, 540, 540, false, BigDecimal.ZERO),
                scheduledStop(2, "osm-new", "Gallery", ItineraryStopNodeType.ATTRACTION, 600, 660, false, BigDecimal.ZERO),
                scheduledStop(3, null, "Hotel", ItineraryStopNodeType.END_ACCOMMODATION, 680, 680, false, BigDecimal.ZERO)
            )
        ));

        DayRecalculationOutcome futureOutcome = service.recalculate(groupId, futureVoteId, 1);
        assertNull(futureOutcome.request().currentMinute());
        assertNull(futureOutcome.request().maxBudgetPerPerson());
    }

    private void stubSnapshot(
        Group group,
        Vote vote,
        Itinerary itinerary,
        List<ItineraryDay> days,
        Map<Integer, List<ItineraryStop>> stopsByDay,
        List<TempRouteCandidate> candidates
    ) {
        when(groupRepository.findActiveById(group.getId())).thenReturn(Optional.of(group));
        when(voteRepository.findById(vote.getId())).thenReturn(Optional.of(vote));
        when(itineraryRepository.findByGroup_IdAndRouteVersionAndIsDeletedFalse(group.getId(), group.getCurrentRouteVersion()))
            .thenReturn(Optional.of(itinerary));
        when(itineraryDayRepository.findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId())).thenReturn(days);
        for (ItineraryDay day : days) {
            when(itineraryStopRepository.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()))
                .thenReturn(stopsByDay.getOrDefault(day.getDayNumber(), List.of()));
        }
        when(tempRouteCandidateRepository.findAllByGroup_Id(group.getId())).thenReturn(candidates);
    }

    private Map<String, Object> metadataWithBudget(BigDecimal budget) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("max_budget_per_person", budget);
        meta.put("day_start_minute", 540);
        meta.put("day_end_minute", 1200);
        meta.put("timezone", "UTC");
        meta.put("transport_mode", "walking");
        meta.put("accommodation", Map.of("name", "Hotel", "lat", 41.0, "lng", 29.0));
        meta.put("meal_windows", List.of());
        return meta;
    }

    private RoutePlanningResult singleDayResult(int day, List<RoutePlanningResult.ScheduledStop> stops) {
        return new RoutePlanningResult(
            List.of(new RoutePlanningResult.DayItinerary(
                day, 0, 10, 1.0,
                RoutePlanningResult.DistanceSource.HAVERSINE,
                new RoutePlanningResult.Coordinate(41.0, 29.0),
                "poly", RoutePlanningResult.PolylineSource.STRAIGHT_LINE,
                stops
            )),
            0, List.of(), List.of(), List.of()
        );
    }

    private RoutePlanningResult.ScheduledStop scheduledStop(
        int order, String placeId, String name, ItineraryStopNodeType type,
        int arr, int dep, boolean visited, BigDecimal cost
    ) {
        return new RoutePlanningResult.ScheduledStop(
            order, placeId, name, type, 41.0, 29.0, arr, dep, 0, 0.0,
            540, 1200, false, visited, HoursConfidence.SOURCE_PROVIDED, cost
        );
    }

    private Group buildGroup(UUID id, int version, LocalDate start, LocalDate end, String tz) {
        Group g = new Group();
        g.setId(id);
        g.setStatus(GroupStatus.ACTIVE);
        g.setCurrentRouteVersion(version);
        g.setStartDate(start);
        g.setEndDate(end);
        g.setDailyStartTime(LocalTime.of(9, 0));
        g.setDailyEndTime(LocalTime.of(20, 0));
        g.setTimezone(tz);
        g.setAccommodationName("Hotel");
        g.setAccommodationLocation(GEOMETRY.createPoint(new Coordinate(29.0, 41.0)));
        return g;
    }

    private Itinerary buildItinerary(Group group, int version, Map<String, Object> metadata) {
        Itinerary it = new Itinerary();
        it.setId(UUID.randomUUID());
        it.setGroup(group);
        it.setRouteVersion(version);
        it.setStatus(ItineraryStatus.ACTIVE);
        it.setTransportMode(TransportMode.WALKING);
        it.setSolverMetadata(metadata);
        return it;
    }

    private ItineraryDay buildDay(Itinerary itinerary, int dayNumber, LocalDate planDate) {
        ItineraryDay d = new ItineraryDay();
        d.setId(UUID.randomUUID());
        d.setItinerary(itinerary);
        d.setDayNumber(dayNumber);
        d.setPlanDate(planDate);
        return d;
    }

    private Place buildPlace(String osmId, String name) {
        Place p = new Place();
        p.setId(UUID.randomUUID());
        p.setOsmId(osmId);
        p.setName(name);
        p.setLocation(GEOMETRY.createPoint(new Coordinate(29.0, 41.0)));
        p.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        p.setDefaultVisitDurationMin(60);
        return p;
    }

    private ItineraryStop buildStop(
        ItineraryDay day, Place place, int order, ItineraryStopNodeType type,
        LocalTime arr, LocalTime dep, boolean visited, BigDecimal cost
    ) {
        ItineraryStop s = new ItineraryStop();
        s.setId(UUID.randomUUID());
        s.setItineraryDay(day);
        s.setPlace(place);
        s.setStopOrder(order);
        s.setNodeType(type);
        s.setPlannedArrivalTime(arr);
        s.setPlannedDepartureTime(dep);
        s.setVisitDurationMin(60);
        s.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        s.setEstimatedCost(cost);
        s.setIsVisited(visited);
        return s;
    }

    private TempRouteCandidate buildCandidate(Group group, Place place, BigDecimal cost) {
        TempRouteCandidate c = new TempRouteCandidate();
        c.setId(UUID.randomUUID());
        c.setGroup(group);
        c.setPlace(place);
        c.setNodeType(ItineraryStopNodeType.ATTRACTION);
        c.setRecommendedVisitDurationMin(60);
        c.setEstimatedCostPerPerson(cost);
        c.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        c.setAiPriorityScore(new BigDecimal("60.00"));
        return c;
    }

    private Vote buildVote(
        UUID id, Group group, Itinerary itinerary, int version, int dayNumber,
        VoteType type, Place targetPlace, ItineraryStop targetStop
    ) {
        Vote v = new Vote();
        v.setId(id);
        v.setGroup(group);
        v.setItinerary(itinerary);
        v.setBaseRouteVersion(version);
        v.setDayNumber(dayNumber);
        v.setVoteType(type);
        v.setTargetPlace(targetPlace);
        v.setTargetStop(targetStop);
        v.setStatus(VoteStatus.APPROVED);
        return v;
    }
}