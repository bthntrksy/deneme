package com.tripoqus.repository;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tripoqus.entity.Place;

public interface PlaceRepository
        extends JpaRepository<Place, UUID> {

    Optional<Place> findByOsmId(String osmId);

    @Modifying
    @Query(value = """
            INSERT INTO places (
                osm_id,
                name,
                category,
                location,
                opening_time,
                closing_time,
                opening_hours_raw,
                hours_confidence,
                default_visit_duration_min,
                estimated_cost,
                currency
            )
            VALUES (
                :osmId,
                :name,
                :category,
                CAST(
                    ST_SetSRID(
                        ST_MakePoint(:lng, :lat),
                        4326
                    ) AS geography
                ),
                :openingTime,
                :closingTime,
                :openingHoursRaw,
                :hoursConfidence,
                :visitDuration,
                :estimatedCost,
                :currency
            )
            ON CONFLICT (osm_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("osmId") String osmId,
            @Param("name") String name,
            @Param("category") String category,
            @Param("lat") double lat,
            @Param("lng") double lng,
            @Param("openingTime") LocalTime openingTime,
            @Param("closingTime") LocalTime closingTime,
            @Param("openingHoursRaw") String openingHoursRaw,
            @Param("hoursConfidence") String hoursConfidence,
            @Param("visitDuration") int visitDuration,
            @Param("estimatedCost") BigDecimal estimatedCost,
            @Param("currency") String currency);
}