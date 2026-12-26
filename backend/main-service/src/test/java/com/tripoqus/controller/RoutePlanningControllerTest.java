package com.tripoqus.controller;

import com.tripoqus.dto.response.RouteJobAcceptedResponse;
import com.tripoqus.dto.response.RouteJobResponse;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteReadService;
import com.tripoqus.service.RouteVisitService;
import com.tripoqus.dto.response.ItineraryResponse;
import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.TransportMode;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.endsWith;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "tripoqus.route.jobs.enabled=false")
class RoutePlanningControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private RouteJobService routeJobService;

    @MockitoBean
    private RouteReadService routeReadService;

    @MockitoBean
    private RouteVisitService routeVisitService;

    private MockMvc mockMvc;
    private final UUID actorId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    private static final String BASE = "/api/v1/groups/{groupId}/routes";

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void generateShouldReturnAcceptedAndJobLocation() throws Exception {
        when(routeJobService.reserveInitial(actorId, groupId))
                .thenReturn(new RouteJobAcceptedResponse(jobId, RouteGenerationJobStatus.PENDING));

        mockMvc.perform(post(BASE + "/generate", groupId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", endsWith(
                        "/api/v1/groups/" + groupId + "/routes/jobs/" + jobId)))
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));

        verify(routeJobService).reserveInitial(actorId, groupId);
    }

    @Test
    void endpointsShouldRequireAuthentication() throws Exception {
        mockMvc.perform(post(BASE + "/generate", groupId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/jobs/{jobId}", groupId, jobId))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(routeJobService);
    }

    @Test
    void generateShouldReturnForbiddenForNonAdmin() throws Exception {
        when(routeJobService.reserveInitial(actorId, groupId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mockMvc.perform(post(BASE + "/generate", groupId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isForbidden());
    }

    @Test
    void getJobShouldReturnCurrentJobStatus() throws Exception {
        var now = OffsetDateTime.now();
        when(routeJobService.getJob(actorId, groupId, jobId)).thenReturn(
                new RouteJobResponse(jobId, groupId, null, "INITIAL_GENERATE",
                        RouteGenerationJobStatus.COMPLETED, 1, 0,
                        List.of(), List.of(), null, now, now, now));
        mockMvc.perform(get(BASE + "/jobs/{jobId}", groupId, jobId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.resultRouteVersion").value(1));
        verify(routeJobService).getJob(actorId, groupId, jobId);
    }

    @Test
    void getJobShouldReturnNotFoundForUnknownJob() throws Exception {
        when(routeJobService.getJob(actorId, groupId, jobId))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        mockMvc.perform(get(BASE + "/jobs/{jobId}", groupId, jobId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isNotFound());
    }

    @Test
    void readEndpointsShouldRequireAuthentication() throws Exception {
        mockMvc.perform(get(BASE, groupId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/days/1", groupId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/candidates", groupId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/sync", groupId).param("sinceVersion", "0"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(routeReadService);
    }

    @Test
    void shouldReturnCurrentRoute() throws Exception {
        when(routeReadService.getCurrentRoute(actorId, groupId)).thenReturn(
                new ItineraryResponse(groupId, UUID.randomUUID(), 1, OffsetDateTime.now(), false,
                        "Europe/Istanbul", Currency.TRY, TransportMode.WALKING, null,
                        BigDecimal.ZERO, 0, List.of(1), List.of()));
        mockMvc.perform(get(BASE, groupId).with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.routeVersion").value(1));
    }

    @Test
    void shouldReturnRequestedDay() throws Exception {
        when(routeReadService.getDay(actorId, groupId, 1)).thenReturn(
                new ItineraryDayResponse(UUID.randomUUID(), 1, LocalDate.of(2027, 6, 1),
                        "polyline", "STRAIGHT_LINE", "HAVERSINE", 1000, 600,
                        BigDecimal.ZERO, List.of()));
        mockMvc.perform(get(BASE + "/days/1", groupId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dayNumber").value(1))
                .andExpect(jsonPath("$.encodedPolyline").value("polyline"));
    }

    @Test
    void shouldReturnCandidates() throws Exception {
        when(routeReadService.getCandidates(actorId, groupId)).thenReturn(List.of());
        mockMvc.perform(get(BASE + "/candidates", groupId)
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
        verify(routeReadService).getCandidates(actorId, groupId);
    }

    @Test
    void shouldMarkStopVisited() throws Exception {
        UUID stopId = UUID.randomUUID();
        mockMvc.perform(put(BASE + "/stops/{stopId}/visited", groupId, stopId)
                        .param("baseRouteVersion", "1")
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isNoContent());
        verify(routeVisitService).markVisited(actorId, groupId, stopId, 1);
    }

    @Test
    void visitShouldRequireAuthentication() throws Exception {
        mockMvc.perform(put(BASE + "/stops/{stopId}/visited", groupId, UUID.randomUUID())
                        .param("baseRouteVersion", "1"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(routeVisitService);
    }

    @Test
    void visitShouldReturnConflictForStaleVersion() throws Exception {
        UUID stopId = UUID.randomUUID();
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT))
                .when(routeVisitService).markVisited(actorId, groupId, stopId, 1);
        mockMvc.perform(put(BASE + "/stops/{stopId}/visited", groupId, stopId)
                        .param("baseRouteVersion", "1")
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isConflict());
    }

    @Test
    void shouldReturnSyncResult() throws Exception {
        when(routeReadService.sync(actorId, groupId, 1)).thenReturn(
                new RouteSyncResponse(true, 3, List.of(1, 2), null, List.of()));
        mockMvc.perform(get(BASE + "/sync", groupId).param("sinceVersion", "1")
                        .with(jwt().jwt(j -> j.subject(actorId.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.routeVersion").value(3))
                .andExpect(jsonPath("$.changedDays[1]").value(2))
                .andExpect(jsonPath("$.visitedStops").isArray());
        verify(routeReadService).sync(actorId, groupId, 1);
    }
}
