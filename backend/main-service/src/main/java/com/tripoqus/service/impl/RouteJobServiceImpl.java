package com.tripoqus.service.impl;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.response.RouteJobAcceptedResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.RouteJobService;

@Service
public class RouteJobServiceImpl implements RouteJobService {

    private static final List<RouteGenerationJobStatus> ACTIVE_JOB_STATUSES = List.of(
            RouteGenerationJobStatus.PENDING,
            RouteGenerationJobStatus.PROCESSING);

    private final GroupRepository groupRepository;
    private final GroupAccessService groupAccessService;
    private final UserRepository userRepository;
    private final RouteGenerationJobRepository jobRepository;
    private final VoteRepository voteRepository;
    private final ApplicationEventPublisher eventPublisher;

    public RouteJobServiceImpl(
            GroupRepository groupRepository,
            GroupAccessService groupAccessService,
            UserRepository userRepository,
            RouteGenerationJobRepository jobRepository,
            VoteRepository voteRepository,
            ApplicationEventPublisher eventPublisher) {

        this.groupRepository = groupRepository;
        this.groupAccessService = groupAccessService;
        this.userRepository = userRepository;
        this.jobRepository = jobRepository;
        this.voteRepository = voteRepository;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoActiveJob(UUID groupId) {

        boolean exists = jobRepository
                .existsByGroup_IdAndStatusIn(
                        groupId,
                        ACTIVE_JOB_STATUSES);

        if (exists) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A route job is already active");
        }
    }

    @Override
    @Transactional
    public RouteJobAcceptedResponse reserveInitial(
            UUID actorUserId,
            UUID groupId) {

        Group group = lockGroup(groupId);

        groupAccessService.requireAdmin(
                groupId,
                actorUserId);

        requirePlannableGroup(group);

        requireNoActiveJob(groupId);

        if (voteRepository.existsByGroup_IdAndStatus(
                groupId,
                VoteStatus.ACTIVE)) {

            throw conflict("An active vote exists");
        }

        User actor = userRepository
                .findActiveById(
                        actorUserId,
                        UserStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Active user required"));

        UUID jobId = createJob(
                group,
                actor,
                null,
                "INITIAL_GENERATE");

        return new RouteJobAcceptedResponse(
                jobId,
                RouteGenerationJobStatus.PENDING);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID reserveApprovedVote(
            UUID groupId,
            UUID voteId,
            int expectedRouteVersion) {

        Group group = lockGroup(groupId);

        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> conflict("Vote not found"));

        if (!groupId.equals(vote.getGroup().getId())
                || vote.getStatus() != VoteStatus.APPROVED
                || !Objects.equals(
                        vote.getBaseRouteVersion(),
                        expectedRouteVersion)) {

            throw conflict(
                    "Invalid approved vote");
        }

        var existingJob = jobRepository
                .findBySourceVoteId(voteId);

        if (existingJob.isPresent()) {

            RouteGenerationJob job = existingJob.get();

            if (!groupId.equals(job.getGroup().getId())) {
                throw conflict("Invalid vote job");
            }

            return job.getId();
        }

        requirePlannableGroup(group);

        if (!Objects.equals(
                group.getCurrentRouteVersion(),
                expectedRouteVersion)) {

            throw conflict(
                    "Route version has changed");
        }

        requireNoActiveJob(groupId);

        return createJob(
                group,
                vote.getInitiatedBy(),
                voteId,
                "VOTE_APPROVED");
    }

    private Group lockGroup(UUID groupId) {

        return groupRepository
                .findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Group not found"));
    }

    private void requirePlannableGroup(Group group) {

        if (group.getStatus() != GroupStatus.PLANNING
                && group.getStatus() != GroupStatus.ACTIVE) {

            throw conflict(
                    "Group is not open for route planning");
        }
    }

    private UUID createJob(
            Group group,
            User actor,
            UUID voteId,
            String triggerReason) {

        RouteGenerationJob job = new RouteGenerationJob();

        job.setGroup(group);
        job.setTriggeredBy(actor);
        job.setSourceVoteId(voteId);
        job.setTriggerReason(triggerReason);

        job.setStatus(
                RouteGenerationJobStatus.PENDING);

        RouteGenerationJob savedJob = jobRepository.saveAndFlush(job);

        eventPublisher.publishEvent(
                new JobReserved(savedJob.getId()));

        return savedJob.getId();
    }

    private ResponseStatusException conflict(String message) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                message);
    }
}