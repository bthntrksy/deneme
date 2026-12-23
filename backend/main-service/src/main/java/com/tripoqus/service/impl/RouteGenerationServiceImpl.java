package com.tripoqus.service.impl;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.DayRecalculationService;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.ItineraryPersistenceService;
import com.tripoqus.service.OptimizationEngineClient;
import com.tripoqus.service.RouteGenerationService;
import com.tripoqus.service.RoutePreferenceMapper;

// Persistence implementasyonu hazır olunca @Service eklenecek.
public class RouteGenerationServiceImpl
        implements RouteGenerationService {

    private final RouteGenerationJobRepository jobRepository;
    private final GroupPreferenceService preferenceService;
    private final RoutePreferenceMapper preferenceMapper;
    private final OptimizationEngineClient optimizationClient;
    private final ItineraryPersistenceService persistenceService;

    private final Optional<DayRecalculationService>
            dayRecalculationService;

    private final TransactionTemplate snapshotTransaction;

    public RouteGenerationServiceImpl(
            RouteGenerationJobRepository jobRepository,
            GroupPreferenceService preferenceService,
            RoutePreferenceMapper preferenceMapper,
            OptimizationEngineClient optimizationClient,
            ItineraryPersistenceService persistenceService,
            Optional<DayRecalculationService> dayRecalculationService,
            PlatformTransactionManager transactionManager) {

        this.jobRepository = jobRepository;
        this.preferenceService = preferenceService;
        this.preferenceMapper = preferenceMapper;
        this.optimizationClient = optimizationClient;
        this.persistenceService = persistenceService;
        this.dayRecalculationService = dayRecalculationService;

        this.snapshotTransaction =
                new TransactionTemplate(transactionManager);

        this.snapshotTransaction.setReadOnly(true);

        this.snapshotTransaction.setIsolationLevel(
                TransactionDefinition.ISOLATION_REPEATABLE_READ
        );
    }

    @Override
    public void process(ClaimedRouteJob job) {

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Route generation must run outside a transaction"
            );
        }

        if (job.sourceVoteId() == null) {
            generateInitialRoute(job);
        } else {
            recalculateApprovedDay(job);
        }
    }

    private void generateInitialRoute(ClaimedRouteJob job) {

        InitialRouteSnapshot snapshot =
                Objects.requireNonNull(
                        snapshotTransaction.execute(
                                status -> prepareSnapshot(job)
                        )
                );

        var context = snapshot.context();

        var discovery = optimizationClient.discoverPlaces(
                context.discoveryRequest()
        );

        if (discovery.places().isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "No suitable places found for route generation"
            );
        }

        var request =
                preferenceMapper.toRoutePlanningRequest(
                        context,
                        discovery
                );

        var result = optimizationClient.planRoute(request);

        persistenceService.publishInitial(
                job,
                snapshot,
                discovery,
                request,
                result
        );
    }

    private void recalculateApprovedDay(
            ClaimedRouteJob job) {

        DayRecalculationService recalculationService =
                dayRecalculationService.orElseThrow(
                        () -> new ResponseStatusException(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "Day recalculation is unavailable"
                        )
                );

        var outcome = recalculationService.recalculate(
                job.groupId(),
                job.sourceVoteId(),
                job.expectedRouteVersion()
        );

        persistenceService.publishRecalculatedDay(
                job,
                outcome
        );
    }

    private InitialRouteSnapshot prepareSnapshot(
            ClaimedRouteJob claimedJob) {

        RouteGenerationJob persistedJob = jobRepository
                .findByIdAndGroup_Id(
                        claimedJob.jobId(),
                        claimedJob.groupId()
                )
                .orElseThrow(() ->
                        conflict("Route job not found")
                );

        if (persistedJob.getStatus()
                != RouteGenerationJobStatus.PROCESSING) {

            throw conflict("Route job is not processing");
        }

        if (persistedJob.getSourceVoteId() != null
                || !"INITIAL_GENERATE".equals(
                        persistedJob.getTriggerReason())) {

            throw conflict("Invalid initial route job");
        }

        Group group = persistedJob.getGroup();

        if (Boolean.TRUE.equals(group.getIsDeleted())
                || (group.getStatus() != GroupStatus.PLANNING
                && group.getStatus() != GroupStatus.ACTIVE)) {

            throw conflict(
                    "Group is not open for route planning"
            );
        }

        if (!Objects.equals(
                group.getCurrentRouteVersion(),
                claimedJob.expectedRouteVersion())) {

            throw conflict("Route version has changed");
        }

        if (persistedJob.getTriggeredBy() == null) {
            throw conflict("Route job has no initiating user");
        }

        UUID actorUserId =
                persistedJob.getTriggeredBy().getId();

        var preferences =
                preferenceService.getGroupPreferenceSummary(
                        actorUserId,
                        group.getId()
                );

        var context = preferenceMapper.prepare(
                group,
                preferences
        );

        return new InitialRouteSnapshot(
                group.getStartDate(),
                group.getEndDate(),
                group.getTimezone(),
                context
        );
    }

    private ResponseStatusException conflict(
            String message) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                message
        );
    }
}