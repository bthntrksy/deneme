package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tripoqus.entity.enums.Currency;

import java.util.List;
import java.util.UUID;

public record MinTransferRequest(

        @JsonProperty("group_id")
        UUID groupId,

        Currency currency,

        List<NetBalance> balances

) {

    public record NetBalance(

            @JsonProperty("user_id")
            UUID userId,

            @JsonProperty("net_balance")
            String netBalance

    ) {
    }
}