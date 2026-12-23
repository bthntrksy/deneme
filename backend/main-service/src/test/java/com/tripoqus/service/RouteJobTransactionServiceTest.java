package com.tripoqus.service;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.Mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

import com.tripoqus.entity.Group;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.impl.RouteJobTransactionServiceImpl;

@ExtendWith(MockitoExtension.class)
class RouteJobTransactionServiceTest {

    @Mock
    private RouteGenerationJobRepository jobRepository;

    @Mock
    private VoteRepository voteRepository;

    private RouteJobTransactionService service;

    private Group group;
    private RouteGenerationJob job;

    private final UUID jobId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        service = new RouteJobTransactionServiceImpl(
                jobRepository,
                voteRepository
        );

        group = new Group();
        group.setId(groupId);
        group.setStatus(GroupStatus.PLANNING);
        group.setCurrentRouteVersion(0);

        job = new RouteGenerationJob();
        job.setId(jobId);
        job.setGroup(group);
        job.setStatus(RouteGenerationJobStatus.PENDING);

        when(jobRepository.findByIdForUpdate(jobId))
                .thenReturn(Optional.of(job));
    }

    @Test
    void shouldClaimPendingJob() {

        var result = service.claim(jobId).orElseThrow();

        assertEquals(jobId, result.jobId());
        assertEquals(groupId, result.groupId());
        assertEquals(0, result.expectedRouteVersion());
        assertNull(result.sourceVoteId());

        assertEquals(
                RouteGenerationJobStatus.PROCESSING,
                job.getStatus()
        );

        assertNotNull(job.getStartedAt());

        verify(jobRepository).saveAndFlush(job);
    }

    @Test
    void shouldNotClaimProcessingJob() {

        job.setStatus(RouteGenerationJobStatus.PROCESSING);

        assertTrue(service.claim(jobId).isEmpty());

        verify(jobRepository, never())
                .saveAndFlush(any());
    }

    @Test
    void shouldClaimApprovedVoteJob() {

        UUID voteId = UUID.randomUUID();

        group.setCurrentRouteVersion(3);
        job.setSourceVoteId(voteId);

        Vote vote = new Vote();
        vote.setId(voteId);
        vote.setGroup(group);
        vote.setStatus(VoteStatus.APPROVED);
        vote.setBaseRouteVersion(3);

        when(voteRepository.findById(voteId))
                .thenReturn(Optional.of(vote));

        var result = service.claim(jobId).orElseThrow();

        assertEquals(voteId, result.sourceVoteId());
        assertEquals(3, result.expectedRouteVersion());

        assertEquals(
                RouteGenerationJobStatus.PROCESSING,
                job.getStatus()
        );

        verify(jobRepository).saveAndFlush(job);
    }

    @Test
    void shouldFailStaleVoteJob() {

        UUID voteId = UUID.randomUUID();

        group.setCurrentRouteVersion(4);
        job.setSourceVoteId(voteId);

        Vote vote = new Vote();
        vote.setGroup(group);
        vote.setStatus(VoteStatus.APPROVED);
        vote.setBaseRouteVersion(3);

        when(voteRepository.findById(voteId))
                .thenReturn(Optional.of(vote));

        assertTrue(service.claim(jobId).isEmpty());

        assertEquals(
                RouteGenerationJobStatus.FAILED,
                job.getStatus()
        );

        assertNotNull(job.getErrorMessage());
        assertNotNull(job.getCompletedAt());

        verify(jobRepository).saveAndFlush(job);
    }

    @Test
    void shouldFailJobForClosedGroup() {

        group.setStatus(GroupStatus.CLOSED);

        assertTrue(service.claim(jobId).isEmpty());

        assertEquals(
                RouteGenerationJobStatus.FAILED,
                job.getStatus()
        );

        verify(jobRepository).saveAndFlush(job);
    }

    @Test
    void shouldFailProcessingJob() {

        job.setStatus(RouteGenerationJobStatus.PROCESSING);

        service.fail(jobId, "Optimization failed");

        assertEquals(
                RouteGenerationJobStatus.FAILED,
                job.getStatus()
        );

        assertEquals(
                "Optimization failed",
                job.getErrorMessage()
        );

        assertNotNull(job.getCompletedAt());

        verify(jobRepository).saveAndFlush(job);
    }

    @Test
    void shouldNotFailCompletedJob() {

        job.setStatus(RouteGenerationJobStatus.COMPLETED);

        service.fail(jobId, "Unexpected error");

        assertEquals(
                RouteGenerationJobStatus.COMPLETED,
                job.getStatus()
        );

        verify(jobRepository, never())
                .saveAndFlush(any());
    }
}