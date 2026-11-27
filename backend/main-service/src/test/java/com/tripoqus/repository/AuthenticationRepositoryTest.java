
package com.tripoqus.repository;

import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class AuthenticationRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void shouldFindUserByEmail() {

        User user = createUser();

        entityManager.flush();
        entityManager.clear();

        assertTrue(
            userRepository.existsByEmail(user.getEmail())
        );

        User foundUser = userRepository
                .findByEmail(user.getEmail())
                .orElseThrow();

        assertEquals(user.getId(), foundUser.getId());

        assertFalse(
            userRepository.existsByEmail(
                UUID.randomUUID() + "@example.com"
            )
        );
    }

    @Test
    void shouldFindUserForUpdate() {

        User user = createUser();

        entityManager.flush();
        entityManager.clear();

        User foundUser = userRepository
                .findByIdForUpdate(user.getId())
                .orElseThrow();

        assertEquals(user.getId(), foundUser.getId());
        assertEquals(UserStatus.ACTIVE, foundUser.getStatus());
    }

    @Test
    void shouldFindPreviouslyRevokedToken() {

        User user = createUser();

        RefreshToken token = createToken(
                user,
                UUID.randomUUID(),
                true
        );

        entityManager.flush();
        entityManager.clear();

        RefreshToken foundToken = refreshTokenRepository
                .findByTokenHash(token.getTokenHash())
                .orElseThrow();

        assertTrue(foundToken.getIsRevoked());
        assertNotNull(foundToken.getRevokedAt());

        UUID userId = refreshTokenRepository
                .findUserIdByTokenHash(token.getTokenHash())
                .orElseThrow();

        assertEquals(user.getId(), userId);
    }

    @Test
    void shouldFindOnlyUnrevokedTokensOfRequestedFamily() {

        User user = createUser();
        User anotherUser = createUser();

        UUID familyId = UUID.randomUUID();

        createToken(user, familyId, true);

        RefreshToken activeToken =
                createToken(user, familyId, false);

        createToken(user, UUID.randomUUID(), false);

        createToken(anotherUser, familyId, false);

        entityManager.flush();
        entityManager.clear();

        var tokens = refreshTokenRepository
                .findUnrevokedByUserIdAndFamilyId(
                        user.getId(),
                        familyId
                );

        assertEquals(1, tokens.size());
        assertEquals(
                activeToken.getId(),
                tokens.get(0).getId()
        );

        assertFalse(tokens.get(0).getIsRevoked());
    }

    private User createUser() {

        User user = new User();

        user.setEmail(
            "test-" + UUID.randomUUID() + "@example.com"
        );

        user.setFullName("Test User");
        user.setPasswordHash("test-password-hash");
        user.setStatus(UserStatus.ACTIVE);

        return userRepository.save(user);
    }

    private RefreshToken createToken(
            User user,
            UUID familyId,
            boolean revoked) {

        RefreshToken token = new RefreshToken();

        token.setUser(user);
        token.setFamilyId(familyId);
        token.setTokenHash(UUID.randomUUID().toString());
        token.setExpiresAt(
                OffsetDateTime.now().plusDays(7)
        );

        token.setIsRevoked(revoked);

        if (revoked) {
            token.setRevokedAt(OffsetDateTime.now());
        }

        return refreshTokenRepository.save(token);
    }
}
