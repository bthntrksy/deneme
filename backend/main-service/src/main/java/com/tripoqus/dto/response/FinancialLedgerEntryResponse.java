package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record FinancialLedgerEntryResponse(
    UUID id,
    UUID groupId,
    UUID userId,
    String userFullName,
    FinancialLedgerEntryType entryType,
    String direction,
    BigDecimal amount,
    Currency currency,
    UUID sourceExpenseId,
    UUID sourceSplitId,
    UUID sourcePaymentId,
    UUID reversedEntryId,
    String description,
    OffsetDateTime createdAt
) {
}