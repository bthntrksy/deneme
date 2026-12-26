package com.tripoqus.service;

import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.impl.RouteJobServiceImpl;

@ExtendWith(MockitoExtension.class)
class RouteJobServiceTest {

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupAccessService groupAccessService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private RouteGenerationJobRepository jobRepository;

    @Mock
    private VoteRepository voteRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ItineraryRepository itineraryRepository;

    private RouteJobService service;

    private final UUID groupId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    private Group group;
    private User user;

    @BeforeEach
    void setUp() {

        service = new RouteJobServiceImpl(
                groupRepository,
                groupAccessService,
                userRepository,
                jobRepository,
                voteRepository,
                eventPublisher,
                itineraryRepository
        );

        group = new Group();
        group.setId(groupId);
        group.setStatus(GroupStatus.PLANNING);
        group.setCurrentRouteVersion(0);

        user = new User();
        user.setId(userId);
    }

    @Test
    void shouldReserveInitialJob() {

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        when(userRepository.findActiveById(
                userId, UserStatus.ACTIVE))
                .thenReturn(Optional.of(user));

        when(jobRepository.saveAndFlush(
                any(RouteGenerationJob.class)))
                .thenAnswer(invocation -> {

                    RouteGenerationJob job =
                            invocation.getArgument(0);

                    assertEquals(group, job.getGroup());
                    assertEquals(user, job.getTriggeredBy());
                    assertNull(job.getSourceVoteId());

                    assertEquals(
                            "INITIAL_GENERATE",
                            job.getTriggerReason()
                    );

                    assertEquals(
                            RouteGenerationJobStatus.PENDING,
                            job.getStatus()
                    );

                    job.setId(jobId);
                    return job;
                });

        var response = service.reserveInitial(
                userId, groupId
        );

        assertEquals(jobId, response.jobId());

        assertEquals(
                RouteGenerationJobStatus.PENDING,
                response.status()
        );

        verify(groupAccessService)
                .requireAdmin(groupId, userId);

        verify(eventPublisher).publishEvent(
                new RouteJobService.JobReserved(jobId)
        );
    }

