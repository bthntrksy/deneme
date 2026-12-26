package com.tripoqus.cache;

import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.ItineraryStopResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "tripoqus.route.jobs.enabled=false")
class RouteReadCacheIntegrationTest {
    @Autowired private RouteReadCache cache;
    @Autowired private StringRedisTemplate redis;

    private final UUID groupId = UUID.randomUUID();
    private final UUID itineraryId = UUID.randomUUID();
    private final UUID dayId = UUID.randomUUID();
    private final UUID stopId = UUID.randomUUID();
    private final UUID placeId = UUID.randomUUID();
    private final OffsetDateTime visitedAt = OffsetDateTime.parse("2026-12-26T10:00:00Z");
    private final Set<String> testKeys = new HashSet<>();

    @AfterEach
    void cleanUp() {
        if (!testKeys.isEmpty()) redis.delete(testKeys);
    }

    @Test
    void shouldStoreAndReadWholeRouteFromRedisWithTtl() {
        var day = day(false);
        String key = track(itineraryId, "all", List.of());

        assertEquals(List.of(day), cache.getDays(groupId, itineraryId, List.of(), () -> List.of(day)));
        assertNotNull(redis.opsForValue().get(key));
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 600);

        assertEquals(List.of(day), cache.getDays(groupId, itineraryId, List.of(),
                () -> fail("Expected a Redis cache hit")));
    }

    @Test
    void shouldUseNewCacheEntriesForVisitsAndNewItinerary() {
        var oldDay = day(false);
        var visitedDay = day(true);
        var visits = List.of(new RouteSyncResponse.VisitedStop(stopId, placeId, 1, visitedAt));
        String oldKey = track(itineraryId, "day:1", List.of());
        String visitKey = track(itineraryId, "day:1", visits);
        UUID newItineraryId = UUID.randomUUID();
        String newKey = track(newItineraryId, "day:1", visits);
        var newDay = new ItineraryDayResponse(UUID.randomUUID(), 1, visitedDay.planDate(),
                "new-polyline", visitedDay.polylineSource(), visitedDay.distanceSource(),
                visitedDay.totalDistanceMeters(), visitedDay.totalTravelTimeSec(),
                visitedDay.estimatedCostPerPerson(), visitedDay.stops());

        assertEquals(oldDay, cache.getDay(groupId, itineraryId, 1, List.of(), () -> oldDay));
        var result = cache.getDay(groupId, itineraryId, 1, visits, () -> visitedDay);
        assertTrue(result.stops().get(0).isVisited());
        assertEquals(visitedAt, result.stops().get(0).visitedAt());
        assertEquals(visitedDay, cache.getDay(groupId, itineraryId, 1, visits,
                () -> fail("Expected cached visited day")));
        assertEquals(newDay, cache.getDay(groupId, newItineraryId, 1, visits, () -> newDay));
        assertNotNull(redis.opsForValue().get(oldKey));
        assertNotNull(redis.opsForValue().get(visitKey));
        assertNotNull(redis.opsForValue().get(newKey));
    }

    private String track(UUID itinerary, String scope, List<RouteSyncResponse.VisitedStop> visits) {
        String key = RouteReadCache.key(groupId, itinerary, scope, visits);
        testKeys.add(key);
        return key;
    }

    private ItineraryDayResponse day(boolean visited) {
        var stop = new ItineraryStopResponse(stopId, placeId, 1, ItineraryStopNodeType.ATTRACTION,
                "Museum", 36.9, 30.72, 540, 600, 60, 540, 1440, HoursConfidence.VERIFIED,
                false, 600, 500, new BigDecimal("100.00"), visited, visited ? visitedAt : null);
        return new ItineraryDayResponse(dayId, 1, LocalDate.of(2026, 12, 26), "polyline",
                "STRAIGHT_LINE", "HAVERSINE", 500, 600, new BigDecimal("100.00"), List.of(stop));
    }
}
