package com.tripoqus.service;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.VoteBallot;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.repository.VoteBallotRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.impl.ActiveVoteQueryImpl;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.VotingServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VotingServiceTest {

    @Mock
    private VoteRepository voteRepository;

    @Mock
    private VoteBallotRepository voteBallotRepository;

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ItineraryRepository itineraryRepository;

    @Mock
    private ItineraryDayRepository itineraryDayRepository;

    @Mock
    private ItineraryStopRepository itineraryStopRepository;

    @Mock
    private TempRouteCandidateRepository tempRouteCandidateRepository;

    @Mock
    private RouteJobService routeJobService;

    private VotingService votingService;
    private ActiveVoteQuery activeVoteQuery;

    @BeforeEach
    void setUp() {
        GroupAccessService groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        votingService = new VotingServiceImpl(
            voteRepository,
            voteBallotRepository,
            groupRepository,
            groupMemberRepository,
            userRepository,
            itineraryRepository,
            itineraryDayRepository,
            itineraryStopRepository,
            tempRouteCandidateRepository,
            groupAccessService,
            routeJobService
        );
        activeVoteQuery = new ActiveVoteQueryImpl(voteRepository);
    }

    @Test
    void createVoteShouldSnapshotEligibleVotersAndSetTenMinuteWindow() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();
        UUID userCId = UUID.randomUUID();
        UUID placeId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();

        Group group = buildGroup(groupId, 2);
        Itinerary itinerary = buildItinerary(group, 2);
        ItineraryDay day = buildDay(itinerary, 1, LocalDate.now().plusDays(2));
        Place place = buildPlace(placeId, "Ayasofya");
        TempRouteCandidate candidate = new TempRouteCandidate();
        candidate.setGroup(group);
        candidate.setPlace(place);

        User userA = buildUser(userAId, "User A");
        User userB = buildUser(userBId, "User B");
        User userC = buildUser(userCId, "User C");

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByGroupIdAndStatusForUpdate(groupId, VoteStatus.ACTIVE))
            .thenReturn(Optional.empty());
        when(itineraryRepository.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 2))
            .thenReturn(Optional.of(itinerary));
        when(itineraryDayRepository.findByItinerary_IdAndDayNumber(itinerary.getId(), 1))
            .thenReturn(Optional.of(day));
        when(tempRouteCandidateRepository.findByGroup_IdAndPlace_Id(groupId, placeId))
            .thenReturn(Optional.of(candidate));
        when(itineraryDayRepository.findAllByItinerary_IdOrderByDayNumberAsc(itinerary.getId()))
            .thenReturn(List.of(day));
        when(itineraryStopRepository.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()))
            .thenReturn(List.of());
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(
                buildMember(group, userA),
                buildMember(group, userB),
                buildMember(group, userC)
            ));
        when(voteRepository.saveAndFlush(any(Vote.class))).thenAnswer(invocation -> {
            Vote saved = invocation.getArgument(0);
            assertNull(saved.getRequiredMajorityCount());
            saved.setId(voteId);
            return saved;
        });

        CreateVoteRequest request = new CreateVoteRequest(2, 1, VoteType.ADD_PLACE, placeId, null);
        VoteResponse response = votingService.createVote(userAId, groupId, request);

        assertEquals(voteId, response.id());
        assertEquals(VoteStatus.ACTIVE, response.status());
        assertEquals(3, response.totalEligibleVoters());
        assertEquals(2, response.requiredMajorityCount());
        assertEquals(List.of(userAId, userBId, userCId), response.eligibleVoterIds());
        assertEquals(0, response.approveCount());
        assertEquals(0, response.rejectCount());
        assertEquals(600L, Duration.between(response.createdAt(), response.expiresAt()).getSeconds());

        verify(routeJobService).requireNoActiveJob(groupId);
    }

    @Test
    void createVoteShouldRejectStaleRouteVersionWithConflict() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        Group group = buildGroup(groupId, 3);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));

        CreateVoteRequest request = new CreateVoteRequest(2, 1, VoteType.ADD_PLACE, UUID.randomUUID(), null);
        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.createVote(userAId, groupId, request)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(routeJobService, voteRepository);
    }

    @Test
    void createVoteShouldRejectWhenAnotherActiveVoteExists() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        Group group = buildGroup(groupId, 1);

        Vote activeVote = new Vote();
        activeVote.setId(UUID.randomUUID());
        activeVote.setStatus(VoteStatus.ACTIVE);
        activeVote.setExpiresAt(OffsetDateTime.now().plusMinutes(5));

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByGroupIdAndStatusForUpdate(groupId, VoteStatus.ACTIVE))
            .thenReturn(Optional.of(activeVote));

        CreateVoteRequest request = new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, UUID.randomUUID(), null);
        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.createVote(userAId, groupId, request)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(voteRepository, never()).saveAndFlush(any());
    }

    @Test
    void createVoteShouldRejectRemovePlaceForVisitedStop() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID placeId = UUID.randomUUID();
        UUID stopId = UUID.randomUUID();

        Group group = buildGroup(groupId, 1);
        Itinerary itinerary = buildItinerary(group, 1);
        ItineraryDay day = buildDay(itinerary, 1, LocalDate.now().plusDays(1));
        Place place = buildPlace(placeId, "Topkapi");

        ItineraryStop visitedStop = new ItineraryStop();
        visitedStop.setId(stopId);
        visitedStop.setItineraryDay(day);
        visitedStop.setPlace(place);
        visitedStop.setNodeType(ItineraryStopNodeType.ATTRACTION);
        visitedStop.setIsVisited(true);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByGroupIdAndStatusForUpdate(groupId, VoteStatus.ACTIVE))
            .thenReturn(Optional.empty());
        when(itineraryRepository.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 1))
            .thenReturn(Optional.of(itinerary));
        when(itineraryDayRepository.findByItinerary_IdAndDayNumber(itinerary.getId(), 1))
            .thenReturn(Optional.of(day));
        when(itineraryStopRepository.findAllByItineraryDay_IdOrderByStopOrderAsc(day.getId()))
            .thenReturn(List.of(visitedStop));

        CreateVoteRequest request = new CreateVoteRequest(1, 1, VoteType.REMOVE_PLACE, placeId, stopId);
        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.createVote(userAId, groupId, request)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(voteRepository, never()).saveAndFlush(any());
    }

    @Test
    void castVoteShouldApproveOnMajorityAndReserveJobInLockOrder() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();
        UUID userCId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        Group group = buildGroup(groupId, 2);
        User userB = buildUser(userBId, "User B");
        Vote vote = buildActiveVote(group, 2, new UUID[]{userAId, userBId, userCId}, 1, 0);

        when(groupMemberRepository.existsActiveMembership(groupId, userBId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByIdAndGroupIdForUpdate(vote.getId(), groupId))
            .thenReturn(Optional.of(vote));
        when(voteBallotRepository.existsByVote_IdAndUser_Id(vote.getId(), userBId)).thenReturn(false);
        when(userRepository.findActiveById(userBId, UserStatus.ACTIVE)).thenReturn(Optional.of(userB));
        when(voteBallotRepository.saveAndFlush(any(VoteBallot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(voteRepository.saveAndFlush(any(Vote.class))).thenAnswer(inv -> inv.getArgument(0));
        when(routeJobService.reserveApprovedVote(groupId, vote.getId(), 2)).thenReturn(jobId);
        when(voteBallotRepository.findAllByVote_IdOrderByCastAtAsc(vote.getId())).thenReturn(List.of());

        VoteResponse response = votingService.castVote(
            userBId,
            groupId,
            vote.getId(),
            new CastVoteRequest(VoteChoice.APPROVE)
        );

        assertEquals(VoteStatus.APPROVED, response.status());
        assertEquals(2, response.approveCount());
        assertNotNull(response.resolvedAt());
        assertEquals(jobId, response.recalculationJobId());

        InOrder inOrder = inOrder(groupRepository, voteRepository, routeJobService);
        inOrder.verify(groupRepository).findActiveByIdForUpdate(groupId);
        inOrder.verify(voteRepository).findByIdAndGroupIdForUpdate(vote.getId(), groupId);
        inOrder.verify(voteRepository).saveAndFlush(vote);
        inOrder.verify(routeJobService).reserveApprovedVote(groupId, vote.getId(), 2);
    }

    @Test
    void castVoteShouldEarlyRejectWhenRemainingVotersCannotReachMajority() {
        UUID groupId = UUID.randomUUID();
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID u3 = UUID.randomUUID();
        UUID u4 = UUID.randomUUID();

        // N = 4 -> M = floor(4/2) + 1 = 3. After 2nd REJECT: N - R = 2 < 3 -> REJECTED.
        Group group = buildGroup(groupId, 1);
        User voter = buildUser(u2, "User 2");
        Vote vote = buildActiveVote(group, 1, new UUID[]{u1, u2, u3, u4}, 0, 1);

        when(groupMemberRepository.existsActiveMembership(groupId, u2, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByIdAndGroupIdForUpdate(vote.getId(), groupId))
            .thenReturn(Optional.of(vote));
        when(voteBallotRepository.existsByVote_IdAndUser_Id(vote.getId(), u2)).thenReturn(false);
        when(userRepository.findActiveById(u2, UserStatus.ACTIVE)).thenReturn(Optional.of(voter));
        when(voteBallotRepository.saveAndFlush(any(VoteBallot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(voteRepository.saveAndFlush(any(Vote.class))).thenAnswer(inv -> inv.getArgument(0));
        when(voteBallotRepository.findAllByVote_IdOrderByCastAtAsc(vote.getId())).thenReturn(List.of());

        VoteResponse response = votingService.castVote(
            u2,
            groupId,
            vote.getId(),
            new CastVoteRequest(VoteChoice.REJECT)
        );

        assertEquals(VoteStatus.REJECTED, response.status());
        assertEquals(2, response.rejectCount());
        assertNotNull(response.resolvedAt());
        assertNull(response.recalculationJobId());
        verifyNoInteractions(routeJobService);
    }

    @Test
    void castVoteShouldRejectUserNotInEligibleSnapshotWithForbidden() {
        UUID groupId = UUID.randomUUID();
        UUID eligibleUser = UUID.randomUUID();
        UUID lateJoiner = UUID.randomUUID();

        Group group = buildGroup(groupId, 1);
        Vote vote = buildActiveVote(group, 1, new UUID[]{eligibleUser}, 0, 0);

        when(groupMemberRepository.existsActiveMembership(groupId, lateJoiner, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByIdAndGroupIdForUpdate(vote.getId(), groupId))
            .thenReturn(Optional.of(vote));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.castVote(lateJoiner, groupId, vote.getId(), new CastVoteRequest(VoteChoice.APPROVE))
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(voteBallotRepository, routeJobService);
    }

    @Test
    void castVoteShouldRejectDuplicateBallotWithConflict() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();

        Group group = buildGroup(groupId, 1);
        Vote vote = buildActiveVote(group, 1, new UUID[]{userAId, userBId}, 1, 0);

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByIdAndGroupIdForUpdate(vote.getId(), groupId))
            .thenReturn(Optional.of(vote));
        when(voteBallotRepository.existsByVote_IdAndUser_Id(vote.getId(), userAId)).thenReturn(true);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.castVote(userAId, groupId, vote.getId(), new CastVoteRequest(VoteChoice.APPROVE))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(voteBallotRepository, never()).saveAndFlush(any());
        verifyNoInteractions(routeJobService);
    }

    @Test
    void castVoteShouldMarkOverdueVoteExpiredAndThrowConflict() {
        UUID groupId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();

        Group group = buildGroup(groupId, 1);
        Vote vote = buildActiveVote(group, 1, new UUID[]{userAId}, 0, 0);
        vote.setExpiresAt(OffsetDateTime.now().minusSeconds(5));

        when(groupMemberRepository.existsActiveMembership(groupId, userAId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(voteRepository.findByIdAndGroupIdForUpdate(vote.getId(), groupId))
            .thenReturn(Optional.of(vote));
        when(voteRepository.saveAndFlush(any(Vote.class))).thenAnswer(inv -> inv.getArgument(0));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> votingService.castVote(userAId, groupId, vote.getId(), new CastVoteRequest(VoteChoice.APPROVE))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(VoteStatus.EXPIRED, vote.getStatus());
        assertNotNull(vote.getResolvedAt());
        verifyNoInteractions(voteBallotRepository, routeJobService);
    }

    @Test
    void activeVoteQueryShouldReturnOnlyNonExpiredActiveVote() {
        UUID groupId = UUID.randomUUID();
        Group group = buildGroup(groupId, 2);

        Vote active = buildActiveVote(group, 2, new UUID[]{UUID.randomUUID(), UUID.randomUUID()}, 1, 0);
        when(voteRepository.findByGroup_IdAndStatus(groupId, VoteStatus.ACTIVE))
            .thenReturn(Optional.of(active));

        Optional<ActiveVoteQuery.Summary> summary = activeVoteQuery.findActive(groupId);
        assertTrue(summary.isPresent());
        assertEquals(active.getId(), summary.get().voteId());
        assertEquals(2, summary.get().baseRouteVersion());
        assertEquals(1, summary.get().approveCount());

        active.setExpiresAt(OffsetDateTime.now().minusSeconds(1));
        assertTrue(activeVoteQuery.findActive(groupId).isEmpty());
    }

    private Group buildGroup(UUID groupId, int routeVersion) {
        Group group = new Group();
        group.setId(groupId);
        group.setStatus(GroupStatus.ACTIVE);
        group.setCurrentRouteVersion(routeVersion);
        group.setTimezone("Europe/Istanbul");
        return group;
    }

    private Itinerary buildItinerary(Group group, int routeVersion) {
        Itinerary itinerary = new Itinerary();
        itinerary.setId(UUID.randomUUID());
        itinerary.setGroup(group);
        itinerary.setRouteVersion(routeVersion);
        itinerary.setStatus(ItineraryStatus.ACTIVE);
        return itinerary;
    }

    private ItineraryDay buildDay(Itinerary itinerary, int dayNumber, LocalDate planDate) {
        ItineraryDay day = new ItineraryDay();
        day.setId(UUID.randomUUID());
        day.setItinerary(itinerary);
        day.setDayNumber(dayNumber);
        day.setPlanDate(planDate);
        return day;
    }

    private Place buildPlace(UUID id, String name) {
        Place place = new Place();
        place.setId(id);
        place.setOsmId("osm-" + id);
        place.setName(name);
        return place;
    }

    private User buildUser(UUID id, String fullName) {
        User user = new User();
        user.setId(id);
        user.setFullName(fullName);
        user.setStatus(UserStatus.ACTIVE);
        user.setIsDeleted(false);
        return user;
    }

    private GroupMember buildMember(Group group, User user) {
        GroupMember member = new GroupMember();
        member.setId(UUID.randomUUID());
        member.setGroup(group);
        member.setUser(user);
        member.setStatus(GroupMemberStatus.ACTIVE);
        return member;
    }

    private Vote buildActiveVote(
        Group group,
        int routeVersion,
        UUID[] eligibleVoterIds,
        int approveCount,
        int rejectCount
    ) {
        Vote vote = new Vote();
        vote.setId(UUID.randomUUID());
        vote.setGroup(group);
        vote.setItinerary(buildItinerary(group, routeVersion));
        vote.setBaseRouteVersion(routeVersion);
        vote.setDayNumber(1);
        vote.setVoteType(VoteType.ADD_PLACE);
        vote.setTargetPlace(buildPlace(UUID.randomUUID(), "Galata"));
        vote.setInitiatedBy(buildUser(eligibleVoterIds[0], "Initiator"));
        vote.setEligibleVoterIds(eligibleVoterIds);
        vote.setTotalEligibleVoters(eligibleVoterIds.length);
        vote.setApproveCount(approveCount);
        vote.setRejectCount(rejectCount);
        vote.setStatus(VoteStatus.ACTIVE);
        vote.setCreatedAt(OffsetDateTime.now().minusMinutes(1));
        vote.setExpiresAt(OffsetDateTime.now().plusMinutes(9));
        return vote;
    }
}