package com.tripoqus.service;

import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.service.impl.RouteVisitServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RouteVisitServiceTest {
    @Mock private GroupRepository groups;
    @Mock private ItineraryRepository itineraries;
    @Mock private ItineraryStopRepository stops;
    @Mock private GroupAccessService access;
    @Mock private RouteJobService jobs;
    @Mock private ActiveVoteQuery activeVotes;

    private final UUID actorId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();
    private final UUID itineraryId = UUID.randomUUID();
    private final UUID stopId = UUID.randomUUID();
    private Group group;
    private Itinerary itinerary;
    private ItineraryDay day;
    private ItineraryStop stop;
    private RouteVisitService service;

    @BeforeEach
    void setUp() {
        service = new RouteVisitServiceImpl(groups, itineraries, stops, access, jobs, activeVotes);
        group = new Group();
        group.setId(groupId);
        group.setCurrentRouteVersion(1);
        group.setStatus(GroupStatus.ACTIVE);
        group.setTimezone("Europe/Istanbul");
        itinerary = new Itinerary();
        itinerary.setId(itineraryId);
        itinerary.setStatus(ItineraryStatus.ACTIVE);
        day = new ItineraryDay();
        day.setPlanDate(LocalDate.now(ZoneId.of("Europe/Istanbul")));
        stop = new ItineraryStop();
        stop.setId(stopId);
        stop.setItineraryDay(day);
        stop.setNodeType(ItineraryStopNodeType.ATTRACTION);
    }

    @Test
    void shouldMarkVisitedWithoutIncreasingRouteVersion() {
        stubStop();
        service.markVisited(actorId, groupId, stopId, 1);
        assertTrue(stop.getIsVisited());
        assertNotNull(stop.getVisitedAt());
        assertEquals(1, group.getCurrentRouteVersion());
        var order = inOrder(access, groups, jobs, activeVotes, stops);
        order.verify(access).requireActiveMember(groupId, actorId);
        order.verify(groups).findActiveByIdForUpdate(groupId);
        order.verify(jobs).requireNoActiveJob(groupId);
        order.verify(activeVotes).findActive(groupId);
        order.verify(stops).saveAndFlush(stop);
    }

    @Test
    void repeatedRequestShouldKeepOriginalTimestamp() {
        stubStop();
        var original = OffsetDateTime.now().minusMinutes(15);
        stop.setIsVisited(true);
        stop.setVisitedAt(original);
        service.markVisited(actorId, groupId, stopId, 1);
        assertEquals(original, stop.getVisitedAt());
        verify(stops, never()).saveAndFlush(any());
        verifyNoInteractions(jobs, activeVotes);
    }

    @Test
    void shouldRejectNonMember() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access).requireActiveMember(groupId, actorId);
        assertRejected(HttpStatus.FORBIDDEN, 1);
        verifyNoInteractions(groups, itineraries, stops, jobs, activeVotes);
    }

    @Test
    void shouldRejectStaleVersion() {
        when(groups.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        group.setCurrentRouteVersion(2);
        assertRejected(HttpStatus.CONFLICT, 1);
        verifyNoInteractions(itineraries, stops, jobs, activeVotes);
    }

    @Test
    void shouldRejectStopOutsideCurrentItinerary() {
        stubItinerary();
        assertRejected(HttpStatus.NOT_FOUND, 1);
        verify(stops).findByIdAndItineraryDay_Itinerary_Id(stopId, itineraryId);
        verify(stops, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectFutureStop() {
        stubStop();
        day.setPlanDate(day.getPlanDate().plusDays(1));
        assertRejected(HttpStatus.CONFLICT, 1);
        verify(stops, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectAccommodation() {
        stubStop();
        stop.setNodeType(ItineraryStopNodeType.START_ACCOMMODATION);
        assertRejected(HttpStatus.BAD_REQUEST, 1);
        verify(stops, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectClosedGroup() {
        stubStop();
        group.setStatus(GroupStatus.CLOSED);
        assertRejected(HttpStatus.CONFLICT, 1);
        verify(stops, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectActiveJob() {
        stubStop();
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT))
                .when(jobs).requireNoActiveJob(groupId);
        assertRejected(HttpStatus.CONFLICT, 1);
        verifyNoInteractions(activeVotes);
        verify(stops, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectActiveVote() {
        stubStop();
        when(activeVotes.findActive(groupId)).thenReturn(Optional.of(new ActiveVoteQuery.Summary(
                UUID.randomUUID(), 1, 1, 2, 0, 0, OffsetDateTime.now().plusMinutes(5))));
        assertRejected(HttpStatus.CONFLICT, 1);
        verify(stops, never()).saveAndFlush(any());
    }

    private void assertRejected(HttpStatus expected, int version) {
        var error = assertThrows(ResponseStatusException.class,
                () -> service.markVisited(actorId, groupId, stopId, version));
        assertEquals(expected, error.getStatusCode());
        assertFalse(stop.getIsVisited());
    }

    private void stubItinerary() {
        when(groups.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 1))
                .thenReturn(Optional.of(itinerary));
    }

    private void stubStop() {
        stubItinerary();
        when(stops.findByIdAndItineraryDay_Itinerary_Id(stopId, itineraryId))
                .thenReturn(Optional.of(stop));
    }
}
