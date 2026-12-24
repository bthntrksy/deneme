package com.tripoqus;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.ExpenseStatus;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.repository.ExpenseRepository;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.ExpenseService;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupService;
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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class ExpenseAndLedgerIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private BalanceQueryService balanceQueryService;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private FinancialLedgerEntryRepository financialLedgerEntryRepository;

    @Test
    void createExpenseShouldCreateLedgerEntriesAndMaintainZeroSumFor900TryScenario() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");
        User userC = persistTestUser("User C");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB, userC), Currency.TRY);

        ExpenseResponse expense = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Restoran Yemeği",
                "Akşam yemeği hesabı",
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

        assertEquals(ExpenseStatus.ACTIVE, expense.status());
        assertEquals(3, expense.splits().size());

        List<FinancialLedgerEntry> ledgerEntries = financialLedgerEntryRepository.findAllByGroupIdWithUser(group.id());
        assertEquals(4, ledgerEntries.size());
        assertEquals(1, ledgerEntries.stream()
            .filter(e -> e.getEntryType() == FinancialLedgerEntryType.EXPENSE_PAID
                && "CREDIT".equals(e.getDirection().trim())
                && e.getUser().getId().equals(userA.getId())
                && e.getAmount().compareTo(new BigDecimal("900.00")) == 0)
            .count());
        assertEquals(3, ledgerEntries.stream()
            .filter(e -> e.getEntryType() == FinancialLedgerEntryType.EXPENSE_SPLIT_DEBT
                && "DEBIT".equals(e.getDirection().trim())
                && e.getAmount().compareTo(new BigDecimal("300.00")) == 0)
            .count());

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(userA.getId(), group.id());
        assertEquals(0, new BigDecimal("600.00").compareTo(balances.get(userA.getId())));
        assertEquals(0, new BigDecimal("-300.00").compareTo(balances.get(userB.getId())));
        assertEquals(0, new BigDecimal("-300.00").compareTo(balances.get(userC.getId())));

        BigDecimal totalSum = balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, BigDecimal.ZERO.compareTo(totalSum));
    }

    @Test
    void createExpenseShouldSplit100TryAcrossThreeMembersWithoutPennyLoss() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");
        User userC = persistTestUser("User C");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB, userC), Currency.TRY);

        ExpenseResponse expense = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Kahve Molası",
                null,
                ExpenseCategory.FOOD_DRINK,
                new BigDecimal("100.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userC.getId(), userA.getId(), userB.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        List<UUID> sortedIds = List.of(userA.getId(), userB.getId(), userC.getId()).stream()
            .sorted(Comparator.comparing(UUID::toString))
            .toList();

        ExpenseResponse detail = expenseService.getExpenseDetail(userB.getId(), group.id(), expense.id());
        Map<UUID, BigDecimal> splitMap = detail.splits().stream()
            .collect(java.util.stream.Collectors.toMap(
                s -> s.userId(),
                s -> s.shareAmount()
            ));

        assertEquals(0, new BigDecimal("33.34").compareTo(splitMap.get(sortedIds.get(0))));
        assertEquals(0, new BigDecimal("33.33").compareTo(splitMap.get(sortedIds.get(1))));
        assertEquals(0, new BigDecimal("33.33").compareTo(splitMap.get(sortedIds.get(2))));

        BigDecimal splitTotal = splitMap.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("100.00").compareTo(splitTotal));

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(group.id());
        BigDecimal balanceSum = balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceSum));
    }

    @Test
    void cancelExpenseShouldCreateReversalEntriesAndNeutralizeBalances() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");
        User userC = persistTestUser("User C");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB, userC), Currency.TRY);

        ExpenseResponse created = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Hatalı Müze Bileti",
                null,
                ExpenseCategory.TICKETS_ACTIVITIES,
                new BigDecimal("600.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId(), userB.getId(), userC.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException unauthorizedCancelEx = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.cancelExpense(userB.getId(), group.id(), created.id(), "Yetkisiz iptal")
        );
        assertEquals(HttpStatus.FORBIDDEN, unauthorizedCancelEx.getStatusCode());

        ExpenseResponse cancelled = expenseService.cancelExpense(
            userA.getId(),
            group.id(),
            created.id(),
            "Yanlış girildi"
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(ExpenseStatus.CANCELLED, cancelled.status());
        assertNotNull(cancelled.cancelledAt());
        assertEquals(userA.getId(), cancelled.cancelledByUserId());
        assertEquals("Yanlış girildi", cancelled.cancellationReason());
        assertTrue(cancelled.splits().stream().noneMatch(s -> Boolean.TRUE.equals(s.isActive())));

        List<FinancialLedgerEntry> ledgerEntries = financialLedgerEntryRepository.findAllByGroupIdWithUser(group.id());
        assertEquals(8, ledgerEntries.size());
        assertEquals(4, ledgerEntries.stream().filter(e -> e.getReversedEntry() != null).count());
        assertEquals(1, ledgerEntries.stream()
            .filter(e -> e.getEntryType() == FinancialLedgerEntryType.REVERSAL_DEBIT
                && "DEBIT".equals(e.getDirection().trim())
                && e.getReversedEntry() != null)
            .count());
        assertEquals(3, ledgerEntries.stream()
            .filter(e -> e.getEntryType() == FinancialLedgerEntryType.REVERSAL_CREDIT
                && "CREDIT".equals(e.getDirection().trim())
                && e.getReversedEntry() != null)
            .count());

        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(group.id(), userA.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(group.id(), userB.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(group.id(), userC.getId())));

        ResponseStatusException duplicateCancelEx = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.cancelExpense(userA.getId(), group.id(), created.id(), "İkinci iptal")
        );
        assertEquals(HttpStatus.CONFLICT, duplicateCancelEx.getStatusCode());
    }

    @Test
    void activeMemberWithoutLedgerEntriesShouldHaveZeroBalance() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");

        GroupResponse group = createGroupWithMembers(userA, List.of(userB), Currency.EUR);
        entityManager.flush();
        entityManager.clear();

        Map<UUID, BigDecimal> balances = balanceQueryService.getGroupBalances(userA.getId(), group.id());
        assertEquals(2, balances.size());
        assertEquals(0, BigDecimal.ZERO.compareTo(balances.get(userA.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(balances.get(userB.getId())));
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(userA.getId(), group.id(), userB.getId())));
    }

    @Test
    void failedExpenseCreationShouldNotPersistAnyExpenseSplitOrLedgerRecord() {
        User userA = persistTestUser("User A");
        User outsider = persistTestUser("Outsider");

        GroupResponse group = createGroupWithMembers(userA, List.of(), Currency.TRY);
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.createExpense(
                userA.getId(),
                group.id(),
                new CreateExpenseRequest(
                    "Geçersiz Katılımcı",
                    null,
                    ExpenseCategory.OTHER,
                    new BigDecimal("100.00"),
                    Currency.TRY,
                    userA.getId(),
                    List.of(userA.getId(), outsider.getId()),
                    null
                )
            )
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());

        assertTrue(expenseRepository.findAllByGroupIdWithUsers(group.id()).isEmpty());
        assertTrue(financialLedgerEntryRepository.findAllByGroupIdWithUser(group.id()).isEmpty());
    }

    @Test
    void unauthorizedUserShouldNotAccessExpensesOrBalances() {
        User userA = persistTestUser("User A");
        User outsider = persistTestUser("Outsider");

        GroupResponse group = createGroupWithMembers(userA, List.of(), Currency.TRY);
        ExpenseResponse created = expenseService.createExpense(
            userA.getId(),
            group.id(),
            new CreateExpenseRequest(
                "Taksi",
                null,
                ExpenseCategory.TRANSPORT,
                new BigDecimal("150.00"),
                Currency.TRY,
                userA.getId(),
                List.of(userA.getId()),
                null
            )
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(
                ResponseStatusException.class,
                () -> expenseService.getGroupExpenses(outsider.getId(), group.id())
            ).getStatusCode()
        );
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(
                ResponseStatusException.class,
                () -> expenseService.getExpenseDetail(outsider.getId(), group.id(), created.id())
            ).getStatusCode()
        );
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(
                ResponseStatusException.class,
                () -> balanceQueryService.getGroupBalances(outsider.getId(), group.id())
            ).getStatusCode()
        );
    }

    private GroupResponse createGroupWithMembers(User owner, List<User> members, Currency currency) {
        CreateGroupRequest request = new CreateGroupRequest(
            "Finance Test Group",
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
        user.setEmail("finance-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed-password");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }
}