package com.tripoqus.service;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.response.VoteResponse;

import java.util.Optional;
import java.util.UUID;

public interface VotingService {

    VoteResponse createVote(UUID actorUserId, UUID groupId, CreateVoteRequest request);

    Optional<VoteResponse> getActiveVote(UUID actorUserId, UUID groupId);

    VoteResponse castVote(UUID actorUserId, UUID groupId, UUID voteId, CastVoteRequest request);

    int expireOverdueVotes();
}