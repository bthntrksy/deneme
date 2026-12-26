package com.tripoqus.cache;

import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.RouteSyncResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.sql.Connection;
import java.util.Objects;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Best-effort cache of route DTOs, never a source of authorization or current version. */
@Component
public class RouteReadCache {

    private static final Logger log = LoggerFactory.getLogger(RouteReadCache.class);
    private static final String PREFIX = "route:read:v1:";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public RouteReadCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public List<ItineraryDayResponse> getDays(
            UUID groupId, UUID itineraryId,
            List<RouteSyncResponse.VisitedStop> visits,
            Supplier<List<ItineraryDayResponse>> loader) {
        ItineraryDayResponse[] value = readThrough(
                key(groupId, itineraryId, "all", visits),
                ItineraryDayResponse[].class,
                RouteReadCache::validDays,
                () -> loader.get().toArray(ItineraryDayResponse[]::new));
        return List.copyOf(Arrays.asList(value));
    }

    public ItineraryDayResponse getDay(
            UUID groupId, UUID itineraryId, int dayNumber,
            List<RouteSyncResponse.VisitedStop> visits,
            Supplier<ItineraryDayResponse> loader) {
        var dayVisits = visits.stream()
                .filter(visit -> visit.dayNumber() == dayNumber)
                .toList();
        return readThrough(key(groupId, itineraryId, "day:" + dayNumber, dayVisits),
                ItineraryDayResponse.class,
                day -> validDay(day) && day.dayNumber() == dayNumber,
                loader);
    }

    private <T> T readThrough(String key, Class<T> type,
                              Predicate<T> valid, Supplier<T> loader) {
        // Do not cache uncommitted writes or data from a weaker transaction snapshot.
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                        Connection.TRANSACTION_REPEATABLE_READ))) {
            return loader.get();
        }

        String encoded;
        try {
            encoded = redis.opsForValue().get(key);
        } catch (DataAccessException ex) {
            log.debug("Route cache read unavailable; loading from PostgreSQL: {}",
                    ex.getClass().getSimpleName());
            return loader.get();
        }

        if (encoded != null) {
            try {
                T cached = json.readValue(encoded, type);
                if (valid.test(cached)) {
                    return cached;
                }
                log.debug("Invalid route cache payload; reloading from PostgreSQL");
            } catch (JacksonException ex) {
                log.debug("Unreadable route cache payload; reloading from PostgreSQL");
            }
        }

        // Do not swallow exceptions from the database or DTO conversion.
        T value = loader.get();
        if (!valid.test(value)) {
            return value;
        }
        try {
            redis.opsForValue().set(key, json.writeValueAsString(value), TTL);
        } catch (DataAccessException | JacksonException ex) {
            log.debug("Route cache write unavailable: {}", ex.getClass().getSimpleName());
        }
        return value;
    }

    private static boolean validDay(ItineraryDayResponse day) {
        return day != null && day.itineraryDayId() != null
                && day.dayNumber() > 0 && day.planDate() != null
                && day.estimatedCostPerPerson() != null && day.stops() != null
                && day.stops().stream().allMatch(stop -> stop != null
                        && stop.stopId() != null && stop.estimatedCostPerPerson() != null);
    }

    private static boolean validDays(ItineraryDayResponse[] days) {
        if (days == null || days.length == 0) return false;
        for (int i = 0; i < days.length; i++) {
            if (!validDay(days[i]) || days[i].dayNumber() != i + 1) return false;
        }
        return true;
    }

    // Package-private for precise test assertions and cleanup of test keys only.
    static String key(UUID groupId, UUID itineraryId, String scope,
                      List<RouteSyncResponse.VisitedStop> visits) {
        StringBuilder fingerprint = new StringBuilder();
        visits.stream().sorted(Comparator.comparing(RouteSyncResponse.VisitedStop::stopId))
                .forEach(visit -> fingerprint.append(visit.stopId()).append(':')
                        .append(visit.dayNumber()).append(':')
                        .append(visit.visitedAt().toInstant()).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    fingerprint.toString().getBytes(StandardCharsets.UTF_8));
            return PREFIX + groupId + ":" + itineraryId + ":" + scope + ":"
                    + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
