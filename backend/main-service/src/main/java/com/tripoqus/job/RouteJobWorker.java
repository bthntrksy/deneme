package com.tripoqus.job;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RouteJobTransactionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class RouteJobWorker {

    private static final Logger log = LoggerFactory.getLogger(RouteJobWorker.class);

    private static final Set<String> PUBLIC_CONFLICT_REASONS = Set.of(
            "No suitable places found for route generation",
            "Full regeneration cannot replace visited stops",
            "Planning inputs changed during route generation",
            "Group details changed during route generation",
            "Route version has changed",
            "Recalculated route exceeds trip budget"
    );

    private final RouteJobTransactionService transactionService;
    private final RouteGenerationService generationService;

    public RouteJobWorker(RouteJobTransactionService transactionService,
                          RouteGenerationService generationService) {
        this.transactionService = transactionService;
        this.generationService = Objects.requireNonNull(generationService);
    }

    public void execute(UUID jobId) {
        Optional<ClaimedRouteJob> claimedJob = transactionService.claim(jobId);
        if (claimedJob.isEmpty()) {
            return;
        }

        log.info("Route job started: {}", jobId);
        try {
            generationService.process(claimedJob.get());
        } catch (RuntimeException exception) {
            log.error("Route job {} failed: {}", jobId,
                    exception.getClass().getSimpleName());
            transactionService.fail(jobId, publicErrorMessage(exception));
            return;
        }

        // No-op when publication has already committed COMPLETED.
        transactionService.fail(jobId, "Route publication did not complete");
    }

    private String publicErrorMessage(RuntimeException exception) {
        if (exception instanceof ResponseStatusException response) {
            return switch (response.getStatusCode().value()) {
                case 409 -> {
                    String reason = response.getReason();
                    yield reason != null && PUBLIC_CONFLICT_REASONS.contains(reason)
                            ? reason : "Route generation conflicts with current group or route state";
                }
                case 502 -> "Optimization engine returned an invalid response";
                case 503 -> "Optimization engine is unavailable";
                case 504 -> "Optimization engine timed out";
                default -> "Route generation failed";
            };
        }
        return "Route generation failed";
    }
}
