package com.tripoqus;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.service.GroupAccessService;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class GroupManagementIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupAccessService groupAccessService;

    @Test
    void createGroupShouldCreateAdminMembershipAndApplyDefaultAccommodationTrigger() {
        User creator = persistTestUser("Creator User");

        CreateGroupRequest request = new CreateGroupRequest(
            "Barcelona Trip",
            "Group holiday",
            "Barcelona",
            41.3874,
            2.1686,
            null,
            null,
            null,
            LocalDate.now().plusDays(10),
            LocalDate.now().plusDays(15),
            LocalTime.of(9, 0),
            LocalTime.of(21, 0),
            "Europe/Madrid",
            Currency.EUR,
            8
        );

        GroupResponse created = groupService.createGroup(creator.getId(), request);
        entityManager.flush();
        entityManager.clear();

        Group persistedGroup = entityManager.find(Group.class, created.id());
        assertNotNull(persistedGroup);
        assertEquals(GroupStatus.PLANNING, persistedGroup.getStatus());
        assertEquals(0, persistedGroup.getCurrentRouteVersion());
        assertEquals(4326, persistedGroup.getDestinationCenter().getSRID());
        assertEquals(2.1686, persistedGroup.getDestinationCenter().getX(), 0.000001);
        assertEquals(41.3874, persistedGroup.getDestinationCenter().getY(), 0.000001);
        assertNotNull(persistedGroup.getAccommodationLocation());
        assertTrue(persistedGroup.getDestinationCenter().equalsExact(persistedGroup.getAccommodationLocation()));

        assertTrue(groupAccessService.isActiveMember(created.id(), creator.getId()));
        assertDoesNotThrow(() -> groupAccessService.requireActiveMember(created.id(), creator.getId()));
        assertDoesNotThrow(() -> groupAccessService.requireAdmin(created.id(), creator.getId()));

        List<GroupResponse> userGroups = groupService.getUserGroups(creator.getId());
        assertEquals(1, userGroups.size());
        assertEquals(created.id(), userGroups.get(0).id());
        assertEquals(1, userGroups.get(0).members().size());
        assertEquals(GroupMemberRole.GROUP_ADMIN, userGroups.get(0).members().get(0).role());
        assertEquals(GroupMemberStatus.ACTIVE, userGroups.get(0).members().get(0).status());
    }

    @Test
    void unauthorizedUserShouldNotAccessAnotherUsersGroup() {
        User owner = persistTestUser("Owner User");
        User outsider = persistTestUser("Outsider User");

        CreateGroupRequest request = new CreateGroupRequest(
            "Private Trip",
            null,
            "Rome",
            41.9028,
            12.4964,
            "Hotel Roma",
            41.9009,
            12.4833,
            LocalDate.now().plusDays(20),
            LocalDate.now().plusDays(24),
            null,
            null,
            "Europe/Rome",
            Currency.EUR,
            6
        );

        GroupResponse created = groupService.createGroup(owner.getId(), request);
        entityManager.flush();
        entityManager.clear();

        assertFalse(groupAccessService.isActiveMember(created.id(), outsider.getId()));
        assertTrue(groupService.getUserGroups(outsider.getId()).isEmpty());

        ResponseStatusException detailEx = assertThrows(
            ResponseStatusException.class,
            () -> groupService.getGroupDetail(outsider.getId(), created.id())
        );
        assertEquals(HttpStatus.FORBIDDEN, detailEx.getStatusCode());

        ResponseStatusException memberEx = assertThrows(
            ResponseStatusException.class,
            () -> groupAccessService.requireActiveMember(created.id(), outsider.getId())
        );
        assertEquals(HttpStatus.FORBIDDEN, memberEx.getStatusCode());

        ResponseStatusException adminEx = assertThrows(
            ResponseStatusException.class,
            () -> groupAccessService.requireAdmin(created.id(), outsider.getId())
        );
        assertEquals(HttpStatus.FORBIDDEN, adminEx.getStatusCode());

        GroupResponse detailForOwner = groupService.getGroupDetail(owner.getId(), created.id());
        assertEquals(created.id(), detailForOwner.id());
        assertEquals("Hotel Roma", detailForOwner.accommodationName());
        assertEquals(41.9009, detailForOwner.accommodationLatitude(), 0.000001);
        assertEquals(12.4833, detailForOwner.accommodationLongitude(), 0.000001);
    }

    private User persistTestUser(String fullName) {
        User user = new User();
        user.setEmail("test-" + UUID.randomUUID() + "@example.com");
        user.setFullName(fullName);
        user.setPasswordHash("hashed-password");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }
}