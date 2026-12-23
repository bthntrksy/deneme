package com.tripoqus.job;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteJobTransactionService;

@ExtendWith(MockitoExtension.class)
class RouteJobDispatcherTest {

    @Mock
    private RouteGenerationJobRepository jobRepository;

    @Mock
    private RouteJobTransactionService transactionService;

    @Mock
    private RouteJobWorker worker;

    @Mock
    private ThreadPoolTaskExecutor executor;

    @Mock
    private ObjectProvider<RouteGenerationService> generationProvider;

    @Mock
    private RouteGenerationService generationService;

    private RouteJobDispatcher dispatcher;

    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        dispatcher = new RouteJobDispatcher(
                jobRepository,
                transactionService,
                worker,
                executor,
                generationProvider
        );
    }

    @Test
    void shouldNotDispatchWithoutGenerationService() {

        dispatcher.onApplicationReady();

        dispatcher.onJobReserved(
                new RouteJobService.JobReserved(jobId)
        );

        dispatcher.pollPendingJobs();

        verifyNoInteractions(executor);
        verifyNoInteractions(worker);
        verifyNoInteractions(jobRepository);
    }

    @Test
    void shouldDispatchReservedJob() {

        startDispatcher();

        dispatcher.onJobReserved(
                new RouteJobService.JobReserved(jobId)
        );

        ArgumentCaptor<Runnable> captor =
                ArgumentCaptor.forClass(Runnable.class);

        verify(executor).execute(captor.capture());

        captor.getValue().run();

        verify(worker).execute(jobId);
    }

    @Test
    void shouldNotSubmitSameJobTwice() {

        startDispatcher();

        var event = new RouteJobService.JobReserved(jobId);

        dispatcher.onJobReserved(event);
        dispatcher.onJobReserved(event);

        verify(executor, times(1))
                .execute(any(Runnable.class));
    }

    @Test
    void shouldAllowSubmissionAfterExecutorRejection() {

        startDispatcher();

        doThrow(new RejectedExecutionException())
                .doNothing()
                .when(executor)
                .execute(any(Runnable.class));

        var event = new RouteJobService.JobReserved(jobId);

        assertDoesNotThrow(() ->
                dispatcher.onJobReserved(event));

        dispatcher.onJobReserved(event);

        verify(executor, times(2))
                .execute(any(Runnable.class));
    }

    @Test
    void shouldPollPendingJobs() {

        startDispatcher();

        RouteGenerationJob job = new RouteGenerationJob();

        job.setId(jobId);

        when(jobRepository
                .findTop10ByStatusOrderByCreatedAtAscIdAsc(
                        RouteGenerationJobStatus.PENDING))
                .thenReturn(List.of(job));

        dispatcher.pollPendingJobs();

        verify(executor)
                .execute(any(Runnable.class));
    }

    @Test
    void shouldRecoverInterruptedJobs() {

        RouteGenerationJob interrupted =
                new RouteGenerationJob();

        interrupted.setId(jobId);

        interrupted.setStatus(
                RouteGenerationJobStatus.PROCESSING
        );

        when(generationProvider.getIfAvailable())
                .thenReturn(generationService);

        when(jobRepository
                .findTop10ByStatusOrderByCreatedAtAscIdAsc(
                        RouteGenerationJobStatus.PROCESSING))
                .thenReturn(List.of(interrupted))
                .thenReturn(List.of());

        dispatcher.onApplicationReady();

        verify(transactionService).fail(
                jobId,
                "Route generation interrupted by service restart"
        );

        verifyNoInteractions(executor);
    }

    private void startDispatcher() {

        when(generationProvider.getIfAvailable())
                .thenReturn(generationService);

        when(jobRepository
                .findTop10ByStatusOrderByCreatedAtAscIdAsc(
                        RouteGenerationJobStatus.PROCESSING))
                .thenReturn(List.of());

        dispatcher.onApplicationReady();
    }
}