package com.tripoqus.repository;

import com.tripoqus.entity.TempRouteCandidate;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;
import java.util.List;

public interface TempRouteCandidateRepository extends JpaRepository<TempRouteCandidate, UUID> {
    List<TempRouteCandidate> findAllByGroup_Id(UUID groupId);
    Optional<TempRouteCandidate> findByGroup_IdAndPlace_Id(UUID groupId, UUID placeId);
}
