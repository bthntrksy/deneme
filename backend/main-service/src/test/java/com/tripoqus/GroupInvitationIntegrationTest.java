package com.tripoqus;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.GroupInvite;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.GroupInviteService;
import com.tripoqus.service.GroupService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class GroupInvitationIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupInviteService groupInviteService;

    @Autowired
    private GroupAccessService groupAccessService;

    @Autowired
    private GroupMemberRepository groupMemberRepository;

    @Test
    void validInviteShouldAddUserAsMemberAndIncrementUsedCount() {
        User owner = persistTestUser("Owner");
        User joiner = persistTestUser("Joiner");

        GroupResponse group = createTestGroup(owner.getId(), 5);
        GroupInviteResponse invite = groupInviteService.createInvite(
            owner.getId(),
            group.id(),
            new CreateInviteRequest(null, null)
        );
        entityManager.flush();
        entityManager.clear();

        GroupMemberResponse joined = groupInviteService.joinGroup(
            joiner.getId(),
            new JoinGroupRequest(invite.inviteCode())
        );
        entityManager.flush();
        entityManager.clear();

        assertEquals(joiner.getId(), joined.userId());
        assertEquals(GroupMemberRole.MEMBER, joined.role());
        assertEquals(GroupMemberStatus.ACTIVE, joined.status());
        assertTrue(groupAccessService.isActiveMember(group.id(), joiner.getId()));

        GroupInvite persistedInvite = entityManager.find(GroupInvite.class, invite.id());
        assertNotNull(persistedInvite);
        assertEquals(1, persistedInvite.getUsedCount());
        assertEquals(2L, groupMemberRepository.countByGroupIdAndStatus(group.id(), GroupMemberStatus.ACTIVE));
    }

    @Test
    void expiredInviteShouldBeRejected() {
        User owner = persistTestUser("Owner");
        User joiner = persistTestUser("Joiner");

        GroupResponse group = createTestGroup(owner.getId(), 5);
        GroupInviteResponse invite = groupInviteService.createInvite(
            owner.getId(),
            group.id(),
            new CreateInviteRequest(24, 5)
        );
        entityManager.flush();

        entityManager.createNativeQuery(
            "UPDATE group_invites SET created_at = NOW() - INTERVAL '2 hours', expires_at = NOW() - INTERVAL '1 hour' WHERE id = :id"
        )
            .setParameter("id", invite.id())
            .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(joiner.getId(), new JoinGroupRequest(invite.inviteCode()))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertFalse(groupAccessService.isActiveMember(group.id(), joiner.getId()));

        GroupInvite unchangedInvite = entityManager.find(GroupInvite.class, invite.id());
        assertEquals(0, unchangedInvite.getUsedCount());
    }

    @Test
    void revokedInviteShouldBeRejected() {
        User owner = persistTestUser("Owner");
        User joiner = persistTestUser("Joiner");

        GroupResponse group = createTestGroup(owner.getId(), 5);
        GroupInviteResponse invite = groupInviteService.createInvite(
            owner.getId(),
            group.id(),
            new CreateInviteRequest(24, 5)
        );
        groupInviteService.revokeInvite(owner.getId(), group.id(), invite.inviteCode());
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(joiner.getId(), new JoinGroupRequest(invite.inviteCode()))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertFalse(groupAccessService.isActiveMember(group.id(), joiner.getId()));

        GroupInvite persistedInvite = entityManager.find(GroupInvite.class, invite.id());
        assertTrue(persistedInvite.getIsRevoked());
        assertNotNull(persistedInvite.getRevokedAt());
        assertEquals(0, persistedInvite.getUsedCount());
    }

    @Test
    void alreadyActiveMemberShouldNotJoinTwiceAndUsedCountShouldNotIncrement() {
        User owner = persistTestUser("Owner");
        User joiner = persistTestUser("Joiner");

        GroupResponse group = createTestGroup(owner.getId(), 5);
        GroupInviteResponse invite = groupInviteService.createInvite(
            owner.getId(),
            group.id(),
            new CreateInviteRequest(24, 5)
        );

        groupInviteService.joinGroup(joiner.getId(), new JoinGroupRequest(invite.inviteCode()));
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(joiner.getId(), new JoinGroupRequest(invite.inviteCode()))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(2L, groupMemberRepository.countByGroupIdAndStatus(group.id(), GroupMemberStatus.ACTIVE));

        GroupInvite persistedInvite = entityManager.find(GroupInvite.class, invite.id());
        assertEquals(1, persistedInvite.getUsedCount());
    }

    @Test
    void groupCapacityShouldNotBeExceeded() {
        User owner = persistTestUser("Owner");
        User memberB = persistTestUser("Member B");
        User memberC = persistTestUser("Member C");

        GroupResponse group = createTestGroup(owner.getId(), 2);
        GroupInviteResponse invite = groupInviteService.createInvite(
            owner.getId(),
            group.id(),
            new CreateInviteRequest(24, 5)
        );

        groupInviteService.joinGroup(memberB.getId(), new JoinGroupRequest(invite.inviteCode()));
        entityManager.flush();
        entityManager.clear();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(memberC.getId(), new JoinGroupRequest(invite.inviteCode()))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertFalse(groupAccessService.isActiveMember(group.id(), memberC.getId()));
        assertEquals(2L, groupMemberRepository.countByGroupIdAndStatus(group.id(), GroupMemberStatus.ACTIVE));

        GroupInvite persistedInvite = entityManager.find(GroupInvite.class, invite.id());
        assertEquals(1, persistedInvite.getUsedCount());
    }

    private GroupResponse createTestGroup(UUID ownerId, int maxMembers) {
        CreateGroupRequest request = new CreateGroupRequest(
            "Invite Test Group",
            null,
            "Madrid",
            40.4168,
            -3.7038,
            null,
            null,
            null,
            LocalDate.now().plusDays(10),
            LocalDate.now().plusDays(14),
            LocalTime.of(9, 0),
            LocalTime.of(21, 0),
            "Europe/Madrid",
            Currency.EUR,
            maxMembers
        );
        return groupService.createGroup(ownerId, request);
    }

    private User persistTestUser(String fullName) {
        User user = new User();
        user.setEmail("invite-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed-password");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }
}