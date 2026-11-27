package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.SettlementPaymentStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record SettlementPaymentResponse(
    UUID id,
    UUID groupId,
    UUID fromUserId,
    String fromUserFullName,
    UUID toUserId,
    String toUserFullName,
    BigDecimal amount,
    Currency currency,
    String idempotencyKey,
    SettlementPaymentStatus status,
    String note,
    OffsetDateTime confirmedAt,
    OffsetDateTime rejectedAt,
    String rejectionReason,
    OffsetDateTime createdAt
) {
}