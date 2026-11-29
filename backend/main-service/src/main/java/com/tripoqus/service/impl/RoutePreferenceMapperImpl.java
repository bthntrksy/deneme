package com.tripoqus.service.impl;

import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningContext;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.service.RoutePreferenceMapper;
import org.locationtech.jts.geom.Point;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RoutePreferenceMapperImpl implements RoutePreferenceMapper {

    static final int MIN_TRIP_DAYS = 1;
    static final int MAX_TRIP_DAYS = 14;
    static final int MIN_ACTIVE_MEMBERS = 1;
    static final int MAX_ACTIVE_MEMBERS = 15;
    static final int DISCOVERY_RADIUS_METERS = 5000;
    static final int MIN_DISCOVERY_RESULTS = 10;
    static final int MAX_DISCOVERY_RESULTS = 30;
    static final int DISCOVERY_RESULTS_PER_DAY = 5;
    static final int LUNCH_START_MINUTE = 12 * 60;
    static final int LUNCH_END_MINUTE = 14 * 60;
    static final int LUNCH_DURATION_MINUTES = 60;
    static final String LUNCH_NAME = "Ogle yemegi";
    static final String DEFAULT_ACCOMMODATION_NAME = "Konaklama";
    static final String DIET_TAG_PREFIX = "diet:";
    static final int MIN_VISIT_MINUTES = 15;
    static final int MAX_VISIT_MINUTES = 480;
    static final int VISIT_ROUNDING_MINUTES = 5;
    static final int MIN_PRIORITY = 1;
    static final int MAX_PRIORITY = 5;
    static final BigDecimal MAX_BUDGET = new BigDecimal("9999999999.99");

    @Override
    public RoutePlanningContext prepare(Group group, GroupPreferenceSummaryResponse preferences) {
        if (group == null || preferences == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Group and preference summary are required");
        }
        if (group.getId() == null || !group.getId().equals(preferences.groupId())) {
            throw conflict("Preference summary does not belong to the group");
        }
        if (preferences.activeMemberCount() < MIN_ACTIVE_MEMBERS
            || preferences.activeMemberCount() > MAX_ACTIVE_MEMBERS) {
            throw conflict("Active member count must be between 1 and 15");
        }

        int days = tripDays(group.getStartDate(), group.getEndDate());
        int dayStartMinute = toMinute(group.getDailyStartTime());
        int dayEndMinute = toMinute(group.getDailyEndTime());
        if (dayStartMinute >= dayEndMinute) {
            throw conflict("Daily start time must be before daily end time");
        }

        Point center = group.getDestinationCenter();
        if (center == null) {
            throw conflict("Destination coordinates are missing");
        }
        Currency currency = group.getBaseCurrency();
        if (currency == null) {
            throw conflict("Group base currency is missing");
        }

        BigDecimal budget = validateBudget(preferences.minBudget());
        List<String> interests = new ArrayList<>();
        List<String> dietaryPreferences = new ArrayList<>();
        splitTags(preferences.interestScores(), interests, dietaryPreferences);

        DiscoveryRequest discoveryRequest = new DiscoveryRequest(
            group.getDestinationName(),
            center.getY(),
            center.getX(),
            currency,
            DISCOVERY_RADIUS_METERS,
            interests,
            dietaryPreferences,
            budgetLevel(budget),
            Math.min(MAX_DISCOVERY_RESULTS,
                Math.max(MIN_DISCOVERY_RESULTS, days * DISCOVERY_RESULTS_PER_DAY))
        );

        return new RoutePlanningContext(
            group.getId(),
            days,
            dayStartMinute,
            dayEndMinute,
            transportMode(preferences.preferredTransport()),
            accommodation(group),
            mealWindows(dayStartMinute, dayEndMinute),
            budget,
            discoveryRequest,
            preferences.preferredPace() != null ? preferences.preferredPace() : PreferredPace.MODERATE
        );
    }

    @Override
    public RoutePlanningRequest toRoutePlanningRequest(RoutePlanningContext context,
                                                       DiscoveryResult discovery) {
        if (context == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Route planning context is required");
        }
        if (discovery == null || discovery.places() == null) {
            throw invalidDiscovery();
        }

        Currency currency = context.discoveryRequest().currency();
        Integer restaurantLimit = context.mealWindows().stream()
            .map(window -> window.endMinute() - window.startMinute())
            .min(Integer::compareTo)
            .orElse(null);
        BigDecimal paceMultiplier = paceMultiplier(context.preferredPace());

        Set<String> seenIds = new HashSet<>();
        List<RoutePlanningRequest.PlaceNode> places = new ArrayList<>();
        for (DiscoveryResult.DiscoveredPlace place : discovery.places()) {
            validateDiscoveredPlace(place, currency, seenIds);
            int duration = scaledDuration(place.visitDurationMinutes(), paceMultiplier);
            if (place.nodeType() == ItineraryStopNodeType.MANDATORY_RESTAURANT
                && restaurantLimit != null) {
                duration = Math.min(duration, restaurantLimit);
            }
            places.add(new RoutePlanningRequest.PlaceNode(
                place.placeId(),
                place.name(),
                place.lat(),
                place.lng(),
                place.nodeType(),
                duration,
                place.openMinute(),
                place.closeMinute(),
                priority(place.matchScore()),
                place.hoursConfidence(),
                place.estimatedCost()
            ));
        }

        return new RoutePlanningRequest(
            context.days(),
            context.dayStartMinute(),
            context.dayEndMinute(),
            context.transportMode(),
            context.accommodation(),
            places,
            context.mealWindows(),
            context.maxBudgetPerPerson()
        );
    }

    static int tripDays(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw conflict("Trip dates are missing");
        }
        long days = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (days < MIN_TRIP_DAYS || days > MAX_TRIP_DAYS) {
            throw conflict("Trip length must be between 1 and 14 days");
        }
        return (int) days;
    }

    static int toMinute(LocalTime time) {
        if (time == null) {
            throw conflict("Daily time window is missing");
        }
        return time.getHour() * 60 + time.getMinute();
    }

    static String transportMode(TransportMode mode) {
        if (mode == null || mode == TransportMode.WALKING) {
            return "walking";
        }
        if (mode == TransportMode.DRIVING) {
            return "driving";
        }
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Public transit routing is not supported");
    }

    static BigDecimal validateBudget(BigDecimal budget) {
        if (budget == null) {
            return null;
        }
        if (budget.signum() < 0
            || budget.compareTo(MAX_BUDGET) > 0
            || budget.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid budget");
        }
        return budget;
    }

    static String budgetLevel(BigDecimal budget) {
        return budget != null && budget.signum() == 0 ? "low" : "medium";
    }

    static void splitTags(Map<String, BigDecimal> scores,
                          List<String> interests,
                          List<String> dietaryPreferences) {
        if (scores == null) {
            return;
        }
        Set<String> interestSet = new LinkedHashSet<>();
        Set<String> dietSet = new LinkedHashSet<>();
        scores.entrySet().stream()
            .filter(entry -> entry.getKey() != null && !entry.getKey().isBlank())
            .sorted(Comparator
                .comparing((Map.Entry<String, BigDecimal> entry) ->
                    entry.getValue() != null ? entry.getValue() : BigDecimal.ZERO)
                .reversed()
                .thenComparing(entry -> entry.getKey().trim()))
            .forEach(entry -> {
                String tag = entry.getKey().trim();
                if (tag.startsWith(DIET_TAG_PREFIX)) {
                    String diet = tag.substring(DIET_TAG_PREFIX.length()).trim();
                    if (!diet.isEmpty()) {
                        dietSet.add(diet);
                    }
                } else {
                    interestSet.add(tag);
                }
            });
        interests.addAll(interestSet);
        dietaryPreferences.addAll(dietSet);
    }

    static RoutePlanningRequest.Accommodation accommodation(Group group) {
        Point location = group.getAccommodationLocation();
        if (location == null) {
            throw conflict("Accommodation coordinates are missing");
        }
        String name = group.getAccommodationName();
        return new RoutePlanningRequest.Accommodation(
            name == null || name.isBlank() ? DEFAULT_ACCOMMODATION_NAME : name.trim(),
            location.getY(),
            location.getX()
        );
    }

    static List<RoutePlanningRequest.MealWindow> mealWindows(int dayStartMinute, int dayEndMinute) {
        int overlap = Math.min(dayEndMinute, LUNCH_END_MINUTE)
            - Math.max(dayStartMinute, LUNCH_START_MINUTE);
        if (overlap < LUNCH_DURATION_MINUTES) {
            return List.of();
        }
        return List.of(new RoutePlanningRequest.MealWindow(
            LUNCH_NAME, LUNCH_START_MINUTE, LUNCH_END_MINUTE, LUNCH_DURATION_MINUTES));
    }

    static BigDecimal paceMultiplier(PreferredPace pace) {
        if (pace == PreferredPace.RELAXED) {
            return new BigDecimal("1.25");
        }
        if (pace == PreferredPace.FAST_PACED) {
            return new BigDecimal("0.75");
        }
        return BigDecimal.ONE;
    }

    static int scaledDuration(int baseMinutes, BigDecimal multiplier) {
        int rounded = BigDecimal.valueOf(baseMinutes)
            .multiply(multiplier)
            .divide(BigDecimal.valueOf(VISIT_ROUNDING_MINUTES), 0, RoundingMode.HALF_UP)
            .intValueExact() * VISIT_ROUNDING_MINUTES;
        return Math.max(MIN_VISIT_MINUTES, Math.min(MAX_VISIT_MINUTES, rounded));
    }

    static int priority(Double matchScore) {
        if (matchScore == null || !Double.isFinite(matchScore)) {
            return MIN_PRIORITY;
        }
        int raw = BigDecimal.valueOf(matchScore)
            .multiply(BigDecimal.valueOf(MAX_PRIORITY))
            .setScale(0, RoundingMode.CEILING)
            .intValue();
        return Math.max(MIN_PRIORITY, Math.min(MAX_PRIORITY, raw));
    }

    private static void validateDiscoveredPlace(DiscoveryResult.DiscoveredPlace place,
                                                Currency currency,
                                                Set<String> seenIds) {
        if (place == null
            || place.placeId() == null
            || place.placeId().isBlank()
            || !seenIds.add(place.placeId())
            || place.currency() != currency
            || place.lat() == null
            || place.lng() == null
            || place.visitDurationMinutes() == null
            || place.openMinute() == null
            || place.closeMinute() == null
            || place.hoursConfidence() == null
            || place.estimatedCost() == null
            || place.estimatedCost().signum() < 0
            || (place.nodeType() != ItineraryStopNodeType.ATTRACTION
                && place.nodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT)) {
            throw invalidDiscovery();
        }
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException invalidDiscovery() {
        return new ResponseStatusException(
            HttpStatus.BAD_GATEWAY, "Invalid optimization engine response");
    }
}