    @Test
    void shouldRejectSecondActiveJob() {

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        when(jobRepository.existsByGroup_IdAndStatusIn(
                eq(groupId), anyCollection()))
                .thenReturn(true);

        assertStatus(
                HttpStatus.CONFLICT,
                () -> service.reserveInitial(userId, groupId)
        );

        verify(jobRepository, never())
                .saveAndFlush(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldRejectNonAdmin() {

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        doThrow(new ResponseStatusException(
                HttpStatus.FORBIDDEN))
                .when(groupAccessService)
                .requireAdmin(groupId, userId);

        assertStatus(
                HttpStatus.FORBIDDEN,
                () -> service.reserveInitial(userId, groupId)
        );

        verify(jobRepository, never())
                .saveAndFlush(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldRejectInitialJobDuringActiveVote() {

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        when(voteRepository.existsByGroup_IdAndStatus(
                groupId, VoteStatus.ACTIVE))
                .thenReturn(true);

        assertStatus(
                HttpStatus.CONFLICT,
                () -> service.reserveInitial(userId, groupId)
        );

        verify(jobRepository, never())
                .saveAndFlush(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldRejectStaleRouteVersion() {

        UUID voteId = UUID.randomUUID();

        group.setCurrentRouteVersion(4);

        Vote vote = new Vote();
        vote.setGroup(group);
        vote.setStatus(VoteStatus.APPROVED);
        vote.setBaseRouteVersion(3);

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        when(voteRepository.findById(voteId))
                .thenReturn(Optional.of(vote));

        assertStatus(
                HttpStatus.CONFLICT,
                () -> service.reserveApprovedVote(
                        groupId, voteId, 3
                )
        );

        verify(jobRepository, never())
                .saveAndFlush(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldReturnExistingJobForSameVote() {

        UUID voteId = UUID.randomUUID();

        Vote vote = new Vote();
        vote.setGroup(group);
        vote.setStatus(VoteStatus.APPROVED);
        vote.setBaseRouteVersion(3);

        group.setCurrentRouteVersion(4);

        RouteGenerationJob existing = new RouteGenerationJob();
        existing.setId(jobId);
        existing.setGroup(group);
        existing.setSourceVoteId(voteId);
        existing.setStatus(RouteGenerationJobStatus.COMPLETED);

        when(groupRepository.findActiveByIdForUpdate(groupId))
                .thenReturn(Optional.of(group));

        when(voteRepository.findById(voteId))
                .thenReturn(Optional.of(vote));

        when(jobRepository.findBySourceVoteId(voteId))
                .thenReturn(Optional.of(existing));

        UUID result = service.reserveApprovedVote(
                groupId, voteId, 3
        );

        assertEquals(jobId, result);

        verify(jobRepository, never())
                .saveAndFlush(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldReadPendingJobForActiveMember() {
        var job = new RouteGenerationJob();
        job.setId(jobId);
        job.setGroup(group);
        when(jobRepository.findByIdAndGroup_Id(jobId, groupId))
                .thenReturn(Optional.of(job));

        var response = service.getJob(userId, groupId, jobId);

        assertEquals(jobId, response.jobId());
        assertEquals(RouteGenerationJobStatus.PENDING, response.status());
        assertEquals(List.of(), response.excludedPlaces());
        verify(groupAccessService).requireActiveMember(groupId, userId);
        verifyNoInteractions(itineraryRepository);
    }

    @Test
    void shouldRejectJobReadByNonMember() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(groupAccessService).requireActiveMember(groupId, userId);

        assertStatus(HttpStatus.FORBIDDEN, () -> service.getJob(userId, groupId, jobId));
        verifyNoInteractions(jobRepository, itineraryRepository);
    }

    @Test
    void shouldNotReturnJobFromAnotherGroup() {
        when(jobRepository.findByIdAndGroup_Id(jobId, groupId))
                .thenReturn(Optional.empty());

        assertStatus(HttpStatus.NOT_FOUND, () -> service.getJob(userId, groupId, jobId));
        verifyNoInteractions(itineraryRepository);
    }

    @Test
    void shouldReadPublishedVersionInsteadOfCurrentVersion() {
        group.setCurrentRouteVersion(3);
        var job = new RouteGenerationJob();
        job.setId(jobId);
        job.setGroup(group);
        job.setStatus(RouteGenerationJobStatus.COMPLETED);
        job.setResultRouteVersion(1);
        job.setWarnings(List.of(Map.of("code", "MEAL_NOT_SCHEDULED",
                "day", 1, "message", "No restaurant available")));

        var itinerary = new Itinerary();
        itinerary.setJob(job);
        itinerary.setRouteVersion(1);
        itinerary.setSolverMetadata(Map.of("excluded_places", List.of(Map.of(
                "place_id", "osm_123", "day", 1,
                "reason_code", "BUDGET_LIMIT", "reason", "Over budget"))));

        when(jobRepository.findByIdAndGroup_Id(jobId, groupId))
                .thenReturn(Optional.of(job));
        when(itineraryRepository.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 1))
                .thenReturn(Optional.of(itinerary));

        var response = service.getJob(userId, groupId, jobId);

        assertEquals(1, response.resultRouteVersion());
        assertEquals("MEAL_NOT_SCHEDULED", response.warnings().get(0).code());
        assertNull(response.warnings().get(0).sourcePlaceId());
        assertEquals("osm_123", response.excludedPlaces().get(0).sourcePlaceId());
        assertEquals("BUDGET_LIMIT", response.excludedPlaces().get(0).reasonCode());
    }

    private void assertStatus(
            HttpStatus status,
            Runnable action) {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        action::run
                );

        assertEquals(
                status,
                exception.getStatusCode()
        );
    }
}