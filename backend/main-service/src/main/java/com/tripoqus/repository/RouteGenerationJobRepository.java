package com.tripoqus.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;

import jakarta.persistence.LockModeType;

public interface RouteGenerationJobRepository
        extends JpaRepository<RouteGenerationJob, UUID> {

    boolean existsByGroup_IdAndStatusIn(
            UUID groupId,
            Collection<RouteGenerationJobStatus> statuses
    );

    Optional<RouteGenerationJob> findByIdAndGroup_Id(
            UUID jobId,
            UUID groupId
    );

    Optional<RouteGenerationJob> findBySourceVoteId(
            UUID sourceVoteId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM RouteGenerationJob j WHERE j.id = :id")
    Optional<RouteGenerationJob> findByIdForUpdate(
            @Param("id") UUID id
    );

    List<RouteGenerationJob> findTop10ByStatusOrderByCreatedAtAscIdAsc(
            RouteGenerationJobStatus status
    );

    Optional<RouteGenerationJob> findFirstByGroup_IdAndStatusInOrderByCreatedAtDescIdDesc(
            UUID groupId, Collection<RouteGenerationJobStatus> statuses);
}
