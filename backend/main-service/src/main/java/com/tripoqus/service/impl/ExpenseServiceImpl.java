package com.tripoqus.service.impl;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.dto.response.ExpenseSplitResponse;
import com.tripoqus.entity.Expense;
import com.tripoqus.entity.ExpenseSplit;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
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
import com.tripoqus.service.ExpenseService;
import com.tripoqus.service.ExpenseSplitCalculator;
import com.tripoqus.service.FinancialLedgerService;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.entity.enums.GroupMemberRole;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ExpenseServiceImpl implements ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final GroupAccessService groupAccessService;
    private final ExpenseSplitCalculator expenseSplitCalculator;
    private final FinancialLedgerService financialLedgerService;

    public ExpenseServiceImpl(
        ExpenseRepository expenseRepository,
        ExpenseSplitRepository expenseSplitRepository,
        GroupRepository groupRepository,
        GroupMemberRepository groupMemberRepository,
        UserRepository userRepository,
        GroupAccessService groupAccessService,
        ExpenseSplitCalculator expenseSplitCalculator,
        FinancialLedgerService financialLedgerService
    ) {
        this.expenseRepository = expenseRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.groupAccessService = groupAccessService;
        this.expenseSplitCalculator = expenseSplitCalculator;
        this.financialLedgerService = financialLedgerService;
    }

    @Override
    @Transactional
    public ExpenseResponse createExpense(UUID actorUserId, UUID groupId, CreateExpenseRequest request) {
        validateCreateRequest(actorUserId, groupId, request);

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        if (request.currency() != group.getBaseCurrency()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Expense currency must match group base currency: " + group.getBaseCurrency()
            );
        }

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
            groupId,
            GroupMemberStatus.ACTIVE
        );
        Map<UUID, User> activeUsersById = activeMembers.stream()
            .collect(Collectors.toMap(
                gm -> gm.getUser().getId(),
                GroupMember::getUser,
                (first, second) -> first,
                LinkedHashMap::new
            ));

        User actorUser = activeUsersById.get(actorUserId);
        if (actorUser == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active group membership not found");
        }

        User paidByUser = activeUsersById.get(request.paidByUserId());
        if (paidByUser == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Payer must be an active member of the group"
            );
        }

        Map<UUID, BigDecimal> calculatedSplits = expenseSplitCalculator.calculateEqualSplit(
            request.totalAmount(),
            request.participantUserIds()
        );

        for (UUID participantId : calculatedSplits.keySet()) {
            if (!activeUsersById.containsKey(participantId)) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "All participants must be active members of the group: " + participantId
                );
            }
        }

        BigDecimal normalizedTotal = request.totalAmount().setScale(2, RoundingMode.UNNECESSARY);

        Expense expense = new Expense();
        expense.setGroup(group);
        expense.setPaidByUser(paidByUser);
        expense.setCreatedByUser(actorUser);
        expense.setTitle(request.title().trim());
        expense.setDescription(request.description());
        expense.setCategory(request.category() != null ? request.category() : ExpenseCategory.OTHER);
        expense.setTotalAmount(normalizedTotal);
        expense.setCurrency(request.currency());
        expense.setSplitMethod(SplitMethod.EQUAL);
        expense.setExpenseDate(request.expenseDate() != null ? request.expenseDate() : OffsetDateTime.now());
        expense.setStatus(ExpenseStatus.ACTIVE);
        expense.setHasSettledPaymentLock(false);
        expense.setIsDeleted(false);

        Expense savedExpense = expenseRepository.save(expense);

        List<ExpenseSplit> splits = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : calculatedSplits.entrySet()) {
            ExpenseSplit split = new ExpenseSplit();
            split.setExpense(savedExpense);
            split.setUser(activeUsersById.get(entry.getKey()));
            split.setShareAmount(entry.getValue());
            split.setIsActive(true);
            split.setIsDeleted(false);
            splits.add(split);
        }

        List<ExpenseSplit> savedSplits = expenseSplitRepository.saveAll(splits);
        expenseSplitRepository.flush();

        financialLedgerService.recordExpenseEntries(savedExpense, savedSplits);

        return toResponse(savedExpense, savedSplits);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExpenseResponse> getGroupExpenses(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        List<Expense> expenses = expenseRepository.findAllByGroupIdWithUsers(groupId);
        if (expenses.isEmpty()) {
            return List.of();
        }

        List<UUID> expenseIds = expenses.stream()
            .map(Expense::getId)
            .toList();

        Map<UUID, List<ExpenseSplit>> splitsByExpenseId = expenseSplitRepository
            .findAllByExpenseIdInWithUser(expenseIds)
            .stream()
            .collect(Collectors.groupingBy(split -> split.getExpense().getId()));

        return expenses.stream()
            .map(expense -> toResponse(expense, splitsByExpenseId.getOrDefault(expense.getId(), List.of())))
            .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getGroupExpenses(UUID actorUserId, UUID groupId, Pageable pageable) {
        if (actorUserId == null || groupId == null || pageable == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and pageable are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Page<Expense> expensePage = expenseRepository.findAllByGroupIdWithUsers(groupId, pageable);
        List<Expense> expenses = expensePage.getContent();
        if (expenses.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, expensePage.getTotalElements());
        }

        List<UUID> expenseIds = expenses.stream()
            .map(Expense::getId)
            .toList();

        Map<UUID, List<ExpenseSplit>> splitsByExpenseId = expenseSplitRepository
            .findAllByExpenseIdInWithUser(expenseIds)
            .stream()
            .collect(Collectors.groupingBy(split -> split.getExpense().getId()));

        List<ExpenseResponse> content = expenses.stream()
            .map(expense -> toResponse(expense, splitsByExpenseId.getOrDefault(expense.getId(), List.of())))
            .toList();

        return new PageImpl<>(content, pageable, expensePage.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseDetail(UUID actorUserId, UUID groupId, UUID expenseId) {
        if (actorUserId == null || groupId == null || expenseId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and expense ID are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Expense expense = expenseRepository.findByGroupIdAndIdWithUsers(groupId, expenseId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found"));

        List<ExpenseSplit> splits = expenseSplitRepository.findAllByExpenseIdWithUser(expenseId);
        return toResponse(expense, splits);
    }

    @Override
    @Transactional
    public ExpenseResponse cancelExpense(UUID actorUserId, UUID groupId, UUID expenseId, String cancellationReason) {
        if (actorUserId == null || groupId == null || expenseId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and expense ID are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        Expense expense = expenseRepository.findByGroupIdAndIdForUpdate(groupId, expenseId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found"));
            
        boolean isCreator = expense.getCreatedByUser() != null
            && actorUserId.equals(expense.getCreatedByUser().getId());
        boolean isPayer = expense.getPaidByUser() != null
            && actorUserId.equals(expense.getPaidByUser().getId());
        boolean isGroupAdmin = !isCreator && !isPayer && groupMemberRepository.existsActiveMembershipWithRole(
            groupId,
            actorUserId,
            GroupMemberRole.GROUP_ADMIN,
            GroupMemberStatus.ACTIVE
        );

        if (!isCreator && !isPayer && !isGroupAdmin) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Only the expense creator, payer, or a group admin can cancel this expense"
            );
        }

        if (expense.getStatus() == ExpenseStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expense is already cancelled");
        }

        User actorUser = userRepository.findActiveById(actorUserId, UserStatus.ACTIVE)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Active user not found"));

        expense.setStatus(ExpenseStatus.CANCELLED);
        expense.setCancelledAt(OffsetDateTime.now());
        expense.setCancelledByUser(actorUser);
        expense.setCancellationReason(
            cancellationReason != null && !cancellationReason.isBlank() ? cancellationReason.trim() : null
        );
        Expense savedExpense = expenseRepository.save(expense);

        List<ExpenseSplit> splits = expenseSplitRepository.findAllByExpenseIdWithUser(expenseId);
        if (!Boolean.TRUE.equals(savedExpense.getHasSettledPaymentLock())) {
            for (ExpenseSplit split : splits) {
                split.setIsActive(false);
            }
            expenseSplitRepository.saveAll(splits);
        }

        financialLedgerService.reverseExpenseEntries(savedExpense);

        return toResponse(savedExpense, splits);
    }

    private void validateCreateRequest(UUID actorUserId, UUID groupId, CreateExpenseRequest request) {
        if (actorUserId == null || groupId == null || request == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and request are required"
            );
        }
        if (request.title() == null || request.title().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expense title is required");
        }
        if (request.title().trim().length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expense title must be at most 200 characters");
        }
        if (request.totalAmount() == null || request.totalAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Total amount must be positive");
        }
        if (request.currency() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Currency is required");
        }
        if (request.paidByUserId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Paid by user ID is required");
        }
        if (request.participantUserIds() == null || request.participantUserIds().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one participant is required");
        }
    }

    private ExpenseResponse toResponse(Expense expense, List<ExpenseSplit> splits) {
        List<ExpenseSplitResponse> splitResponses = splits.stream()
            .map(split -> new ExpenseSplitResponse(
                split.getId(),
                split.getUser().getId(),
                split.getUser().getFullName(),
                split.getShareAmount(),
                split.getIsActive()
            ))
            .toList();

        return new ExpenseResponse(
            expense.getId(),
            expense.getGroup().getId(),
            expense.getPaidByUser().getId(),
            expense.getPaidByUser().getFullName(),
            expense.getCreatedByUser().getId(),
            expense.getTitle(),
            expense.getDescription(),
            expense.getCategory(),
            expense.getTotalAmount(),
            expense.getCurrency(),
            expense.getSplitMethod(),
            expense.getExpenseDate(),
            expense.getStatus(),
            expense.getCancelledAt(),
            expense.getCancelledByUser() != null ? expense.getCancelledByUser().getId() : null,
            expense.getCancellationReason(),
            expense.getHasSettledPaymentLock(),
            expense.getCreatedAt(),
            splitResponses
        );
    }
}