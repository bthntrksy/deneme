package com.tripoqus.service;

import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;

public interface OptimizationEngineClient {

        List<MinimumTransferResponse.TransferSuggestion> calculateMinimumTransfers(
                        UUID groupId,
                        Currency currency,
                        Map<UUID, BigDecimal> netBalances);

        DiscoveryResult discoverPlaces(
                        DiscoveryRequest request);

        RoutePlanningResult planRoute(
                        RoutePlanningRequest request);
}