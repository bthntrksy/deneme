package com.tripoqus.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tripoqus.entity.ItineraryStop;

public interface ItineraryStopRepository extends JpaRepository<ItineraryStop, UUID> {
    List<ItineraryStop> findAllByItineraryDay_IdOrderByStopOrderAsc(UUID itineraryDayId);

    Optional<ItineraryStop> findByIdAndItineraryDay_Itinerary_Id(UUID id, UUID itineraryId);

    @Query("""
            SELECT s FROM ItineraryStop s
            JOIN FETCH s.itineraryDay d
            JOIN d.itinerary i
            LEFT JOIN FETCH s.place
            WHERE i.group.id = :groupId
              AND i.routeVersion = :routeVersion
              AND i.isDeleted = false
              AND i.status = :status
              AND s.isVisited = true
            ORDER BY d.dayNumber, s.stopOrder
            """)
    List<ItineraryStop> findVisitedStops(
            @Param("groupId") UUID groupId,
            @Param("routeVersion") int routeVersion,
            @Param("status") com.tripoqus.entity.enums.ItineraryStatus status);
}
