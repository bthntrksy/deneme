package com.tripoqus.repository;

import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.VoteStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VoteRepository extends JpaRepository<Vote, UUID> {

    boolean existsByGroup_IdAndStatus(
            UUID groupId,
            VoteStatus status
    );

    Optional<Vote> findByGroup_IdAndStatus(
            UUID groupId,
            VoteStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT v
            FROM Vote v
            WHERE v.group.id = :groupId
              AND v.status = :status
            """)
    Optional<Vote> findByGroupIdAndStatusForUpdate(
            @Param("groupId") UUID groupId,
            @Param("status") VoteStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT v
            FROM Vote v
            WHERE v.id = :voteId
              AND v.group.id = :groupId
            """)
    Optional<Vote> findByIdAndGroupIdForUpdate(
            @Param("voteId") UUID voteId,
            @Param("groupId") UUID groupId
    );

    List<Vote> findAllByStatusAndExpiresAtLessThanEqual(
            VoteStatus status,
            OffsetDateTime expiresAt
    );
}