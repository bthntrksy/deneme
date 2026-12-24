package com.tripoqus.service;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface ExpenseService {

    ExpenseResponse createExpense(UUID actorUserId, UUID groupId, CreateExpenseRequest request);

    List<ExpenseResponse> getGroupExpenses(UUID actorUserId, UUID groupId);

    Page<ExpenseResponse> getGroupExpenses(UUID actorUserId, UUID groupId, Pageable pageable);

    ExpenseResponse getExpenseDetail(UUID actorUserId, UUID groupId, UUID expenseId);

    ExpenseResponse cancelExpense(UUID actorUserId, UUID groupId, UUID expenseId, String cancellationReason);
}