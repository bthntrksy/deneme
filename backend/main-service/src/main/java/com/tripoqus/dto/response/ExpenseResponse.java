package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.ExpenseStatus;
import com.tripoqus.entity.enums.SplitMethod;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ExpenseResponse(
    UUID id,
    UUID groupId,
    UUID paidByUserId,
    String paidByFullName,
    UUID createdByUserId,
    String title,
    String description,
    ExpenseCategory category,
    BigDecimal totalAmount,
    Currency currency,
    SplitMethod splitMethod,
    OffsetDateTime expenseDate,
    ExpenseStatus status,
    OffsetDateTime cancelledAt,
    UUID cancelledByUserId,
    String cancellationReason,
    Boolean hasSettledPaymentLock,
    OffsetDateTime createdAt,
    List<ExpenseSplitResponse> splits
) {
}