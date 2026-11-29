package com.tripoqus.service;

import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;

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

class RoutePlanningClientTest {

    private static final String BASE_URL =
            "http://optimization-engine:8000";

    private static final String ENDPOINT =
            BASE_URL + "/internal/v1/optimize/routes/plan";

    private MockRestServiceServer server;

    private OptimizationEngineClient client;

    private RoutePlanningRequest request;

    @BeforeEach
    void setUp() {

        RestClient.Builder builder =
                RestClient.builder().baseUrl(BASE_URL);

        server = MockRestServiceServer
                .bindTo(builder)
                .build();

        RestClient testClient = builder.build();

        client = new OptimizationEngineClientImpl(
                testClient,
                testClient,
                testClient
        );

        request = new RoutePlanningRequest(
                1,
                540,
                1140,
                "walking",

                new RoutePlanningRequest.Accommodation(
                        "Test Hotel",
                        36.8969,
                        30.7133
                ),

                List.of(
                        new RoutePlanningRequest.PlaceNode(
                                "p1",
                                "Test Museum",
                                36.8841,
                                30.7056,
                                ItineraryStopNodeType.ATTRACTION,
                                60,
                                540,
                                1080,
                                5,
                                HoursConfidence.SOURCE_PROVIDED,
                                new BigDecimal("100.00")
                        )
                ),

                List.of()
        );
    }

    @Test
    void shouldPlanRouteSuccessfully() {

        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(
                        MediaType.APPLICATION_JSON
                ))
                .andExpect(content().json("""
                        {
                            "days": 1,
                            "day_start_minute": 540,
                            "day_end_minute": 1140,
                            "transport_mode": "walking",
                            "accommodation": {
                                "name": "Test Hotel",
                                "lat": 36.8969,
                                "lng": 30.7133
                            },
                            "places": [
                                {
                                    "place_id": "p1",
                                    "name": "Test Museum",
                                    "lat": 36.8841,
                                    "lng": 30.7056,
                                    "node_type": "ATTRACTION",
                                    "visit_duration_minutes": 60,
                                    "open_minute": 540,
                                    "close_minute": 1080,
                                    "priority": 5,
                                    "hours_confidence": "SOURCE_PROVIDED",
                                    "estimated_cost": 100.00
                                }
                            ],
                            "meal_windows": []
                        }
                        """))
                .andRespond(withSuccess(
                        validResponse(),
                        MediaType.APPLICATION_JSON
                ));

        var result = client.planRoute(request);

        assertEquals(1, result.days().size());

        var day = result.days().get(0);

        assertEquals(3, day.stops().size());
        assertEquals(40, day.totalTravelMinutes());

        assertEquals(
                RoutePlanningResult.DistanceSource.HAVERSINE,
                day.distanceSource()
        );

        assertEquals(
                RoutePlanningResult.PolylineSource.STRAIGHT_LINE,
                day.polylineSource()
        );

        assertEquals("p1", day.stops().get(1).placeId());

        assertEquals(
                ItineraryStopNodeType.END_ACCOMMODATION,
                day.stops().get(2).nodeType()
        );

