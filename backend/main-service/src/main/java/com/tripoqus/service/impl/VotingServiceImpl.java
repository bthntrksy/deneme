package com.tripoqus.service.impl;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.response.VoteBallotResponse;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.VoteBallot;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.repository.VoteBallotRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.VotingService;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class VotingServiceImpl implements VotingService {

    private static final long VOTE_DURATION_MINUTES = 10L;

    private final VoteRepository voteRepository;
    private final VoteBallotRepository voteBallotRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final ItineraryRepository itineraryRepository;
    private final ItineraryDayRepository itineraryDayRepository;
    private final ItineraryStopRepository itineraryStopRepository;
    private final TempRouteCandidateRepository tempRouteCandidateRepository;
    private final GroupAccessService groupAccessService;
    private final RouteJobService routeJobService;

    public VotingServiceImpl(
        VoteRepository voteRepository,
        VoteBallotRepository voteBallotRepository,
        GroupRepository groupRepository,
        GroupMemberRepository groupMemberRepository,
        UserRepository userRepository,
        ItineraryRepository itineraryRepository,
        ItineraryDayRepository itineraryDayRepository,
        ItineraryStopRepository itineraryStopRepository,
        TempRouteCandidateRepository tempRouteCandidateRepository,
        GroupAccessService groupAccessService,
        RouteJobService routeJobService
    ) {
        this.voteRepository = voteRepository;
        this.voteBallotRepository = voteBallotRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.itineraryRepository = itineraryRepository;
        this.itineraryDayRepository = itineraryDayRepository;
        this.itineraryStopRepository = itineraryStopRepository;
        this.tempRouteCandidateRepository = tempRouteCandidateRepository;
        this.groupAccessService = groupAccessService;
        this.routeJobService = routeJobService;
    }

    @Override
    @Transactional
    public VoteResponse createVote(UUID actorUserId, UUID groupId, CreateVoteRequest request) {
        validateCreateRequest(actorUserId, groupId, request);

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = lockGroup(groupId);
        requirePlannableGroup(group);

        if (group.getCurrentRouteVersion() == null || group.getCurrentRouteVersion() <= 0) {
            throw conflict("Group does not have an active route");
        }
        if (!Objects.equals(group.getCurrentRouteVersion(), request.baseRouteVersion())) {
            throw conflict("Route version has changed");
        }

        routeJobService.requireNoActiveJob(groupId);

        OffsetDateTime now = OffsetDateTime.now();
        Optional<Vote> existingActiveOpt = voteRepository.findByGroupIdAndStatusForUpdate(groupId, VoteStatus.ACTIVE);
        if (existingActiveOpt.isPresent()) {
            Vote existingActive = existingActiveOpt.get();
            if (!existingActive.getExpiresAt().isAfter(now)) {
                markExpired(existingActive, now);
            } else {
                throw conflict("An active vote already exists for this group");
            }
        }

        Itinerary itinerary = itineraryRepository
            .findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, group.getCurrentRouteVersion())
            .filter(it -> it.getStatus() == ItineraryStatus.ACTIVE)
            .orElseThrow(() -> conflict("Active itinerary not found for current route version"));

        ItineraryDay targetDay = itineraryDayRepository
            .findByItinerary_IdAndDayNumber(itinerary.getId(), request.dayNumber())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Itinerary day not found"));

        validateDayNotInPast(group, targetDay);

        Place targetPlace;
        ItineraryStop targetStop;

        if (request.voteType() == VoteType.ADD_PLACE) {
            if (request.targetStopId() != null) {
                throw badRequest("Target stop ID must be null for ADD_PLACE votes");
            }
            TempRouteCandidate candidate = tempRouteCandidateRepository
                .findByGroup_IdAndPlace_Id(groupId, request.targetPlaceId())
                .orElseThrow(() -> badRequest("Target place is not in group's candidate pool"));

            ensurePlaceNotScheduledInItinerary(itinerary.getId(), request.targetPlaceId());

            targetPlace = candidate.getPlace();
            targetStop = null;
        } else {
            if (request.targetStopId() == null) {
                throw badRequest("Target stop ID is required for REMOVE_PLACE votes");
            }

            List<ItineraryStop> dayStops = itineraryStopRepository
                .findAllByItineraryDay_IdOrderByStopOrderAsc(targetDay.getId());
            targetStop = dayStops.stream()
                .filter(stop -> request.targetStopId().equals(stop.getId()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Target stop not found in the specified itinerary day"
                ));

            if (targetStop.getNodeType() != ItineraryStopNodeType.ATTRACTION
                && targetStop.getNodeType() != ItineraryStopNodeType.MANDATORY_RESTAURANT) {
                throw badRequest("Only ATTRACTION or MANDATORY_RESTAURANT stops can be removed");
            }
            if (Boolean.TRUE.equals(targetStop.getIsVisited())) {
                throw conflict("Visited stops cannot be modified or removed");
            }
            if (targetStop.getPlace() == null || !request.targetPlaceId().equals(targetStop.getPlace().getId())) {
                throw badRequest("Target place ID does not match the target stop");
            }

            targetPlace = targetStop.getPlace();
        }

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
            groupId,
            GroupMemberStatus.ACTIVE
        );
        Map<UUID, User> activeUsersById = activeMembers.stream()
            .collect(Collectors.toMap(
                gm -> gm.getUser().getId(),
                GroupMember::getUser,
                (first, second) -> first,
                LinkedHashMap::new
            ));

        User initiator = activeUsersById.get(actorUserId);
        if (initiator == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active group membership not found");
        }

        UUID[] eligibleVoterIds = activeUsersById.keySet().toArray(UUID[]::new);
        if (eligibleVoterIds.length == 0) {
            throw conflict("Group has no eligible voters");
        }

        Vote vote = new Vote();
        vote.setGroup(group);
        vote.setItinerary(itinerary);
        vote.setBaseRouteVersion(group.getCurrentRouteVersion());
        vote.setDayNumber(targetDay.getDayNumber());
        vote.setVoteType(request.voteType());
        vote.setTargetPlace(targetPlace);
        vote.setTargetStop(targetStop);
        vote.setInitiatedBy(initiator);
        vote.setEligibleVoterIds(eligibleVoterIds);
        vote.setTotalEligibleVoters(eligibleVoterIds.length);
        vote.setApproveCount(0);
        vote.setRejectCount(0);
        vote.setStatus(VoteStatus.ACTIVE);
        vote.setCreatedAt(now);
        vote.setUpdatedAt(now);
        vote.setExpiresAt(now.plusMinutes(VOTE_DURATION_MINUTES));
        vote.setResolvedAt(null);

        Vote savedVote = voteRepository.saveAndFlush(vote);
        return toResponse(savedVote, List.of(), null, now);
    }

    @Override
    @Transactional
    public Optional<VoteResponse> getActiveVote(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw badRequest("Actor user ID and group ID are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Optional<Vote> activeOpt = voteRepository.findByGroup_IdAndStatus(groupId, VoteStatus.ACTIVE);
        if (activeOpt.isEmpty()) {
            return Optional.empty();
        }

        OffsetDateTime now = OffsetDateTime.now();
        Vote vote = activeOpt.get();
        if (!vote.getExpiresAt().isAfter(now)) {
            lockGroup(groupId);
            voteRepository.findByGroupIdAndStatusForUpdate(groupId, VoteStatus.ACTIVE)
                .filter(locked -> !locked.getExpiresAt().isAfter(now))
                .ifPresent(locked -> markExpired(locked, now));
            return Optional.empty();
        }

        List<VoteBallot> ballots = voteBallotRepository.findAllByVote_IdOrderByCastAtAsc(vote.getId());
        return Optional.of(toResponse(vote, ballots, null, now));
    }

    @Override
    @Transactional(noRollbackFor = ExpiredVoteException.class)
    public VoteResponse castVote(UUID actorUserId, UUID groupId, UUID voteId, CastVoteRequest request) {
        if (actorUserId == null || groupId == null || voteId == null || request == null || request.choice() == null) {
            throw badRequest("Actor user ID, group ID, vote ID and choice are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = lockGroup(groupId);
        Vote vote = voteRepository.findByIdAndGroupIdForUpdate(voteId, groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found"));

        if (vote.getStatus() != VoteStatus.ACTIVE) {
            throw conflict("Vote is no longer active");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (!vote.getExpiresAt().isAfter(now)) {
            markExpired(vote, now);
            throw new ExpiredVoteException("Vote has expired");
        }

        if (!Objects.equals(group.getCurrentRouteVersion(), vote.getBaseRouteVersion())) {
            throw conflict("Route version has changed");
        }

        if (!isEligibleVoter(vote, actorUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "User is not eligible to vote in this poll");
        }

        if (voteBallotRepository.existsByVote_IdAndUser_Id(voteId, actorUserId)) {
            throw conflict("User has already voted");
        }

        User voter = userRepository.findActiveById(actorUserId, UserStatus.ACTIVE)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Active user required"));

        VoteBallot ballot = new VoteBallot();
        ballot.setVote(vote);
        ballot.setUser(voter);
        ballot.setChoice(request.choice());
        ballot.setCastAt(now);
        voteBallotRepository.saveAndFlush(ballot);

        if (request.choice() == VoteChoice.APPROVE) {
            vote.setApproveCount(vote.getApproveCount() + 1);
        } else {
            vote.setRejectCount(vote.getRejectCount() + 1);
        }

        int totalEligible = vote.getTotalEligibleVoters();
        int requiredMajority = calculateRequiredMajority(totalEligible);
        UUID recalculationJobId = null;

        if (vote.getApproveCount() >= requiredMajority) {
            vote.setStatus(VoteStatus.APPROVED);
            vote.setResolvedAt(now);
            vote = voteRepository.saveAndFlush(vote);
            recalculationJobId = routeJobService.reserveApprovedVote(
                groupId,
                vote.getId(),
                vote.getBaseRouteVersion()
            );
        } else if (totalEligible - vote.getRejectCount() < requiredMajority) {
            vote.setStatus(VoteStatus.REJECTED);
            vote.setResolvedAt(now);
            vote = voteRepository.saveAndFlush(vote);
        } else {
            vote = voteRepository.saveAndFlush(vote);
        }

        List<VoteBallot> ballots = voteBallotRepository.findAllByVote_IdOrderByCastAtAsc(vote.getId());
        return toResponse(vote, ballots, recalculationJobId, now);
    }

    @Override
    @Scheduled(fixedDelay = 30000)
    @Transactional
    public int expireOverdueVotes() {
        OffsetDateTime now = OffsetDateTime.now();
        List<Vote> overdueVotes = voteRepository.findAllByStatusAndExpiresAtLessThanEqual(VoteStatus.ACTIVE, now);
        if (overdueVotes.isEmpty()) {
            return 0;
        }

        List<Vote> orderedVotes = overdueVotes.stream()
            .sorted(Comparator.comparing(v -> v.getGroup().getId()))
            .toList();

        int expiredCount = 0;
        for (Vote candidate : orderedVotes) {
            UUID groupId = candidate.getGroup().getId();
            if (groupRepository.findActiveByIdForUpdate(groupId).isEmpty()) {
                continue;
            }
            Optional<Vote> lockedOpt = voteRepository.findByIdAndGroupIdForUpdate(candidate.getId(), groupId);
            if (lockedOpt.isPresent()) {
                Vote locked = lockedOpt.get();
                if (locked.getStatus() == VoteStatus.ACTIVE && !locked.getExpiresAt().isAfter(now)) {
                    markExpired(locked, now);
                    expiredCount++;
                }
            }
        }
        return expiredCount;
    }

    private void validateCreateRequest(UUID actorUserId, UUID groupId, CreateVoteRequest request) {
        if (actorUserId == null || groupId == null || request == null) {
            throw badRequest("Actor user ID, group ID and request are required");
        }
        if (request.baseRouteVersion() == null || request.baseRouteVersion() < 1) {
            throw badRequest("Base route version must be at least 1");
        }
        if (request.dayNumber() == null || request.dayNumber() < 1) {
            throw badRequest("Day number must be at least 1");
        }
        if (request.voteType() == null) {
            throw badRequest("Vote type is required");
        }
        if (request.targetPlaceId() == null) {
            throw badRequest("Target place ID is required");
        }
    }

    private Group lockGroup(UUID groupId) {
        return groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));
    }

    private void requirePlannableGroup(Group group) {
        if (group.getStatus() != GroupStatus.PLANNING && group.getStatus() != GroupStatus.ACTIVE) {
            throw conflict("Group is not open for route voting");
        }
    }

    private void validateDayNotInPast(Group group, ItineraryDay targetDay) {
        ZoneId zoneId;
        try {
            zoneId = ZoneId.of(group.getTimezone());
        } catch (Exception ex) {
            zoneId = ZoneId.of("Europe/Istanbul");
        }
        LocalDate today = LocalDate.now(zoneId);
        if (targetDay.getPlanDate().isBefore(today)) {
            throw conflict("Cannot start a vote for a past itinerary day");
        }
    }

    private void ensurePlaceNotScheduledInItinerary(UUID itineraryId, UUID targetPlaceId) {
        List<ItineraryDay> days = itineraryDayRepository.findAllByItinerary_IdOrderByDayNumberAsc(itineraryId);
        for (ItineraryDay day : days) {
            List<ItineraryStop> stops = itineraryStopRepository.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId());
            boolean alreadyScheduled = stops.stream()
                .anyMatch(stop -> stop.getPlace() != null && targetPlaceId.equals(stop.getPlace().getId()));
            if (alreadyScheduled) {
                throw conflict("Target place is already scheduled in the current itinerary");
            }
        }
    }

    private boolean isEligibleVoter(Vote vote, UUID userId) {
        UUID[] eligibleIds = vote.getEligibleVoterIds();
        if (eligibleIds == null || eligibleIds.length == 0) {
            return false;
        }
        return Arrays.asList(eligibleIds).contains(userId);
    }

    private void markExpired(Vote vote, OffsetDateTime now) {
        vote.setStatus(VoteStatus.EXPIRED);
        vote.setResolvedAt(now);
        voteRepository.saveAndFlush(vote);
    }

    private int calculateRequiredMajority(int totalEligibleVoters) {
        return (totalEligibleVoters / 2) + 1;
    }

    private VoteResponse toResponse(
        Vote vote,
        List<VoteBallot> ballots,
        UUID recalculationJobId,
        OffsetDateTime now
    ) {
        int requiredMajority = vote.getRequiredMajorityCount() != null
            ? vote.getRequiredMajorityCount()
            : calculateRequiredMajority(vote.getTotalEligibleVoters());

        long remainingSeconds = 0L;
        if (vote.getStatus() == VoteStatus.ACTIVE && vote.getExpiresAt() != null) {
            remainingSeconds = Math.max(0L, Duration.between(now, vote.getExpiresAt()).getSeconds());
        }

        List<UUID> eligibleList = vote.getEligibleVoterIds() != null
            ? List.of(vote.getEligibleVoterIds())
            : List.of();

        List<VoteBallotResponse> ballotResponses = ballots.stream()
            .map(b -> new VoteBallotResponse(
                b.getId(),
                b.getUser().getId(),
                b.getChoice(),
                b.getCastAt()
            ))
            .toList();

        return new VoteResponse(
            vote.getId(),
            vote.getGroup().getId(),
            vote.getItinerary().getId(),
            vote.getBaseRouteVersion(),
            vote.getDayNumber(),
            vote.getVoteType(),
            vote.getTargetPlace().getId(),
            vote.getTargetPlace().getName(),
            vote.getTargetStop() != null ? vote.getTargetStop().getId() : null,
            vote.getInitiatedBy().getId(),
            eligibleList,
            vote.getTotalEligibleVoters(),
            requiredMajority,
            vote.getApproveCount(),
            vote.getRejectCount(),
            vote.getStatus(),
            vote.getExpiresAt(),
            remainingSeconds,
            vote.getResolvedAt(),
            vote.getCreatedAt(),
            recalculationJobId,
            ballotResponses
        );
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    static final class ExpiredVoteException extends ResponseStatusException {
        private ExpiredVoteException(String reason) {
            super(HttpStatus.CONFLICT, reason);
        }
    }
}