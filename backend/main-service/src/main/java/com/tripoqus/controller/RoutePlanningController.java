package com.tripoqus.controller;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.ItineraryResponse;
import com.tripoqus.dto.response.RouteCandidateResponse;
import com.tripoqus.dto.response.RouteJobAcceptedResponse;
import com.tripoqus.dto.response.RouteJobResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteReadService;
import com.tripoqus.service.RouteVisitService;

@RestController
@RequestMapping("/api/v1/groups/{groupId}/routes")
public class RoutePlanningController {

    private final RouteJobService routeJobService;

    private final RouteReadService routeReadService;

    private final RouteVisitService routeVisitService;

    public RoutePlanningController(RouteJobService routeJobService, RouteReadService routeReadService,
                                   RouteVisitService routeVisitService) {
        this.routeJobService = routeJobService;
        this.routeReadService = routeReadService;
        this.routeVisitService = routeVisitService;
    }

    @PostMapping("/generate")
    public ResponseEntity<RouteJobAcceptedResponse> generate(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID groupId) {

        UUID actorUserId = UUID.fromString(jwt.getSubject());
        var response = routeJobService.reserveInitial(actorUserId, groupId);

        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/groups/{groupId}/routes/jobs/{jobId}")
                .buildAndExpand(groupId, response.jobId())
                .toUri();

        return ResponseEntity.accepted().location(location).body(response);
    }

    @GetMapping("/jobs/{jobId}")
    public ResponseEntity<RouteJobResponse> getJob(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID groupId,
            @PathVariable UUID jobId) {

        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(routeJobService.getJob(actorUserId, groupId, jobId));
    }
    @GetMapping({"", "/"})
    public ResponseEntity<ItineraryResponse> getCurrentRoute(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId) {
        return ResponseEntity.ok(routeReadService.getCurrentRoute(UUID.fromString(jwt.getSubject()), groupId));
    }

    @GetMapping("/days/{dayNumber}")
    public ResponseEntity<ItineraryDayResponse> getDay(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId, @PathVariable int dayNumber) {
        return ResponseEntity.ok(routeReadService.getDay(UUID.fromString(jwt.getSubject()), groupId, dayNumber));
    }

    @GetMapping("/candidates")
    public ResponseEntity<List<RouteCandidateResponse>> getCandidates(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId) {
        return ResponseEntity.ok(routeReadService.getCandidates(UUID.fromString(jwt.getSubject()), groupId));
    }

    @PutMapping("/stops/{stopId}/visited")
    public ResponseEntity<Void> markVisited(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId,
            @PathVariable UUID stopId, @RequestParam int baseRouteVersion) {
        routeVisitService.markVisited(UUID.fromString(jwt.getSubject()), groupId, stopId, baseRouteVersion);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sync")
    public ResponseEntity<RouteSyncResponse> sync(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId, @RequestParam int sinceVersion) {
        return ResponseEntity.ok(routeReadService.sync(UUID.fromString(jwt.getSubject()), groupId, sinceVersion));
    }
}
