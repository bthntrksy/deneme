package com.tripoqus;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.RouteJobService;
import com.tripoqus.service.RouteJobTransactionService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
class RouteJobManagementIntegrationTest {

    @PersistenceContext
    private EntityManager em;

    @Autowired
    private GroupService groupService;

    @Autowired
    private RouteJobService jobService;

    @Autowired
    private RouteJobTransactionService transactionService;

    @Autowired
    private RouteGenerationJobRepository jobs;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TransactionTemplate transactionTemplate;

    private UUID userId;
    private UUID groupId;

    @BeforeEach
    void setUp() {

        transactionTemplate =
                new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {

            User user = new User();

            user.setEmail(
                    "job-test-" + UUID.randomUUID()
                            + "@example.com"
            );

            user.setFullName("Route Job Test");
            user.setPasswordHash("hashed-password");

            em.persist(user);
            em.flush();

            userId = user.getId();

            LocalDate start = LocalDate.now().plusDays(10);

            groupId = groupService.createGroup(
                    userId,
                    new CreateGroupRequest(
                            "Route Job Test",
                            null,
                            "Antalya",
                            36.8969,
                            30.7133,
                            "Test Hotel",
                            36.8969,
                            30.7133,
                            start,
                            start.plusDays(1),
                            LocalTime.of(9, 0),
                            LocalTime.of(20, 0),
                            "Europe/Istanbul",
                            Currency.TRY,
                            15
                    )
            ).id();

            em.flush();
        });
    }

    @AfterEach
    void cleanUp() {

        if (transactionTemplate == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            if (groupId != null) {

                jdbcTemplate.update(
                        """
                        DELETE FROM route_generation_jobs
                        WHERE group_id = ?
                        """,
                        groupId
                );

                jdbcTemplate.update(
                        """
                        DELETE FROM group_members
                        WHERE group_id = ?
                        """,
                        groupId
                );

                jdbcTemplate.update(
                        "DELETE FROM groups WHERE id = ?",
                        groupId
                );
            }

            if (userId != null) {

                jdbcTemplate.update(
                        "DELETE FROM users WHERE id = ?",
                        userId
                );
            }
        });
    }

    @Test
    void concurrentReservationsShouldCreateOnlyOneJob()
            throws Exception {

        List<Optional<UUID>> results =
                runConcurrently(this::tryReserveJob);

        List<UUID> createdIds = results.stream()
                .flatMap(Optional::stream)
                .toList();

        assertEquals(1, createdIds.size());

        var job = jobs.findByIdAndGroup_Id(
                createdIds.get(0),
                groupId
        ).orElseThrow();

        assertEquals(
                RouteGenerationJobStatus.PENDING,
                job.getStatus()
        );

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM route_generation_jobs
                WHERE group_id = ?
                """,
                Integer.class,
                groupId
        );

        assertEquals(1, count);
    }

    @Test
    void concurrentClaimsShouldClaimJobOnlyOnce()
            throws Exception {

        UUID jobId = jobService.reserveInitial(
                userId,
                groupId
        ).jobId();

        List<Optional<ClaimedRouteJob>> results =
                runConcurrently(
                        () -> transactionService.claim(jobId)
                );

        long successfulClaims = results.stream()
                .filter(Optional::isPresent)
                .count();

        assertEquals(1, successfulClaims);

        var persistedJob =
                jobs.findById(jobId).orElseThrow();

        assertEquals(
                RouteGenerationJobStatus.PROCESSING,
                persistedJob.getStatus()
        );

        assertNotNull(persistedJob.getStartedAt());
    }

    @Test
    void rollbackShouldRemoveReservedJob() {

        UUID jobId = transactionTemplate.execute(status -> {

            UUID reservedJobId = jobService.reserveInitial(
                    userId,
                    groupId
            ).jobId();

            assertTrue(
                    jobs.findById(reservedJobId).isPresent()
            );

            status.setRollbackOnly();

            return reservedJobId;
        });

        assertNotNull(jobId);

        assertTrue(jobs.findById(jobId).isEmpty());

        assertFalse(
                jobs.existsByGroup_IdAndStatusIn(
                        groupId,
                        List.of(
                                RouteGenerationJobStatus.PENDING,
                                RouteGenerationJobStatus.PROCESSING
                        )
                )
        );
    }

    private Optional<UUID> tryReserveJob() {

        try {

            UUID jobId = jobService.reserveInitial(
                    userId,
                    groupId
            ).jobId();

            return Optional.of(jobId);

        } catch (ResponseStatusException exception) {

            if (exception.getStatusCode()
                    .equals(HttpStatus.CONFLICT)) {

                return Optional.empty();
            }

            throw exception;
        }
    }

    private <T> List<T> runConcurrently(
            Callable<T> operation
    ) throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch start = new CountDownLatch(1);

        try {

            Callable<T> task = () -> {

                start.await();

                return operation.call();
            };

            Future<T> first = executor.submit(task);
            Future<T> second = executor.submit(task);

            start.countDown();

            return List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            );

        } finally {

            executor.shutdownNow();

            executor.awaitTermination(
                    5,
                    TimeUnit.SECONDS
            );
        }
    }
}