package com.tripoqus.service;

import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.MinimumTransferServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MinimumTransferServiceTest {

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private BalanceQueryService balanceQueryService;

    @Mock
    private OptimizationEngineClient optimizationEngineClient;

    private GroupAccessService groupAccessService;
    private MinimumTransferService minimumTransferService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        minimumTransferService = new MinimumTransferServiceImpl(
            groupRepository,
            groupAccessService,
            balanceQueryService,
            Optional.of(optimizationEngineClient)
        );
    }

    @Test
    void getMinimumTransfersShouldReturnSuggestionsFromOptimizationEngine() {
        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID userC = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY, false);

        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();
        balances.put(userA, new BigDecimal("600.00"));
        balances.put(userB, new BigDecimal("-300.00"));
        balances.put(userC, new BigDecimal("-300.00"));

        List<MinimumTransferResponse.TransferSuggestion> expectedSuggestions = List.of(
            new MinimumTransferResponse.TransferSuggestion(userB, userA, new BigDecimal("300.00")),
            new MinimumTransferResponse.TransferSuggestion(userC, userA, new BigDecimal("300.00"))
        );

        when(groupMemberRepository.existsActiveMembership(groupId, userA, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(balanceQueryService.getGroupBalances(groupId)).thenReturn(balances);
        when(optimizationEngineClient.calculateMinimumTransfers(groupId, Currency.TRY, balances))
            .thenReturn(expectedSuggestions);

        MinimumTransferResponse response = minimumTransferService.getMinimumTransfers(userA, groupId);

        assertEquals(groupId, response.groupId());
        assertEquals(Currency.TRY, response.currency());
        assertEquals(2, response.transfers().size());
        assertEquals(userB, response.transfers().get(0).fromUserId());
        assertEquals(userA, response.transfers().get(0).toUserId());
        assertEquals(0, new BigDecimal("300.00").compareTo(response.transfers().get(0).amount()));
        assertEquals(userC, response.transfers().get(1).fromUserId());
        assertEquals(userA, response.transfers().get(1).toUserId());
        assertEquals(0, new BigDecimal("300.00").compareTo(response.transfers().get(1).amount()));

        verify(optimizationEngineClient).calculateMinimumTransfers(groupId, Currency.TRY, balances);
    }

    @Test
    void getMinimumTransfersShouldReturnEmptyListWithoutCallingEngineWhenAllBalancesAreZero() {
        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.EUR, false);

        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();
        balances.put(userA, new BigDecimal("0.00"));
        balances.put(userB, new BigDecimal("0.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, userA, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(balanceQueryService.getGroupBalances(groupId)).thenReturn(balances);

        MinimumTransferResponse response = minimumTransferService.getMinimumTransfers(userA, groupId);

        assertEquals(groupId, response.groupId());
        assertEquals(Currency.EUR, response.currency());
        assertTrue(response.transfers().isEmpty());
        verifyNoInteractions(optimizationEngineClient);
    }

    @Test
    void getMinimumTransfersShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> minimumTransferService.getMinimumTransfers(outsiderId, groupId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(groupRepository, balanceQueryService, optimizationEngineClient);
    }

    @Test
    void getMinimumTransfersShouldThrowNotFoundWhenGroupIsDeletedOrMissing() {
        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, userA, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(buildGroup(groupId, Currency.TRY, true)));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> minimumTransferService.getMinimumTransfers(userA, groupId)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verifyNoInteractions(balanceQueryService, optimizationEngineClient);
    }

    @Test
    void getMinimumTransfersShouldThrowWhenZeroSumInvariantIsViolated() {
        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY, false);

        Map<UUID, BigDecimal> brokenBalances = new LinkedHashMap<>();
        brokenBalances.put(userA, new BigDecimal("600.00"));
        brokenBalances.put(userB, new BigDecimal("-200.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, userA, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(balanceQueryService.getGroupBalances(groupId)).thenReturn(brokenBalances);

        assertThrows(
            IllegalStateException.class,
            () -> minimumTransferService.getMinimumTransfers(userA, groupId)
        );

        verifyNoInteractions(optimizationEngineClient);
    }

    @Test
    void getMinimumTransfersShouldReturnServiceUnavailableWhenEngineClientIsMissing() {
        MinimumTransferService serviceWithoutClient = new MinimumTransferServiceImpl(
            groupRepository,
            groupAccessService,
            balanceQueryService,
            Optional.empty()
        );

        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY, false);

        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();
        balances.put(userA, new BigDecimal("100.00"));
        balances.put(userB, new BigDecimal("-100.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, userA, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(balanceQueryService.getGroupBalances(groupId)).thenReturn(balances);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> serviceWithoutClient.getMinimumTransfers(userA, groupId)
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
    }

    @Test
    void getMinimumTransfersShouldRejectNullIds() {
        UUID id = UUID.randomUUID();

        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> minimumTransferService.getMinimumTransfers(null, id))
                .getStatusCode()
        );
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> minimumTransferService.getMinimumTransfers(id, null))
                .getStatusCode()
        );
    }

    private Group buildGroup(UUID id, Currency currency, boolean isDeleted) {
        Group group = new Group();
        group.setId(id);
        group.setName("Test Group");
        group.setBaseCurrency(currency);
        group.setIsDeleted(isDeleted);
        return group;
    }
}