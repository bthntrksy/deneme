package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public record UpdatePreferencesRequest(
    @DecimalMin(value = "0.00", message = "Max budget cannot be negative")
    @Digits(integer = 10, fraction = 2, message = "Max budget must have at most 10 integer digits and 2 fraction digits")
    BigDecimal maxBudget,

    @NotNull(message = "Preferred pace is required")
    PreferredPace preferredPace,

    @NotNull(message = "Preferred transport is required")
    TransportMode preferredTransport,

    @Valid
    List<TagPreference> tags
) {
    public record TagPreference(
        @NotBlank(message = "Tag name is required")
        @Size(max = 64, message = "Tag name must be at most 64 characters")
        String tagName,

        @DecimalMin(value = "0.10", message = "Tag weight must be at least 0.10")
        @DecimalMax(value = "5.00", message = "Tag weight must be at most 5.00")
        @Digits(integer = 1, fraction = 2, message = "Tag weight must have at most 1 integer digit and 2 fraction digits")
        BigDecimal weight
    ) {
    }
}