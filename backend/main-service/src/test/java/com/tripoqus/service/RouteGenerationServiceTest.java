package com.tripoqus.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.InOrder;
import org.mockito.Mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DayRecalculationRequest;
import com.tripoqus.dto.internal.DiscoveryRequest;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.dto.internal.RoutePlanningContext;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.impl.RouteGenerationServiceImpl;

@ExtendWith(MockitoExtension.class)
class RouteGenerationServiceTest {

    @Mock
    private RouteGenerationJobRepository jobRepository;

    @Mock
    private GroupPreferenceService preferenceService;

    @Mock
    private RoutePreferenceMapper preferenceMapper;

    @Mock
    private OptimizationEngineClient optimizationClient;

    @Mock
    private ItineraryPersistenceService persistenceService;

    @Mock
    private DayRecalculationService dayRecalculationService;

    @Mock
    private PlatformTransactionManager transactionManager;

    private RouteGenerationService service;

    private final UUID jobId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    private final LocalDate startDate =
            LocalDate.of(2027, 6, 10);

    private final LocalDate endDate =
            startDate.plusDays(2);

    private Group group;
    private RouteGenerationJob persistedJob;

    private RoutePlanningContext context;
    private RoutePlanningRequest request;
    private RoutePlanningResult result;
    private DiscoveryResult discovery;

    private GroupPreferenceSummaryResponse preferences;

    @BeforeEach
    void setUp() {

        service = createService(
                Optional.of(dayRecalculationService)
        );

        User actor = new User();
        actor.setId(userId);

        group = new Group();
        group.setId(groupId);
        group.setStatus(GroupStatus.PLANNING);
        group.setCurrentRouteVersion(0);
        group.setStartDate(startDate);
        group.setEndDate(endDate);
        group.setTimezone("Europe/Istanbul");

        persistedJob = new RouteGenerationJob();
        persistedJob.setId(jobId);
        persistedJob.setGroup(group);
        persistedJob.setTriggeredBy(actor);
        persistedJob.setTriggerReason("INITIAL_GENERATE");

        persistedJob.setStatus(
                RouteGenerationJobStatus.PROCESSING
        );

        preferences = new GroupPreferenceSummaryResponse(
                groupId,
                3,
                new BigDecimal("3500"),
                new BigDecimal("5000"),
                new BigDecimal("4200"),
                Map.of(),
                PreferredPace.MODERATE,
                TransportMode.WALKING
        );

        DiscoveryRequest discoveryRequest =
                new DiscoveryRequest(
                        "Antalya",
                        36.8969,
                        30.7133,
                        Currency.TRY,
                        5000,
                        List.of("museum"),
                        List.of(),
                        "medium",
                        15
                );

        var accommodation =
                new RoutePlanningRequest.Accommodation(
                        "Hotel",
                        36.8969,
                        30.7133
                );

        context = new RoutePlanningContext(
                groupId,
                3,
                540,
                1200,
                "walking",
                accommodation,
                List.of(),
                new BigDecimal("3500"),
                discoveryRequest,
                PreferredPace.MODERATE
        );

        var discoveredPlace =
                new DiscoveryResult.DiscoveredPlace(
                        "node/100",
                        "Museum",
                        "museum",
                        ItineraryStopNodeType.ATTRACTION,
                        36.90,
                        30.72,
                        60,
                        540,
                        1080,
                        "09:00-18:00",
                        HoursConfidence.VERIFIED,
                        new BigDecimal("200"),
                        Currency.TRY,
                        0.9,
                        "Matches group interests"
                );

        discovery = new DiscoveryResult(
                "Antalya",
                List.of(discoveredPlace),
                "llm_curated"
        );

        var placeNode =
                new RoutePlanningRequest.PlaceNode(
                        "node/100",
                        "Museum",
                        36.90,
                        30.72,
                        ItineraryStopNodeType.ATTRACTION,
                        60,
                        540,
                        1080,
                        5,
                        HoursConfidence.VERIFIED,
                        new BigDecimal("200")
                );

        request = new RoutePlanningRequest(
                3,
                540,
                1200,
                "walking",
                accommodation,
                List.of(placeNode),
                List.of(),
                new BigDecimal("3500")
        );

        // Client mock olduğu için burada yalnızca
        // sonucun persistence katmanına iletilmesini test ediyoruz.
        result = new RoutePlanningResult(
                List.of(),
                0,
                List.of(),
                List.of(),
                List.of()
        );
    }

