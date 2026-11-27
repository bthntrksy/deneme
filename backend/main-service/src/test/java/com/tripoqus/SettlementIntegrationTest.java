package com.tripoqus;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.ExpenseStatus;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.entity.enums.SettlementPaymentStatus;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.ExpenseService;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.SettlementService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class SettlementIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private BalanceQueryService balanceQueryService;

    @Test
    void fullSettlementFlowShouldKeepPendingNeutralConfirmToZeroBalancesAndLockExpenses() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");
        User userC = persistTestUser("User C");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB, userC), Currency.TRY);

        ExpenseResponse expense = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Akşam Yemeği",
                null,
                ExpenseCategory.FOOD_DRINK,
                new BigDecimal("900.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId(), userB.getId(), userC.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        SettlementPaymentResponse paymentB = settlementService.createPayment(
            userB.getId(),
            group.id(),
            new CreateSettlementPaymentRequest(
                userA.getId(),
                new BigDecimal("300.00"),
                Currency.TRY,
                "idem-b-" + UUID.randomUUID(),
                "FAST ile gönderildi"
            )
        );
        SettlementPaymentResponse paymentC = settlementService.createPayment(
            userC.getId(),
            group.id(),
            new CreateSettlementPaymentRequest(
                userA.getId(),
                new BigDecimal("300.00"),
                Currency.TRY,
                "idem-c-" + UUID.randomUUID(),
                "Havale"
            )
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(SettlementPaymentStatus.PENDING, paymentB.status());
        assertEquals(SettlementPaymentStatus.PENDING, paymentC.status());

        // PENDING ödemeler bakiyeyi değiştirmemeli
        assertEquals(0, new BigDecimal("600.00").compareTo(balanceQueryService.getNetBalance(group.id(), userA.getId())));
        assertEquals(0, new BigDecimal("-300.00").compareTo(balanceQueryService.getNetBalance(group.id(), userB.getId())));
        assertEquals(0, new BigDecimal("-300.00").compareTo(balanceQueryService.getNetBalance(group.id(), userC.getId())));

        SettlementPaymentResponse confirmedB = settlementService.confirmPayment(userA.getId(), group.id(), paymentB.id());
        SettlementPaymentResponse confirmedC = settlementService.confirmPayment(userA.getId(), group.id(), paymentC.id());
        entityManager.flush();
        entityManager.clear();

        assertEquals(SettlementPaymentStatus.CONFIRMED, confirmedB.status());
        assertNotNull(confirmedB.confirmedAt());
        assertEquals(SettlementPaymentStatus.CONFIRMED, confirmedC.status());
        assertNotNull(confirmedC.confirmedAt());

        Map<UUID, BigDecimal> finalBalances = balanceQueryService.getGroupBalances(userA.getId(), group.id());
        assertEquals(0, BigDecimal.ZERO.compareTo(finalBalances.get(userA.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(finalBalances.get(userB.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(finalBalances.get(userC.getId())));

        ExpenseResponse lockedExpense = expenseService.getExpenseDetail(userA.getId(), group.id(), expense.id());
        assertTrue(Boolean.TRUE.equals(lockedExpense.hasSettledPaymentLock()));

        List<FinancialLedgerEntryResponse> ledger = settlementService.getGroupLedger(userA.getId(), group.id());
        assertEquals(8, ledger.size());
        assertEquals(2, ledger.stream()
            .filter(e -> e.entryType() == FinancialLedgerEntryType.SETTLEMENT_SENT
                && "CREDIT".equals(e.direction())
                && e.amount().compareTo(new BigDecimal("300.00")) == 0)
            .count());
        assertEquals(2, ledger.stream()
            .filter(e -> e.entryType() == FinancialLedgerEntryType.SETTLEMENT_RECEIVED
                && "DEBIT".equals(e.direction())
                && e.amount().compareTo(new BigDecimal("300.00")) == 0)
            .count());

        // Mükerrer onay engellenmeli
        ResponseStatusException duplicateConfirmEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.confirmPayment(userA.getId(), group.id(), paymentB.id())
        );
        assertEquals(HttpStatus.CONFLICT, duplicateConfirmEx.getStatusCode());
    }

    @Test
    void rejectedPaymentShouldNotCreateLedgerEntriesOrChangeBalances() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB), Currency.TRY);

        expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Taksi",
                null,
                ExpenseCategory.TRANSPORT,
                new BigDecimal("200.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId(), userB.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        SettlementPaymentResponse payment = settlementService.createPayment(
            userB.getId(),
            group.id(),
            new CreateSettlementPaymentRequest(
                userA.getId(),
                new BigDecimal("100.00"),
                Currency.TRY,
                "idem-reject-" + UUID.randomUUID(),
                "Nakit"
            )
        );
        entityManager.flush();
        entityManager.clear();

        SettlementPaymentResponse rejected = settlementService.rejectPayment(
            userA.getId(),
            group.id(),
            payment.id(),
            "Ödeme ulaşmadı"
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(SettlementPaymentStatus.REJECTED, rejected.status());
        assertNotNull(rejected.rejectedAt());
        assertEquals("Ödeme ulaşmadı", rejected.rejectionReason());

        assertEquals(0, new BigDecimal("100.00").compareTo(balanceQueryService.getNetBalance(group.id(), userA.getId())));
        assertEquals(0, new BigDecimal("-100.00").compareTo(balanceQueryService.getNetBalance(group.id(), userB.getId())));

        List<FinancialLedgerEntryResponse> ledger = settlementService.getGroupLedger(userA.getId(), group.id());
        assertTrue(ledger.stream().noneMatch(e -> e.sourcePaymentId() != null));
    }

    @Test
    void idempotencyShouldReturnSamePaymentForIdenticalRequestAndRejectDifferentPayload() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB), Currency.TRY);

        expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Otel",
                null,
                ExpenseCategory.ACCOMMODATION,
                new BigDecimal("400.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId(), userB.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        String idemKey = "idem-dup-" + UUID.randomUUID();
        CreateSettlementPaymentRequest sameRequest = new CreateSettlementPaymentRequest(
            userA.getId(),
            new BigDecimal("200.00"),
            Currency.TRY,
            idemKey,
            "Otel payı"
        );

        SettlementPaymentResponse first = settlementService.createPayment(userB.getId(), group.id(), sameRequest);
        SettlementPaymentResponse second = settlementService.createPayment(userB.getId(), group.id(), sameRequest);

        assertEquals(first.id(), second.id());

        CreateSettlementPaymentRequest differentAmountRequest = new CreateSettlementPaymentRequest(
            userA.getId(),
            new BigDecimal("150.00"),
            Currency.TRY,
            idemKey,
            "Otel payı"
        );

        ResponseStatusException conflictEx = assertThrows(
            ResponseStatusException.class,
            () -> settlementService.createPayment(userB.getId(), group.id(), differentAmountRequest)
        );
        assertEquals(HttpStatus.CONFLICT, conflictEx.getStatusCode());
    }

    @Test
    void cancellingLockedExpenseAfterConfirmedPaymentShouldPreservePaymentAndCreateRefundBalance() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB), Currency.TRY);

        ExpenseResponse expense = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Müze Bileti",
                null,
                ExpenseCategory.TICKETS_ACTIVITIES,
                new BigDecimal("200.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId(), userB.getId()),
                null
            )
        );
        SettlementPaymentResponse payment = settlementService.createPayment(
            userB.getId(),
            group.id(),
            new CreateSettlementPaymentRequest(
                userA.getId(),
                new BigDecimal("100.00"),
                Currency.TRY,
                "idem-lock-" + UUID.randomUUID(),
                null
            )
        );
        settlementService.confirmPayment(userA.getId(), group.id(), payment.id());
        entityManager.flush();
        entityManager.clear();

        ExpenseResponse cancelled = expenseService.cancelExpense(
            userA.getId(),
            group.id(),
            expense.id(),
            "Bilet iade edildi"
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(ExpenseStatus.CANCELLED, cancelled.status());
        assertTrue(Boolean.TRUE.equals(cancelled.hasSettledPaymentLock()));
        assertTrue(cancelled.splits().stream().allMatch(s -> Boolean.TRUE.equals(s.isActive())));

        // Ödeme silinmediği için şimdi A'nın B'ye 100 TL iade borcu oluşmalı
        assertEquals(0, new BigDecimal("-100.00").compareTo(balanceQueryService.getNetBalance(group.id(), userA.getId())));
        assertEquals(0, new BigDecimal("100.00").compareTo(balanceQueryService.getNetBalance(group.id(), userB.getId())));
    }

    private GroupResponse createGroupWithMembers(User owner, List<User> members, Currency currency) {
        CreateGroupRequest request = new CreateGroupRequest(
            "Settlement Test Group",
            null,
            "Istanbul",
            41.0082,
            28.9784,
            null,
            null,
            null,
            LocalDate.now().plusDays(5),
            LocalDate.now().plusDays(10),
            LocalTime.of(9, 0),
            LocalTime.of(21, 0),
            "Europe/Istanbul",
            currency,
            10
        );
        GroupResponse group = groupService.createGroup(owner.getId(), request);
        if (!members.isEmpty()) {
            GroupInviteResponse invite = groupInviteService.createInvite(
                owner.getId(),
                group.id(),
                new CreateInviteRequest(48, 10)
            );
            for (User member : members) {
                groupInviteService.joinGroup(member.getId(), new JoinGroupRequest(invite.inviteCode()));
            }
        }
        return group;
    }

    private User persistTestUser(String fullName) {
        User user = new User();
        user.setEmail("settlement-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed-password");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }
}