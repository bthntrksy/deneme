package com.tripoqus.job;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteJobTransactionService;

@Component
@ConditionalOnProperty(
        name = "tripoqus.route.jobs.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class RouteJobDispatcher {

    private static final Logger log =
            LoggerFactory.getLogger(RouteJobDispatcher.class);

    private final RouteGenerationJobRepository jobRepository;
    private final RouteJobTransactionService transactionService;
    private final RouteJobWorker worker;
    private final ThreadPoolTaskExecutor executor;

    private final ObjectProvider<RouteGenerationService>
            generationServiceProvider;

    private final Set<UUID> submittedJobs =
            ConcurrentHashMap.newKeySet();

    private volatile boolean ready = false;

    public RouteJobDispatcher(
            RouteGenerationJobRepository jobRepository,
            RouteJobTransactionService transactionService,
            RouteJobWorker worker,
            @Qualifier("routeJobExecutor")
            ThreadPoolTaskExecutor executor,
            ObjectProvider<RouteGenerationService>
                    generationServiceProvider) {

        this.jobRepository = jobRepository;
        this.transactionService = transactionService;
        this.worker = worker;
        this.executor = executor;
        this.generationServiceProvider =
                generationServiceProvider;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {

        if (generationServiceProvider.getIfAvailable() == null) {
            return;
        }

        recoverInterruptedJobs();

        ready = true;

        log.info("Route job dispatcher is ready");
    }

    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT
    )
    public void onJobReserved(RouteJobService.JobReserved event) {

        dispatch(event.jobId());
    }

    @Scheduled(fixedDelay = 5000)
    public void pollPendingJobs() {

        if (!ready) {
            return;
        }

        List<RouteGenerationJob> pendingJobs =
                jobRepository
                        .findTop10ByStatusOrderByCreatedAtAscIdAsc(
                                RouteGenerationJobStatus.PENDING
                        );

        for (RouteGenerationJob job : pendingJobs) {
            dispatch(job.getId());
        }
    }

    private void dispatch(UUID jobId) {

        if (!ready) {
            return;
        }

        if (!submittedJobs.add(jobId)) {
            return;
        }

        try {

            executor.execute(() -> {

                try {

                    worker.execute(jobId);

                } catch (RuntimeException exception) {

                    log.error(
                            "Unexpected route worker error for job {}",
                            jobId,
                            exception
                    );

                } finally {

                    submittedJobs.remove(jobId);
                }
            });

        } catch (RejectedExecutionException exception) {

            submittedJobs.remove(jobId);

            log.debug(
                    "Route executor is full. Job {} will be polled again",
                    jobId
            );

        } catch (RuntimeException exception) {

            submittedJobs.remove(jobId);

            log.error(
                    "Could not dispatch route job {}",
                    jobId,
                    exception
            );
        }
    }

    private void recoverInterruptedJobs() {

        while (true) {

            List<RouteGenerationJob> interruptedJobs =
                    jobRepository
                            .findTop10ByStatusOrderByCreatedAtAscIdAsc(
                                    RouteGenerationJobStatus.PROCESSING
                            );

            if (interruptedJobs.isEmpty()) {
                return;
            }

            for (RouteGenerationJob job : interruptedJobs) {

                transactionService.fail(
                        job.getId(),
                        "Route generation interrupted by service restart"
                );

                log.warn(
                        "Interrupted route job recovered: {}",
                        job.getId()
                );
            }
        }
    }
}