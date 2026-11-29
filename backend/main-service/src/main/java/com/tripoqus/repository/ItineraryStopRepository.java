package com.tripoqus.repository;

import com.tripoqus.entity.ItineraryStop;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.List;

public interface ItineraryStopRepository extends JpaRepository<ItineraryStop, UUID> {
    List<ItineraryStop> findAllByItineraryDay_IdOrderByStopOrderAsc(UUID itineraryDayId);
}