    @Test
    void shouldGenerateAndPublishInitialRoute() {

        prepareInitialSnapshot();

        when(optimizationClient.discoverPlaces(
                context.discoveryRequest()))
                .thenReturn(discovery);

        when(preferenceMapper.toRoutePlanningRequest(
                context, discovery))
                .thenReturn(request);

        when(optimizationClient.planRoute(request))
                .thenReturn(result);

        ClaimedRouteJob job = initialJob();

        service.process(job);

        InitialRouteSnapshot expectedSnapshot =
                new InitialRouteSnapshot(
                        startDate,
                        endDate,
                        "Europe/Istanbul",
                        context
                );

        InOrder order = inOrder(
                transactionManager,
                optimizationClient,
                preferenceMapper,
                persistenceService
        );

        order.verify(transactionManager)
                .commit(any());

        order.verify(optimizationClient)
                .discoverPlaces(context.discoveryRequest());

        order.verify(preferenceMapper)
                .toRoutePlanningRequest(context, discovery);

        order.verify(optimizationClient)
                .planRoute(request);

        order.verify(persistenceService)
                .publishInitial(
                        job,
                        expectedSnapshot,
                        discovery,
                        request,
                        result
                );

        verifyNoInteractions(dayRecalculationService);
    }

    @Test
    void shouldNotOptimizeWhenDiscoveryIsEmpty() {

        prepareInitialSnapshot();

        when(optimizationClient.discoverPlaces(
                context.discoveryRequest()))
                .thenReturn(
                        new DiscoveryResult(
                                "Antalya",
                                List.of(),
                                "heuristic_fallback"
                        )
                );

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.process(initialJob())
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        verify(optimizationClient, never())
                .planRoute(any());

        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldRejectStaleRouteVersion() {

        group.setCurrentRouteVersion(2);

        when(transactionManager.getTransaction(any()))
                .thenReturn(new SimpleTransactionStatus());

        when(jobRepository.findByIdAndGroup_Id(
                jobId, groupId))
                .thenReturn(Optional.of(persistedJob));

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.process(initialJob())
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        verify(transactionManager).rollback(any());

        verifyNoInteractions(preferenceService);
        verifyNoInteractions(optimizationClient);
        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldNotPublishWhenOptimizationFails() {

        prepareInitialSnapshot();

        when(optimizationClient.discoverPlaces(
                context.discoveryRequest()))
                .thenReturn(discovery);

        when(preferenceMapper.toRoutePlanningRequest(
                context, discovery))
                .thenReturn(request);

        when(optimizationClient.planRoute(request))
                .thenThrow(
                        new ResponseStatusException(
                                HttpStatus.SERVICE_UNAVAILABLE
                        )
                );

        assertThrows(
                ResponseStatusException.class,
                () -> service.process(initialJob())
        );

        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldDelegateApprovedVoteRecalculation() {

        UUID voteId = UUID.randomUUID();

        ClaimedRouteJob job = new ClaimedRouteJob(
                jobId,
                groupId,
                voteId,
                3
        );

        var dayRequest = new DayRecalculationRequest(
                2,
                540,
                1200,
                null,
                "walking",
                context.accommodation(),
                List.of(),
                List.of(),
                request.places()
        );

        var outcome = new DayRecalculationOutcome(
                dayRequest,
                result
        );

        when(dayRecalculationService.recalculate(
                groupId, voteId, 3))
                .thenReturn(outcome);

        service.process(job);

        verify(dayRecalculationService)
                .recalculate(groupId, voteId, 3);

        verify(persistenceService)
                .publishRecalculatedDay(job, outcome);

        verifyNoInteractions(optimizationClient);
        verifyNoInteractions(preferenceService);
        verifyNoInteractions(transactionManager);
    }

    @Test
    void shouldRejectVoteJobWithoutRecalculationService() {

        service = createService(Optional.empty());

        ClaimedRouteJob job = new ClaimedRouteJob(
                jobId,
                groupId,
                UUID.randomUUID(),
                3
        );

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.process(job)
                );

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                exception.getStatusCode()
        );

        verifyNoInteractions(persistenceService);
        verifyNoInteractions(optimizationClient);
    }

    private void prepareInitialSnapshot() {

        when(transactionManager.getTransaction(any()))
                .thenReturn(new SimpleTransactionStatus());

        when(jobRepository.findByIdAndGroup_Id(
                jobId, groupId))
                .thenReturn(Optional.of(persistedJob));

        when(preferenceService.getGroupPreferenceSummary(
                userId, groupId))
                .thenReturn(preferences);

        when(preferenceMapper.prepare(group, preferences))
                .thenReturn(context);
    }

    private ClaimedRouteJob initialJob() {

        return new ClaimedRouteJob(
                jobId,
                groupId,
                null,
                0
        );
    }

    private RouteGenerationService createService(
            Optional<DayRecalculationService> recalculationService) {

        return new RouteGenerationServiceImpl(
                jobRepository,
                preferenceService,
                preferenceMapper,
                optimizationClient,
                persistenceService,
                recalculationService,
                transactionManager
        );
    }
}