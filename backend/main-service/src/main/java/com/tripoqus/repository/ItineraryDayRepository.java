package com.tripoqus.repository;

import com.tripoqus.entity.ItineraryDay;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;
import java.util.List;

public interface ItineraryDayRepository extends JpaRepository<ItineraryDay, UUID> {
    List<ItineraryDay> findAllByItinerary_IdOrderByDayNumberAsc(UUID itineraryId);
    Optional<ItineraryDay> findByItinerary_IdAndDayNumber(UUID itineraryId, Integer dayNumber);
}
