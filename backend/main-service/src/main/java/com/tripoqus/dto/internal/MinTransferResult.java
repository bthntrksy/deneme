package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tripoqus.entity.enums.Currency;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record MinTransferResult(

        @JsonProperty("group_id")
        UUID groupId,

        Currency currency,

        List<TransferInstruction> transfers,

        @JsonProperty("total_transfer_count")
        Integer totalTransferCount

) {

    public record TransferInstruction(

            @JsonProperty("from_user_id")
            UUID fromUserId,

            @JsonProperty("to_user_id")
            UUID toUserId,

            BigDecimal amount

    ) {
    }
}