package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record CreateExpenseRequest(
    @NotBlank(message = "Expense title is required")
    @Size(max = 200, message = "Expense title must be at most 200 characters")
    String title,

    String description,

    ExpenseCategory category,

    @NotNull(message = "Total amount is required")
    @DecimalMin(value = "0.01", message = "Total amount must be positive")
    @Digits(integer = 10, fraction = 2, message = "Total amount must have at most 10 integer digits and 2 fraction digits")
    BigDecimal totalAmount,

    @NotNull(message = "Currency is required")
    Currency currency,

    @NotNull(message = "Paid by user ID is required")
    UUID paidByUserId,

    @NotEmpty(message = "At least one participant is required")
    List<@NotNull(message = "Participant user ID cannot be null") UUID> participantUserIds,

    OffsetDateTime expenseDate
) {
}