package com.tripoqus.service.impl;

import com.tripoqus.dto.internal.DayRecalculationRequest;
import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.MinTransferRequest;
import com.tripoqus.dto.internal.MinTransferResult;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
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
import java.util.Comparator;
import java.util.Objects;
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

    private static final String ROUTE_PLAN_PATH =
            "/internal/v1/optimize/routes/plan";

    private static final String RECALCULATE_DAY_PATH =
            "/internal/v1/optimize/routes/recalculate-day";

    private final RestClient restClient;

    private final RestClient discoveryRestClient;

    private final RestClient routeRestClient;

    public OptimizationEngineClientImpl(
            @Qualifier("optimizationRestClient")
            RestClient restClient,

            @Qualifier("discoveryRestClient")
            RestClient discoveryRestClient,

            @Qualifier("routeRestClient")
            RestClient routeRestClient) {

        this.restClient = restClient;
        this.discoveryRestClient = discoveryRestClient;
        this.routeRestClient = routeRestClient;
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

    @Override
    public RoutePlanningResult planRoute(
            RoutePlanningRequest request) {

        validateRouteRequest(request);

        RoutePlanningResult result = postJson(
                routeRestClient,
                ROUTE_PLAN_PATH,
                request,
                RoutePlanningResult.class
        );

        validateRouteResult(request, result);
        validateResultBudget(request.maxBudgetPerPerson(), result);

        return result;
    }

    @Override
    public RoutePlanningResult recalculateDay(DayRecalculationRequest request) {
        if (request == null || !isInRange(request.dayNumber(), 1, 14)
                || (request.currentMinute() != null
                    && !isInRange(request.currentMinute(), 0, 1440))
                || request.visitedStops() == null) {
            throw invalidRouteRequest();
        }

        // Reuse the common planning rules, but allow an empty remaining list.
        RoutePlanningRequest common = new RoutePlanningRequest(
                1, request.dayStartMinute(), request.dayEndMinute(),
                request.transportMode(), request.accommodation(),
                request.places(), request.mealWindows(), request.maxBudgetPerPerson());
        validateRouteRequest(common, true);

        List<DayRecalculationRequest.VisitedStop> visited =
                validateVisitedStops(request);
        int earliest = request.dayStartMinute();
        if (!visited.isEmpty()) {
            earliest = Math.max(earliest,
                    visited.get(visited.size() - 1).departureMinute());
        }
        if (request.currentMinute() != null) {
            earliest = Math.max(earliest, request.currentMinute());
        }
        earliest = Math.min(earliest, request.dayEndMinute());

        RoutePlanningResult result = postJson(routeRestClient,
                RECALCULATE_DAY_PATH, request, RoutePlanningResult.class);
        validateRouteResult(common, result, request.dayNumber(), visited, earliest);
        validateResultBudget(request.maxBudgetPerPerson(), result);
        return result;
    }

    private List<DayRecalculationRequest.VisitedStop> validateVisitedStops(
            DayRecalculationRequest request) {
        Set<String> ids = new HashSet<>();
        for (var place : request.places()) {
            ids.add(place.placeId());
        }
        for (var stop : request.visitedStops()) {
            if (stop == null || isBlank(stop.name()) || stop.nodeType() == null
                    || !isInRange(stop.arrivalMinute(), request.dayStartMinute(), request.dayEndMinute())
                    || !isInRange(stop.departureMinute(), stop.arrivalMinute(), request.dayEndMinute())
                    || !isInRange(stop.travelMinutesFromPrev(), 0, 1440)
                    || !isInRange(stop.distanceKmFromPrev(), 0, Double.MAX_VALUE)
                    || stop.estimatedCost() == null || stop.estimatedCost().signum() < 0) {
                throw invalidRouteRequest();
            }
            switch (stop.nodeType()) {
                case TIME_WINDOW_BREAK -> {
                    if (stop.placeId() != null || stop.lat() != null || stop.lng() != null
                            || stop.travelMinutesFromPrev() != 0 || stop.distanceKmFromPrev() != 0
                            || stop.arrivalMinute() == stop.departureMinute()) {
                        throw invalidRouteRequest();
                    }
                }
                case ATTRACTION, MANDATORY_RESTAURANT -> {
                    if (isBlank(stop.placeId()) || !ids.add(stop.placeId())
                            || !isInRange(stop.lat(), -90, 90)
                            || !isInRange(stop.lng(), -180, 180)) {
                        throw invalidRouteRequest();
                    }
                }
                default -> throw invalidRouteRequest();
            }
        }
        var sorted = request.visitedStops().stream()
                .sorted(Comparator.comparingInt(DayRecalculationRequest.VisitedStop::arrivalMinute))
                .toList();
        int previousDeparture = request.dayStartMinute();
        for (var stop : sorted) {
            if (stop.arrivalMinute() < previousDeparture) {
                throw invalidRouteRequest();
            }
            previousDeparture = stop.departureMinute();
        }
        return sorted;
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

    private void validateRouteRequest(
            RoutePlanningRequest request) {
        validateRouteRequest(request, false);
    }

    private void validateRouteRequest(RoutePlanningRequest request, boolean allowEmptyPlaces) {
        if (request != null && request.maxBudgetPerPerson() != null) {
            BigDecimal budget = request.maxBudgetPerPerson();
            if (budget.signum() < 0 || budget.stripTrailingZeros().scale() > 2
                    || budget.compareTo(new BigDecimal("9999999999.99")) > 0) {
                throw invalidRouteRequest();
            }
        }


        if (request == null
                || request.days() < 1
                || request.days() > 14) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Trip duration must be between 1 and 14 days"
            );
        }

        if (request.dayStartMinute() < 0
                || request.dayEndMinute() > 1440
                || request.dayStartMinute() >= request.dayEndMinute()) {

            throw invalidRouteRequest();
        }

        if (!"walking".equals(request.transportMode())
                && !"driving".equals(request.transportMode())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported transport mode"
            );
        }

        var accommodation = request.accommodation();

        if (accommodation == null
                || isBlank(accommodation.name())
                || !isInRange(accommodation.lat(), -90, 90)
                || !isInRange(accommodation.lng(), -180, 180)
                || request.places() == null
                || (!allowEmptyPlaces && request.places().isEmpty())
                || request.mealWindows() == null
                || request.mealWindows().size() > 3) {

            throw invalidRouteRequest();
        }

        Set<String> placeIds = new HashSet<>();

        for (var place : request.places()) {

            if (place == null
                    || isBlank(place.placeId())
                    || isBlank(place.name())
                    || !placeIds.add(place.placeId())
                    || !isInRange(place.lat(), -90, 90)
                    || !isInRange(place.lng(), -180, 180)
                    || !isInRange(place.priority(), 1, 5)
                    || !isInRange(place.visitDurationMinutes(), 0, 480)
                    || !isInRange(place.openMinute(), 0, 1440)
                    || !isInRange(place.closeMinute(), 0, 1440)
                    || place.openMinute() > place.closeMinute()
                    || place.hoursConfidence() == null
                    || place.estimatedCost() == null
                    || place.estimatedCost().signum() < 0) {

                throw invalidRouteRequest();
            }

            if (place.nodeType() != ItineraryStopNodeType.ATTRACTION
                    && place.nodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {

                throw invalidRouteRequest();
            }
        }

        var mealWindows = request.mealWindows();

        for (var meal : mealWindows) {

            if (meal == null
                    || isBlank(meal.name())
                    || meal.name().length() > 100
                    || !isInRange(meal.startMinute(), 0, 1440)
                    || !isInRange(meal.endMinute(), 0, 1440)
                    || !isInRange(meal.durationMinutes(), 15, 180)
                    || meal.endMinute() - meal.startMinute() < meal.durationMinutes()) {

                throw invalidRouteRequest();
            }
        }

        var sortedMeals = mealWindows.stream()
                .sorted(java.util.Comparator.comparingInt(
                        RoutePlanningRequest.MealWindow::startMinute
                ))
                .toList();

        for (int i = 1; i < sortedMeals.size(); i++) {

            if (sortedMeals.get(i).startMinute()
                    < sortedMeals.get(i - 1).endMinute()) {

                throw invalidRouteRequest();
            }
        }
    }

    private void validateRouteResult(
            RoutePlanningRequest request,
            RoutePlanningResult result) {
        validateRouteResult(request, result, 1, List.of(), request.dayStartMinute());
    }

    // For recalculation, request.days() is 1 but firstDay is the real day number.
    private void validateRouteResult(
            RoutePlanningRequest request,
            RoutePlanningResult result,
            int firstDay,
            List<DayRecalculationRequest.VisitedStop> visited,
            int earliest) {

        if (result == null
                || result.days() == null
                || result.days().size() != request.days()
                || !isInRange(result.relaxationLevelReached(), 0, 3)
                || result.unassignedPlaceIds() == null
                || result.excludedPlaces() == null
                || result.warnings() == null) {
            throw invalidResponse();
        }

        Map<String, RoutePlanningRequest.PlaceNode> candidates = new HashMap<>();
        for (var place : request.places()) {
            candidates.put(place.placeId(), place);
        }

        Set<String> scheduledPlaceIds = new HashSet<>();
        int maxRelaxationStage = 0;

        for (int i = 0; i < result.days().size(); i++) {
            var day = result.days().get(i);

            if (day == null
                    || day.day() == null
                    || day.day() != firstDay + i
                    || !isInRange(day.relaxationStage(), 0, 3)
                    || !isInRange(day.totalTravelMinutes(), 0, 1440)
                    || !isInRange(day.totalDistanceKm(), 0, Double.MAX_VALUE)) {
                throw invalidResponse();
            }

            maxRelaxationStage = Math.max(maxRelaxationStage, day.relaxationStage());
            validateDayStops(request, day, candidates, scheduledPlaceIds, visited, earliest);
        }

        if (result.relaxationLevelReached() != maxRelaxationStage) {
            throw invalidResponse();
        }

        Set<String> excludedIds = new HashSet<>();
        for (var excluded : result.excludedPlaces()) {
            if (excluded == null
                    || !candidates.containsKey(excluded.placeId())
                    || scheduledPlaceIds.contains(excluded.placeId())
                    || !excludedIds.add(excluded.placeId())
                    || !isInRange(excluded.day(), firstDay, firstDay + request.days() - 1)
                    || excluded.reasonCode() == null
                    || isBlank(excluded.reason())) {
                throw invalidResponse();
            }
        }

        Set<String> unassignedIds = new HashSet<>(result.unassignedPlaceIds());
        if (unassignedIds.size() != result.unassignedPlaceIds().size()
                || !unassignedIds.equals(excludedIds)) {
            throw invalidResponse();
        }

        for (var candidate : candidates.values()) {
            boolean mustBeAccountedFor =
                    candidate.nodeType() == ItineraryStopNodeType.ATTRACTION
                            || request.mealWindows().isEmpty();

            if (mustBeAccountedFor
                    && !scheduledPlaceIds.contains(candidate.placeId())
                    && !excludedIds.contains(candidate.placeId())) {
                throw invalidResponse();
            }
        }

        for (var warning : result.warnings()) {
            if (warning == null
                    || warning.code() == null
                    || !isInRange(warning.day(), firstDay, firstDay + request.days() - 1)
                    || isBlank(warning.message())
                    || (warning.placeId() != null
                        && !candidates.containsKey(warning.placeId()))) {
                throw invalidResponse();
            }
        }
    }

    private void validateDayStops(
            RoutePlanningRequest request,
            RoutePlanningResult.DayItinerary day,
            Map<String, RoutePlanningRequest.PlaceNode> candidates,
            Set<String> scheduledPlaceIds,
            List<DayRecalculationRequest.VisitedStop> visited,
            int earliest) {

        var stops = day.stops();
        if (stops == null || stops.size() < visited.size() + 2) {
            throw invalidResponse();
        }

        int previousDeparture = request.dayStartMinute();
        long calculatedTravelMinutes = 0;

        for (int i = 0; i < stops.size(); i++) {
            var stop = stops.get(i);
            boolean historical = i > 0 && i <= visited.size();

            if (stop == null
                    || stop.order() == null
                    || stop.order() != i + 1
                    || stop.nodeType() == null
                    || isBlank(stop.name())
                    || !isInRange(stop.arrivalMinute(), request.dayStartMinute(), request.dayEndMinute())
                    || !isInRange(stop.departureMinute(), request.dayStartMinute(), request.dayEndMinute())
                    || stop.departureMinute() < stop.arrivalMinute()
                    || stop.arrivalMinute() < previousDeparture
                    || !isInRange(stop.travelMinutesFromPrev(), 0, 1440)
                    || !isInRange(stop.distanceKmFromPrev(), 0, Double.MAX_VALUE)
                    || stop.estimatedCost() == null
                    || stop.estimatedCost().signum() < 0
                    || stop.isSoftWindowRelaxed() == null
                    || !Boolean.valueOf(historical).equals(stop.isVisited())) {
                throw invalidResponse();
            }

            if ((stop.timeWindowStartMinute() == null) != (stop.timeWindowEndMinute() == null)) {
                throw invalidResponse();
            }

            if (stop.timeWindowStartMinute() != null
                    && (!isInRange(stop.timeWindowStartMinute(), 0, 1440)
                        || !isInRange(stop.timeWindowEndMinute(), 0, 1440)
                        || stop.timeWindowStartMinute() > stop.timeWindowEndMinute())) {
                throw invalidResponse();
            }

            calculatedTravelMinutes += stop.travelMinutesFromPrev();
            previousDeparture = stop.departureMinute();

            if (i == 0) {
                if (stop.nodeType() != ItineraryStopNodeType.START_ACCOMMODATION
                        || stop.arrivalMinute() != request.dayStartMinute()
                        || stop.travelMinutesFromPrev() != 0) {
                    throw invalidResponse();
                }
                validateAccommodationStop(request, stop);
                continue;
            }

            if (historical) {
                validatePreservedStop(visited.get(i - 1), stop);
                continue;
            }

            if (stop.arrivalMinute() < earliest) {
                throw invalidResponse();
            }

            if (i == stops.size() - 1) {
                if (stop.nodeType() != ItineraryStopNodeType.END_ACCOMMODATION) {
                    throw invalidResponse();
                }
                validateAccommodationStop(request, stop);
                continue;
            }

            if (stop.nodeType() == ItineraryStopNodeType.TIME_WINDOW_BREAK) {
                if (stop.placeId() != null
                        || stop.lat() != null
                        || stop.lng() != null
                        || stop.travelMinutesFromPrev() != 0
                        || stop.distanceKmFromPrev() != 0
                        || stop.departureMinute() <= stop.arrivalMinute()) {
                    throw invalidResponse();
                }
                continue;
            }

            var candidate = candidates.get(stop.placeId());
            if (candidate == null
                    || candidate.nodeType() != stop.nodeType()
                    || !scheduledPlaceIds.add(stop.placeId())
                    || !sameCoordinate(stop.lat(), candidate.lat())
                    || !sameCoordinate(stop.lng(), candidate.lng())
                    || stop.hoursConfidence() != candidate.hoursConfidence()
                    || stop.estimatedCost().compareTo(candidate.estimatedCost()) != 0
                    || stop.departureMinute() - stop.arrivalMinute() != candidate.visitDurationMinutes()) {
                throw invalidResponse();
            }
        }

        if (calculatedTravelMinutes != day.totalTravelMinutes()) {
            throw invalidResponse();
        }

        if (day.clusterCentroid() != null
                && (!isInRange(day.clusterCentroid().lat(), -90, 90)
                    || !isInRange(day.clusterCentroid().lng(), -180, 180))) {
            throw invalidResponse();
        }

        boolean hasPlace = stops.stream().anyMatch(stop -> stop.placeId() != null);
        boolean hasNewPlace = stops.stream()
                .anyMatch(stop -> stop.placeId() != null && !stop.isVisited());
        if ((hasNewPlace && day.distanceSource() == null)
                || (hasPlace && (day.polylineSource() == null
                    || isBlank(day.encodedPolyline())))) {
            throw invalidResponse();
        }

        if ((day.encodedPolyline() == null) != (day.polylineSource() == null)) {
            throw invalidResponse();
        }
    }

    private void validatePreservedStop(
            DayRecalculationRequest.VisitedStop expected,
            RoutePlanningResult.ScheduledStop actual) {
        if (!Objects.equals(expected.placeId(), actual.placeId())
                || !expected.name().equals(actual.name())
                || expected.nodeType() != actual.nodeType()
                || !sameNullableCoordinate(actual.lat(), expected.lat())
                || !sameNullableCoordinate(actual.lng(), expected.lng())
                || expected.arrivalMinute() != actual.arrivalMinute()
                || expected.departureMinute() != actual.departureMinute()
                || expected.travelMinutesFromPrev() != actual.travelMinutesFromPrev()
                || Math.abs(expected.distanceKmFromPrev() - actual.distanceKmFromPrev()) > 0.000001
                || expected.hoursConfidence() != actual.hoursConfidence()
                || expected.estimatedCost().compareTo(actual.estimatedCost()) != 0) {
            throw invalidResponse();
        }
    }

    private boolean sameNullableCoordinate(Double actual, Double expected) {
        return expected == null ? actual == null : sameCoordinate(actual, expected);
    }

    private void validateAccommodationStop(
            RoutePlanningRequest request,
            RoutePlanningResult.ScheduledStop stop) {

        if (stop.placeId() != null
                || !sameCoordinate(stop.lat(), request.accommodation().lat())
                || !sameCoordinate(stop.lng(), request.accommodation().lng())
                || !stop.arrivalMinute().equals(stop.departureMinute())) {
            throw invalidResponse();
        }
    }

    private boolean sameCoordinate(Double actual, double expected) {
        return actual != null
                && Double.isFinite(actual)
                && Math.abs(actual - expected) <= 0.000001;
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
                "Invalid optimization engine response"
        );
    }

    /** Defense in depth: Python must never publish a plan over its estimated cap. */
    private void validateResultBudget(BigDecimal cap, RoutePlanningResult result) {
        if (cap == null) {
            return;
        }
        BigDecimal total = result.days().stream()
                .flatMap(day -> day.stops().stream())
                .map(RoutePlanningResult.ScheduledStop::estimatedCost)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(cap) > 0) {
            throw invalidResponse();
        }
    }

    private ResponseStatusException invalidRouteRequest() {

        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid route planning request"
        );
    }
}