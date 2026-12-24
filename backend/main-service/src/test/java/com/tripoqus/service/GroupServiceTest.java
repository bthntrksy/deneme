package com.tripoqus.service;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.tripoqus.service.impl.GroupAccessServiceImpl;
import com.tripoqus.service.impl.GroupServiceImpl;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserRepository userRepository;

    private GroupAccessService groupAccessService;
    private GroupService groupService;

    @BeforeEach
    void setUp() {
        groupAccessService = new GroupAccessServiceImpl(groupMemberRepository);
        groupService = new GroupServiceImpl(
            groupRepository,
            groupMemberRepository,
            userRepository,
            groupAccessService
        );
    }

    @Test
    void createGroupShouldPersistGroupWithPlanningStatusAndAdminMember() {
        UUID userId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        User creator = buildUser(userId, "Batuhan Turksoy");
        CreateGroupRequest request = new CreateGroupRequest(
            "Spain Road Trip",
            "Summer holiday",
            "Seville",
            37.3891,
            -5.9845,
            null,
            null,
            null,
            LocalDate.of(2026, 9, 2),
            LocalDate.of(2026, 9, 15),
            LocalTime.of(9, 30),
            LocalTime.of(21, 30),
            "Europe/Madrid",
            Currency.EUR,
            5
        );

        when(userRepository.findActiveById(userId, UserStatus.ACTIVE)).thenReturn(Optional.of(creator));
        when(groupRepository.save(any(Group.class))).thenAnswer(invocation -> {
            Group g = invocation.getArgument(0);
            g.setId(groupId);
            g.setCreatedAt(OffsetDateTime.now());
            return g;
        });
        when(groupMemberRepository.save(any(GroupMember.class))).thenAnswer(invocation -> {
            GroupMember gm = invocation.getArgument(0);
            gm.setId(memberId);
            gm.setJoinedAt(OffsetDateTime.now());
            return gm;
        });

        GroupResponse response = groupService.createGroup(userId, request);

        ArgumentCaptor<Group> groupCaptor = ArgumentCaptor.forClass(Group.class);
        verify(groupRepository).save(groupCaptor.capture());
        Group savedGroup = groupCaptor.getValue();

        assertEquals(GroupStatus.PLANNING, savedGroup.getStatus());
        assertEquals(0, savedGroup.getCurrentRouteVersion());
        assertEquals(4326, savedGroup.getDestinationCenter().getSRID());
        assertEquals(-5.9845, savedGroup.getDestinationCenter().getX(), 0.000001);
        assertEquals(37.3891, savedGroup.getDestinationCenter().getY(), 0.000001);
        assertNull(savedGroup.getAccommodationLocation());

        ArgumentCaptor<GroupMember> memberCaptor = ArgumentCaptor.forClass(GroupMember.class);
        verify(groupMemberRepository).save(memberCaptor.capture());
        GroupMember savedMember = memberCaptor.getValue();
        assertEquals(GroupMemberRole.GROUP_ADMIN, savedMember.getRole());
        assertEquals(GroupMemberStatus.ACTIVE, savedMember.getStatus());
        assertEquals(userId, savedMember.getUser().getId());

        assertEquals(groupId, response.id());
        assertEquals(GroupStatus.PLANNING, response.status());
        assertEquals(0, response.currentRouteVersion());
        assertEquals(Currency.EUR, response.baseCurrency());
        assertEquals(1, response.members().size());
        assertEquals(GroupMemberRole.GROUP_ADMIN, response.members().get(0).role());
        assertEquals(37.3891, response.accommodationLatitude(), 0.000001);
        assertEquals(-5.9845, response.accommodationLongitude(), 0.000001);
    }

    @Test
    void createGroupShouldRejectEndDateBeforeStartDate() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Invalid Dates",
            null,
            "Ankara",
            39.9334,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 10),
            LocalDate.of(2026, 10, 5),
            null,
            null,
            "Europe/Istanbul",
            Currency.TRY,
            10
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupRepository, groupMemberRepository);
    }
    
    @Test
    void createGroupShouldRejectTripDurationExceeding14Days() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Too Long Trip",
            null,
            "Ankara",
            39.9334,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 1),
            LocalDate.of(2026, 10, 15),
            null,
            null,
            "Europe/Istanbul",
            Currency.TRY,
            10
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupRepository, groupMemberRepository);
    }

    @Test
    void createGroupShouldRejectDailyEndTimeBeforeDailyStartTime() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Invalid Hours",
            null,
            "Ankara",
            39.9334,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 10, 10),
            LocalTime.of(21, 0),
            LocalTime.of(9, 0),
            "Europe/Istanbul",
            Currency.TRY,
            10
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(groupRepository, groupMemberRepository);
    }

    @Test
    void createGroupShouldRejectInvalidTimezone() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Invalid TZ",
            null,
            "Ankara",
            39.9334,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 10, 10),
            null,
            null,
            "Invalid/Zone",
            Currency.TRY,
            10
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void createGroupShouldRejectOutOfRangeMaxMembers() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Too Large",
            null,
            "Ankara",
            39.9334,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 10, 10),
            null,
            null,
            "Europe/Istanbul",
            Currency.TRY,
            16
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void createGroupShouldRejectInvalidCoordinates() {
        CreateGroupRequest request = new CreateGroupRequest(
            "Bad Coords",
            null,
            "Nowhere",
            95.0,
            32.8597,
            null,
            null,
            null,
            LocalDate.of(2026, 10, 5),
            LocalDate.of(2026, 10, 10),
            null,
            null,
            "Europe/Istanbul",
            Currency.TRY,
            5
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.createGroup(UUID.randomUUID(), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void getUserGroupsShouldReturnActiveGroupsOfUser() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        User user = buildUser(userId, "Member User");
        Group group = buildGroup(groupId, user);
        GroupMember member = buildMember(group, user, GroupMemberRole.GROUP_ADMIN);

        when(groupMemberRepository.findAllByUserIdAndStatusWithGroup(userId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(member));
        when(groupMemberRepository.findAllByGroupIdInAndStatusWithUser(List.of(groupId), GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(member));

        List<GroupResponse> groups = groupService.getUserGroups(userId);

        assertEquals(1, groups.size());
        assertEquals(groupId, groups.get(0).id());
        assertEquals("Ankara Trip", groups.get(0).name());
        assertEquals(1, groups.get(0).members().size());
    }

    @Test
    void getGroupDetailShouldThrowForbiddenForNonMember() {
        UUID groupId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembership(groupId, strangerId, GroupMemberStatus.ACTIVE))
            .thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupService.getGroupDetail(strangerId, groupId)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(groupRepository);
    }

    @Test
    void getGroupDetailShouldReturnGroupAndActiveMembersForActiveMember() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        User user = buildUser(userId, "Member User");
        Group group = buildGroup(groupId, user);
        GroupMember member = buildMember(group, user, GroupMemberRole.GROUP_ADMIN);

        when(groupMemberRepository.existsActiveMembership(groupId, userId, GroupMemberStatus.ACTIVE))
            .thenReturn(true);
        when(groupRepository.findActiveById(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findAllByGroupIdAndStatusWithUser(groupId, GroupMemberStatus.ACTIVE))
            .thenReturn(List.of(member));

        GroupResponse response = groupService.getGroupDetail(userId, groupId);

        assertEquals(groupId, response.id());
        assertEquals("Ankara Trip", response.name());
        assertEquals(1, response.members().size());
        assertEquals(userId, response.members().get(0).userId());
    }

    @Test
    void requireAdminShouldRejectNonAdmin() {
        UUID groupId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        when(groupMemberRepository.existsActiveMembershipWithRole(
            groupId,
            memberId,
            GroupMemberRole.GROUP_ADMIN,
            GroupMemberStatus.ACTIVE
        )).thenReturn(false);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> groupAccessService.requireAdmin(groupId, memberId)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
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

    private Group buildGroup(UUID id, User creator) {
        GeometryFactory factory = new GeometryFactory(new PrecisionModel(), 4326);
        Group group = new Group();
        group.setId(id);
        group.setName("Ankara Trip");
        group.setDestinationName("Ankara");
        group.setDestinationCenter(factory.createPoint(new Coordinate(32.8597, 39.9334)));
        group.setStartDate(LocalDate.of(2026, 11, 1));
        group.setEndDate(LocalDate.of(2026, 11, 5));
        group.setDailyStartTime(LocalTime.of(9, 0));
        group.setDailyEndTime(LocalTime.of(21, 0));
        group.setTimezone("Europe/Istanbul");
        group.setBaseCurrency(Currency.TRY);
        group.setMaxMembers(10);
        group.setCurrentRouteVersion(0);
        group.setStatus(GroupStatus.PLANNING);
        group.setCreatedBy(creator);
        group.setCreatedAt(OffsetDateTime.now());
        return group;
    }

    private GroupMember buildMember(Group group, User user, GroupMemberRole role) {
        GroupMember member = new GroupMember();
        member.setId(UUID.randomUUID());
        member.setGroup(group);
        member.setUser(user);
        member.setRole(role);
        member.setStatus(GroupMemberStatus.ACTIVE);
        member.setJoinedAt(OffsetDateTime.now());
        return member;
    }
}