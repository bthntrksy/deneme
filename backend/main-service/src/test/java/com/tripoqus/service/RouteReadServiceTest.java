package com.tripoqus.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.cache.RouteReadCache;
import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.impl.RouteReadServiceImpl;

@ExtendWith(MockitoExtension.class)
class RouteReadServiceTest {
        @Mock
        private GroupRepository groups;
        @Mock
        private GroupAccessService access;
        @Mock
        private ItineraryRepository itineraries;
        @Mock
        private ItineraryDayRepository days;
        @Mock
        private ItineraryStopRepository stops;
        @Mock
        private TempRouteCandidateRepository candidates;
        @Mock
        private RouteGenerationJobRepository jobs;
        @Mock
        private ActiveVoteQuery activeVotes;
        @Mock
        private RouteReadCache routeCache;

        private final UUID actorId = UUID.randomUUID();
        private final UUID groupId = UUID.randomUUID();
        private Group group;
        private Itinerary itinerary;
        private ItineraryDay day;
        private RouteReadService service;

        @BeforeEach
        void setUp() {
                service = new RouteReadServiceImpl(groups, access, itineraries, days, stops,
                                candidates, jobs, activeVotes, routeCache);
                // Existing tests exercise the database loader as on a cache miss.
                lenient().when(routeCache.getDays(any(), any(), anyList(), any()))
                                .thenAnswer(call -> call.<Supplier<List<ItineraryDayResponse>>>getArgument(3).get());
                lenient().when(routeCache.getDay(any(), any(), anyInt(), anyList(), any()))
                                .thenAnswer(call -> call.<Supplier<ItineraryDayResponse>>getArgument(4).get());
                group = new Group();
                group.setId(groupId);
                group.setCurrentRouteVersion(3);
                group.setStartDate(LocalDate.of(2027, 6, 1));
                group.setEndDate(group.getStartDate().plusDays(2));
                group.setBaseCurrency(Currency.TRY);
                itinerary = version(3, 2);
                itinerary.setGroup(group);
                itinerary.setSolverMetadata(Map.of(
                                "currency", "TRY", "timezone", "Europe/Istanbul",
                                "max_budget_per_person", new BigDecimal("500.00"),
                                "day_details", Map.of("1", Map.of(
                                                "polyline_source", "STRAIGHT_LINE", "distance_source", "HAVERSINE",
                                                "stop_snapshots", Map.of("1", Map.of("name", "Original Museum",
                                                                "lat", 36.9, "lng", 30.72))))));
                day = new ItineraryDay();
                day.setId(UUID.randomUUID());
                day.setItinerary(itinerary);
                day.setDayNumber(1);
                day.setPlanDate(group.getStartDate());
                day.setEncodedPolyline("test-polyline");
                day.setTotalDistanceMeters(1000);
                day.setTotalTravelTimeSec(600);
        }

