package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record MinimumTransferResponse(
    UUID groupId,
    Currency currency,
    List<TransferSuggestion> transfers
) {
    public record TransferSuggestion(
        UUID fromUserId,
        UUID toUserId,
        BigDecimal amount
    ) {
    }
}