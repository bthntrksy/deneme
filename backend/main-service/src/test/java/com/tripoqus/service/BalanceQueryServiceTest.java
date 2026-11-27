package com.tripoqus.service;

import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.service.impl.BalanceQueryServiceImpl;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BalanceQueryServiceTest {

    @Mock
    private FinancialLedgerEntryRepository financialLedgerEntryRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    private GroupAccessService groupAccessService;
    private BalanceQueryService balanceQueryService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        balanceQueryService = new BalanceQueryServiceImpl(
            financialLedgerEntryRepository,
            groupMemberRepository,
            groupAccessService
        );
    }

    @Test
    void getNetBalanceShouldReturnNormalizedAmountFromLedger() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(financialLedgerEntryRepository.calculateNetBalanceByGroupIdAndUserId(groupId, userId))
            .thenReturn(new BigDecimal("600"));

        BigDecimal balance = balanceQueryService.getNetBalance(groupId, userId);

        assertEquals(new BigDecimal("600.00"), balance);
    }

    @Test
    void getNetBalanceShouldReturnZeroWhenUserHasNoLedgerEntries() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(financialLedgerEntryRepository.calculateNetBalanceByGroupIdAndUserId(groupId, userId))
            .thenReturn(null);

        BigDecimal balance = balanceQueryService.getNetBalance(groupId, userId);

        assertEquals(new BigDecimal("0.00"), balance);
    }

    @Test
    void getGroupBalancesShouldIncludeZeroBalanceForActiveMembersWithoutEntries() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();
        UUID userCId = UUID.randomUUID();

        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(
                buildActiveMember(userAId, "User A"),
                buildActiveMember(userBId, "User B"),
                buildActiveMember(userCId, "User C")
            ));
        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId))
            .thenReturn(List.<Object[]>of(
                new Object[]{userAId, new BigDecimal("300.00")},
                new Object[]{userBId, new BigDecimal("-300.00")}
            ));

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(groupId);

        assertEquals(3, balances.size());
        assertEquals(new BigDecimal("300.00"), balances.get(userAId));
        assertEquals(new BigDecimal("-300.00"), balances.get(userBId));
        assertEquals(new BigDecimal("0.00"), balances.get(userCId));
    }

    @Test
    void getNetBalanceWithActorShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        UUID targetUserId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> balanceQueryService.getNetBalance(outsiderId, groupId, targetUserId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(financialLedgerEntryRepository);
    }

    @Test
    void getGroupBalancesWithActorShouldReturnBalancesForActiveMember() {
        UUID groupId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, actorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(
                buildActiveMember(actorId, "Actor"),
                buildActiveMember(otherId, "Other")
            ));
        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId))
            .thenReturn(List.<Object[]>of(
                new Object[]{actorId, new BigDecimal("150.00")},
                new Object[]{otherId, new BigDecimal("-150.00")}
            ));

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(actorId, groupId);

        assertEquals(new BigDecimal("150.00"), balances.get(actorId));
        assertEquals(new BigDecimal("-150.00"), balances.get(otherId));
    }

    @Test
    void getGroupBalancesWithActorShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> balanceQueryService.getGroupBalances(outsiderId, groupId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(financialLedgerEntryRepository);
    }

    @Test
    void methodsShouldRejectNullIds() {
        UUID id = UUID.randomUUID();

        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> balanceQueryService.getNetBalance(null, id)).getStatusCode()
        );
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> balanceQueryService.getGroupBalances(null)).getStatusCode()
        );
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> balanceQueryService.getNetBalance(null, id, id)).getStatusCode()
        );
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> balanceQueryService.getGroupBalances(null, id)).getStatusCode()
        );
    }

    private GroupMember buildActiveMember(UUID userId, String fullName) {
        User user = new User();
        user.setId(userId);
        user.setFullName(fullName);

        GroupMember member = new GroupMember();
        member.setId(UUID.randomUUID());
        member.setUser(user);
        member.setStatus(GroupMemberStatus.ACTIVE);
        return member;
    }
}