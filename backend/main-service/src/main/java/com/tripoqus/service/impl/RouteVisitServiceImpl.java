package com.tripoqus.service.impl;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.service.ActiveVoteQuery;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteVisitService;

@Service
public class RouteVisitServiceImpl implements RouteVisitService {

    private final GroupRepository groups;
    private final ItineraryRepository itineraries;
    private final ItineraryStopRepository stops;
    private final GroupAccessService access;
    private final RouteJobService jobs;
    private final ActiveVoteQuery activeVotes;

    public RouteVisitServiceImpl(GroupRepository groups,
            ItineraryRepository itineraries,
            ItineraryStopRepository stops,
            GroupAccessService access,
            RouteJobService jobs,
            ActiveVoteQuery activeVotes) {
        this.groups = groups;
        this.itineraries = itineraries;
        this.stops = stops;
        this.access = access;
        this.jobs = jobs;
        this.activeVotes = activeVotes;
    }

    @Override
    @Transactional
    public void markVisited(UUID actorUserId, UUID groupId, UUID stopId, int baseRouteVersion) {
        access.requireActiveMember(groupId, actorUserId);
        if (baseRouteVersion < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid route version");
        }

        // Same group lock as voting, job reservation and route publication.
        Group group = groups.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> notFound("Group not found"));
        if (group.getCurrentRouteVersion() != baseRouteVersion) {
            throw conflict("Route version has changed");
        }

        Itinerary itinerary = itineraries
                .findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, baseRouteVersion)
                .filter(it -> it.getStatus() == ItineraryStatus.ACTIVE)
                .orElseThrow(() -> notFound("Current itinerary not found"));

        ItineraryStop stop = stops.findByIdAndItineraryDay_Itinerary_Id(stopId, itinerary.getId())
                .orElseThrow(() -> notFound("Stop not found in current route"));
        if (stop.getNodeType() != ItineraryStopNodeType.ATTRACTION
                && stop.getNodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only places can be marked visited");
        }

        // Repeated PUT requests do not change the original timestamp.
        if (Boolean.TRUE.equals(stop.getIsVisited())) {
            return;
        }
        if (group.getStatus() != GroupStatus.PLANNING && group.getStatus() != GroupStatus.ACTIVE) {
            throw conflict("Group is not open for route visits");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneId.of(group.getTimezone()));
        if (stop.getItineraryDay().getPlanDate().isAfter(now.toLocalDate())) {
            throw conflict("Future itinerary stops cannot be marked visited");
        }

        jobs.requireNoActiveJob(groupId);
        if (activeVotes.findActive(groupId).isPresent()) {
            throw conflict("An active vote exists");
        }

        stop.setIsVisited(true);
        stop.setVisitedAt(now);
        stops.saveAndFlush(stop);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
