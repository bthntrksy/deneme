package com.tripoqus.job;

import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RouteJobTransactionService;

@Component
public class RouteJobWorker {

    private static final Logger log =
            LoggerFactory.getLogger(RouteJobWorker.class);

    private final RouteJobTransactionService transactionService;

    private final ObjectProvider<RouteGenerationService>
            routeGenerationServiceProvider;

    public RouteJobWorker(
            RouteJobTransactionService transactionService,
            ObjectProvider<RouteGenerationService>
                    routeGenerationServiceProvider) {

        this.transactionService = transactionService;

        this.routeGenerationServiceProvider =
                routeGenerationServiceProvider;
    }

    public void execute(UUID jobId) {

        RouteGenerationService generationService =
                routeGenerationServiceProvider.getIfAvailable();

        if (generationService == null) {
            return;
        }

        Optional<ClaimedRouteJob> claimedJob =
                transactionService.claim(jobId);

        if (claimedJob.isEmpty()) {
            return;
        }

        log.info("Route job started: {}", jobId);

        try {

            generationService.process(claimedJob.get());

            transactionService.fail(
                    jobId,
                    "Route publication did not complete"
            );

        } catch (RuntimeException exception) {

            log.error(
                    "Route job {} failed: {}",
                    jobId,
                    exception.getClass().getSimpleName()
            );

            transactionService.fail(
                    jobId,
                    "Route generation failed"
            );
        }
    }
}