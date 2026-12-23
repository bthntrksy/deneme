
package com.tripoqus.service;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.service.impl.OptimizationEngineClientImpl;

class PlaceDiscoveryClientTest {

        private static final String BASE_URL = "http://optimization-engine:8000";

        private static final String ENDPOINT = BASE_URL + "/internal/v1/optimize/places/discover";

        private MockRestServiceServer server;

        private OptimizationEngineClient client;

        private DiscoveryRequest discoveryRequest;

        @BeforeEach
        void setUp() {

                RestClient.Builder builder = RestClient.builder()
                                .baseUrl(BASE_URL);

                server = MockRestServiceServer
                                .bindTo(builder)
                                .build();

                RestClient testClient = builder.build();

                client = new OptimizationEngineClientImpl(
                                testClient,
                                testClient,
                                testClient);

                discoveryRequest = new DiscoveryRequest(
                                "Antalya",
                                36.8969,
                                30.7133,
                                Currency.TRY,
                                10000,
                                List.of("history", "museum"),
                                List.of("vegetarian"),
                                "medium",
                                20);
        }

        @Test
        void shouldDiscoverAndMapPlacesSuccessfully() {

                server.expect(requestTo(ENDPOINT))
                                .andExpect(method(HttpMethod.POST))
                                .andExpect(content().contentType(
                                                MediaType.APPLICATION_JSON))
                                .andExpect(content().json("""
                                                {
                                                    "city": "Antalya",
                                                    "lat": 36.8969,
                                                    "lng": 30.7133,
                                                    "currency": "TRY",
                                                    "radius_meters": 10000,
                                                    "interests": ["history", "museum"],
                                                    "dietary_preferences": ["vegetarian"],
                                                    "budget_level": "medium",
                                                    "max_results": 20
                                                }
                                                """))
                                .andRespond(withSuccess(
                                                validResponse(),
                                                MediaType.APPLICATION_JSON));

                var result = client.discoverPlaces(
                                discoveryRequest);

                assertEquals("Antalya", result.city());
                assertEquals("llm_curated", result.strategyUsed());
                assertEquals(1, result.places().size());

                var place = result.places().get(0);

                assertEquals("osm_123456", place.placeId());

                assertEquals(
                                ItineraryStopNodeType.ATTRACTION,
                                place.nodeType());

                assertEquals(
                                HoursConfidence.SOURCE_PROVIDED,
                                place.hoursConfidence());

                assertEquals(90, place.visitDurationMinutes());

                assertEquals(
                                0,
                                new BigDecimal("400.00")
                                                .compareTo(place.estimatedCost()));

                assertEquals(Currency.TRY, place.currency());

                server.verify();
        }

        @Test
        void shouldAcceptHeuristicFallback() {

                respondWith(
                                validResponse().replace(
                                                "llm_curated",
                                                "heuristic_fallback"));

                var result = client.discoverPlaces(
                                discoveryRequest);

                assertEquals(
                                "heuristic_fallback",
                                result.strategyUsed());

                server.verify();
        }

        @Test
        void shouldAcceptEmptyDiscoveryResult() {

                respondWith("""
                                {
                                    "city": "Antalya",
                                    "places": [],
                                    "strategy_used": "heuristic_fallback"
                                }
                                """);

                var result = client.discoverPlaces(discoveryRequest);

                assertNotNull(result.places());
                assertTrue(result.places().isEmpty());

                assertEquals(
                                "heuristic_fallback",
                                result.strategyUsed());

                server.verify();
        }

        @Test
        void shouldRejectNullDiscoveryPlaces() {

                respondWith("""
                                {
                                    "city": "Antalya",
                                    "places": null,
                                    "strategy_used": "heuristic_fallback"
                                }
                                """);

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectInvalidDiscoveryStrategy() {

                respondWith("""
                                {
                                    "city": "Antalya",
                                    "places": [],
                                    "strategy_used": "unknown"
                                }
                                """);

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectInvalidCoordinates() {

                respondWith(
                                validResponse().replace(
                                                "\"lat\": 36.8841",
                                                "\"lat\": 95.0"));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectNegativeEstimatedCost() {

                respondWith(
                                validResponse().replace(
                                                "\"400.00\"",
                                                "\"-400.00\""));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectWrongCurrency() {

                respondWith(
                                validResponse().replace(
                                                "\"TRY\"",
                                                "\"EUR\""));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectInvalidOpeningHours() {

                respondWith(
                                validResponse().replace(
                                                "\"close_minute\": 1080",
                                                "\"close_minute\": 480"));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectDuplicatePlaceIds() {

                respondWith("""
                                {
                                    "city": "Antalya",
                                    "places": [%s, %s],
                                    "strategy_used": "llm_curated"
                                }
                                """.formatted(
                                validPlace(),
                                validPlace()));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldHandleDiscoveryTimeout() {

                server.expect(requestTo(ENDPOINT))
                                .andRespond(request -> {
                                        throw new SocketTimeoutException(
                                                        "Discovery timeout");
                                });

                assertClientFailure(
                                HttpStatus.SERVICE_UNAVAILABLE);
        }

        @Test
        void shouldHandleUnavailableOptimizationEngine() {

                server.expect(requestTo(ENDPOINT))
                                .andRespond(
                                                withStatus(
                                                                HttpStatus.SERVICE_UNAVAILABLE));

                assertClientFailure(
                                HttpStatus.SERVICE_UNAVAILABLE);
        }

        private void respondWith(String body) {

                server.expect(requestTo(ENDPOINT))
                                .andExpect(method(HttpMethod.POST))
                                .andRespond(withSuccess(
                                                body,
                                                MediaType.APPLICATION_JSON));
        }

        private void assertClientFailure(
                        HttpStatus expectedStatus) {

                ResponseStatusException exception = assertThrows(
                                ResponseStatusException.class,
                                () -> client.discoverPlaces(
                                                discoveryRequest));

                assertEquals(
                                expectedStatus,
                                exception.getStatusCode());

                server.verify();
        }

        private String validResponse() {

                return """
                                {
                                    "city": "Antalya",
                                    "places": [%s],
                                    "strategy_used": "llm_curated"
                                }
                                """.formatted(validPlace());
        }

        private String validPlace() {

                return """
                                {
                                    "place_id": "osm_123456",
                                    "name": "Test Museum",
                                    "category": "museum",
                                    "node_type": "ATTRACTION",
                                    "lat": 36.8841,
                                    "lng": 30.7056,
                                    "visit_duration_minutes": 90,
                                    "open_minute": 540,
                                    "close_minute": 1080,
                                    "opening_hours_raw": "09:00-18:00",
                                    "hours_confidence": "SOURCE_PROVIDED",
                                    "estimated_cost": "400.00",
                                    "currency": "TRY",
                                    "match_score": 0.95,
                                    "reason": "Matches group interests"
                                }
                                """;
        }
}
