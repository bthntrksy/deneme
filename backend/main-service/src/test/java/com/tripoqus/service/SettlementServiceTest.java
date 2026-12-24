package com.tripoqus.service;

import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.SettlementPayment;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.SettlementPaymentStatus;
import com.tripoqus.repository.ExpenseRepository;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.SettlementPaymentRepository;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.SettlementServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SettlementServiceTest {

    @Mock
    private SettlementPaymentRepository settlementPaymentRepository;

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private ExpenseRepository expenseRepository;

    @Mock
    private FinancialLedgerEntryRepository financialLedgerEntryRepository;

    @Mock
    private BalanceQueryService balanceQueryService;

    @Mock
    private FinancialLedgerService financialLedgerService;

    private GroupAccessService groupAccessService;
    private SettlementService settlementService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        settlementService = new SettlementServiceImpl(
            settlementPaymentRepository,
            groupRepository,
            groupMemberRepository,
            expenseRepository,
            financialLedgerEntryRepository,
            groupAccessService,
            balanceQueryService,
            financialLedgerService
        );
    }

    @Test
    void createPaymentShouldCreatePendingPaymentWithoutTouchingLedger() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByIdempotencyKeyWithUsers("idem-key-1"))
            .thenReturn(Optional.empty());
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(buildActiveMember(group, debtor), buildActiveMember(group, creditor)));
        when(balanceQueryService.getNetBalance(groupId, debtorId)).thenReturn(new BigDecimal("-300.00"));
        when(balanceQueryService.getNetBalance(groupId, creditorId)).thenReturn(new BigDecimal("600.00"));
        when(settlementPaymentRepository.save(any(SettlementPayment.class))).thenAnswer(invocation -> {
            SettlementPayment saved = invocation.getArgument(0);
            saved.setId(paymentId);
            saved.setCreatedAt(OffsetDateTime.now());
            return saved;
        });

        CreateSettlementPaymentRequest request = new CreateSettlementPaymentRequest(
            creditorId,
            new BigDecimal("300.00"),
            Currency.TRY,
            "  idem-key-1  ",
            "  FAST ile gönderdim  "
        );

        SettlementPaymentResponse response = settlementService.createPayment(debtorId, groupId, request);

        assertEquals(paymentId, response.id());
        assertEquals(groupId, response.groupId());
        assertEquals(debtorId, response.fromUserId());
        assertEquals(creditorId, response.toUserId());
        assertEquals(0, new BigDecimal("300.00").compareTo(response.amount()));
        assertEquals(Currency.TRY, response.currency());
        assertEquals("idem-key-1", response.idempotencyKey());
        assertEquals(SettlementPaymentStatus.PENDING, response.status());
        assertEquals("FAST ile gönderdim", response.note());

        verify(groupRepository).findActiveByIdForUpdate(groupId);
        verifyNoInteractions(financialLedgerService, expenseRepository);
    }

    @Test
    void createPaymentShouldReturnExistingPaymentForMatchingIdempotentRequest() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment existing = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-key-1",
            SettlementPaymentStatus.PENDING,
            "Havale"
        );

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByIdempotencyKeyWithUsers("idem-key-1"))
            .thenReturn(Optional.of(existing));

        CreateSettlementPaymentRequest request = new CreateSettlementPaymentRequest(
            creditorId,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-key-1",
            "Havale"
        );

        SettlementPaymentResponse response = settlementService.createPayment(debtorId, groupId, request);

        assertEquals(existing.getId(), response.id());
        verify(settlementPaymentRepository, never()).save(any());
        verifyNoInteractions(balanceQueryService, financialLedgerService);
    }

    @Test
    void createPaymentShouldThrowConflictWhenIdempotencyKeyUsedWithDifferentPayload() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment existing = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-key-1",
            SettlementPaymentStatus.PENDING,
            "Havale"
        );

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByIdempotencyKeyWithUsers("idem-key-1"))
            .thenReturn(Optional.of(existing));

        CreateSettlementPaymentRequest differentAmountRequest = new CreateSettlementPaymentRequest(
            creditorId,
            new BigDecimal("250.00"),
            Currency.TRY,
            "idem-key-1",
            "Havale"
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.createPayment(debtorId, groupId, differentAmountRequest)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(settlementPaymentRepository, never()).save(any());
    }

    @Test
    void createPaymentShouldRejectSelfPaymentAndCurrencyMismatch() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.EUR);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByIdempotencyKeyWithUsers(any())).thenReturn(Optional.empty());

        CreateSettlementPaymentRequest selfRequest = new CreateSettlementPaymentRequest(
            userAId,
            new BigDecimal("100.00"),
            Currency.EUR,
            "idem-self",
            null
        );
        ResponseStatusException selfEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.createPayment(userAId, groupId, selfRequest)
        );
        assertEquals(HttpStatus.BAD_REQUEST, selfEx.getStatusCode());

        CreateSettlementPaymentRequest wrongCurrencyRequest = new CreateSettlementPaymentRequest(
            userBId,
            new BigDecimal("100.00"),
            Currency.TRY,
            "idem-currency",
            null
        );
        ResponseStatusException currencyEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.createPayment(userAId, groupId, wrongCurrencyRequest)
        );
        assertEquals(HttpStatus.BAD_REQUEST, currencyEx.getStatusCode());
    }

    @Test
    void createPaymentShouldRejectWhenAmountExceedsDebtOrCredit() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByIdempotencyKeyWithUsers("idem-over"))
            .thenReturn(Optional.empty());
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(buildActiveMember(group, debtor), buildActiveMember(group, creditor)));
        when(balanceQueryService.getNetBalance(groupId, debtorId)).thenReturn(new BigDecimal("-300.00"));
        when(balanceQueryService.getNetBalance(groupId, creditorId)).thenReturn(new BigDecimal("600.00"));

        CreateSettlementPaymentRequest overpayRequest = new CreateSettlementPaymentRequest(
            creditorId,
            new BigDecimal("350.00"),
            Currency.TRY,
            "idem-over",
            null
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.createPayment(debtorId, groupId, overpayRequest)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(settlementPaymentRepository, never()).save(any());
    }

    @Test
    void confirmPaymentShouldLockGroupThenPaymentRecordLedgerAndLockExpenses() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment payment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-confirm",
            SettlementPaymentStatus.PENDING,
            null
        );

        when(groupMemberRepository.existsActiveMembership(groupId, creditorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, payment.getId()))
            .thenReturn(Optional.of(payment));
        when(balanceQueryService.getNetBalance(groupId, debtorId)).thenReturn(new BigDecimal("-300.00"));
        when(balanceQueryService.getNetBalance(groupId, creditorId)).thenReturn(new BigDecimal("600.00"));
        when(settlementPaymentRepository.save(any(SettlementPayment.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        SettlementPaymentResponse response = settlementService.confirmPayment(creditorId, groupId, payment.getId());

        assertEquals(SettlementPaymentStatus.CONFIRMED, response.status());
        assertNotNull(response.confirmedAt());

        InOrder inOrder = inOrder(
            groupRepository,
            settlementPaymentRepository,
            financialLedgerService,
            expenseRepository
        );
        inOrder.verify(groupRepository).findActiveByIdForUpdate(groupId);
        inOrder.verify(settlementPaymentRepository).findByGroupIdAndIdForUpdate(groupId, payment.getId());
        inOrder.verify(settlementPaymentRepository).save(payment);
        inOrder.verify(settlementPaymentRepository).flush();
        inOrder.verify(financialLedgerService).recordSettlementEntries(payment);
        inOrder.verify(expenseRepository).lockActiveExpensesByGroupId(groupId);
    }

    @Test
    void confirmPaymentShouldRejectNonRecipient() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment payment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-forbid",
            SettlementPaymentStatus.PENDING,
            null
        );

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, payment.getId()))
            .thenReturn(Optional.of(payment));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.confirmPayment(debtorId, groupId, payment.getId())
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(financialLedgerService, expenseRepository);
    }

    @Test
    void confirmPaymentShouldThrowConflictWhenAlreadyConfirmedOrBalanceChanged() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment confirmedPayment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-done",
            SettlementPaymentStatus.CONFIRMED,
            null
        );

        when(groupMemberRepository.existsActiveMembership(groupId, creditorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, confirmedPayment.getId()))
            .thenReturn(Optional.of(confirmedPayment));

        ResponseStatusException alreadyConfirmedEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.confirmPayment(creditorId, groupId, confirmedPayment.getId())
        );
        assertEquals(HttpStatus.CONFLICT, alreadyConfirmedEx.getStatusCode());

        SettlementPayment pendingPayment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-stale",
            SettlementPaymentStatus.PENDING,
            null
        );
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, pendingPayment.getId()))
            .thenReturn(Optional.of(pendingPayment));
        when(balanceQueryService.getNetBalance(groupId, debtorId)).thenReturn(new BigDecimal("-100.00"));
        when(balanceQueryService.getNetBalance(groupId, creditorId)).thenReturn(new BigDecimal("600.00"));

        ResponseStatusException staleBalanceEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.confirmPayment(creditorId, groupId, pendingPayment.getId())
        );
        assertEquals(HttpStatus.CONFLICT, staleBalanceEx.getStatusCode());
        verifyNoInteractions(financialLedgerService, expenseRepository);
    }

    @Test
    void rejectPaymentShouldMarkRejectedWithoutTouchingLedger() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment payment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-reject",
            SettlementPaymentStatus.PENDING,
            null
        );

        when(groupMemberRepository.existsActiveMembership(groupId, creditorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, payment.getId()))
            .thenReturn(Optional.of(payment));
        when(settlementPaymentRepository.save(any(SettlementPayment.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        SettlementPaymentResponse response = settlementService.rejectPayment(
            creditorId,
            groupId,
            payment.getId(),
            "  Hesaba geçmedi  "
        );

        assertEquals(SettlementPaymentStatus.REJECTED, response.status());
        assertNotNull(response.rejectedAt());
        assertEquals("Hesaba geçmedi", response.rejectionReason());
        verifyNoInteractions(financialLedgerService, expenseRepository);
    }

    @Test
    void rejectPaymentShouldRejectNonRecipient() {
        UUID groupId = UUID.randomUUID();
        UUID debtorId = UUID.randomUUID();
        UUID creditorId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User debtor = buildUser(debtorId, "User B");
        User creditor = buildUser(creditorId, "User A");
        SettlementPayment payment = buildPayment(
            group,
            debtor,
            creditor,
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-reject-forbid",
            SettlementPaymentStatus.PENDING,
            null
        );

        when(groupMemberRepository.existsActiveMembership(groupId, debtorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, payment.getId()))
            .thenReturn(Optional.of(payment));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.rejectPayment(debtorId, groupId, payment.getId(), "İptal")
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(settlementPaymentRepository, never()).save(any());
    }

    @Test
    void getGroupLedgerShouldReturnEntriesForActiveMemberAndRejectOutsider() {
        UUID groupId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User member = buildUser(memberId, "User A");

        FinancialLedgerEntry entry = new FinancialLedgerEntry();
        entry.setId(UUID.randomUUID());
        entry.setGroup(group);
        entry.setUser(member);
        entry.setEntryType(FinancialLedgerEntryType.SETTLEMENT_SENT);
        entry.setDirection("CREDIT");
        entry.setAmount(new BigDecimal("300.00"));
        entry.setCurrency(Currency.TRY);
        entry.setDescription("Settlement sent");
        entry.setCreatedAt(OffsetDateTime.now());

        when(groupMemberRepository.existsActiveMembership(groupId, memberId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId))
            .thenReturn(List.of(entry));

        List<FinancialLedgerEntryResponse> ledger = settlementService.getGroupLedger(memberId, groupId);
        assertEquals(1, ledger.size());
        assertEquals("CREDIT", ledger.get(0).direction());
        assertEquals(FinancialLedgerEntryType.SETTLEMENT_SENT, ledger.get(0).entryType());

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.getGroupLedger(outsiderId, groupId)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void getGroupLedgerWithPageableShouldReturnPagedEntriesForActiveMemberAndRejectOutsider() {
        UUID groupId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 1);

        Group group = buildGroup(groupId, Currency.TRY);
        User member = buildUser(memberId, "User A");

        FinancialLedgerEntry entry = new FinancialLedgerEntry();
        entry.setId(UUID.randomUUID());
        entry.setGroup(group);
        entry.setUser(member);
        entry.setEntryType(FinancialLedgerEntryType.SETTLEMENT_SENT);
        entry.setDirection("CREDIT");
        entry.setAmount(new BigDecimal("300.00"));
        entry.setCurrency(Currency.TRY);
        entry.setDescription("Settlement sent");
        entry.setCreatedAt(OffsetDateTime.now());

        when(groupMemberRepository.existsActiveMembership(groupId, memberId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId, pageable))
            .thenReturn(new PageImpl<>(List.of(entry), pageable, 2));

        Page<FinancialLedgerEntryResponse> page = settlementService.getGroupLedger(memberId, groupId, pageable);
        assertEquals(2, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(1, page.getContent().size());
        assertEquals("CREDIT", page.getContent().get(0).direction());
        assertEquals(FinancialLedgerEntryType.SETTLEMENT_SENT, page.getContent().get(0).entryType());

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.getGroupLedger(outsiderId, groupId, pageable)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    private Group buildGroup(UUID id, Currency baseCurrency) {
        Group group = new Group();
        group.setId(id);
        group.setName("Test Group");
        group.setBaseCurrency(baseCurrency);
        return group;
    }

    private User buildUser(UUID id, String fullName) {
        User user = new User();
        user.setId(id);
        user.setFullName(fullName);
        return user;
    }

    private GroupMember buildActiveMember(Group group, User user) {
        GroupMember gm = new GroupMember();
        gm.setId(UUID.randomUUID());
        gm.setGroup(group);
        gm.setUser(user);
        gm.setStatus(GroupMemberStatus.ACTIVE);
        return gm;
    }

    private SettlementPayment buildPayment(
        Group group,
        User fromUser,
        User toUser,
        BigDecimal amount,
        Currency currency,
        String idempotencyKey,
        SettlementPaymentStatus status,
        String note
    ) {
        SettlementPayment payment = new SettlementPayment();
        payment.setId(UUID.randomUUID());
        payment.setGroup(group);
        payment.setFromUser(fromUser);
        payment.setToUser(toUser);
        payment.setAmount(amount);
        payment.setCurrency(currency);
        payment.setIdempotencyKey(idempotencyKey);
        payment.setStatus(status);
        payment.setNote(note);
        payment.setCreatedAt(OffsetDateTime.now());
        return payment;
    }
}