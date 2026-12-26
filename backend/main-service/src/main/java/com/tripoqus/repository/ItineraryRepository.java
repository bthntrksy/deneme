package com.tripoqus.repository;

import com.tripoqus.entity.Itinerary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;
import java.util.List;

public interface ItineraryRepository extends JpaRepository<Itinerary, UUID> {
    Optional<Itinerary> findByGroup_IdAndRouteVersionAndIsDeletedFalse(UUID groupId, Integer routeVersion);

    List<Itinerary> findAllByGroup_IdAndRouteVersionGreaterThanAndRouteVersionLessThanEqualAndIsDeletedFalseOrderByRouteVersionAsc(
            UUID groupId, Integer sinceVersion, Integer currentVersion);
}
