package com.tripoqus.controller;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.service.VotingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups/{groupId}/votes")
public class VotingController {

    private final VotingService votingService;

    public VotingController(VotingService votingService) {
        this.votingService = votingService;
    }

    @PostMapping
    public ResponseEntity<VoteResponse> createVote(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @Valid @RequestBody CreateVoteRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        VoteResponse response = votingService.createVote(actorUserId, groupId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/active")
    public ResponseEntity<VoteResponse> getActiveVote(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return votingService.getActiveVote(actorUserId, groupId)
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{voteId}/cast")
    public ResponseEntity<VoteResponse> castVote(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable UUID voteId,
        @Valid @RequestBody CastVoteRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(votingService.castVote(actorUserId, groupId, voteId, request));
    }
}