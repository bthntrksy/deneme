package com.tripoqus.service;

import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupInvite;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.GroupInviteRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.GroupInviteServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupInviteServiceTest {

    @Mock
    private GroupInviteRepository groupInviteRepository;

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserRepository userRepository;

    private GroupAccessService groupAccessService;
    private GroupInviteService groupInviteService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        groupInviteService = new GroupInviteServiceImpl(
            groupInviteRepository,
            groupRepository,
            groupMemberRepository,
            userRepository,
            groupAccessService
        );
    }

    @Test
    void createInviteShouldGenerateCodeWithDefaultTtlAndMaxUses() {
        UUID groupId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID inviteId = UUID.randomUUID();

        Group group = buildGroup(groupId, 10);
        User admin = buildUser(adminId, "Admin User");

        when(groupMemberRepository.existsActiveMembershipWithRole(
            groupId, adminId, GroupMemberRole.GROUP_ADMIN, GroupMemberStatus.ACTIVE
        )).thenReturn(true);
        when(groupRepository.findActiveById(groupId)).thenReturn(Optional.of(group));
        when(userRepository.findActiveById(adminId, UserStatus.ACTIVE)).thenReturn(Optional.of(admin));
        when(groupInviteRepository.existsByInviteCode(anyString())).thenReturn(false);
        when(groupInviteRepository.save(any(GroupInvite.class))).thenAnswer(invocation -> {
            GroupInvite saved = invocation.getArgument(0);
            saved.setId(inviteId);
            saved.setCreatedAt(OffsetDateTime.now());
            return saved;
        });

        OffsetDateTime beforeCall = OffsetDateTime.now();
        GroupInviteResponse response = groupInviteService.createInvite(adminId, groupId, new CreateInviteRequest(null, null));
        OffsetDateTime afterCall = OffsetDateTime.now();

        assertEquals(inviteId, response.id());
        assertEquals(groupId, response.groupId());
        assertEquals(adminId, response.createdByUserId());
        assertNotNull(response.inviteCode());
        assertEquals(16, response.inviteCode().length());
        assertEquals(15, response.maxUses());
        assertEquals(0, response.usedCount());
        assertFalse(response.isRevoked());
        assertTrue(!response.expiresAt().isBefore(beforeCall.plusHours(48).minusSeconds(2)));
        assertTrue(!response.expiresAt().isAfter(afterCall.plusHours(48).plusSeconds(2)));
    }

    @Test
    void createInviteShouldRejectNonAdmin() {
        UUID groupId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembershipWithRole(
            groupId, memberId, GroupMemberRole.GROUP_ADMIN, GroupMemberStatus.ACTIVE
        )).thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.createInvite(memberId, groupId, new CreateInviteRequest(24, 5))
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(groupInviteRepository);
    }

    @Test
    void revokeInviteShouldLockGroupThenInviteAndMarkRevoked() {
        UUID groupId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String code = "VALIDCODE1234567";

        Group group = buildGroup(groupId, 10);
        User admin = buildUser(adminId, "Admin User");
        GroupInvite invite = buildInvite(group, admin, code, 5, 0, OffsetDateTime.now().plusHours(24), false);

        when(groupMemberRepository.existsActiveMembershipWithRole(
            groupId, adminId, GroupMemberRole.GROUP_ADMIN, GroupMemberStatus.ACTIVE
        )).thenReturn(true);
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));
        when(groupInviteRepository.save(any(GroupInvite.class))).thenAnswer(invocation -> invocation.getArgument(0));

        groupInviteService.revokeInvite(adminId, groupId, code);

        assertTrue(invite.getIsRevoked());
        assertNotNull(invite.getRevokedAt());

        InOrder inOrder = inOrder(groupRepository, groupInviteRepository);
        inOrder.verify(groupRepository).findActiveByIdForUpdate(groupId);
        inOrder.verify(groupInviteRepository).findByGroupIdAndInviteCodeForUpdate(groupId, code);
        inOrder.verify(groupInviteRepository).save(invite);
    }

    @Test
    void joinGroupShouldAddMemberAndIncrementUsedCount() {
        UUID groupId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID joinerId = UUID.randomUUID();
        UUID newMemberId = UUID.randomUUID();
        String code = "JOINCODE12345678";

        Group group = buildGroup(groupId, 5);
        User admin = buildUser(adminId, "Admin User");
        User joiner = buildUser(joinerId, "Joiner User");
        GroupInvite invite = buildInvite(group, admin, code, 5, 0, OffsetDateTime.now().plusHours(48), false);

        when(userRepository.findActiveById(joinerId, UserStatus.ACTIVE)).thenReturn(Optional.of(joiner));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));
        when(groupMemberRepository.findByGroupIdAndUserId(groupId, joinerId)).thenReturn(Optional.empty());
        when(groupMemberRepository.countByGroupIdAndStatus(groupId, GroupMemberStatus.ACTIVE)).thenReturn(1L);
        when(groupMemberRepository.save(any(GroupMember.class))).thenAnswer(invocation -> {
            GroupMember gm = invocation.getArgument(0);
            gm.setId(newMemberId);
            return gm;
        });
        when(groupInviteRepository.save(any(GroupInvite.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GroupMemberResponse response = groupInviteService.joinGroup(joinerId, new JoinGroupRequest(code));

        assertEquals(newMemberId, response.memberId());
        assertEquals(joinerId, response.userId());
        assertEquals(GroupMemberRole.MEMBER, response.role());
        assertEquals(GroupMemberStatus.ACTIVE, response.status());
        assertEquals(1, invite.getUsedCount());

        InOrder inOrder = inOrder(groupRepository, groupInviteRepository);
        inOrder.verify(groupRepository).findActiveByIdForUpdate(groupId);
        inOrder.verify(groupInviteRepository).findByGroupIdAndInviteCodeForUpdate(groupId, code);
    }

    @Test
    void joinGroupShouldRejectExpiredInvite() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String code = "EXPIREDCODE12345";

        Group group = buildGroup(groupId, 5);
        User user = buildUser(userId, "Joiner");
        GroupInvite invite = buildInvite(group, user, code, 5, 0, OffsetDateTime.now().minusMinutes(1), false);

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(user));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(userId, new JoinGroupRequest(code))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals(0, invite.getUsedCount());
        verify(groupMemberRepository, never()).save(any());
        verify(groupInviteRepository, never()).save(any());
    }

    @Test
    void joinGroupShouldRejectRevokedInvite() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String code = "REVOKEDCODE12345";

        Group group = buildGroup(groupId, 5);
        User user = buildUser(userId, "Joiner");
        GroupInvite invite = buildInvite(group, user, code, 5, 0, OffsetDateTime.now().plusHours(10), true);

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(user));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(userId, new JoinGroupRequest(code))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(groupMemberRepository, never()).save(any());
        verify(groupInviteRepository, never()).save(any());
    }

    @Test
    void joinGroupShouldRejectExhaustedInvite() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String code = "MAXUSEDCODE12345";

        Group group = buildGroup(groupId, 5);
        User user = buildUser(userId, "Joiner");
        GroupInvite invite = buildInvite(group, user, code, 2, 2, OffsetDateTime.now().plusHours(10), false);

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(user));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(userId, new JoinGroupRequest(code))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(groupMemberRepository, never()).save(any());
        verify(groupInviteRepository, never()).save(any());
    }

    @Test
    void joinGroupShouldRejectAlreadyActiveMemberWithoutIncrementingUsedCount() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String code = "ACTIVEUSER123456";

        Group group = buildGroup(groupId, 5);
        User user = buildUser(userId, "Already Member");
        GroupInvite invite = buildInvite(group, user, code, 5, 1, OffsetDateTime.now().plusHours(10), false);

        GroupMember existing = new GroupMember();
        existing.setId(UUID.randomUUID());
        existing.setGroup(group);
        existing.setUser(user);
        existing.setRole(GroupMemberRole.MEMBER);
        existing.setStatus(GroupMemberStatus.ACTIVE);

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(user));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));
        when(groupMemberRepository.findByGroupIdAndUserId(groupId, userId)).thenReturn(Optional.of(existing));

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(userId, new JoinGroupRequest(code))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(1, invite.getUsedCount());
        verify(groupMemberRepository, never()).save(any());
        verify(groupInviteRepository, never()).save(any());
    }

    @Test
    void joinGroupShouldRejectWhenGroupCapacityIsFull() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String code = "FULLGROUP1234567";

        Group group = buildGroup(groupId, 2);
        User user = buildUser(userId, "Late Joiner");
        GroupInvite invite = buildInvite(group, user, code, 5, 1, OffsetDateTime.now().plusHours(10), false);

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(user));
        when(groupInviteRepository.findGroupIdByInviteCode(code)).thenReturn(Optional.of(groupId));
        when(groupRepository.findActiveByIdForUpdate(groupId)).thenReturn(Optional.of(group));
        when(groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, code)).thenReturn(Optional.of(invite));
        when(groupMemberRepository.findByGroupIdAndUserId(groupId, userId)).thenReturn(Optional.empty());
        when(groupMemberRepository.countByGroupIdAndStatus(groupId, GroupMemberStatus.ACTIVE)).thenReturn(2L);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupInviteService.joinGroup(userId, new JoinGroupRequest(code))
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(1, invite.getUsedCount());
        verify(groupMemberRepository, never()).save(any());
        verify(groupInviteRepository, never()).save(any());
    }

    private User buildUser(UUID id, String fullName) {
        User user = new User();
        user.setId(id);
        user.setEmail("user-" + id + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed");
        user.setStatus(UserStatus.ACTIVE);
        user.setIsDeleted(false);
        return user;
    }

    private Group buildGroup(UUID id, int maxMembers) {
        Group group = new Group();
        group.setId(id);
        group.setName("Test Group");
        group.setMaxMembers(maxMembers);
        return group;
    }

    private GroupInvite buildInvite(
        Group group,
        User creator,
        String code,
        int maxUses,
        int usedCount,
        OffsetDateTime expiresAt,
        boolean revoked
    ) {
        GroupInvite invite = new GroupInvite();
        invite.setId(UUID.randomUUID());
        invite.setGroup(group);
        invite.setCreatedBy(creator);
        invite.setInviteCode(code);
        invite.setMaxUses(maxUses);
        invite.setUsedCount(usedCount);
        invite.setExpiresAt(expiresAt);
        invite.setIsRevoked(revoked);
        invite.setCreatedAt(OffsetDateTime.now());
        return invite;
    }
}