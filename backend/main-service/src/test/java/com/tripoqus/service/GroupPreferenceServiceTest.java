package com.tripoqus.service;

import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.UserPreferenceTag;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.UserPreferenceTagRepository;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.GroupPreferenceServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupPreferenceServiceTest {

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserPreferenceTagRepository userPreferenceTagRepository;

    private GroupAccessService groupAccessService;
    private GroupPreferenceService groupPreferenceService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        groupPreferenceService = new GroupPreferenceServiceImpl(
            groupMemberRepository,
            userPreferenceTagRepository,
            groupAccessService
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void updatePreferencesShouldSaveMemberPreferencesAndNormalizedTags() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        GroupMember member = buildActiveMember(memberId, null, PreferredPace.MODERATE, TransportMode.WALKING);

        when(groupMemberRepository.existsActiveMembership(groupId, userId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupMemberRepository.findByGroupIdAndUserIdForUpdate(groupId, userId))
            .thenReturn(Optional.of(member));
        when(groupMemberRepository.save(any(GroupMember.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("1500.00"),
            PreferredPace.FAST_PACED,
            TransportMode.DRIVING,
            List.of(
                new UpdatePreferencesRequest.TagPreference("  Museum ", new BigDecimal("4.50")),
                new UpdatePreferencesRequest.TagPreference("GASTRONOMY", null)
            )
        );

        groupPreferenceService.updatePreferences(userId, groupId, request);

        assertEquals(0, new BigDecimal("1500.00").compareTo(member.getMaxBudget()));
        assertEquals(PreferredPace.FAST_PACED, member.getPreferredPace());
        assertEquals(TransportMode.DRIVING, member.getPreferredTransport());

        verify(userPreferenceTagRepository).deleteAllByGroupMemberId(memberId);

        ArgumentCaptor<List<UserPreferenceTag>> captor = ArgumentCaptor.forClass(List.class);
        verify(userPreferenceTagRepository).saveAll(captor.capture());

        List<UserPreferenceTag> savedTags = captor.getValue();
        assertEquals(2, savedTags.size());
        assertEquals("museum", savedTags.get(0).getTagName());
        assertEquals(0, new BigDecimal("4.50").compareTo(savedTags.get(0).getWeight()));
        assertEquals("gastronomy", savedTags.get(1).getTagName());
        assertEquals(0, new BigDecimal("1.00").compareTo(savedTags.get(1).getWeight()));
    }

    @Test
    void updatePreferencesShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("500.00"),
            PreferredPace.RELAXED,
            TransportMode.WALKING,
            List.of()
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(outsiderId, groupId, request)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(groupMemberRepository, never()).save(any());
        verifyNoInteractions(userPreferenceTagRepository);
    }

    @Test
    void updatePreferencesShouldRejectNegativeBudget() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("-10.00"),
            PreferredPace.MODERATE,
            TransportMode.WALKING,
            List.of()
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(userId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupMemberRepository, userPreferenceTagRepository);
    }

    @Test
    void updatePreferencesShouldRejectOutOfRangeTagWeight() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("1000.00"),
            PreferredPace.MODERATE,
            TransportMode.WALKING,
            List.of(new UpdatePreferencesRequest.TagPreference("nature", new BigDecimal("5.50")))
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(userId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupMemberRepository, userPreferenceTagRepository);
    }

    @Test
    void updatePreferencesShouldRejectDuplicateTagsCaseInsensitive() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("1000.00"),
            PreferredPace.MODERATE,
            TransportMode.WALKING,
            List.of(
                new UpdatePreferencesRequest.TagPreference("Museum", new BigDecimal("3.00")),
                new UpdatePreferencesRequest.TagPreference("  museum  ", new BigDecimal("2.00"))
            )
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(userId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupMemberRepository, userPreferenceTagRepository);
    }

    @Test
    void updatePreferencesShouldRejectPublicTransitInMvp() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        UpdatePreferencesRequest request = new UpdatePreferencesRequest(
            new BigDecimal("1000.00"),
            PreferredPace.MODERATE,
            TransportMode.PUBLIC_TRANSIT,
            List.of()
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.updatePreferences(userId, groupId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupMemberRepository, userPreferenceTagRepository);
    }

    @Test
    void getGroupPreferenceSummaryShouldAggregateBudgetsInterestScoresAndMajorityPreferences() {
        UUID groupId = UUID.randomUUID();
        UUID actorUserId = UUID.randomUUID();

        GroupMember memberA = buildActiveMember(
            UUID.randomUUID(),
            new BigDecimal("1000.00"),
            PreferredPace.RELAXED,
            TransportMode.DRIVING
        );
        GroupMember memberB = buildActiveMember(
            UUID.randomUUID(),
            new BigDecimal("2000.00"),
            PreferredPace.RELAXED,
            TransportMode.DRIVING
        );
        GroupMember memberC = buildActiveMember(
            UUID.randomUUID(),
            null,
            PreferredPace.FAST_PACED,
            TransportMode.WALKING
        );

        List<GroupMember> activeMembers = List.of(memberA, memberB, memberC);
        List<UUID> memberIds = List.of(memberA.getId(), memberB.getId(), memberC.getId());

        List<UserPreferenceTag> tags = List.of(
            buildTag(memberA, "museum", new BigDecimal("4.50")),
            buildTag(memberB, "museum", new BigDecimal("3.00")),
            buildTag(memberC, "nature", new BigDecimal("3.00"))
        );

        when(groupMemberRepository.existsActiveMembership(groupId, actorUserId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(activeMembers);
        when(userPreferenceTagRepository.findAllByGroupMemberIdIn(memberIds))
            .thenReturn(tags);

        GroupPreferenceSummaryResponse summary = groupPreferenceService.getGroupPreferenceSummary(actorUserId, groupId);

        assertEquals(groupId, summary.groupId());
        assertEquals(3, summary.activeMemberCount());
        assertEquals(0, new BigDecimal("1000.00").compareTo(summary.minBudget()));
        assertEquals(0, new BigDecimal("2000.00").compareTo(summary.maxBudget()));
        assertEquals(0, new BigDecimal("1500.00").compareTo(summary.averageBudget()));
        assertEquals(PreferredPace.RELAXED, summary.preferredPace());
        assertEquals(TransportMode.DRIVING, summary.preferredTransport());

        assertEquals(List.of("museum", "nature"), List.copyOf(summary.interestScores().keySet()));
        assertEquals(0, new BigDecimal("2.50").compareTo(summary.interestScores().get("museum")));
        assertEquals(0, new BigDecimal("1.00").compareTo(summary.interestScores().get("nature")));
    }

    @Test
    void getGroupPreferenceSummaryShouldUseTieBreakOrderWhenPreferencesTie() {
        UUID groupId = UUID.randomUUID();
        UUID actorUserId = UUID.randomUUID();

        GroupMember memberA = buildActiveMember(
            UUID.randomUUID(),
            null,
            PreferredPace.FAST_PACED,
            TransportMode.DRIVING
        );
        GroupMember memberB = buildActiveMember(
            UUID.randomUUID(),
            null,
            PreferredPace.RELAXED,
            TransportMode.WALKING
        );

        when(groupMemberRepository.existsActiveMembership(groupId, actorUserId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(memberA, memberB));
        when(userPreferenceTagRepository.findAllByGroupMemberIdIn(List.of(memberA.getId(), memberB.getId())))
            .thenReturn(List.of());

        GroupPreferenceSummaryResponse summary = groupPreferenceService.getGroupPreferenceSummary(actorUserId, groupId);

        assertNull(summary.minBudget());
        assertNull(summary.maxBudget());
        assertNull(summary.averageBudget());
        assertTrue(summary.interestScores().isEmpty());
        assertEquals(PreferredPace.RELAXED, summary.preferredPace());
        assertEquals(TransportMode.WALKING, summary.preferredTransport());
    }

    @Test
    void getGroupPreferenceSummaryShouldRejectNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, outsiderId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupPreferenceService.getGroupPreferenceSummary(outsiderId, groupId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(userPreferenceTagRepository);
    }

    private GroupMember buildActiveMember(
        UUID id,
        BigDecimal maxBudget,
        PreferredPace pace,
        TransportMode transport
    ) {
        GroupMember member = new GroupMember();
        member.setId(id);
        member.setStatus(GroupMemberStatus.ACTIVE);
        member.setMaxBudget(maxBudget);
        member.setPreferredPace(pace);
        member.setPreferredTransport(transport);
        return member;
    }

    private UserPreferenceTag buildTag(GroupMember member, String tagName, BigDecimal weight) {
        UserPreferenceTag tag = new UserPreferenceTag();
        tag.setId(UUID.randomUUID());
        tag.setGroupMember(member);
        tag.setTagName(tagName);
        tag.setWeight(weight);
        return tag;
    }
}