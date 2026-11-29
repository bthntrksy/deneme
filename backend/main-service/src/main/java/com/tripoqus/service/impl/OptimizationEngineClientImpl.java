
package com.tripoqus.service.impl;

import com.tripoqus.dto.internal.MinTransferRequest;
import com.tripoqus.dto.internal.MinTransferResult;
import com.tripoqus.dto.response.MinimumTransferResponse;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.service.OptimizationEngineClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Qualifier;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import org.springframework.stereotype.Service;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OptimizationEngineClientImpl
        implements OptimizationEngineClient {

    private static final Logger log =
            LoggerFactory.getLogger(
                    OptimizationEngineClientImpl.class
            );

    private static final String MIN_TRANSFER_PATH =
            "/internal/v1/optimize/finance/min-transfer";

    private final RestClient restClient;

    public OptimizationEngineClientImpl(
            @Qualifier("optimizationRestClient")
            RestClient restClient) {

        this.restClient = restClient;
    }

    @Override
    public List<MinimumTransferResponse.TransferSuggestion>
            calculateMinimumTransfers(
                    UUID groupId,
                    Currency currency,
                    Map<UUID, BigDecimal> netBalances) {

        List<MinTransferRequest.NetBalance> balances =
                netBalances.entrySet()
                        .stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry ->
                                new MinTransferRequest.NetBalance(
                                        entry.getKey(),
                                        entry.getValue()
                                                .setScale(
                                                        2,
                                                        RoundingMode.UNNECESSARY
                                                )
                                                .toPlainString()
                                ))
                        .toList();

        MinTransferRequest request =
                new MinTransferRequest(
                        groupId,
                        currency,
                        balances
                );

        MinTransferResult result;

        try {

            result = restClient.post()
                    .uri(MIN_TRANSFER_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(MinTransferResult.class);

        } catch (ResourceAccessException ex) {

            log.warn(
                    "Optimization engine connection failed: {}",
                    ex.getClass().getSimpleName()
            );

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Optimization engine is unavailable"
            );

        } catch (RestClientResponseException ex) {

            log.warn(
                    "Optimization engine returned HTTP {}",
                    ex.getStatusCode().value()
            );

            HttpStatus status =
                    ex.getStatusCode().value() == 503
                            ? HttpStatus.SERVICE_UNAVAILABLE
                            : HttpStatus.BAD_GATEWAY;

            throw new ResponseStatusException(
                    status,
                    "Optimization engine request failed"
            );

        } catch (RestClientException ex) {

            log.warn(
                    "Unable to read optimization engine response: {}",
                    ex.getClass().getSimpleName()
            );

            throw invalidResponse();
        }

        return validateAndMap(
                groupId,
                currency,
                netBalances,
                result
        );
    }

    private List<MinimumTransferResponse.TransferSuggestion>
            validateAndMap(
                    UUID groupId,
                    Currency currency,
                    Map<UUID, BigDecimal> netBalances,
                    MinTransferResult result) {

        if (result == null
                || !groupId.equals(result.groupId())
                || currency != result.currency()
                || result.transfers() == null
                || result.totalTransferCount() == null
                || result.totalTransferCount()
                        != result.transfers().size()) {

            throw invalidResponse();
        }

        Map<UUID, BigDecimal> remainingBalances =
                new HashMap<>(netBalances);

        List<MinimumTransferResponse.TransferSuggestion>
                suggestions = new ArrayList<>();

        for (var transfer : result.transfers()) {

            if (transfer == null
                    || transfer.fromUserId() == null
                    || transfer.toUserId() == null
                    || transfer.fromUserId()
                            .equals(transfer.toUserId())
                    || transfer.amount() == null
                    || transfer.amount()
                            .compareTo(BigDecimal.ZERO) <= 0
                    || transfer.amount()
                            .stripTrailingZeros().scale() > 2) {

                throw invalidResponse();
            }

            UUID from = transfer.fromUserId();
            UUID to = transfer.toUserId();

            BigDecimal amount = transfer.amount();

            BigDecimal fromBalance =
                    remainingBalances.get(from);

            BigDecimal toBalance =
                    remainingBalances.get(to);

            if (fromBalance == null
                    || toBalance == null
                    || fromBalance.signum() >= 0
                    || toBalance.signum() <= 0) {

                throw invalidResponse();
            }

            BigDecimal updatedFrom =
                    fromBalance.add(amount);

            BigDecimal updatedTo =
                    toBalance.subtract(amount);

            // Prevent overpayment
            if (updatedFrom.signum() > 0
                    || updatedTo.signum() < 0) {

                throw invalidResponse();
            }

            remainingBalances.put(from, updatedFrom);
            remainingBalances.put(to, updatedTo);

            suggestions.add(
                    new MinimumTransferResponse.TransferSuggestion(
                            from,
                            to,
                            amount
                    )
            );
        }

        boolean fullySettled =
                remainingBalances.values()
                        .stream()
                        .allMatch(balance ->
                                balance.compareTo(
                                        BigDecimal.ZERO
                                ) == 0
                        );

        if (!fullySettled) {
            throw invalidResponse();
        }

        return List.copyOf(suggestions);
    }

    private ResponseStatusException invalidResponse() {

        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Invalid optimization engine response"
        );
    }
}
