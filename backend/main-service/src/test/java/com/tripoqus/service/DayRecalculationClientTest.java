package com.tripoqus.service;

import com.tripoqus.dto.internal.DayRecalculationRequest;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.service.impl.OptimizationEngineClientImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class DayRecalculationClientTest {
    private static final String BASE_URL = "http://optimization-engine:8000";
    private static final String ENDPOINT = BASE_URL + "/internal/v1/optimize/routes/recalculate-day";
    private static final RoutePlanningRequest.Accommodation HOTEL =
            new RoutePlanningRequest.Accommodation("Hotel", 39.9208, 32.8541);
    private static final DayRecalculationRequest.VisitedStop MUSEUM =
            new DayRecalculationRequest.VisitedStop("a0", "Museum",
                    ItineraryStopNodeType.ATTRACTION, 39.9383, 32.8619,
                    560, 620, 20, 2.0, HoursConfidence.SOURCE_PROVIDED,
                    new BigDecimal("100.00"));
    private static final RoutePlanningRequest.PlaceNode CASTLE =
            new RoutePlanningRequest.PlaceNode("a1", "Castle", 39.9412, 32.8644,
                    ItineraryStopNodeType.ATTRACTION, 60, 540, 1200, 3,
                    HoursConfidence.AI_ESTIMATED, new BigDecimal("50.00"));

    private MockRestServiceServer server;
    private OptimizationEngineClient client;
    private DayRecalculationRequest request;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        var testClient = builder.build();
        client = new OptimizationEngineClientImpl(testClient, testClient, testClient);
        request = request(List.of(MUSEUM), List.of(CASTLE));
    }

    @Test
    void shouldCountVisitedCostsAgainstDayBudget() {
        request = new DayRecalculationRequest(request.dayNumber(), request.dayStartMinute(),
                request.dayEndMinute(), request.currentMinute(), request.transportMode(),
                request.accommodation(), request.mealWindows(), request.visitedStops(),
                request.places(), new BigDecimal("149.99"));
        server.expect(requestTo(ENDPOINT))
                .andExpect(content().json("{\"max_budget_per_person\":149.99}"))
                .andRespond(withSuccess(response(true), MediaType.APPLICATION_JSON));
        var error = assertThrows(ResponseStatusException.class,
                () -> client.recalculateDay(request));
        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        server.verify();
    }

    @Test
    void shouldPreserveVisitedStopAndRecalculateOnlyDayTwo() {
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                    {"day_number":2,"day_start_minute":540,"day_end_minute":1200,
                     "current_minute":660,"transport_mode":"walking",
                     "accommodation":{"name":"Hotel","lat":39.9208,"lng":32.8541},
                     "meal_windows":[],"visited_stops":[{"place_id":"a0","name":"Museum",
                       "node_type":"ATTRACTION","lat":39.9383,"lng":32.8619,
                       "arrival_minute":560,"departure_minute":620,
                       "travel_minutes_from_prev":20,"distance_km_from_prev":2.0,
                       "hours_confidence":"SOURCE_PROVIDED","estimated_cost":100.00}],
                     "places":[{"place_id":"a1","name":"Castle","lat":39.9412,"lng":32.8644,
                       "node_type":"ATTRACTION","visit_duration_minutes":60,"open_minute":540,
                       "close_minute":1200,"priority":3,"hours_confidence":"AI_ESTIMATED",
                       "estimated_cost":50.00}]}
                    """))
                .andRespond(withSuccess(response(true), MediaType.APPLICATION_JSON));
        var result = client.recalculateDay(request);
        assertEquals(1, result.days().size());
        var day = result.days().get(0);
        assertEquals(2, day.day().intValue());
        assertEquals(4, day.stops().size());
        assertTrue(day.stops().get(1).isVisited());
        assertEquals(560, day.stops().get(1).arrivalMinute().intValue());
        assertFalse(day.stops().get(2).isVisited());
        assertTrue(day.stops().get(2).arrivalMinute() >= 660);
        server.verify();
    }

    @Test
    void shouldAllowNoRemainingPlacesAndReturnToHotel() {
        request = request(List.of(MUSEUM), List.of());
        respond(response(false));
        var day = client.recalculateDay(request).days().get(0);
        assertEquals(3, day.stops().size());
        assertEquals(ItineraryStopNodeType.END_ACCOMMODATION, day.stops().get(2).nodeType());
        server.verify();
    }

    @Test
    void shouldPreserveVisitedMealBreakWithoutCoordinates() {
        var meal = new DayRecalculationRequest.VisitedStop(null, "Lunch",
                ItineraryStopNodeType.TIME_WINDOW_BREAK, null, null,
                720, 780, 0, 0.0, null, BigDecimal.ZERO);
        request = request(List.of(meal), List.of());
        respond("""
                {"days":[{"day":2,"relaxation_stage":0,"total_travel_minutes":0,
                 "total_distance_km":0.0,"stops":[
                   {"order":1,"name":"Hotel","node_type":"START_ACCOMMODATION",
                    "lat":39.9208,"lng":32.8541,"arrival_minute":540,"departure_minute":540,
                    "travel_minutes_from_prev":0,"distance_km_from_prev":0.0,
                    "is_visited":false,"is_soft_window_relaxed":false,"estimated_cost":"0.00"},
                   {"order":2,"name":"Lunch","node_type":"TIME_WINDOW_BREAK",
                    "arrival_minute":720,"departure_minute":780,
                    "travel_minutes_from_prev":0,"distance_km_from_prev":0.0,
                    "is_visited":true,"is_soft_window_relaxed":false,"estimated_cost":"0.00"},
                   {"order":3,"name":"Hotel","node_type":"END_ACCOMMODATION",
                    "lat":39.9208,"lng":32.8541,"arrival_minute":780,"departure_minute":780,
                    "travel_minutes_from_prev":0,"distance_km_from_prev":0.0,
                    "is_visited":false,"is_soft_window_relaxed":false,"estimated_cost":"0.00"}
                 ]}],"relaxation_level_reached":0,"unassigned_place_ids":[],"excluded_places":[],"warnings":[]}
                """);
        var stop = client.recalculateDay(request).days().get(0).stops().get(1);
        assertTrue(stop.isVisited());
        assertNull(stop.placeId());
        assertNull(stop.lat());
        assertNull(stop.lng());
        server.verify();
    }

    @Test
    void shouldRejectWrongDayNumber() {
        respond(response(true).replace("\"day\":2", "\"day\":1"));
        assertFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectChangedVisitedArrival() {
        respond(response(true).replace("\"arrival_minute\":560", "\"arrival_minute\":561"));
        assertFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectResetVisitedFlag() {
        respond(response(true).replace("\"is_visited\":true", "\"is_visited\":false"));
        assertFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectNewStopBeforeCurrentMinute() {
        respond(response(true).replace("\"arrival_minute\":680", "\"arrival_minute\":640")
                .replace("\"departure_minute\":740", "\"departure_minute\":700"));
        assertFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectVisitedPlaceInRemainingCandidates() {
        var duplicate = new RoutePlanningRequest.PlaceNode("a0", "Museum", 39.9383, 32.8619,
                ItineraryStopNodeType.ATTRACTION, 60, 540, 1200, 3,
                HoursConfidence.SOURCE_PROVIDED, new BigDecimal("100.00"));
        request = request(List.of(MUSEUM), List.of(duplicate));
        assertFailure(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldRejectOverlappingVisitedStops() {
        var overlap = new DayRecalculationRequest.VisitedStop("a2", "Other museum",
                ItineraryStopNodeType.ATTRACTION, 39.939, 32.862,
                600, 650, 10, 1.0, null, BigDecimal.ZERO);
        request = request(List.of(MUSEUM, overlap), List.of(CASTLE));
        assertFailure(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldRejectDuplicateHistoricalPlaceIds() {
        request = request(List.of(MUSEUM, MUSEUM), List.of(CASTLE));
        assertFailure(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldHandleTimeout() {
        server.expect(requestTo(ENDPOINT)).andRespond(httpRequest -> {
            throw new SocketTimeoutException("Recalculation timeout");
        });
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private DayRecalculationRequest request(List<DayRecalculationRequest.VisitedStop> visited,
                                            List<RoutePlanningRequest.PlaceNode> places) {
        return new DayRecalculationRequest(2, 540, 1200, 660, "walking", HOTEL,
                List.of(), visited, places);
    }

    private void respond(String body) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private void assertFailure(HttpStatus expected) {
        var ex = assertThrows(ResponseStatusException.class, () -> client.recalculateDay(request));
        assertEquals(expected, ex.getStatusCode());
        server.verify();
    }

    private String response(boolean includeCastle) {
        String castle = includeCastle ? """
                ,{"order":3,"place_id":"a1","name":"Castle","node_type":"ATTRACTION",
                  "lat":39.9412,"lng":32.8644,"arrival_minute":680,"departure_minute":740,
                  "travel_minutes_from_prev":10,"distance_km_from_prev":1.0,
                  "time_window_start_minute":540,"time_window_end_minute":1200,
                  "is_visited":false,"is_soft_window_relaxed":false,
                  "hours_confidence":"AI_ESTIMATED","estimated_cost":"50.00"}
                """ : "";
        return """
                {"days":[{"day":2,"relaxation_stage":0,"total_travel_minutes":%d,
                   "total_distance_km":%s,"distance_source":"HAVERSINE",
                   "cluster_centroid":{"lat":39.9383,"lng":32.8619},
                   "encoded_polyline":"test-polyline","polyline_source":"STRAIGHT_LINE",
                   "stops":[
                     {"order":1,"name":"Hotel","node_type":"START_ACCOMMODATION",
                      "lat":39.9208,"lng":32.8541,"arrival_minute":540,"departure_minute":540,
                      "travel_minutes_from_prev":0,"distance_km_from_prev":0.0,
                      "is_visited":false,"is_soft_window_relaxed":false,"estimated_cost":"0.00"},
                     {"order":2,"place_id":"a0","name":"Museum","node_type":"ATTRACTION",
                      "lat":39.9383,"lng":32.8619,"arrival_minute":560,"departure_minute":620,
                      "travel_minutes_from_prev":20,"distance_km_from_prev":2.0,
                      "is_visited":true,"is_soft_window_relaxed":false,
                      "hours_confidence":"SOURCE_PROVIDED","estimated_cost":"100.00"}
                     %s,
                     {"order":%d,"name":"Hotel","node_type":"END_ACCOMMODATION",
                      "lat":39.9208,"lng":32.8541,"arrival_minute":%d,"departure_minute":%d,
                      "travel_minutes_from_prev":20,"distance_km_from_prev":2.0,
                      "is_visited":false,"is_soft_window_relaxed":false,"estimated_cost":"0.00"}
                   ]}],"relaxation_level_reached":0,"unassigned_place_ids":[],"excluded_places":[],"warnings":[]}
                """.formatted(includeCastle ? 50 : 40, includeCastle ? "5.0" : "4.0", castle,
                includeCastle ? 4 : 3, includeCastle ? 760 : 680, includeCastle ? 760 : 680);
    }
}
