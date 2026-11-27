package com.tripoqus.service;

import com.tripoqus.entity.Expense;
import com.tripoqus.entity.ExpenseSplit;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.service.impl.FinancialLedgerServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FinancialLedgerServiceTest {

    @Mock
    private FinancialLedgerEntryRepository financialLedgerEntryRepository;

    private FinancialLedgerService financialLedgerService;

    @BeforeEach
    void setUp() {
        financialLedgerService = new FinancialLedgerServiceImpl(financialLedgerEntryRepository);
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordExpenseEntriesShouldCreateCreditForPayerAndDebitsForSplits() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");
        User userB = buildUser(UUID.randomUUID(), "User B");
        User userC = buildUser(UUID.randomUUID(), "User C");

        Expense expense = buildExpense(group, userA, "Dinner", new BigDecimal("900.00"), Currency.TRY);
        ExpenseSplit splitA = buildSplit(expense, userA, new BigDecimal("300.00"));
        ExpenseSplit splitB = buildSplit(expense, userB, new BigDecimal("300.00"));
        ExpenseSplit splitC = buildSplit(expense, userC, new BigDecimal("300.00"));

        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{userA.getId(), new BigDecimal("600.00")},
            new Object[]{userB.getId(), new BigDecimal("-300.00")},
            new Object[]{userC.getId(), new BigDecimal("-300.00")}
        ));

        financialLedgerService.recordExpenseEntries(expense, List.of(splitA, splitB, splitC));

        ArgumentCaptor<List<FinancialLedgerEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(financialLedgerEntryRepository).saveAll(captor.capture());
        verify(financialLedgerEntryRepository).flush();

        List<FinancialLedgerEntry> savedEntries = captor.getValue();
        assertEquals(4, savedEntries.size());

        FinancialLedgerEntry paidEntry = savedEntries.get(0);
        assertEquals(userA.getId(), paidEntry.getUser().getId());
        assertEquals(FinancialLedgerEntryType.EXPENSE_PAID, paidEntry.getEntryType());
        assertEquals("CREDIT", paidEntry.getDirection());
        assertEquals(0, new BigDecimal("900.00").compareTo(paidEntry.getAmount()));
        assertEquals(expense.getId(), paidEntry.getSourceExpense().getId());
        assertNull(paidEntry.getSourceSplit());

        for (int i = 1; i <= 3; i++) {
            FinancialLedgerEntry debtEntry = savedEntries.get(i);
            assertEquals(FinancialLedgerEntryType.EXPENSE_SPLIT_DEBT, debtEntry.getEntryType());
            assertEquals("DEBIT", debtEntry.getDirection());
            assertEquals(0, new BigDecimal("300.00").compareTo(debtEntry.getAmount()));
            assertEquals(expense.getId(), debtEntry.getSourceExpense().getId());
            assertNotNull(debtEntry.getSourceSplit());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordExpenseEntriesShouldSkipZeroAmountSplits() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");
        User userB = buildUser(UUID.randomUUID(), "User B");
        User userC = buildUser(UUID.randomUUID(), "User C");

        Expense expense = buildExpense(group, userA, "Tiny Expense", new BigDecimal("0.02"), Currency.TRY);
        ExpenseSplit splitA = buildSplit(expense, userA, new BigDecimal("0.01"));
        ExpenseSplit splitB = buildSplit(expense, userB, new BigDecimal("0.01"));
        ExpenseSplit splitC = buildSplit(expense, userC, new BigDecimal("0.00"));

        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{userA.getId(), new BigDecimal("0.01")},
            new Object[]{userB.getId(), new BigDecimal("-0.01")}
        ));

        financialLedgerService.recordExpenseEntries(expense, List.of(splitA, splitB, splitC));

        ArgumentCaptor<List<FinancialLedgerEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(financialLedgerEntryRepository).saveAll(captor.capture());

        List<FinancialLedgerEntry> savedEntries = captor.getValue();
        assertEquals(3, savedEntries.size());
        assertTrue(savedEntries.stream().noneMatch(e -> e.getUser().getId().equals(userC.getId())));
    }

    @Test
    void recordExpenseEntriesShouldThrowWhenZeroSumInvariantIsViolated() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");

        Expense expense = buildExpense(group, userA, "Broken Sum", new BigDecimal("100.00"), Currency.TRY);
        ExpenseSplit splitA = buildSplit(expense, userA, new BigDecimal("100.00"));

        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{userA.getId(), new BigDecimal("50.00")}
        ));

        assertThrows(
            IllegalStateException.class,
            () -> financialLedgerService.recordExpenseEntries(expense, List.of(splitA))
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void reverseExpenseEntriesShouldCreateOppositeEntriesLinkedToOriginals() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");
        User userB = buildUser(UUID.randomUUID(), "User B");

        Expense expense = buildExpense(group, userA, "Hotel", new BigDecimal("600.00"), Currency.EUR);
        ExpenseSplit splitB = buildSplit(expense, userB, new BigDecimal("600.00"));

        FinancialLedgerEntry originalCredit = new FinancialLedgerEntry();
        originalCredit.setId(UUID.randomUUID());
        originalCredit.setGroup(group);
        originalCredit.setUser(userA);
        originalCredit.setEntryType(FinancialLedgerEntryType.EXPENSE_PAID);
        originalCredit.setDirection("CREDIT");
        originalCredit.setAmount(new BigDecimal("600.00"));
        originalCredit.setCurrency(Currency.EUR);
        originalCredit.setSourceExpense(expense);
        originalCredit.setDescription("Expense paid: Hotel");

        FinancialLedgerEntry originalDebit = new FinancialLedgerEntry();
        originalDebit.setId(UUID.randomUUID());
        originalDebit.setGroup(group);
        originalDebit.setUser(userB);
        originalDebit.setEntryType(FinancialLedgerEntryType.EXPENSE_SPLIT_DEBT);
        originalDebit.setDirection("DEBIT ");
        originalDebit.setAmount(new BigDecimal("600.00"));
        originalDebit.setCurrency(Currency.EUR);
        originalDebit.setSourceExpense(expense);
        originalDebit.setSourceSplit(splitB);
        originalDebit.setDescription("Expense share: Hotel");

        when(financialLedgerEntryRepository.existsBySourceExpenseIdAndReversedEntryIsNotNull(expense.getId()))
            .thenReturn(false);
        when(financialLedgerEntryRepository.findOriginalEntriesBySourceExpenseId(expense.getId()))
            .thenReturn(List.of(originalCredit, originalDebit));
        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{userA.getId(), new BigDecimal("0.00")},
            new Object[]{userB.getId(), new BigDecimal("0.00")}
        ));

        financialLedgerService.reverseExpenseEntries(expense);

        ArgumentCaptor<List<FinancialLedgerEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(financialLedgerEntryRepository).saveAll(captor.capture());
        verify(financialLedgerEntryRepository).flush();

        List<FinancialLedgerEntry> reversals = captor.getValue();
        assertEquals(2, reversals.size());

        FinancialLedgerEntry revDebit = reversals.get(0);
        assertEquals(FinancialLedgerEntryType.REVERSAL_DEBIT, revDebit.getEntryType());
        assertEquals("DEBIT", revDebit.getDirection());
        assertEquals(0, new BigDecimal("600.00").compareTo(revDebit.getAmount()));
        assertEquals(originalCredit.getId(), revDebit.getReversedEntry().getId());
        assertEquals(expense.getId(), revDebit.getSourceExpense().getId());
        assertNull(revDebit.getSourceSplit());

        FinancialLedgerEntry revCredit = reversals.get(1);
        assertEquals(FinancialLedgerEntryType.REVERSAL_CREDIT, revCredit.getEntryType());
        assertEquals("CREDIT", revCredit.getDirection());
        assertEquals(0, new BigDecimal("600.00").compareTo(revCredit.getAmount()));
        assertEquals(originalDebit.getId(), revCredit.getReversedEntry().getId());
        assertEquals(expense.getId(), revCredit.getSourceExpense().getId());
        assertEquals(splitB.getId(), revCredit.getSourceSplit().getId());
    }

    @Test
    void reverseExpenseEntriesShouldRejectDuplicateReversal() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");
        Expense expense = buildExpense(group, userA, "Hotel", new BigDecimal("600.00"), Currency.EUR);

        when(financialLedgerEntryRepository.existsBySourceExpenseIdAndReversedEntryIsNotNull(expense.getId()))
            .thenReturn(true);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> financialLedgerService.reverseExpenseEntries(expense)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(financialLedgerEntryRepository, never()).saveAll(anyList());
    }

    @Test
    void reverseExpenseEntriesShouldRejectWhenNoOriginalEntriesExist() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId);
        User userA = buildUser(UUID.randomUUID(), "User A");
        Expense expense = buildExpense(group, userA, "Hotel", new BigDecimal("600.00"), Currency.EUR);

        when(financialLedgerEntryRepository.existsBySourceExpenseIdAndReversedEntryIsNotNull(expense.getId()))
            .thenReturn(false);
        when(financialLedgerEntryRepository.findOriginalEntriesBySourceExpenseId(expense.getId()))
            .thenReturn(List.of());

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> financialLedgerService.reverseExpenseEntries(expense)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(financialLedgerEntryRepository, never()).saveAll(anyList());
    }

    @Test
    void verifyZeroSumInvariantShouldPassWhenBalancesSumToZero() {
        UUID groupId = UUID.randomUUID();

        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{UUID.randomUUID(), new BigDecimal("600.00")},
            new Object[]{UUID.randomUUID(), new BigDecimal("-300.00")},
            new Object[]{UUID.randomUUID(), new BigDecimal("-300.00")}
        ));

        assertDoesNotThrow(() -> financialLedgerService.verifyZeroSumInvariant(groupId));
    }

    @Test
    void verifyZeroSumInvariantShouldThrowWhenBalancesDoNotSumToZero() {
        UUID groupId = UUID.randomUUID();

        when(financialLedgerEntryRepository.findNetBalancesByGroupId(groupId)).thenReturn(List.<Object[]>of(
            new Object[]{UUID.randomUUID(), new BigDecimal("600.00")},
            new Object[]{UUID.randomUUID(), new BigDecimal("-200.00")}
        ));

        assertThrows(
            IllegalStateException.class,
            () -> financialLedgerService.verifyZeroSumInvariant(groupId)
        );
    }

    private Group buildGroup(UUID id) {
        Group group = new Group();
        group.setId(id);
        group.setName("Test Group");
        return group;
    }

    private User buildUser(UUID id, String fullName) {
        User user = new User();
        user.setId(id);
        user.setFullName(fullName);
        return user;
    }

    private Expense buildExpense(Group group, User payer, String title, BigDecimal amount, Currency currency) {
        Expense expense = new Expense();
        expense.setId(UUID.randomUUID());
        expense.setGroup(group);
        expense.setPaidByUser(payer);
        expense.setCreatedByUser(payer);
        expense.setTitle(title);
        expense.setTotalAmount(amount);
        expense.setCurrency(currency);
        return expense;
    }

    private ExpenseSplit buildSplit(Expense expense, User user, BigDecimal shareAmount) {
        ExpenseSplit split = new ExpenseSplit();
        split.setId(UUID.randomUUID());
        split.setExpense(expense);
        split.setUser(user);
        split.setShareAmount(shareAmount);
        return split;
    }
}