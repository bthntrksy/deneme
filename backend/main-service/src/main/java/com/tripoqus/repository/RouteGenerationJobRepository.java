package com.tripoqus.repository;

import com.tripoqus.entity.RouteGenerationJob;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;
import java.util.Collection;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;

public interface RouteGenerationJobRepository extends JpaRepository<RouteGenerationJob, UUID> {
    boolean existsByGroup_IdAndStatusIn(UUID groupId, Collection<RouteGenerationJobStatus> statuses);
    Optional<RouteGenerationJob> findByIdAndGroup_Id(UUID jobId, UUID groupId);
    Optional<RouteGenerationJob> findBySourceVoteId(UUID sourceVoteId);
}