        server.verify();
    }

    @Test
    void shouldRejectIncorrectDayCount() {

        respondWith("""
                {
                    "days": [],
                    "relaxation_level_reached": 0,
                    "unassigned_place_ids": [],
                    "excluded_places": [],
                    "warnings": []
                }
                """);

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectUnknownPlace() {

        respondWith(
                validResponse().replace(
                        "\"p1\"",
                        "\"unknown-place\""
                )
        );

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectOverlappingStops() {

        respondWith(
                validResponse().replace(
                        "\"arrival_minute\": 640",
                        "\"arrival_minute\": 610"
                )
        );

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectIncorrectStopOrder() {

        respondWith(
                validResponse().replace(
                        "\"order\": 2",
                        "\"order\": 5"
                )
        );

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectIncorrectTotalTravelMinutes() {

        respondWith(
                validResponse().replace(
                        "\"total_travel_minutes\": 40",
                        "\"total_travel_minutes\": 100"
                )
        );

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectUnsupportedTransportMode() {

        request = new RoutePlanningRequest(
                request.days(),
                request.dayStartMinute(),
                request.dayEndMinute(),
                "public_transit",
                request.accommodation(),
                request.places(),
                request.mealWindows()
        );

        assertClientFailure(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldRejectTripLongerThanFourteenDays() {

        request = new RoutePlanningRequest(
                15,
                request.dayStartMinute(),
                request.dayEndMinute(),
                request.transportMode(),
                request.accommodation(),
                request.places(),
                request.mealWindows()
        );

        assertClientFailure(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldHandleRoutePlanningTimeout() {

        server.expect(requestTo(ENDPOINT))
                .andRespond(httpRequest -> {
                    throw new SocketTimeoutException(
                            "Route planning timeout"
                    );
                });

        assertClientFailure(
                HttpStatus.SERVICE_UNAVAILABLE
        );
    }

    @Test
    void shouldHandleOptimizationEngineError() {

        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(
                        HttpStatus.INTERNAL_SERVER_ERROR
                ));

        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldAcceptRouteAtBudgetLimit() {
        request = withBudget(new BigDecimal("100.00"));
        server.expect(requestTo(ENDPOINT))
                .andExpect(content().json("{\"max_budget_per_person\":100.00}"))
                .andRespond(withSuccess(validResponse(), MediaType.APPLICATION_JSON));
        assertEquals(1, client.planRoute(request).days().size());
        server.verify();
    }

    @Test
    void shouldRejectRouteAboveBudgetLimit() {
        request = withBudget(new BigDecimal("99.99"));
        respondWith(validResponse());
        assertClientFailure(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void shouldRejectNegativeBudgetBeforeHttp() {
        request = withBudget(new BigDecimal("-0.01"));
        assertClientFailure(HttpStatus.BAD_REQUEST);
    }

    private RoutePlanningRequest withBudget(BigDecimal cap) {
        return new RoutePlanningRequest(request.days(), request.dayStartMinute(),
                request.dayEndMinute(), request.transportMode(), request.accommodation(),
                request.places(), request.mealWindows(), cap);
    }

    private void respondWith(String body) {

        server.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess(
                        body,
                        MediaType.APPLICATION_JSON
                ));
    }

    private void assertClientFailure(
            HttpStatus expectedStatus) {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> client.planRoute(request)
                );

        assertEquals(
                expectedStatus,
                exception.getStatusCode()
        );

        server.verify();
    }

    private String validResponse() {

        return """
                {
                    "days": [
                        {
                            "day": 1,
                            "relaxation_stage": 0,
                            "total_travel_minutes": 40,
                            "total_distance_km": 4.0,
                            "distance_source": "HAVERSINE",
                            "cluster_centroid": {
                                "lat": 36.8841,
                                "lng": 30.7056
                            },
                            "encoded_polyline": "test-polyline",
                            "polyline_source": "STRAIGHT_LINE",
                            "stops": [
                                {
                                    "order": 1,
                                    "place_id": null,
                                    "name": "Test Hotel",
                                    "node_type": "START_ACCOMMODATION",
                                    "lat": 36.8969,
                                    "lng": 30.7133,
                                    "arrival_minute": 540,
                                    "departure_minute": 540,
                                    "travel_minutes_from_prev": 0,
                                    "distance_km_from_prev": 0.0,
                                    "is_soft_window_relaxed": false,
                                    "is_visited": false,
                                    "estimated_cost": "0.00"
                                },
                                {
                                    "order": 2,
                                    "place_id": "p1",
                                    "name": "Test Museum",
                                    "node_type": "ATTRACTION",
                                    "lat": 36.8841,
                                    "lng": 30.7056,
                                    "arrival_minute": 560,
                                    "departure_minute": 620,
                                    "travel_minutes_from_prev": 20,
                                    "distance_km_from_prev": 2.0,
                                    "time_window_start_minute": 540,
                                    "time_window_end_minute": 1080,
                                    "hours_confidence": "SOURCE_PROVIDED",
                                    "is_soft_window_relaxed": false,
                                    "is_visited": false,
                                    "estimated_cost": "100.00"
                                },
                                {
                                    "order": 3,
                                    "place_id": null,
                                    "name": "Test Hotel",
                                    "node_type": "END_ACCOMMODATION",
                                    "lat": 36.8969,
                                    "lng": 30.7133,
                                    "arrival_minute": 640,
                                    "departure_minute": 640,
                                    "travel_minutes_from_prev": 20,
                                    "distance_km_from_prev": 2.0,
                                    "is_soft_window_relaxed": false,
                                    "is_visited": false,
                                    "estimated_cost": "0.00"
                                }
                            ]
                        }
                    ],
                    "relaxation_level_reached": 0,
                    "unassigned_place_ids": [],
                    "excluded_places": [],
                    "warnings": []
                }
                """;
    }
}
