package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.Currency;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateSettlementPaymentRequest(
    @NotNull(message = "Recipient user ID is required")
    UUID toUserId,

    @NotNull(message = "Amount is required")
    @DecimalMin(value = "0.01", message = "Amount must be positive")
    @Digits(integer = 10, fraction = 2, message = "Amount must have at most 10 integer digits and 2 fraction digits")
    BigDecimal amount,

    @NotNull(message = "Currency is required")
    Currency currency,

    @NotBlank(message = "Idempotency key is required")
    @Size(max = 128, message = "Idempotency key must be at most 128 characters")
    String idempotencyKey,

    String note
) {
}