package com.tripoqus;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.PlaceRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.repository.VoteBallotRepository;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.VotingService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class VotingConcurrencyIntegrationTest {

    private static final GeometryFactory GEOMETRY = new GeometryFactory(new PrecisionModel(), 4326);

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private VotingService votingService;

    @Autowired
    private GroupRepository groupRepository;

    @Autowired
    private ItineraryRepository itineraryRepository;

    @Autowired
    private ItineraryDayRepository itineraryDayRepository;

    @Autowired
    private PlaceRepository placeRepository;

    @Autowired
    private TempRouteCandidateRepository tempRouteCandidateRepository;

    @Autowired
    private VoteRepository voteRepository;

    @Autowired
    private VoteBallotRepository voteBallotRepository;

    @Autowired
    private RouteGenerationJobRepository routeGenerationJobRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TransactionTemplate transactionTemplate;
    private final List<UUID> cleanableGroupIds = new ArrayList<>();
    private final List<UUID> cleanableUserIds = new ArrayList<>();
    private final List<UUID> cleanablePlaceIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        transactionTemplate = new TransactionTemplate(transactionManager);
        cleanableGroupIds.clear();
        cleanableUserIds.clear();
        cleanablePlaceIds.clear();
    }

    @AfterEach
    void cleanUp() {
        if (transactionTemplate == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (UUID groupId : cleanableGroupIds) {
                jdbcTemplate.update(
                    "DELETE FROM route_generation_jobs WHERE group_id = ?",
                    groupId
                );
                jdbcTemplate.update(
                    "DELETE FROM vote_ballots WHERE vote_id IN (SELECT id FROM votes WHERE group_id = ?)",
                    groupId
                );
                jdbcTemplate.update("DELETE FROM votes WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM temp_route_candidates WHERE group_id = ?", groupId);
                jdbcTemplate.update(
                    "DELETE FROM itinerary_stops WHERE itinerary_day_id IN (SELECT id FROM itinerary_days WHERE itinerary_id IN (SELECT id FROM itineraries WHERE group_id = ?))",
                    groupId
                );
                jdbcTemplate.update(
                    "DELETE FROM itinerary_days WHERE itinerary_id IN (SELECT id FROM itineraries WHERE group_id = ?)",
                    groupId
                );
                jdbcTemplate.update("DELETE FROM itineraries WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM group_invites WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM group_members WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM groups WHERE id = ?", groupId);
            }
            for (UUID placeId : cleanablePlaceIds) {
                jdbcTemplate.update("DELETE FROM places WHERE id = ?", placeId);
            }
            for (UUID userId : cleanableUserIds) {
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
        });
    }

    @Test
    void concurrentDuplicateVotesBySameUserShouldAllowOnlyOneBallot() throws Exception {
        Fixture fixture = createFixture(2);
        VoteResponse vote = votingService.createVote(
            fixture.userAId(),
            fixture.groupId(),
            new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, fixture.placeId(), null)
        );

        Callable<Optional<VoteResponse>> attempt = () -> {
            try {
                return Optional.of(
                    votingService.castVote(
                        fixture.userAId(),
                        fixture.groupId(),
                        vote.id(),
                        new CastVoteRequest(VoteChoice.APPROVE)
                    )
                );
            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode().equals(HttpStatus.CONFLICT)) {
                    return Optional.empty();
                }
                throw ex;
            }
        };

        List<Optional<VoteResponse>> results = runConcurrently(attempt, attempt);
        long succeeded = results.stream().filter(Optional::isPresent).count();
        assertEquals(1, succeeded);

        Vote persisted = voteRepository.findById(vote.id()).orElseThrow();
        assertEquals(1, persisted.getApproveCount());
        assertEquals(1, voteBallotRepository.findAllByVote_IdOrderByCastAtAsc(vote.id()).size());
    }

    @Test
    void concurrentVotesReachingMajorityShouldApproveOnceAndReserveSingleJob() throws Exception {
        Fixture fixture = createFixture(3);
        VoteResponse vote = votingService.createVote(
            fixture.userAId(),
            fixture.groupId(),
            new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, fixture.placeId(), null)
        );

        // N = 3 -> M = 2. userA initiates (0/3), userB + userC race to approve.
        List<VoteResponse> results = runConcurrently(
            () -> votingService.castVote(
                fixture.userBId(),
                fixture.groupId(),
                vote.id(),
                new CastVoteRequest(VoteChoice.APPROVE)
            ),
            () -> votingService.castVote(
                fixture.userCId(),
                fixture.groupId(),
                vote.id(),
                new CastVoteRequest(VoteChoice.APPROVE)
            )
        );

        assertEquals(2, results.size());
        Vote persisted = voteRepository.findById(vote.id()).orElseThrow();
        assertEquals(VoteStatus.APPROVED, persisted.getStatus());
        assertEquals(2, persisted.getApproveCount());
        assertNotNull(persisted.getResolvedAt());

        var job = routeGenerationJobRepository.findBySourceVoteId(vote.id()).orElseThrow();
        assertEquals(RouteGenerationJobStatus.PENDING, job.getStatus());
        assertEquals("VOTE_APPROVED", job.getTriggerReason());

        Integer jobCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM route_generation_jobs WHERE source_vote_id = ?",
            Integer.class,
            vote.id()
        );
        assertEquals(1, jobCount);
    }

    @Test
    void rollbackShouldRevertApprovalAndReservedJobTogether() {
        Fixture fixture = createFixture(2);
        VoteResponse vote = votingService.createVote(
            fixture.userAId(),
            fixture.groupId(),
            new CreateVoteRequest(1, 1, VoteType.ADD_PLACE, fixture.placeId(), null)
        );

        votingService.castVote(
            fixture.userAId(),
            fixture.groupId(),
            vote.id(),
            new CastVoteRequest(VoteChoice.APPROVE)
        );

        transactionTemplate.executeWithoutResult(status -> {
            votingService.castVote(
                fixture.userBId(),
                fixture.groupId(),
                vote.id(),
                new CastVoteRequest(VoteChoice.APPROVE)
            );
            status.setRollbackOnly();
        });

        Vote persisted = voteRepository.findById(vote.id()).orElseThrow();
        assertEquals(VoteStatus.ACTIVE, persisted.getStatus());
        assertEquals(1, persisted.getApproveCount());
        assertNull(persisted.getResolvedAt());
        assertTrue(routeGenerationJobRepository.findBySourceVoteId(vote.id()).isEmpty());
    }

    private Fixture createFixture(int memberCount) {
        UUID userAId = persistUser("Vote User A");
        List<UUID> extraUsers = new ArrayList<>();
        for (int i = 2; i <= memberCount; i++) {
            extraUsers.add(persistUser("Vote User " + i));
        }

        UUID groupId = transactionTemplate.execute(status -> {
            LocalDate start = LocalDate.now().plusDays(7);
            GroupResponse created = groupService.createGroup(
                userAId,
                new CreateGroupRequest(
                    "Voting Integration Group",
                    null,
                    "Istanbul",
                    41.0082,
                    28.9784,
                    "Hotel",
                    41.0082,
                    28.9784,
                    start,
                    start.plusDays(2),
                    LocalTime.of(9, 0),
                    LocalTime.of(21, 0),
                    "Europe/Istanbul",
                    Currency.EUR,
                    15
                )
            );
            if (!extraUsers.isEmpty()) {
                GroupInviteResponse invite = groupInviteService.createInvite(
                    userAId,
                    created.id(),
                    new CreateInviteRequest(48, 15)
                );
                for (UUID extraId : extraUsers) {
                    groupInviteService.joinGroup(extraId, new JoinGroupRequest(invite.inviteCode()));
                }
            }

            Group group = groupRepository.findById(created.id()).orElseThrow();
            group.setCurrentRouteVersion(1);
            groupRepository.saveAndFlush(group);

            Itinerary itinerary = new Itinerary();
            itinerary.setGroup(group);
            itinerary.setRouteVersion(1);
            itinerary.setStatus(ItineraryStatus.ACTIVE);
            itinerary.setChangedDays(new Integer[]{1, 2, 3});
            itinerary.setTransportMode(TransportMode.WALKING);
            itinerary.setRoutingProvider("HAVERSINE");
            itinerary.setRelaxationStageApplied(0);
            itineraryRepository.saveAndFlush(itinerary);

            ItineraryDay day1 = new ItineraryDay();
            day1.setItinerary(itinerary);
            day1.setDayNumber(1);
            day1.setPlanDate(start);
            itineraryDayRepository.saveAndFlush(day1);

            Place place = new Place();
            place.setOsmId("osm-vote-" + UUID.randomUUID());
            place.setName("Test Museum");
            place.setCategory("museum");
            place.setLocation(GEOMETRY.createPoint(new Coordinate(28.9784, 41.0082)));
            place.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
            place.setDefaultVisitDurationMin(60);
            place.setEstimatedCost(new BigDecimal("10.00"));
            place.setCurrency(Currency.EUR);
            Place savedPlace = placeRepository.saveAndFlush(place);
            cleanablePlaceIds.add(savedPlace.getId());

            TempRouteCandidate candidate = new TempRouteCandidate();
            candidate.setGroup(group);
            candidate.setPlace(savedPlace);
            candidate.setRecommendedVisitDurationMin(60);
            candidate.setEstimatedCostPerPerson(new BigDecimal("10.00"));
            candidate.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
            candidate.setNodeType(ItineraryStopNodeType.ATTRACTION);
            tempRouteCandidateRepository.saveAndFlush(candidate);

            return created.id();
        });

        cleanableGroupIds.add(groupId);
        UUID placeId = cleanablePlaceIds.get(cleanablePlaceIds.size() - 1);
        UUID userBId = extraUsers.isEmpty() ? null : extraUsers.get(0);
        UUID userCId = extraUsers.size() < 2 ? null : extraUsers.get(1);
        return new Fixture(groupId, userAId, userBId, userCId, placeId);
    }

    private UUID persistUser(String fullName) {
        UUID id = transactionTemplate.execute(status -> {
            User user = new User();
            user.setEmail("vote-test-" + UUID.randomUUID() + "@example.com");
            user.setFullName(fullName);
            user.setPasswordHash("hashed-password");
            entityManager.persist(user);
            entityManager.flush();
            return user.getId();
        });
        cleanableUserIds.add(id);
        return id;
    }

    private <T> List<T> runConcurrently(Callable<T> firstOp, Callable<T> secondOp) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<T> first = executor.submit(() -> {
                start.await();
                return firstOp.call();
            });
            Future<T> second = executor.submit(() -> {
                start.await();
                return secondOp.call();
            });
            start.countDown();
            List<T> results = new ArrayList<>(2);
            results.add(first.get(20, TimeUnit.SECONDS));
            results.add(second.get(20, TimeUnit.SECONDS));
            return results;
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private record Fixture(UUID groupId, UUID userAId, UUID userBId, UUID userCId, UUID placeId) {
    }
}