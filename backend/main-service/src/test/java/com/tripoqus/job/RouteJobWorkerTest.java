package com.tripoqus.job;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RouteJobTransactionService;

@ExtendWith(MockitoExtension.class)
class RouteJobWorkerTest {

    @Mock
    private RouteJobTransactionService transactionService;

    @Mock
    private ObjectProvider<RouteGenerationService> generationProvider;

    @Mock
    private RouteGenerationService generationService;

    private RouteJobWorker worker;

    private final UUID jobId = UUID.randomUUID();

    private final UUID groupId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        worker = new RouteJobWorker(
                transactionService,
                generationProvider
        );
    }

    @Test
    void shouldNotClaimWithoutGenerationService() {

        worker.execute(jobId);

        verifyNoInteractions(transactionService);
        verifyNoInteractions(generationService);
    }

    @Test
    void shouldNotProcessAlreadyClaimedJob() {

        when(generationProvider.getIfAvailable())
                .thenReturn(generationService);

        when(transactionService.claim(jobId))
                .thenReturn(Optional.empty());

        worker.execute(jobId);

        verifyNoInteractions(generationService);

        verify(transactionService, never())
                .fail(any(), anyString());
    }

    @Test
    void shouldProcessClaimedJob() {

        ClaimedRouteJob claimed = new ClaimedRouteJob(
                jobId,
                groupId,
                null,
                0
        );

        when(generationProvider.getIfAvailable())
                .thenReturn(generationService);

        when(transactionService.claim(jobId))
                .thenReturn(Optional.of(claimed));

        worker.execute(jobId);

        verify(generationService).process(claimed);

        verify(transactionService).fail(
                jobId,
                "Route publication did not complete"
        );
    }

    @Test
    void shouldFailJobWhenGenerationThrowsException() {

        ClaimedRouteJob claimed = new ClaimedRouteJob(
                jobId,
                groupId,
                null,
                0
        );

        when(generationProvider.getIfAvailable())
                .thenReturn(generationService);

        when(transactionService.claim(jobId))
                .thenReturn(Optional.of(claimed));

        doThrow(new IllegalStateException("Python failed"))
                .when(generationService)
                .process(claimed);

        worker.execute(jobId);

        verify(transactionService).fail(
                jobId,
                "Route generation failed"
        );

        verify(transactionService, never()).fail(
                jobId,
                "Route publication did not complete"
        );
    }
}