
package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import java.math.BigDecimal;
import java.util.List;

public record DiscoveryResult(

        String city,

        List<DiscoveredPlace> places,

        @JsonProperty("strategy_used")
        String strategyUsed

) {

    public record DiscoveredPlace(

            @JsonProperty("place_id")
            String placeId,

            String name,

            String category,

            @JsonProperty("node_type")
            ItineraryStopNodeType nodeType,

            Double lat,

            Double lng,

            @JsonProperty("visit_duration_minutes")
            Integer visitDurationMinutes,

            @JsonProperty("open_minute")
            Integer openMinute,

            @JsonProperty("close_minute")
            Integer closeMinute,

            @JsonProperty("opening_hours_raw")
            String openingHoursRaw,

            @JsonProperty("hours_confidence")
            HoursConfidence hoursConfidence,

            @JsonProperty("estimated_cost")
            BigDecimal estimatedCost,

            Currency currency,

            @JsonProperty("match_score")
            Double matchScore,

            String reason

    ) {
    }
}
