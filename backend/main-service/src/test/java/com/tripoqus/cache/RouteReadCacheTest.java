package com.tripoqus.cache;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.ItineraryStopResponse;
import com.tripoqus.dto.response.RouteSyncResponse;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class RouteReadCacheTest {
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private Supplier<ItineraryDayResponse> loader;
    private final JsonMapper json = JsonMapper.builder().build();
    private final UUID groupId = UUID.randomUUID();
    private final UUID itineraryId = UUID.randomUUID();
    private final UUID dayId = UUID.randomUUID();
    private final UUID stopId = UUID.randomUUID();
    private final UUID placeId = UUID.randomUUID();
    private final OffsetDateTime visitTime = OffsetDateTime.parse("2026-12-26T10:00:00Z");
    private RouteReadCache cache;

    @BeforeEach
    void setUp() {
        cache = new RouteReadCache(redis, json);
    }

    @Test
    void shouldReturnCachedDayWithoutCallingLoader() {
        var visit = visit(1);
        var expected = day(true);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(key("day:1", List.of(visit))))
                .thenReturn(json.writeValueAsString(expected));

        assertEquals(expected, cache.getDay(groupId, itineraryId, 1, List.of(visit), loader));
        verifyNoInteractions(loader);
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldLoadAndStoreOnCacheMissWithTtl() {
        var expected = day(false);
        when(redis.opsForValue()).thenReturn(values);
        when(loader.get()).thenReturn(expected);

        assertEquals(expected, cache.getDay(groupId, itineraryId, 1, List.of(), loader));
        verify(loader).get();
        verify(values).set(key("day:1", List.of()), json.writeValueAsString(expected), Duration.ofMinutes(10));
    }

    @Test
    void shouldLoadPostgresWhenRedisReadFails() {
        var expected = day(false);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenThrow(new DataAccessResourceFailureException("redis unavailable"));
        when(loader.get()).thenReturn(expected);

        assertEquals(expected, cache.getDay(groupId, itineraryId, 1, List.of(), loader));
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldReturnLoadedDataWhenRedisWriteFails() {
        var expected = day(false);
        when(redis.opsForValue()).thenReturn(values);
        when(loader.get()).thenReturn(expected);
        doThrow(new DataAccessResourceFailureException("redis unavailable"))
                .when(values).set(anyString(), anyString(), any(Duration.class));

        assertEquals(expected, cache.getDay(groupId, itineraryId, 1, List.of(), loader));
    }

    @Test
    void shouldReplaceCorruptPayload() {
        var expected = day(false);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("not valid json");
        when(loader.get()).thenReturn(expected);

        assertEquals(expected, cache.getDay(groupId, itineraryId, 1, List.of(), loader));
        verify(values).set(key("day:1", List.of()), json.writeValueAsString(expected), Duration.ofMinutes(10));
    }

    @Test
    void shouldKeepCacheKeysIsolatedByGroupItineraryScopeAndVisit() {
        var visit = visit(1);
        var secondVisit = new RouteSyncResponse.VisitedStop(UUID.randomUUID(), placeId, 2, visitTime.plusMinutes(10));
        String original = key("all", List.of());

        assertNotEquals(original, RouteReadCache.key(UUID.randomUUID(), itineraryId, "all", List.of()));
        assertNotEquals(original, RouteReadCache.key(groupId, UUID.randomUUID(), "all", List.of()));
        assertNotEquals(original, key("day:1", List.of()));
        assertNotEquals(original, key("all", List.of(visit)));
        assertEquals(key("all", List.of(visit, secondVisit)), key("all", List.of(secondVisit, visit)));
        assertNotEquals(key("all", List.of(visit)), key("all", List.of(
                new RouteSyncResponse.VisitedStop(stopId, placeId, 1, visitTime.plusSeconds(1)))));
    }

    @Test
    void shouldIgnoreVisitsInOtherDaysForSingleDayKey() {
        when(redis.opsForValue()).thenReturn(values);
        when(loader.get()).thenReturn(day(false));
        cache.getDay(groupId, itineraryId, 1, List.of(visit(2)), loader);
        verify(values).get(key("day:1", List.of()));
    }

    @Test
    void shouldPropagateDatabaseFailureWithoutCaching() {
        when(redis.opsForValue()).thenReturn(values);
        when(loader.get()).thenThrow(new IllegalStateException("database read failed"));
        assertThrows(IllegalStateException.class,
                () -> cache.getDay(groupId, itineraryId, 1, List.of(), loader));
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldBypassCacheInCallerWriteTransaction() {
        when(loader.get()).thenReturn(day(false));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals(day(false), cache.getDay(groupId, itineraryId, 1, List.of(), loader));
            verifyNoInteractions(redis);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private String key(String scope, List<RouteSyncResponse.VisitedStop> visits) {
        return RouteReadCache.key(groupId, itineraryId, scope, visits);
    }

    private RouteSyncResponse.VisitedStop visit(int dayNumber) {
        return new RouteSyncResponse.VisitedStop(stopId, placeId, dayNumber, visitTime);
    }

    private ItineraryDayResponse day(boolean visited) {
        var stop = new ItineraryStopResponse(stopId, placeId, 1, ItineraryStopNodeType.ATTRACTION,
                "Museum", 36.9, 30.72, 540, 600, 60, 540, 1440, HoursConfidence.VERIFIED,
                false, 600, 500, new BigDecimal("100.00"), visited, visited ? visitTime : null);
        return new ItineraryDayResponse(dayId, 1, LocalDate.of(2026, 12, 26), "polyline",
                "STRAIGHT_LINE", "HAVERSINE", 500, 600, new BigDecimal("100.00"), List.of(stop));
    }
}
