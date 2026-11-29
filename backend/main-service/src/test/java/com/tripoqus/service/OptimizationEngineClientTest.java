
package com.tripoqus.service;

import com.tripoqus.entity.enums.Currency;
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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class OptimizationEngineClientTest {

        private static final String BASE_URL = "http://optimization-engine:8000";

        private static final String ENDPOINT = BASE_URL + "/internal/v1/optimize/finance/min-transfer";

        private static final UUID GROUP_ID = new UUID(0, 1);

        private static final UUID USER_A = new UUID(0, 2);

        private static final UUID USER_B = new UUID(0, 3);

        private static final UUID USER_C = new UUID(0, 4);

        private static final Map<UUID, BigDecimal> BALANCES = Map.of(
                        USER_A, new BigDecimal("600.00"),
                        USER_B, new BigDecimal("-300.00"),
                        USER_C, new BigDecimal("-300.00"));

        private MockRestServiceServer server;

        private OptimizationEngineClient client;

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
        }

        @Test
        void shouldSendCorrectRequestAndMapValidTransfers() {

                server.expect(requestTo(ENDPOINT))
                                .andExpect(method(HttpMethod.POST))
                                .andExpect(content().contentType(
                                                MediaType.APPLICATION_JSON))
                                .andExpect(content().json("""
                                                {
                                                    "group_id": "%s",
                                                    "currency": "TRY",
                                                    "balances": [
                                                        {
                                                            "user_id": "%s",
                                                            "net_balance": "600.00"
                                                        },
                                                        {
                                                            "user_id": "%s",
                                                            "net_balance": "-300.00"
                                                        },
                                                        {
                                                            "user_id": "%s",
                                                            "net_balance": "-300.00"
                                                        }
                                                    ]
                                                }
                                                """.formatted(
                                                GROUP_ID,
                                                USER_A,
                                                USER_B,
                                                USER_C)))
                                .andRespond(withSuccess(
                                                validResponse(),
                                                MediaType.APPLICATION_JSON));

                var result = client.calculateMinimumTransfers(
                                GROUP_ID,
                                Currency.TRY,
                                BALANCES);

                assertEquals(2, result.size());

                assertEquals(USER_B, result.get(0).fromUserId());
                assertEquals(USER_A, result.get(0).toUserId());

                assertEquals(
                                0,
                                new BigDecimal("300.00")
                                                .compareTo(result.get(0).amount()));

                server.verify();
        }

        @Test
        void shouldRejectIncorrectTransferAmounts() {

                respondWith(
                                validResponse().replace(
                                                "\"300.00\"",
                                                "\"500.00\""));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectUnknownUser() {

                respondWith(
                                validResponse().replace(
                                                USER_B.toString(),
                                                UUID.randomUUID().toString()));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectIncompleteSettlement() {

                respondWith(
                                validResponse().replace(
                                                "\"300.00\"",
                                                "\"200.00\""));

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
        void shouldRejectWrongTransferCount() {

                respondWith(
                                validResponse().replace(
                                                "\"total_transfer_count\": 2",
                                                "\"total_transfer_count\": 5"));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldRejectMalformedJson() {

                respondWith("{invalid-json");

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldHandleOptimizationEngineError() {

                server.expect(requestTo(ENDPOINT))
                                .andRespond(
                                                withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldHandleOptimizationEngineValidationError() {

                server.expect(requestTo(ENDPOINT))
                                .andRespond(withStatus(
                                                HttpStatus.valueOf(422)));

                assertClientFailure(HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldHandleOptimizationEngineTimeout() {

                server.expect(requestTo(ENDPOINT))
                                .andRespond(request -> {
                                        throw new SocketTimeoutException(
                                                        "Test timeout");
                                });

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
                                () -> client.calculateMinimumTransfers(
                                                GROUP_ID,
                                                Currency.TRY,
                                                BALANCES));

                assertEquals(
                                expectedStatus,
                                exception.getStatusCode());

                server.verify();
        }

        private String validResponse() {

                return """
                                {
                                    "group_id": "%s",
                                    "currency": "TRY",
                                    "transfers": [
                                        {
                                            "from_user_id": "%s",
                                            "to_user_id": "%s",
                                            "amount": "300.00"
                                        },
                                        {
                                            "from_user_id": "%s",
                                            "to_user_id": "%s",
                                            "amount": "300.00"
                                        }
                                    ],
                                    "total_transfer_count": 2
                                }
                                """.formatted(
                                GROUP_ID,
                                USER_B,
                                USER_A,
                                USER_C,
                                USER_A);
        }
}
