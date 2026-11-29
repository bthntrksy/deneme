package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tripoqus.entity.enums.Currency;

import java.util.List;

public record DiscoveryRequest(

        String city,

        double lat,

        double lng,

        Currency currency,

        @JsonProperty("radius_meters")
        int radiusMeters,

        List<String> interests,

        @JsonProperty("dietary_preferences")
        List<String> dietaryPreferences,

        @JsonProperty("budget_level")
        String budgetLevel,

        @JsonProperty("max_results")
        int maxResults

) {
}