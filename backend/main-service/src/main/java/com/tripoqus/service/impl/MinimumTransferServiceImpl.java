package com.tripoqus.service.impl;

import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.MinimumTransferService;
import com.tripoqus.service.OptimizationEngineClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class MinimumTransferServiceImpl implements MinimumTransferService {

    private final GroupRepository groupRepository;
    private final GroupAccessService groupAccessService;
    private final BalanceQueryService balanceQueryService;
    private final Optional<OptimizationEngineClient> optimizationEngineClient;

    public MinimumTransferServiceImpl(
            GroupRepository groupRepository,
            GroupAccessService groupAccessService,
            BalanceQueryService balanceQueryService,
            Optional<OptimizationEngineClient> optimizationEngineClient) {
        this.groupRepository = groupRepository;
        this.groupAccessService = groupAccessService;
        this.balanceQueryService = balanceQueryService;
        this.optimizationEngineClient = optimizationEngineClient;
    }

    @Override
    public MinimumTransferResponse getMinimumTransfers(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = groupRepository.findById(groupId)
                .filter(g -> !Boolean.TRUE.equals(g.getIsDeleted()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(groupId);
        verifyZeroSum(groupId, balances);

        long nonZeroBalanceCount = balances.values()
                .stream()
                .filter(amount -> amount.signum() != 0)
                .count();

        if (nonZeroBalanceCount > 15) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Exact minimum transfer supports at most 15 participants");
        }

        boolean allSettled = balances.values().stream()
                .allMatch(amount -> amount.compareTo(BigDecimal.ZERO) == 0);
        if (allSettled) {
            return new MinimumTransferResponse(groupId, group.getBaseCurrency(), List.of());
        }

        OptimizationEngineClient client = optimizationEngineClient.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Optimization engine is currently unavailable"));

        List<MinimumTransferResponse.TransferSuggestion> suggestions = client.calculateMinimumTransfers(
                groupId,
                group.getBaseCurrency(),
                balances);

        if (suggestions == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Invalid optimization engine response");
        }

        return new MinimumTransferResponse(
                groupId,
                group.getBaseCurrency(),
                suggestions);
    }

    private void verifyZeroSum(UUID groupId, Map<UUID, BigDecimal> balances) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal amount : balances.values()) {
            if (amount != null) {
                total = total.add(amount);
            }
        }
        if (total.compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalStateException(
                    "Zero-sum invariant violated for group " + groupId + ": sum=" + total);
        }
    }
}