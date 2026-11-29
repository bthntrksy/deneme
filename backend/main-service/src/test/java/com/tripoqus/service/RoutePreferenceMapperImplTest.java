package com.tripoqus.service;

import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningContext;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.service.impl.RoutePreferenceMapperImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoutePreferenceMapperImplTest {

    private static final GeometryFactory GEOMETRY =
        new GeometryFactory(new PrecisionModel(), 4326);

    private final RoutePreferenceMapperImpl mapper = new RoutePreferenceMapperImpl();

    private UUID groupId;
    private Group group;

    @BeforeEach
    void setUp() {
        groupId = UUID.randomUUID();
        group = new Group();
        group.setId(groupId);
        group.setDestinationName("Ankara");
        group.setDestinationCenter(GEOMETRY.createPoint(new Coordinate(32.8541, 39.9208)));
        group.setAccommodationLocation(GEOMETRY.createPoint(new Coordinate(32.8600, 39.9300)));
        group.setAccommodationName("Merkez Otel");
        group.setStartDate(LocalDate.of(2026, 7, 1));
        group.setEndDate(LocalDate.of(2026, 7, 3));
        group.setDailyStartTime(LocalTime.of(9, 0));
        group.setDailyEndTime(LocalTime.of(21, 0));
        group.setBaseCurrency(Currency.EUR);
    }

    private GroupPreferenceSummaryResponse summary(
        BigDecimal minBudget,
        Map<String, BigDecimal> interests,
        PreferredPace pace,
        TransportMode transport
    ) {
        return new GroupPreferenceSummaryResponse(
            groupId, 4, minBudget, null, null, interests, pace, transport);
    }

    private GroupPreferenceSummaryResponse defaultSummary() {
        return summary(null, Map.of(), PreferredPace.MODERATE, TransportMode.WALKING);
    }

    private static ResponseStatusException assertStatus(HttpStatus status, Runnable action) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, ex.getStatusCode());
        return ex;
    }

    private static DiscoveryResult.DiscoveredPlace place(
        String id,
        ItineraryStopNodeType type,
        int duration,
        Double matchScore,
        Currency currency
    ) {
        return new DiscoveryResult.DiscoveredPlace(
            id, "Mekan " + id, "museum", type, 39.94, 32.86, duration,
            600, 1080, "Mo-Su 10:00-18:00", HoursConfidence.SOURCE_PROVIDED,
            new BigDecimal("12.50"), currency, matchScore, "uygun");
    }

    private RoutePlanningContext contextWithPace(PreferredPace pace) {
        return mapper.prepare(group,
            summary(new BigDecimal("150.00"), Map.of(), pace, TransportMode.DRIVING));
    }

    private static DiscoveryResult discovery(DiscoveryResult.DiscoveredPlace... places) {
        return new DiscoveryResult("Ankara", List.of(places), "llm_curated");
    }

    @Test
    void prepareBuildsContextFromGroupAndSummary() {
        Map<String, BigDecimal> interests = new LinkedHashMap<>();
        interests.put("nature", new BigDecimal("1.50"));
        interests.put("museum", new BigDecimal("2.00"));
        interests.put("diet:vegetarian", new BigDecimal("3.00"));
        interests.put("history", new BigDecimal("2.00"));

        RoutePlanningContext context = mapper.prepare(group, summary(
            new BigDecimal("150.00"), interests, PreferredPace.RELAXED, TransportMode.DRIVING));

        assertEquals(groupId, context.groupId());
        assertEquals(3, context.days());
        assertEquals(540, context.dayStartMinute());
        assertEquals(1260, context.dayEndMinute());
        assertEquals("driving", context.transportMode());
        assertEquals(new RoutePlanningRequest.Accommodation("Merkez Otel", 39.9300, 32.8600),
            context.accommodation());
        assertEquals(List.of(new RoutePlanningRequest.MealWindow("Ogle yemegi", 720, 840, 60)),
            context.mealWindows());
        assertEquals(new BigDecimal("150.00"), context.maxBudgetPerPerson());
        assertEquals(PreferredPace.RELAXED, context.preferredPace());

        DiscoveryRequest discovery = context.discoveryRequest();
        assertEquals("Ankara", discovery.city());
        assertEquals(39.9208, discovery.lat());
        assertEquals(32.8541, discovery.lng());
        assertEquals(Currency.EUR, discovery.currency());
        assertEquals(5000, discovery.radiusMeters());
        assertEquals(List.of("history", "museum", "nature"), discovery.interests());
        assertEquals(List.of("vegetarian"), discovery.dietaryPreferences());
        assertEquals("medium", discovery.budgetLevel());
        assertEquals(15, discovery.maxResults());
    }

    @Test
    void sameDayTripCountsAsOneDay() {
        group.setEndDate(group.getStartDate());

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertEquals(1, context.days());
        assertEquals(10, context.discoveryRequest().maxResults());
    }

    @Test
    void fourteenDaysIsAllowedAndResultsAreCapped() {
        group.setEndDate(group.getStartDate().plusDays(13));

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertEquals(14, context.days());
        assertEquals(30, context.discoveryRequest().maxResults());
    }

    @Test
    void fifteenDaysIsRejected() {
        group.setEndDate(group.getStartDate().plusDays(14));

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, defaultSummary()));
    }

    @Test
    void endDateBeforeStartIsRejected() {
        group.setEndDate(group.getStartDate().minusDays(1));

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, defaultSummary()));
    }

    @Test
    void secondsAreDroppedFromDailyTimes() {
        group.setDailyStartTime(LocalTime.of(9, 30, 45));

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertEquals(570, context.dayStartMinute());
    }

    @Test
    void startTimeMustBeBeforeEndTime() {
        group.setDailyStartTime(LocalTime.of(21, 0));

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, defaultSummary()));
    }

    @Test
    void missingAccommodationCoordinatesIsConflict() {
        group.setAccommodationLocation(null);

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, defaultSummary()));
    }

    @Test
    void missingAccommodationNameDefaultsToKonaklama() {
        group.setAccommodationName("  ");

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertEquals("Konaklama", context.accommodation().name());
    }

    @Test
    void publicTransitIsRejectedWithBadRequest() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> mapper.prepare(group,
            summary(null, Map.of(), PreferredPace.MODERATE, TransportMode.PUBLIC_TRANSIT)));
    }

    @Test
    void missingTransportDefaultsToWalking() {
        RoutePlanningContext context = mapper.prepare(group,
            summary(null, Map.of(), PreferredPace.MODERATE, null));

        assertEquals("walking", context.transportMode());
    }

    @Test
    void groupIdMismatchIsRejected() {
        GroupPreferenceSummaryResponse other = new GroupPreferenceSummaryResponse(
            UUID.randomUUID(), 4, null, null, null, Map.of(),
            PreferredPace.MODERATE, TransportMode.WALKING);

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, other));
    }

    @ParameterizedTest
    @CsvSource({"0", "16"})
    void activeMemberCountOutsideRangeIsRejected(int count) {
        GroupPreferenceSummaryResponse invalid = new GroupPreferenceSummaryResponse(
            groupId, count, null, null, null, Map.of(),
            PreferredPace.MODERATE, TransportMode.WALKING);

        assertStatus(HttpStatus.CONFLICT, () -> mapper.prepare(group, invalid));
    }

    @Test
    void nullBudgetMeansUnlimitedAndMediumLevel() {
        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertNull(context.maxBudgetPerPerson());
        assertEquals("medium", context.discoveryRequest().budgetLevel());
    }

    @Test
    void zeroBudgetIsKeptAndUsesLowLevel() {
        RoutePlanningContext context = mapper.prepare(group,
            summary(BigDecimal.ZERO, Map.of(), PreferredPace.MODERATE, TransportMode.WALKING));

        assertEquals(0, BigDecimal.ZERO.compareTo(context.maxBudgetPerPerson()));
        assertEquals("low", context.discoveryRequest().budgetLevel());
    }

    @Test
    void budgetWithThreeDecimalsIsRejected() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> mapper.prepare(group,
            summary(new BigDecimal("10.005"), Map.of(), PreferredPace.MODERATE, TransportMode.WALKING)));
    }

    @Test
    void lunchIsSkippedWhenDayOverlapsLessThanSixtyMinutes() {
        group.setDailyStartTime(LocalTime.of(13, 30));

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertTrue(context.mealWindows().isEmpty());
    }

    @Test
    void lunchIsKeptWhenOverlapIsExactlySixtyMinutes() {
        group.setDailyStartTime(LocalTime.of(13, 0));

        RoutePlanningContext context = mapper.prepare(group, defaultSummary());

        assertEquals(1, context.mealWindows().size());
    }

    @ParameterizedTest
    @CsvSource({
        "RELAXED, 60, 75",
        "MODERATE, 62, 60",
        "MODERATE, 63, 65",
        "FAST_PACED, 60, 45",
        "FAST_PACED, 10, 15",
        "RELAXED, 480, 480",
    })
    void visitDurationIsScaledRoundedAndClamped(PreferredPace pace, int base, int expected) {
        RoutePlanningRequest request = mapper.toRoutePlanningRequest(contextWithPace(pace),
            discovery(place("osm_1", ItineraryStopNodeType.ATTRACTION, base, 0.8, Currency.EUR)));

        assertEquals(expected, request.places().get(0).visitDurationMinutes());
    }

    @Test
    void restaurantDurationFitsMealWindow() {
        RoutePlanningRequest request = mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.RELAXED),
            discovery(place("osm_r", ItineraryStopNodeType.MANDATORY_RESTAURANT, 120, 0.8, Currency.EUR)));

        assertEquals(120, request.places().get(0).visitDurationMinutes());
    }

    @ParameterizedTest
    @CsvSource({"0.0, 1", "0.2, 1", "0.6, 3", "0.61, 4", "1.0, 5"})
    void priorityComesFromMatchScore(double score, int expected) {
        RoutePlanningRequest request = mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(place("osm_1", ItineraryStopNodeType.ATTRACTION, 60, score, Currency.EUR)));

        assertEquals(expected, request.places().get(0).priority());
    }

    @Test
    void missingMatchScoreGivesLowestPriority() {
        RoutePlanningRequest request = mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(place("osm_1", ItineraryStopNodeType.ATTRACTION, 60, null, Currency.EUR)));

        assertEquals(1, request.places().get(0).priority());
    }

    @Test
    void requestPreservesPlaceDataAndContext() {
        RoutePlanningContext context = contextWithPace(PreferredPace.MODERATE);

        RoutePlanningRequest request = mapper.toRoutePlanningRequest(context,
            discovery(place("osm_42", ItineraryStopNodeType.ATTRACTION, 60, 0.9, Currency.EUR)));
        RoutePlanningRequest.PlaceNode node = request.places().get(0);

        assertEquals("osm_42", node.placeId());
        assertEquals("Mekan osm_42", node.name());
        assertEquals(39.94, node.lat());
        assertEquals(32.86, node.lng());
        assertEquals(ItineraryStopNodeType.ATTRACTION, node.nodeType());
        assertEquals(600, node.openMinute());
        assertEquals(1080, node.closeMinute());
        assertEquals(HoursConfidence.SOURCE_PROVIDED, node.hoursConfidence());
        assertEquals(new BigDecimal("12.50"), node.estimatedCost());
        assertEquals(context.days(), request.days());
        assertEquals(context.dayStartMinute(), request.dayStartMinute());
        assertEquals(context.dayEndMinute(), request.dayEndMinute());
        assertEquals("driving", request.transportMode());
        assertEquals(context.accommodation(), request.accommodation());
        assertEquals(context.mealWindows(), request.mealWindows());
        assertEquals(new BigDecimal("150.00"), request.maxBudgetPerPerson());
    }

    @Test
    void currencyMismatchIsRejected() {
        assertStatus(HttpStatus.BAD_GATEWAY, () -> mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(place("osm_1", ItineraryStopNodeType.ATTRACTION, 60, 0.8, Currency.TRY))));
    }

    @Test
    void duplicatePlaceIdIsRejected() {
        assertStatus(HttpStatus.BAD_GATEWAY, () -> mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(
                place("osm_1", ItineraryStopNodeType.ATTRACTION, 60, 0.8, Currency.EUR),
                place("osm_1", ItineraryStopNodeType.ATTRACTION, 60, 0.8, Currency.EUR))));
    }

    @Test
    void blankPlaceIdIsRejected() {
        assertStatus(HttpStatus.BAD_GATEWAY, () -> mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(place(" ", ItineraryStopNodeType.ATTRACTION, 60, 0.8, Currency.EUR))));
    }

    @Test
    void breakNodeTypeFromDiscoveryIsRejected() {
        assertStatus(HttpStatus.BAD_GATEWAY, () -> mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE),
            discovery(place("osm_1", ItineraryStopNodeType.TIME_WINDOW_BREAK, 60, 0.8, Currency.EUR))));
    }

    @Test
    void emptyDiscoveryGivesEmptyPlaceList() {
        RoutePlanningRequest request = mapper.toRoutePlanningRequest(
            contextWithPace(PreferredPace.MODERATE), discovery());

        assertTrue(request.places().isEmpty());
    }
}