        @Test
        void shouldReturnRouteWithSnapshotAndVisitInformation() {
                stubRoute();
                when(days.findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId()))
                                .thenReturn(List.of(day));
                var stop = attraction();
                var visitedAt = OffsetDateTime.now();
                stop.setIsVisited(true);
                stop.setVisitedAt(visitedAt);
                when(stops.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()))
                                .thenReturn(List.of(stop));
                when(stops.findVisitedStops(groupId, 3, ItineraryStatus.ACTIVE))
                                .thenReturn(List.of(stop));
                var failed = new RouteGenerationJob();
                failed.setStatus(RouteGenerationJobStatus.FAILED);
                when(jobs.findFirstByGroup_IdAndStatusInOrderByCreatedAtDescIdDesc(groupId,
                                List.of(RouteGenerationJobStatus.COMPLETED, RouteGenerationJobStatus.FAILED)))
                                .thenReturn(Optional.of(failed));
                var response = service.getCurrentRoute(actorId, groupId);
                assertEquals(3, response.routeVersion());
                assertTrue(response.stale());
                assertEquals(new BigDecimal("500.00"), response.maxBudgetPerPerson());
                assertEquals(new BigDecimal("100.00"), response.estimatedCostPerPerson());
                assertEquals(List.of(2), response.changedDays());
                var savedDay = response.days().get(0);
                assertEquals("STRAIGHT_LINE", savedDay.polylineSource());
                assertEquals("HAVERSINE", savedDay.distanceSource());
                assertEquals("test-polyline", savedDay.encodedPolyline());
                var savedStop = savedDay.stops().get(0);
                assertEquals("Original Museum", savedStop.name());
                assertEquals(stop.getPlace().getId(), savedStop.placeId());
                assertEquals(36.9, savedStop.latitude(), 0.000001);
                assertEquals(30.72, savedStop.longitude(), 0.000001);
                assertEquals(1440, savedStop.timeWindowEndMinute());
                assertTrue(savedStop.isVisited());
                assertEquals(visitedAt, savedStop.visitedAt());
                verify(routeCache).getDays(eq(groupId), eq(itinerary.getId()),
                                eq(List.of(new RouteSyncResponse.VisitedStop(stop.getId(),
                                                stop.getPlace().getId(), 1, visitedAt))), any());
                verify(access).requireActiveMember(groupId, actorId);
        }

        @Test
        void shouldReadOnlyRequestedDay() {
                stubRoute();
                when(days.findByItinerary_IdAndDayNumber(itinerary.getId(), 1))
                                .thenReturn(Optional.of(day));
                when(stops.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()))
                                .thenReturn(List.of(attraction()));
                assertEquals(1, service.getDay(actorId, groupId, 1).dayNumber());
                verify(days, never()).findAllByItinerary_IdOrderByDayNumberAsc(any());
        }

        @Test
        void shouldRejectOutOfRangeDay() {
                stubGroup();
                assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                                () -> service.getDay(actorId, groupId, 4)).getStatusCode());
                verifyNoInteractions(itineraries, days, stops);
        }

        @Test
        void shouldReturnNotFoundBeforeFirstRoute() {
                group.setCurrentRouteVersion(0);
                stubGroup();
                assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                                () -> service.getCurrentRoute(actorId, groupId)).getStatusCode());
                assertTrue(service.getCandidates(actorId, groupId).isEmpty());
                verifyNoInteractions(itineraries, candidates);
        }

        @Test
        void shouldNotReadDataWithoutMembership() {
                doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                                .when(access).requireActiveMember(groupId, actorId);
                assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                                () -> service.getCurrentRoute(actorId, groupId)).getStatusCode());
                verifyNoInteractions(groups, itineraries, days, stops, candidates, jobs, activeVotes, routeCache);
        }

        @Test
        void shouldUseGroupCandidateCostAndCurrencyNotGlobalPlaceCost() {
                stubRoute();
                var candidate = new TempRouteCandidate();
                candidate.setId(UUID.randomUUID());
                candidate.setPlace(attraction().getPlace());
                candidate.setRecommendedVisitDurationMin(75);
                candidate.setEstimatedCostPerPerson(new BigDecimal("250.00"));
                candidate.setHoursConfidence(HoursConfidence.VERIFIED);
                candidate.setIdealTimeWindowEnd(LocalTime.of(23, 59, 59));
                when(candidates.findAllByGroup_Id(groupId)).thenReturn(List.of(candidate));
                var response = service.getCandidates(actorId, groupId).get(0);
                assertEquals(Currency.TRY, response.currency());
                assertEquals(new BigDecimal("250.00"), response.estimatedCostPerPerson());
                assertEquals(75, response.recommendedVisitDurationMin());
                assertEquals(1440, response.idealTimeWindowEndMinute());
        }

        @Test
        void shouldMergeMissedVersionsAndReturnActiveVote() {
                stubGroup();
                UUID voteId = UUID.randomUUID();
                when(activeVotes.findActive(groupId)).thenReturn(Optional.of(new ActiveVoteQuery.Summary(
                                voteId, 3, 2, 3, 1, 0, OffsetDateTime.now().plusMinutes(5))));
                when(itineraries.findAllByGroup_IdAndRouteVersionGreaterThanAndRouteVersionLessThanEqualAndIsDeletedFalseOrderByRouteVersionAsc(
                                groupId, 1, 3))
                                .thenReturn(List.of(version(2, 3, 1), version(3, 2, 3)));
                RouteSyncResponse response = service.sync(actorId, groupId, 1);
                assertTrue(response.changed());
                assertEquals(3, response.routeVersion());
                assertEquals(List.of(1, 2, 3), response.changedDays());
                assertEquals(voteId, response.activeVote().voteId());
                verifyNoInteractions(days);
                verify(stops).findVisitedStops(groupId, 3, ItineraryStatus.ACTIVE);
        }

        @Test
        void shouldReturnActiveVoteEvenIfVersionUnchanged() {
                stubGroup();
                UUID voteId = UUID.randomUUID();
                when(activeVotes.findActive(groupId)).thenReturn(Optional.of(new ActiveVoteQuery.Summary(
                                voteId, 3, 1, 3, 1, 0, OffsetDateTime.now().plusMinutes(5))));
                var response = service.sync(actorId, groupId, 3);
                assertFalse(response.changed());
                assertTrue(response.changedDays().isEmpty());
                assertEquals(voteId, response.activeVote().voteId());
                verifyNoInteractions(itineraries, days);
                verify(stops).findVisitedStops(groupId, 3, ItineraryStatus.ACTIVE);
        }

        @Test
        void shouldReturnVisitSnapshotEvenIfVersionUnchanged() {
                stubGroup();
                var visited = attraction();
                var visitedAt = OffsetDateTime.now();
                visited.setIsVisited(true);
                visited.setVisitedAt(visitedAt);
                when(stops.findVisitedStops(groupId, 3, ItineraryStatus.ACTIVE))
                                .thenReturn(List.of(visited));
                var response = service.sync(actorId, groupId, 3);
                assertFalse(response.changed());
                assertTrue(response.changedDays().isEmpty());
                assertEquals(List.of(new RouteSyncResponse.VisitedStop(visited.getId(),
                                visited.getPlace().getId(), 1, visitedAt)), response.visitedStops());
                verifyNoInteractions(itineraries, days);
        }

        @Test
        void shouldReturnEmptyVisitSnapshotBeforeFirstRoute() {
                group.setCurrentRouteVersion(0);
                stubGroup();
                var response = service.sync(actorId, groupId, 0);
                assertFalse(response.changed());
                assertTrue(response.visitedStops().isEmpty());
                verifyNoInteractions(itineraries, days, stops);
        }

        @Test
        void shouldRejectFutureAndNegativeVersions() {
                stubGroup();
                assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                                () -> service.sync(actorId, groupId, 4)).getStatusCode());
                assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                                () -> service.sync(actorId, groupId, -1)).getStatusCode());
                verifyNoInteractions(itineraries, activeVotes);
        }

        @Test
        void shouldRejectMissingVersionHistory() {
                stubGroup();
                when(itineraries.findAllByGroup_IdAndRouteVersionGreaterThanAndRouteVersionLessThanEqualAndIsDeletedFalseOrderByRouteVersionAsc(
                                groupId, 1, 3))
                                .thenReturn(List.of(version(3, 2)));
                assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                                () -> service.sync(actorId, groupId, 1)).getStatusCode());
        }

        @Test
        void shouldUseCachedRouteDaysButReadLatestJobStatus() {
                stubRoute();
                var cached = new ItineraryDayResponse(day.getId(), 1, day.getPlanDate(),
                                "cached-polyline", "STRAIGHT_LINE", "HAVERSINE", 1000, 600,
                                new BigDecimal("100.00"), List.of());
                // doReturn avoids invoking the default loader stub while configuring this hit.
                org.mockito.Mockito.doReturn(List.of(cached)).when(routeCache)
                                .getDays(eq(groupId), eq(itinerary.getId()), eq(List.of()), any());
                var failed = new RouteGenerationJob();
                failed.setStatus(RouteGenerationJobStatus.FAILED);
                when(jobs.findFirstByGroup_IdAndStatusInOrderByCreatedAtDescIdDesc(groupId,
                                List.of(RouteGenerationJobStatus.COMPLETED, RouteGenerationJobStatus.FAILED)))
                                .thenReturn(Optional.of(failed));

                var response = service.getCurrentRoute(actorId, groupId);
                assertEquals(List.of(cached), response.days());
                assertTrue(response.stale());
                verifyNoInteractions(days);
                verify(stops).findVisitedStops(groupId, 3, ItineraryStatus.ACTIVE);
                verify(stops, never()).findAllByItineraryDay_IdOrderByStopOrderAsc(any());
        }

        @Test
        void shouldUseCachedSingleDayWithoutReloadingStops() {
                stubRoute();
                var cached = new ItineraryDayResponse(day.getId(), 1, day.getPlanDate(),
                                "cached-polyline", "STRAIGHT_LINE", "HAVERSINE", 1000, 600,
                                BigDecimal.ZERO, List.of());
                org.mockito.Mockito.doReturn(cached).when(routeCache)
                                .getDay(eq(groupId), eq(itinerary.getId()), eq(1), eq(List.of()), any());

                assertEquals(cached, service.getDay(actorId, groupId, 1));
                verifyNoInteractions(days);
                verify(stops, never()).findAllByItineraryDay_IdOrderByStopOrderAsc(any());
        }

        private void stubGroup() {
                when(groups.findActiveById(groupId)).thenReturn(Optional.of(group));
        }

        private void stubRoute() {
                stubGroup();
                when(itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 3))
                                .thenReturn(Optional.of(itinerary));
        }

        private Itinerary version(int number, Integer... changed) {
                var version = new Itinerary();
                version.setId(UUID.randomUUID());
                version.setRouteVersion(number);
                version.setChangedDays(changed);
                return version;
        }

        private ItineraryStop attraction() {
                var place = new Place();
                place.setId(UUID.randomUUID());
                place.setName("Updated common name");
                place.setCategory("museum");
                place.setLocation(new GeometryFactory().createPoint(new Coordinate(30.70, 36.80)));
                place.setCurrency(Currency.EUR);
                place.setEstimatedCost(new BigDecimal("9.00"));
                var stop = new ItineraryStop();
                stop.setId(UUID.randomUUID());
                stop.setItineraryDay(day);
                stop.setPlace(place);
                stop.setStopOrder(1);
                stop.setNodeType(ItineraryStopNodeType.ATTRACTION);
                stop.setPlannedArrivalTime(LocalTime.of(9, 0));
                stop.setPlannedDepartureTime(LocalTime.of(10, 0));
                stop.setVisitDurationMin(60);
                stop.setTimeWindowEnd(LocalTime.of(23, 59, 59));
                stop.setEstimatedCost(new BigDecimal("100.00"));
                return stop;
        }
}
