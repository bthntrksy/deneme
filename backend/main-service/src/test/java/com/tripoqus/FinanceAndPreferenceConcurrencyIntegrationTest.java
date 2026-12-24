package com.tripoqus;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.UserPreferenceTag;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.SettlementPaymentStatus;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.ExpenseRepository;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.UserPreferenceTagRepository;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.ExpenseService;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.SettlementService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FinanceAndPreferenceConcurrencyIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private GroupPreferenceService groupPreferenceService;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private BalanceQueryService balanceQueryService;

    @Autowired
    private GroupMemberRepository groupMemberRepository;

    @Autowired
    private UserPreferenceTagRepository userPreferenceTagRepository;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private FinancialLedgerEntryRepository financialLedgerEntryRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TransactionTemplate transactionTemplate;
    private final List<UUID> cleanableGroupIds = new ArrayList<>();
    private final List<UUID> cleanableUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        transactionTemplate = new TransactionTemplate(transactionManager);
        cleanableGroupIds.clear();
        cleanableUserIds.clear();
    }

    @AfterEach
    void cleanUp() {
        if (transactionTemplate == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (UUID groupId : cleanableGroupIds) {
                jdbcTemplate.update(
                    """
                    DELETE FROM user_preferences_tags
                    WHERE group_member_id IN (SELECT id FROM group_members WHERE group_id = ?)
                    """,
                    groupId
                );
                jdbcTemplate.update("DELETE FROM group_invites WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM group_members WHERE group_id = ?", groupId);
                jdbcTemplate.update("DELETE FROM groups WHERE id = ?", groupId);
            }
            for (UUID userId : cleanableUserIds) {
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
        });
    }

    @Test
    void concurrentPreferenceUpdatesShouldSerializeWithoutConflictAndKeepConsistentTags() throws Exception {
        UUID ownerId = persistUserCommitted("Pref Concurrency Owner", true);
        UUID groupId = createGroupWithMembersCommitted(ownerId, List.of(), Currency.EUR, true);

        UpdatePreferencesRequest firstRequest = new UpdatePreferencesRequest(
            new BigDecimal("1200.00"),
            PreferredPace.RELAXED,
            TransportMode.WALKING,
            List.of(
                new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("4.00")),
                new UpdatePreferencesRequest.TagPreference("historic", new BigDecimal("3.00"))
            )
        );
        UpdatePreferencesRequest secondRequest = new UpdatePreferencesRequest(
            new BigDecimal("1800.00"),
            PreferredPace.FAST_PACED,
            TransportMode.DRIVING,
            List.of(
                new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("5.00")),
                new UpdatePreferencesRequest.TagPreference("gastronomy", new BigDecimal("2.50"))
            )
        );

        runConcurrently(
            () -> {
                groupPreferenceService.updatePreferences(ownerId, groupId, firstRequest);
                return null;
            },
            () -> {
                groupPreferenceService.updatePreferences(ownerId, groupId, secondRequest);
                return null;
            }
        );

        GroupMember member = groupMemberRepository.findByGroupIdAndUserId(groupId, ownerId).orElseThrow();
        Map<String, BigDecimal> persistedTags = userPreferenceTagRepository.findAllByGroupMemberId(member.getId())
            .stream()
            .collect(Collectors.toMap(UserPreferenceTag::getTagName, UserPreferenceTag::getWeight));

        assertEquals(2, persistedTags.size());
        if (new BigDecimal("1200.00").compareTo(member.getMaxBudget()) == 0) {
            assertEquals(PreferredPace.RELAXED, member.getPreferredPace());
            assertEquals(TransportMode.WALKING, member.getPreferredTransport());
            assertEquals(0, new BigDecimal("4.00").compareTo(persistedTags.get("museum")));
            assertEquals(0, new BigDecimal("3.00").compareTo(persistedTags.get("historic")));
        } else {
            assertEquals(0, new BigDecimal("1800.00").compareTo(member.getMaxBudget()));
            assertEquals(PreferredPace.FAST_PACED, member.getPreferredPace());
            assertEquals(TransportMode.DRIVING, member.getPreferredTransport());
            assertEquals(0, new BigDecimal("5.00").compareTo(persistedTags.get("museum")));
            assertEquals(0, new BigDecimal("2.50").compareTo(persistedTags.get("gastronomy")));
        }
    }

    @Test
    void concurrentIdempotentPaymentCreationShouldPersistOnlyOnePaymentAndReturnSameId() throws Exception {
        UUID userAId = persistUserCommitted("Idem User A", false);
        UUID userBId = persistUserCommitted("Idem User B", false);
        UUID groupId = createGroupWithMembersCommitted(userAId, List.of(userBId), Currency.TRY, false);

        expenseService.createExpense(
            userAId,
            groupId,
            new CreateExpenseRequest(
                "Konaklama",
                null,
                ExpenseCategory.ACCOMMODATION,
                new BigDecimal("400.00"),
                Currency.TRY,
                userAId,
                List.of(userAId, userBId),
                null
            )
        );

        String idemKey = "concurrent-idem-" + UUID.randomUUID();
        CreateSettlementPaymentRequest request = new CreateSettlementPaymentRequest(
            userAId,
            new BigDecimal("200.00"),
            Currency.TRY,
            idemKey,
            "Eşzamanlı ödeme testi"
        );

        List<SettlementPaymentResponse> responses = runConcurrently(
            () -> settlementService.createPayment(userBId, groupId, request),
            () -> settlementService.createPayment(userBId, groupId, request)
        );

        assertEquals(2, responses.size());
        assertEquals(responses.get(0).id(), responses.get(1).id());

        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM settlement_payments WHERE idempotency_key = ?",
            Integer.class,
            idemKey
        );
        assertEquals(1, count);
    }

    @Test
    void concurrentPaymentConfirmationShouldConfirmOnlyOnceAndMaintainZeroSum() throws Exception {
        UUID userAId = persistUserCommitted("Confirm User A", false);
        UUID userBId = persistUserCommitted("Confirm User B", false);
        UUID groupId = createGroupWithMembersCommitted(userAId, List.of(userBId), Currency.TRY, false);

        expenseService.createExpense(
            userAId,
            groupId,
            new CreateExpenseRequest(
                "Yemek",
                null,
                ExpenseCategory.FOOD_DRINK,
                new BigDecimal("200.00"),
                Currency.TRY,
                userAId,
                List.of(userAId, userBId),
                null
            )
        );

        SettlementPaymentResponse payment = settlementService.createPayment(
            userBId,
            groupId,
            new CreateSettlementPaymentRequest(
                userAId,
                new BigDecimal("100.00"),
                Currency.TRY,
                "concurrent-confirm-" + UUID.randomUUID(),
                "FAST"
            )
        );

        Callable<Optional<SettlementPaymentResponse>> confirmAttempt = () -> {
            try {
                return Optional.of(settlementService.confirmPayment(userAId, groupId, payment.id()));
            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode().equals(HttpStatus.CONFLICT)) {
                    return Optional.empty();
                }
                throw ex;
            }
        };

        List<Optional<SettlementPaymentResponse>> results = runConcurrently(confirmAttempt, confirmAttempt);

        List<SettlementPaymentResponse> confirmed = results.stream()
            .flatMap(Optional::stream)
            .toList();
        assertEquals(1, confirmed.size());
        assertEquals(SettlementPaymentStatus.CONFIRMED, confirmed.get(0).status());

        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(groupId, userAId)));
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceQueryService.getNetBalance(groupId, userBId)));

        List<FinancialLedgerEntry> ledger = financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId);
        assertEquals(5, ledger.size());
        assertEquals(1, ledger.stream().filter(e -> e.getEntryType() == FinancialLedgerEntryType.SETTLEMENT_SENT).count());
        assertEquals(1, ledger.stream().filter(e -> e.getEntryType() == FinancialLedgerEntryType.SETTLEMENT_RECEIVED).count());
    }

    @Test
    void transactionRollbackShouldRevertPreferenceUpdateAndExpenseCreation() {
        UUID ownerId = persistUserCommitted("Rollback Owner", true);
        UUID groupId = createGroupWithMembersCommitted(ownerId, List.of(), Currency.TRY, true);

        groupPreferenceService.updatePreferences(
            ownerId,
            groupId,
            new UpdatePreferencesRequest(
                new BigDecimal("1000.00"),
                PreferredPace.RELAXED,
                TransportMode.WALKING,
                List.of(new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("3.00")))
            )
        );

        transactionTemplate.executeWithoutResult(status -> {
            groupPreferenceService.updatePreferences(
                ownerId,
                groupId,
                new UpdatePreferencesRequest(
                    new BigDecimal("2500.00"),
                    PreferredPace.FAST_PACED,
                    TransportMode.DRIVING,
                    List.of(new UpdatePreferencesRequest.TagPreference("gastronomy", new BigDecimal("4.50")))
                )
            );
            expenseService.createExpense(
                ownerId,
                groupId,
                new CreateExpenseRequest(
                    "Geri Alınacak Harcama",
                    null,
                    ExpenseCategory.OTHER,
                    new BigDecimal("300.00"),
                    Currency.TRY,
                    ownerId,
                    List.of(ownerId),
                    null
                )
            );
            status.setRollbackOnly();
        });

        GroupMember member = groupMemberRepository.findByGroupIdAndUserId(groupId, ownerId).orElseThrow();
        assertEquals(0, new BigDecimal("1000.00").compareTo(member.getMaxBudget()));
        assertEquals(PreferredPace.RELAXED, member.getPreferredPace());
        assertEquals(TransportMode.WALKING, member.getPreferredTransport());

        List<UserPreferenceTag> tags = userPreferenceTagRepository.findAllByGroupMemberId(member.getId());
        assertEquals(1, tags.size());
        assertEquals("museum", tags.get(0).getTagName());

        assertTrue(expenseRepository.findAllByGroupIdWithUsers(groupId).isEmpty());
        assertTrue(financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId).isEmpty());
    }

    private UUID persistUserCommitted(String fullName, boolean cleanable) {
        UUID userId = transactionTemplate.execute(status -> {
            User user = new User();
            user.setEmail("concurrency-test-" + UUID.randomUUID() + "@example.com");
            user.setFullName(fullName);
            user.setPasswordHash("hashed-password");
            entityManager.persist(user);
            entityManager.flush();
            return user.getId();
        });
        if (cleanable) {
            cleanableUserIds.add(userId);
        }
        return userId;
    }

    private UUID createGroupWithMembersCommitted(
        UUID ownerId,
        List<UUID> memberIds,
        Currency currency,
        boolean cleanable
    ) {
        UUID groupId = transactionTemplate.execute(status -> {
            CreateGroupRequest request = new CreateGroupRequest(
                "Concurrency Test Group",
                null,
                "Istanbul",
                41.0082,
                28.9784,
                null,
                null,
                null,
                LocalDate.now().plusDays(5),
                LocalDate.now().plusDays(8),
                LocalTime.of(9, 0),
                LocalTime.of(21, 0),
                "Europe/Istanbul",
                currency,
                10
            );
            GroupResponse group = groupService.createGroup(ownerId, request);
            if (!memberIds.isEmpty()) {
                GroupInviteResponse invite = groupInviteService.createInvite(
                    ownerId,
                    group.id(),
                    new CreateInviteRequest(48, 10)
                );
                for (UUID memberId : memberIds) {
                    groupInviteService.joinGroup(memberId, new JoinGroupRequest(invite.inviteCode()));
                }
            }
            return group.id();
        });
        if (cleanable) {
            cleanableGroupIds.add(groupId);
        }
        return groupId;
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
}