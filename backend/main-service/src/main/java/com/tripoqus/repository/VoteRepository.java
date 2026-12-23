package com.tripoqus.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.VoteStatus;

public interface VoteRepository extends JpaRepository<Vote, UUID> {

    boolean existsByGroup_IdAndStatus(
            UUID groupId,
            VoteStatus status
    );
}