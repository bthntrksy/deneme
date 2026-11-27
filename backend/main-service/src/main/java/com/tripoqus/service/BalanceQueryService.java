package com.tripoqus.service;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

public interface BalanceQueryService {

    BigDecimal getNetBalance(UUID groupId, UUID userId);

    Map<UUID, BigDecimal> getGroupBalances(UUID groupId);

    BigDecimal getNetBalance(UUID actorUserId, UUID groupId, UUID targetUserId);

    Map<UUID, BigDecimal> getGroupBalances(UUID actorUserId, UUID groupId);
}