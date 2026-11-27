package com.tripoqus;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.UserPreferenceTag;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.UserPreferenceTagRepository;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupPreferenceService;
import com.tripoqus.service.GroupService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class GroupPreferenceIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private GroupPreferenceService groupPreferenceService;

    @Autowired
    private GroupMemberRepository groupMemberRepository;

    @Autowired
    private UserPreferenceTagRepository userPreferenceTagRepository;

    @Test
    void updatePreferencesShouldPersistAndReplaceExistingTags() {
        User owner = persistTestUser("Owner");
        GroupResponse group = createTestGroup(owner.getId());

        groupPreferenceService.updatePreferences(
            owner.getId(),
            group.id(),
            new UpdatePreferencesRequest(
                new BigDecimal("1200.00"),
                PreferredPace.RELAXED,
                TransportMode.PUBLIC_TRANSIT,
                List.of(
                    new UpdatePreferencesRequest.TagPreference("Museum", new BigDecimal("4.00")),
                    new UpdatePreferencesRequest.TagPreference("Historic", new BigDecimal("3.00"))
                )
            )
        );
        entityManager.flush();
        entityManager.clear();

        GroupMember member = groupMemberRepository.findByGroupIdAndUserId(group.id(), owner.getId())
            .orElseThrow();
        assertEquals(0, new BigDecimal("1200.00").compareTo(member.getMaxBudget()));
        assertEquals(PreferredPace.RELAXED, member.getPreferredPace());
        assertEquals(TransportMode.PUBLIC_TRANSIT, member.getPreferredTransport());

        List<UserPreferenceTag> firstTags = userPreferenceTagRepository.findAllByGroupMemberId(member.getId());
        assertEquals(2, firstTags.size());

        groupPreferenceService.updatePreferences(
            owner.getId(),
            group.id(),
            new UpdatePreferencesRequest(
                new BigDecimal("1800.00"),
                PreferredPace.FAST_PACED,
                TransportMode.DRIVING,
                List.of(
                    new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("5.00")),
                    new UpdatePreferencesRequest.TagPreference("Gastronomy", new BigDecimal("2.50"))
                )
            )
        );
        entityManager.flush();
        entityManager.clear();

        GroupMember updatedMember = groupMemberRepository.findByGroupIdAndUserId(group.id(), owner.getId())
            .orElseThrow();
        assertEquals(0, new BigDecimal("1800.00").compareTo(updatedMember.getMaxBudget()));
        assertEquals(PreferredPace.FAST_PACED, updatedMember.getPreferredPace());
        assertEquals(TransportMode.DRIVING, updatedMember.getPreferredTransport());

        Map<String, BigDecimal> updatedTags = userPreferenceTagRepository.findAllByGroupMemberId(updatedMember.getId())
            .stream()
            .collect(Collectors.toMap(UserPreferenceTag::getTagName, UserPreferenceTag::getWeight));

        assertEquals(2, updatedTags.size());
        assertEquals(0, new BigDecimal("5.00").compareTo(updatedTags.get("museum")));
        assertEquals(0, new BigDecimal("2.50").compareTo(updatedTags.get("gastronomy")));
        assertFalse(updatedTags.containsKey("historic"));
    }

    @Test
    void getGroupPreferenceSummaryShouldAggregateAcrossActiveMembers() {
        User userA = persistTestUser("User A");
        User userB = persistTestUser("User B");
        User userC = persistTestUser("User C");

        GroupResponse group = createTestGroup(userA.getId());
        GroupInviteResponse invite = groupInviteService.createInvite(
            userA.getId(),
            group.id(),
            new CreateInviteRequest(48, 5)
        );
        groupInviteService.joinGroup(userB.getId(), new JoinGroupRequest(invite.inviteCode()));
        groupInviteService.joinGroup(userC.getId(), new JoinGroupRequest(invite.inviteCode()));

        groupPreferenceService.updatePreferences(
            userA.getId(),
            group.id(),
            new UpdatePreferencesRequest(
                new BigDecimal("1000.00"),
                PreferredPace.RELAXED,
                TransportMode.WALKING,
                List.of(
                    new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("4.50")),
                    new UpdatePreferencesRequest.TagPreference("gastronomy", new BigDecimal("3.00"))
                )
            )
        );
        groupPreferenceService.updatePreferences(
            userB.getId(),
            group.id(),
            new UpdatePreferencesRequest(
                new BigDecimal("2000.00"),
                PreferredPace.RELAXED,
                TransportMode.WALKING,
                List.of(
                    new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("3.00")),
                    new UpdatePreferencesRequest.TagPreference("nature", new BigDecimal("3.00"))
                )
            )
        );
        groupPreferenceService.updatePreferences(
            userC.getId(),
            group.id(),
            new UpdatePreferencesRequest(
                new BigDecimal("3000.00"),
                PreferredPace.FAST_PACED,
                TransportMode.PUBLIC_TRANSIT,
                List.of(
                    new UpdatePreferencesRequest.TagPreference("gastronomy", new BigDecimal("3.00"))
                )
            )
        );
        entityManager.flush();
        entityManager.clear();

        GroupPreferenceSummaryResponse summary = groupPreferenceService.getGroupPreferenceSummary(
            userB.getId(),
            group.id()
        );

        assertEquals(group.id(), summary.groupId());
        assertEquals(3, summary.activeMemberCount());
        assertEquals(0, new BigDecimal("1000.00").compareTo(summary.minBudget()));
        assertEquals(0, new BigDecimal("3000.00").compareTo(summary.maxBudget()));
        assertEquals(0, new BigDecimal("2000.00").compareTo(summary.averageBudget()));
        assertEquals(PreferredPace.RELAXED, summary.preferredPace());
        assertEquals(TransportMode.WALKING, summary.preferredTransport());
        assertEquals(List.of("museum", "gastronomy", "nature"), List.copyOf(summary.interestScores().keySet()));
        assertEquals(0, new BigDecimal("2.50").compareTo(summary.interestScores().get("museum")));
        assertEquals(0, new BigDecimal("2.00").compareTo(summary.interestScores().get("gastronomy")));
        assertEquals(0, new BigDecimal("1.00").compareTo(summary.interestScores().get("nature")));
    }

    @Test
    void unauthorizedUserShouldNotUpdateOrViewGroupPreferences() {
        User owner = persistTestUser("Owner");
        User outsider = persistTestUser("Outsider");
        GroupResponse group = createTestGroup(owner.getId());
        entityManager.flush();
        entityManager.clear();

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("1000.00"),
            PreferredPace.MODERATE,
            TransportMode.WALKING,
            List.of(new UpdatePreferencesRequest.TagPreference("museum", new BigDecimal("2.00")))
        );

        ResponseStatusException updateEx = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(outsider.getId(), group.id(), request)
        );
        assertEquals(HttpStatus.FORBIDDEN, updateEx.getStatusCode());

        ResponseStatusException summaryEx = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.getGroupPreferenceSummary(outsider.getId(), group.id())
        );
        assertEquals(HttpStatus.FORBIDDEN, summaryEx.getStatusCode());
    }

    private GroupResponse createTestGroup(UUID ownerId) {
        CreateGroupRequest request = new CreateGroupRequest(
            "Preference Test Group",
            null,
            "Barcelona",
            41.3874,
            2.1686,
            null,
            null,
            null,
            LocalDate.now().plusDays(10),
            LocalDate.now().plusDays(14),
            LocalTime.of(9, 0),
            LocalTime.of(21, 0),
            "Europe/Madrid",
            Currency.EUR,
            10
        );
        return groupService.createGroup(ownerId, request);
    }

    private User persistTestUser(String fullName) {
        User user = new User();
        user.setEmail("pref-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed-password");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }
}