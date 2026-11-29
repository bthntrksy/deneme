package com.tripoqus.service.impl;

import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.MinTransferRequest;
import com.tripoqus.dto.internal.MinTransferResult;
import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class OptimizationEngineClientImpl
        implements OptimizationEngineClient {

    private static final Logger log = LoggerFactory.getLogger(
            OptimizationEngineClientImpl.class);

    private static final String MIN_TRANSFER_PATH =
            "/internal/v1/optimize/finance/min-transfer";

    private static final String DISCOVERY_PATH =
            "/internal/v1/optimize/places/discover";

    private final RestClient restClient;

    private final RestClient discoveryRestClient;

    public OptimizationEngineClientImpl(
            @Qualifier("optimizationRestClient")
            RestClient restClient,

            @Qualifier("discoveryRestClient")
            RestClient discoveryRestClient) {

        this.restClient = restClient;
        this.discoveryRestClient = discoveryRestClient;
    }

    @Override
    public List<MinimumTransferResponse.TransferSuggestion> calculateMinimumTransfers(
            UUID groupId,
            Currency currency,
            Map<UUID, BigDecimal> netBalances) {

        List<MinTransferRequest.NetBalance> balances = netBalances.entrySet()
                .stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new MinTransferRequest.NetBalance(
                        entry.getKey(),
                        entry.getValue()
                                .setScale(
                                        2,
                                        RoundingMode.UNNECESSARY)
                                .toPlainString()))
                .toList();

        MinTransferRequest request = new MinTransferRequest(
                groupId,
                currency,
                balances);

        MinTransferResult result = postJson(
                restClient,
                MIN_TRANSFER_PATH,
                request,
                MinTransferResult.class
        );

        return validateAndMap(
                groupId,
                currency,
                netBalances,
                result
        );
    }

    @Override
    public DiscoveryResult discoverPlaces(
            DiscoveryRequest request) {

        DiscoveryResult result = postJson(
                discoveryRestClient,
                DISCOVERY_PATH,
                request,
                DiscoveryResult.class
        );

        validateDiscoveryResult(request, result);

        return result;
    }

    private <T> T postJson(
            RestClient client,
            String path,
            Object request,
            Class<T> responseType) {

        try {

            return client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(responseType);

        } catch (ResourceAccessException ex) {

            log.warn(
                    "Optimization engine connection failed at {}: {}",
                    path,
                    ex.getClass().getSimpleName()
            );

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Optimization engine is unavailable"
            );

        } catch (RestClientResponseException ex) {

            log.warn(
                    "Optimization engine returned HTTP {} at {}",
                    ex.getStatusCode().value(),
                    path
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
                    "Unable to read optimization engine response at {}",
                    path
            );

            throw invalidResponse();
        }
    }

    private List<MinimumTransferResponse.TransferSuggestion> validateAndMap(
            UUID groupId,
            Currency currency,
            Map<UUID, BigDecimal> netBalances,
            MinTransferResult result) {

        if (result == null
                || !groupId.equals(result.groupId())
                || currency != result.currency()
                || result.transfers() == null
                || result.totalTransferCount() == null
                || result.totalTransferCount() != result.transfers().size()) {

            throw invalidResponse();
        }

        Map<UUID, BigDecimal> remainingBalances = new HashMap<>(netBalances);

        List<MinimumTransferResponse.TransferSuggestion> suggestions = new ArrayList<>();

        for (var transfer : result.transfers()) {

            if (transfer == null
                    || transfer.fromUserId() == null
                    || transfer.toUserId() == null
                    || transfer.fromUserId().equals(transfer.toUserId())
                    || transfer.amount() == null
                    || transfer.amount().compareTo(BigDecimal.ZERO) <= 0
                    || transfer.amount().stripTrailingZeros().scale() > 2) {

                throw invalidResponse();
            }

            UUID from = transfer.fromUserId();
            UUID to = transfer.toUserId();

            BigDecimal amount = transfer.amount();

            BigDecimal fromBalance = remainingBalances.get(from);
            BigDecimal toBalance = remainingBalances.get(to);

            if (fromBalance == null
                    || toBalance == null
                    || fromBalance.signum() >= 0
                    || toBalance.signum() <= 0) {

                throw invalidResponse();
            }

            BigDecimal updatedFrom = fromBalance.add(amount);
            BigDecimal updatedTo = toBalance.subtract(amount);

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
                            amount));
        }

        boolean fullySettled = remainingBalances.values()
                .stream()
                .allMatch(balance -> balance.compareTo(BigDecimal.ZERO) == 0);

        if (!fullySettled) {
            throw invalidResponse();
        }

        return List.copyOf(suggestions);
    }

    private void validateDiscoveryResult(
            DiscoveryRequest request,
            DiscoveryResult result) {

        if (result == null
                || !request.city().equals(result.city())
                || result.places() == null
                || result.places().size() > request.maxResults()) {

            throw invalidResponse();
        }

        if (!"llm_curated".equals(result.strategyUsed())
                && !"heuristic_fallback".equals(result.strategyUsed())) {

            throw invalidResponse();
        }

        if (result.places().isEmpty()) {

            log.warn(
                    "Optimization engine returned no discovery candidates"
            );

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "No usable discovery candidates returned"
            );
        }

        Set<String> placeIds = new HashSet<>();

        for (var place : result.places()) {

            if (place == null
                    || isBlank(place.placeId())
                    || isBlank(place.name())
                    || isBlank(place.category())
                    || !placeIds.add(place.placeId())) {

                throw invalidResponse();
            }

            if (place.nodeType() != ItineraryStopNodeType.ATTRACTION
                    && place.nodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {

                throw invalidResponse();
            }

            if (!isInRange(place.lat(), -90, 90)
                    || !isInRange(place.lng(), -180, 180)) {

                throw invalidResponse();
            }

            if (!isInRange(place.visitDurationMinutes(), 15, 480)
                    || !isInRange(place.openMinute(), 0, 1440)
                    || !isInRange(place.closeMinute(), 0, 1440)
                    || place.closeMinute() <= place.openMinute()) {

                throw invalidResponse();
            }

            if (place.hoursConfidence() == null
                    || place.currency() != request.currency()
                    || place.estimatedCost() == null
                    || place.estimatedCost().signum() < 0
                    || place.estimatedCost().stripTrailingZeros().scale() > 2) {

                throw invalidResponse();
            }

            if (!isInRange(place.matchScore(), 0, 1)
                    || place.reason() == null) {

                throw invalidResponse();
            }
        }
    }

    private boolean isBlank(String value) {

        return value == null || value.isBlank();
    }

    private boolean isInRange(
            Number value,
            double min,
            double max) {

        if (value == null) {
            return false;
        }

        double number = value.doubleValue();

        return Double.isFinite(number)
                && number >= min
                && number <= max;
    }

    private ResponseStatusException invalidResponse() {

        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Invalid optimization engine response");
    }
}