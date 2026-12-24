package com.tripoqus.service;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.entity.Expense;
import com.tripoqus.entity.ExpenseSplit;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.ExpenseStatus;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.SplitMethod;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.ExpenseRepository;
import com.tripoqus.repository.ExpenseSplitRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.impl.ExpenseServiceImpl;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    @Mock
    private ExpenseRepository expenseRepository;

    @Mock
    private ExpenseSplitRepository expenseSplitRepository;

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private FinancialLedgerService financialLedgerService;

    private GroupAccessService groupAccessService;
    private ExpenseSplitCalculator expenseSplitCalculator;
    private ExpenseService expenseService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        expenseSplitCalculator = new ExpenseSplitCalculator();
        expenseService = new ExpenseServiceImpl(
            expenseRepository,
            expenseSplitRepository,
            groupRepository,
            groupMemberRepository,
            userRepository,
            groupAccessService,
            expenseSplitCalculator,
            financialLedgerService
        );
    }

    @Test
    void createExpenseShouldLockGroupSaveExpenseSplitsAndRecordLedgerEntries() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID userBId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID userCId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID expenseId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User userA = buildUser(userAId, "User A");
        User userB = buildUser(userBId, "User B");
        User userC = buildUser(userCId, "User C");

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(
                buildActiveMember(group, userA),
                buildActiveMember(group, userB),
                buildActiveMember(group, userC)
            ));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(invocation -> {
            Expense saved = invocation.getArgument(0);
            saved.setId(expenseId);
            saved.setCreatedAt(OffsetDateTime.now());
            return saved;
        });
        when(expenseSplitRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<ExpenseSplit> splits = invocation.getArgument(0);
            for (ExpenseSplit split : splits) {
                split.setId(UUID.randomUUID());
            }
            return splits;
        });

        CreateExpenseRequest request = new CreateExpenseRequest(
            "  Akşam Yemeği  ",
            "Restoran hesabı",
            ExpenseCategory.FOOD_DRINK,
            new BigDecimal("100.00"),
            Currency.TRY,
            userAId,
            List.of(userCId, userAId, userBId),
            null
        );

        ExpenseResponse response = expenseService.createExpense(userAId, groupId, request);

        assertEquals(expenseId, response.id());
        assertEquals(groupId, response.groupId());
        assertEquals("Akşam Yemeği", response.title());
        assertEquals(ExpenseCategory.FOOD_DRINK, response.category());
        assertEquals(SplitMethod.EQUAL, response.splitMethod());
        assertEquals(ExpenseStatus.ACTIVE, response.status());
        assertEquals(0, new BigDecimal("100.00").compareTo(response.totalAmount()));
        assertEquals(3, response.splits().size());
        assertEquals(0, new BigDecimal("33.34").compareTo(response.splits().get(0).shareAmount()));
        assertEquals(0, new BigDecimal("33.33").compareTo(response.splits().get(1).shareAmount()));
        assertEquals(0, new BigDecimal("33.33").compareTo(response.splits().get(2).shareAmount()));

        verify(groupRepository).findActiveByIdForUpdate(groupId);
        verify(expenseSplitRepository).flush();
        verify(financialLedgerService).recordExpenseEntries(any(Expense.class), anyList());
    }

    @Test
    void createExpenseShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        CreateExpenseRequest request = new CreateExpenseRequest(
            "Taksi",
            null,
            ExpenseCategory.TRANSPORT,
            new BigDecimal("150.00"),
            Currency.TRY,
            outsiderId,
            List.of(outsiderId),
            null
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.createExpense(outsiderId, groupId, request)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(groupRepository, expenseRepository, expenseSplitRepository, financialLedgerService);
    }

    @Test
    void createExpenseShouldRejectCurrencyMismatch() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.EUR);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));

        CreateExpenseRequest request = new CreateExpenseRequest(
            "Kahve",
            null,
            ExpenseCategory.FOOD_DRINK,
            new BigDecimal("100.00"),
            Currency.TRY,
            userAId,
            List.of(userAId),
            null
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.createExpense(userAId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(expenseRepository, expenseSplitRepository, financialLedgerService);
    }

    @Test
    void createExpenseShouldRejectPayerNotActiveMember() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User userA = buildUser(userAId, "User A");

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(buildActiveMember(group, userA)));

        CreateExpenseRequest request = new CreateExpenseRequest(
            "Otel",
            null,
            ExpenseCategory.ACCOMMODATION,
            new BigDecimal("500.00"),
            Currency.TRY,
            outsiderId,
            List.of(userAId),
            null
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.createExpense(userAId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(expenseRepository, expenseSplitRepository, financialLedgerService);
    }

    @Test
    void createExpenseShouldRejectParticipantNotActiveMember() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        Group group = buildGroup(groupId, Currency.TRY);
        User userA = buildUser(userAId, "User A");

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(buildActiveMember(group, userA)));

        CreateExpenseRequest request = new CreateExpenseRequest(
            "Müze",
            null,
            ExpenseCategory.TICKETS_ACTIVITIES,
            new BigDecimal("200.00"),
            Currency.TRY,
            userAId,
            List.of(userAId, outsiderId),
            null
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.createExpense(userAId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(expenseRepository, expenseSplitRepository, financialLedgerService);
    }

    @Test
    void getGroupExpensesShouldReturnExpensesWithSplitsForActiveMember() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY);
        User userA = buildUser(userAId, "User A");
        Expense expense = buildExpense(group, userA, "Market", new BigDecimal("120.00"), Currency.TRY, false);
        ExpenseSplit split = buildSplit(expense, userA, new BigDecimal("120.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(expenseRepository.findAllByGroupIdWithUsers(groupId)).thenReturn(List.of(expense));
        when(expenseSplitRepository.findAllByExpenseIdInWithUser(List.of(expense.getId())))
            .thenReturn(List.of(split));

        List<ExpenseResponse> responses = expenseService.getGroupExpenses(userAId, groupId);

        assertEquals(1, responses.size());
        assertEquals(expense.getId(), responses.get(0).id());
        assertEquals(1, responses.get(0).splits().size());
    }

    @Test
    void getGroupExpensesWithPageableShouldReturnPagedExpensesWithSplits() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY);
        User userA = buildUser(userAId, "User A");
        Expense expense = buildExpense(group, userA, "Market", new BigDecimal("120.00"), Currency.TRY, false);
        ExpenseSplit split = buildSplit(expense, userA, new BigDecimal("120.00"));
        Pageable pageable = PageRequest.of(0, 1);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(expenseRepository.findAllByGroupIdWithUsers(groupId, pageable))
            .thenReturn(new PageImpl<>(List.of(expense), pageable, 2));
        when(expenseSplitRepository.findAllByExpenseIdInWithUser(List.of(expense.getId())))
            .thenReturn(List.of(split));

        Page<ExpenseResponse> page = expenseService.getGroupExpenses(userAId, groupId, pageable);

        assertEquals(2, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(1, page.getContent().size());
        assertEquals(expense.getId(), page.getContent().get(0).id());
        assertEquals(1, page.getContent().get(0).splits().size());
    }

    @Test
    void getExpenseDetailShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.getExpenseDetail(outsiderId, groupId, expenseId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(expenseRepository, expenseSplitRepository);
    }

    @Test
    void cancelExpenseShouldLockGroupThenExpenseDeactivateSplitsAndReverseLedger() {
        UUID groupId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY);
        User actor = buildUser(actorId, "Actor");
        Expense expense = buildExpense(group, actor, "Yanlış Kayıt", new BigDecimal("300.00"), Currency.TRY, false);
        ExpenseSplit split = buildSplit(expense, actor, new BigDecimal("300.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, actorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(expenseRepository.findByGroupIdAndIdForUpdate(groupId, expense.getId()))
            .thenReturn(Optional.of(expense));
        when(userRepository.findActiveById(actorId, UserStatus.ACTIVE)).thenReturn(Optional.of(actor));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(expenseSplitRepository.findAllByExpenseIdWithUser(expense.getId())).thenReturn(List.of(split));
        when(expenseSplitRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        ExpenseResponse response = expenseService.cancelExpense(actorId, groupId, expense.getId(), "Hatalı tutar");

        assertEquals(ExpenseStatus.CANCELLED, response.status());
        assertNotNull(response.cancelledAt());
        assertEquals(actorId, response.cancelledByUserId());
        assertEquals("Hatalı tutar", response.cancellationReason());
        assertFalse(split.getIsActive());

        InOrder inOrder = inOrder(groupRepository, expenseRepository, financialLedgerService);
        inOrder.verify(groupRepository).findActiveByIdForUpdate(groupId);
        inOrder.verify(expenseRepository).findByGroupIdAndIdForUpdate(groupId, expense.getId());
        inOrder.verify(financialLedgerService).reverseExpenseEntries(expense);
    }

    @Test
    void cancelExpenseShouldKeepSplitsActiveWhenSettledPaymentLockIsTrue() {
        UUID groupId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY);
        User actor = buildUser(actorId, "Actor");
        Expense expense = buildExpense(group, actor, "Kilitli Harcama", new BigDecimal("300.00"), Currency.TRY, true);
        ExpenseSplit split = buildSplit(expense, actor, new BigDecimal("300.00"));

        when(groupMemberRepository.existsActiveMembership(groupId, actorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(expenseRepository.findByGroupIdAndIdForUpdate(groupId, expense.getId()))
            .thenReturn(Optional.of(expense));
        when(userRepository.findActiveById(actorId, UserStatus.ACTIVE)).thenReturn(Optional.of(actor));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(expenseSplitRepository.findAllByExpenseIdWithUser(expense.getId())).thenReturn(List.of(split));

        ExpenseResponse response = expenseService.cancelExpense(actorId, groupId, expense.getId(), "İade gerekli");

        assertEquals(ExpenseStatus.CANCELLED, response.status());
        assertTrue(split.getIsActive());
        verify(expenseSplitRepository, never()).saveAll(anyList());
        verify(financialLedgerService).reverseExpenseEntries(expense);
    }

    @Test
    void cancelExpenseShouldRejectAlreadyCancelledExpense() {
        UUID groupId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Group group = buildGroup(groupId, Currency.TRY);
        User actor = buildUser(actorId, "Actor");
        Expense expense = buildExpense(group, actor, "Zaten İptal", new BigDecimal("300.00"), Currency.TRY, false);
        expense.setStatus(ExpenseStatus.CANCELLED);

        when(groupMemberRepository.existsActiveMembership(groupId, actorId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(expenseRepository.findByGroupIdAndIdForUpdate(groupId, expense.getId()))
            .thenReturn(Optional.of(expense));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> expenseService.cancelExpense(actorId, groupId, expense.getId(), "Tekrar iptal")
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(expenseRepository, never()).save(any());
        verifyNoInteractions(financialLedgerService);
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
        user.setStatus(UserStatus.ACTIVE);
        user.setIsDeleted(false);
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

    private Expense buildExpense(
        Group group,
        User payer,
        String title,
        BigDecimal totalAmount,
        Currency currency,
        boolean settledLock
    ) {
        Expense expense = new Expense();
        expense.setId(UUID.randomUUID());
        expense.setGroup(group);
        expense.setPaidByUser(payer);
        expense.setCreatedByUser(payer);
        expense.setTitle(title);
        expense.setCategory(ExpenseCategory.OTHER);
        expense.setTotalAmount(totalAmount);
        expense.setCurrency(currency);
        expense.setSplitMethod(SplitMethod.EQUAL);
        expense.setExpenseDate(OffsetDateTime.now());
        expense.setStatus(ExpenseStatus.ACTIVE);
        expense.setHasSettledPaymentLock(settledLock);
        expense.setIsDeleted(false);
        expense.setCreatedAt(OffsetDateTime.now());
        return expense;
    }

    private ExpenseSplit buildSplit(Expense expense, User user, BigDecimal shareAmount) {
        ExpenseSplit split = new ExpenseSplit();
        split.setId(UUID.randomUUID());
        split.setExpense(expense);
        split.setUser(user);
        split.setShareAmount(shareAmount);
        split.setIsActive(true);
        split.setIsDeleted(false);
        return split;
    }
}