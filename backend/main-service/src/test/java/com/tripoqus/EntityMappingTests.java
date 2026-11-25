package com.tripoqus;

import com.tripoqus.entity.User;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.enums.UserStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class EntityMappingTests {

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void allEntitiesShouldBeRegistered() {

        assertEquals(
            19,
            entityManager.getMetamodel()
                .getEntities().size()
        );
    }

    @Test
    void shouldPersistAndReadUser() {

        User user = createTestUser();

        entityManager.persist(user);
        entityManager.flush();

        UUID userId = user.getId();

        assertNotNull(userId);

        entityManager.clear();

        User savedUser =
            entityManager.find(User.class, userId);

        assertNotNull(savedUser);
        assertEquals(user.getEmail(), savedUser.getEmail());
        assertEquals("Test User", savedUser.getFullName());
        assertEquals(UserStatus.ACTIVE, savedUser.getStatus());
        assertFalse(savedUser.getIsDeleted());
        assertNotNull(savedUser.getCreatedAt());
        assertNotNull(savedUser.getUpdatedAt());
    }

    @Test
    void shouldPersistAndReadGeographyAndJsonb() {

        GeometryFactory geometryFactory =
            new GeometryFactory(new PrecisionModel(), 4326);

        Place place = new Place();

        place.setName("Test Museum");
        place.setCategory("museum");

        place.setLocation(
            geometryFactory.createPoint(
                new Coordinate(32.8597, 39.9334)
            )
        );

        place.setOsmTags(
            Map.of(
                "tourism", "museum",
                "wheelchair", "yes"
            )
        );

        entityManager.persist(place);
        entityManager.flush();

        UUID placeId = place.getId();

        entityManager.clear();

        Place savedPlace =
            entityManager.find(Place.class, placeId);

        assertNotNull(savedPlace);

        assertEquals(
            4326,
            savedPlace.getLocation().getSRID()
        );

        assertEquals(
            32.8597,
            savedPlace.getLocation().getX(),
            0.000001
        );

        assertEquals(
            39.9334,
            savedPlace.getLocation().getY(),
            0.000001
        );

        assertEquals(
            "museum",
            savedPlace.getOsmTags().get("tourism")
        );

        assertEquals(
            "yes",
            savedPlace.getOsmTags().get("wheelchair")
        );
    }

    @Test
    void shouldPersistAndReadInetAddress() throws Exception {

        User user = createTestUser();

        entityManager.persist(user);

        RefreshToken token = new RefreshToken();

        token.setUser(user);
        token.setTokenHash(UUID.randomUUID().toString());
        token.setFamilyId(UUID.randomUUID());
        token.setIpAddress(
            InetAddress.getByName("192.0.2.10")
        );
        token.setExpiresAt(
            OffsetDateTime.now().plusDays(7)
        );

        entityManager.persist(token);
        entityManager.flush();

        UUID tokenId = token.getId();
        UUID userId = user.getId();

        entityManager.clear();

        RefreshToken savedToken =
            entityManager.find(RefreshToken.class, tokenId);

        assertNotNull(savedToken);

        assertEquals(
            "192.0.2.10",
            savedToken.getIpAddress().getHostAddress()
        );

        assertEquals(
            userId,
            savedToken.getUser().getId()
        );
    }

    @Test
    void shouldApplyDefaultAccommodationLocation() {

        User user = createTestUser();

        entityManager.persist(user);

        GeometryFactory geometryFactory =
            new GeometryFactory(new PrecisionModel(), 4326);

        Group group = new Group();

        group.setName("Test Trip");
        group.setDestinationName("Ankara");

        group.setDestinationCenter(
            geometryFactory.createPoint(
                new Coordinate(32.8597, 39.9334)
            )
        );

        group.setStartDate(LocalDate.now().plusDays(10));
        group.setEndDate(LocalDate.now().plusDays(13));
        group.setCreatedBy(user);

        group.setAccommodationLocation(null);

        entityManager.persist(group);
        entityManager.flush();

        UUID groupId = group.getId();

        entityManager.clear();

        Group savedGroup =
            entityManager.find(Group.class, groupId);

        assertNotNull(savedGroup);
        assertNotNull(savedGroup.getAccommodationLocation());

        assertTrue(
            savedGroup.getDestinationCenter().equalsExact(
                savedGroup.getAccommodationLocation()
            )
        );
    }

    private User createTestUser() {

        User user = new User();

        user.setEmail(
            "test-" + UUID.randomUUID() + "@example.com"
        );

        user.setFullName("Test User");
        user.setPasswordHash("test-password-hash");

        return user;
    }
}
