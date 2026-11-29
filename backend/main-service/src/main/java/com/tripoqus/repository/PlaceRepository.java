package com.tripoqus.repository;

import com.tripoqus.entity.Place;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;

public interface PlaceRepository extends JpaRepository<Place, UUID> {
    Optional<Place> findByOsmId(String osmId);
}
