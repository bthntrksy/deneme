package com.tripoqus.service.impl;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.RouteJobTransactionService;

@Service
public class RouteJobTransactionServiceImpl
        implements RouteJobTransactionService {

    private final RouteGenerationJobRepository jobRepository;
    private final VoteRepository voteRepository;

    public RouteJobTransactionServiceImpl(
            RouteGenerationJobRepository jobRepository,
            VoteRepository voteRepository) {

        this.jobRepository = jobRepository;
        this.voteRepository = voteRepository;
    }

    @Override
    @Transactional
    public Optional<ClaimedRouteJob> claim(UUID jobId) {

        RouteGenerationJob job = jobRepository
                .findByIdForUpdate(jobId)
                .orElse(null);

        if (job == null ||
                job.getStatus() != RouteGenerationJobStatus.PENDING) {

            return Optional.empty();
        }

        Group group = job.getGroup();

        job.setStartedAt(OffsetDateTime.now());

        if (Boolean.TRUE.equals(group.getIsDeleted())
                || (group.getStatus() != GroupStatus.PLANNING
                && group.getStatus() != GroupStatus.ACTIVE)) {

            markFailed(job, "Group is not open for route planning");

            return Optional.empty();
        }

        int expectedRouteVersion =
                group.getCurrentRouteVersion();

        UUID sourceVoteId = job.getSourceVoteId();

        if (sourceVoteId != null) {

            Vote vote = voteRepository
                    .findById(sourceVoteId)
                    .orElse(null);

            if (vote == null
                    || vote.getStatus() != VoteStatus.APPROVED
                    || !Objects.equals(
                            vote.getGroup().getId(),
                            group.getId())
                    || !Objects.equals(
                            vote.getBaseRouteVersion(),
                            group.getCurrentRouteVersion())) {

                markFailed(job, "Approved vote is no longer valid");

                return Optional.empty();
            }

            expectedRouteVersion =
                    vote.getBaseRouteVersion();
        }

        job.setStatus(RouteGenerationJobStatus.PROCESSING);

        jobRepository.saveAndFlush(job);

        return Optional.of(
                new ClaimedRouteJob(
                        job.getId(),
                        group.getId(),
                        sourceVoteId,
                        expectedRouteVersion
                )
        );
    }

    @Override
    @Transactional
    public void fail(UUID jobId, String errorMessage) {

        RouteGenerationJob job = jobRepository
                .findByIdForUpdate(jobId)
                .orElse(null);

        if (job == null ||
                job.getStatus() != RouteGenerationJobStatus.PROCESSING) {

            return;
        }

        markFailed(job, errorMessage);
    }

    private void markFailed(
            RouteGenerationJob job,
            String errorMessage) {

        job.setStatus(RouteGenerationJobStatus.FAILED);
        job.setErrorMessage(errorMessage);
        job.setCompletedAt(OffsetDateTime.now());

        jobRepository.saveAndFlush(job);
    }
}