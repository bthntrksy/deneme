package com.tripoqus.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

public record ExpenseSplitResponse(
    UUID id,
    UUID userId,
    String fullName,
    BigDecimal shareAmount,
    Boolean isActive
) {
}