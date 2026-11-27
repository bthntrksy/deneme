package com.tripoqus.service.impl;

import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.GroupAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BalanceQueryServiceImpl implements BalanceQueryService {

    private final FinancialLedgerEntryRepository financialLedgerEntryRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final GroupAccessService groupAccessService;

    public BalanceQueryServiceImpl(
        FinancialLedgerEntryRepository financialLedgerEntryRepository,
        GroupMemberRepository groupMemberRepository,
        GroupAccessService groupAccessService
    ) {
        this.financialLedgerEntryRepository = financialLedgerEntryRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.groupAccessService = groupAccessService;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal getNetBalance(UUID groupId, UUID userId) {
        if (groupId == null || userId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group ID and user ID are required");
        }
        BigDecimal rawBalance = financialLedgerEntryRepository.calculateNetBalanceByGroupIdAndUserId(groupId, userId);
        return normalizeAmount(rawBalance);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> getGroupBalances(UUID groupId) {
        if (groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group ID is required");
        }

        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
            groupId,
            GroupMemberStatus.ACTIVE
        );
        for (GroupMember member : activeMembers) {
            balances.put(member.getUser().getId(), BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }

        List<Object[]> rows = financialLedgerEntryRepository.findNetBalancesByGroupId(groupId);
        for (Object[] row : rows) {
            UUID userId = (UUID) row[0];
            BigDecimal amount = normalizeAmount((BigDecimal) row[1]);
            balances.put(userId, amount);
        }

        return balances;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal getNetBalance(UUID actorUserId, UUID groupId, UUID targetUserId) {
        if (actorUserId == null || groupId == null || targetUserId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and target user ID are required"
            );
        }
        groupAccessService.requireActiveMember(groupId, actorUserId);
        return getNetBalance(groupId, targetUserId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> getGroupBalances(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }
        groupAccessService.requireActiveMember(groupId, actorUserId);
        return getGroupBalances(groupId);
    }

    private BigDecimal normalizeAmount(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}