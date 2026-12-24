package com.tripoqus.repository;

import com.tripoqus.entity.VoteBallot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VoteBallotRepository extends JpaRepository<VoteBallot, UUID> {

    boolean existsByVote_IdAndUser_Id(UUID voteId, UUID userId);

    Optional<VoteBallot> findByVote_IdAndUser_Id(UUID voteId, UUID userId);

    List<VoteBallot> findAllByVote_IdOrderByCastAtAsc(UUID voteId);
}