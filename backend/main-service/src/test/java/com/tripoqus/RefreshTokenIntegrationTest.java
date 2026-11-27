package com.tripoqus;

import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.LogoutRequest;
import com.tripoqus.dto.request.RefreshTokenRequest;
import com.tripoqus.dto.request.RegisterRequest;
import com.tripoqus.dto.response.AuthResponse;
import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.security.RefreshTokenGenerator;
import com.tripoqus.service.AuthenticationService;
import com.tripoqus.service.JwtService;
import com.tripoqus.service.TokenBlacklistService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RefreshTokenIntegrationTest {

    private static final String PASSWORD = "correct-horse-battery-staple";

    @Autowired
    private AuthenticationService authenticationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RefreshTokenGenerator refreshTokenGenerator;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TokenBlacklistService tokenBlacklistService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID userId;
    private String email;

    private AuthResponse initialSession;
    private UUID familyId;

    private final Set<UUID> sessionIds = new HashSet<>();

    @BeforeEach
    void setUp() {

        email = "refresh-" + UUID.randomUUID() + "@example.com";

        var user = authenticationService.register(
                new RegisterRequest(
                        "Refresh Test User",
                        email,
                        PASSWORD
                )
        );

        userId = user.id();

        initialSession = login();

        familyId = getFamilyId(initialSession);
    }

    @AfterEach
    void cleanUp() {

        for (UUID sessionId : sessionIds) {
            redisTemplate.delete("auth:revoked:sid:" + sessionId);
        }

        if (userId != null) {
            userRepository.deleteById(userId);
        }
    }

    // =============================================
    // SUCCESSFUL ROTATION
    // =============================================

    @Test
    void shouldRotateRefreshTokenSuccessfully() {

        AuthResponse refreshed = refresh(initialSession.refreshToken());

        assertNotEquals(
                initialSession.refreshToken(),
                refreshed.refreshToken()
        );

        assertNotEquals(
                initialSession.accessToken(),
                refreshed.accessToken()
        );

        assertEquals(familyId, getFamilyId(refreshed));

        RefreshToken oldToken = findToken(initialSession.refreshToken());
        RefreshToken newToken = findToken(refreshed.refreshToken());

        assertTrue(oldToken.getIsRevoked());
        assertNotNull(oldToken.getRevokedAt());

        assertFalse(newToken.getIsRevoked());

        UUID replacementId = jdbcTemplate.queryForObject(
                """
                SELECT replaced_by_token_id
                FROM refresh_tokens
                WHERE id = ?
                """,
                UUID.class,
                oldToken.getId()
        );

        assertEquals(newToken.getId(), replacementId);

        assertEquals(oldToken.getFamilyId(), newToken.getFamilyId());

        assertTrue(isSessionActive(familyId));

        assertEquals(
                1,
                refreshTokenRepository
                        .findUnrevokedByUserIdAndFamilyId(userId, familyId)
                        .size()
        );
    }

    // =============================================
    // REUSE DETECTION
    // =============================================

    @Test
    void shouldRevokeFamilyWhenOldTokenIsReused() {

        AuthResponse independentSession = login();

        UUID independentFamilyId = getFamilyId(independentSession);

        AuthResponse refreshed = refresh(initialSession.refreshToken());

        assertRefreshRejected(initialSession.refreshToken());

        // Verify that revocation was committed despite 401
        RefreshToken latestToken = findToken(refreshed.refreshToken());

        assertTrue(latestToken.getIsRevoked());

        assertFalse(isSessionActive(familyId));

        assertTrue(
                refreshTokenRepository
                        .findUnrevokedByUserIdAndFamilyId(userId, familyId)
                        .isEmpty()
        );

        UUID accessTokenId = UUID.fromString(
                jwtService.decodeAccessToken(refreshed.accessToken()).getId()
        );

        assertTrue(tokenBlacklistService.isRevoked(accessTokenId, familyId));

        // The other device must remain logged in
        assertTrue(isSessionActive(independentFamilyId));

        assertRefreshRejected(refreshed.refreshToken());

        // PostgreSQL must still protect the revoked session
        // even if the Redis entry disappears
        redisTemplate.delete("auth:revoked:sid:" + familyId);

        assertFalse(isSessionActive(familyId));
    }

    // =============================================
    // EXPIRED TOKEN
    // =============================================

    @Test
    void shouldRejectExpiredRefreshToken() {

        String tokenHash = refreshTokenGenerator.hash(
                initialSession.refreshToken()
        );

        jdbcTemplate.update(
                """
                UPDATE refresh_tokens
                SET expires_at = ?
                WHERE token_hash = ?
                """,
                OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                tokenHash
        );

        assertRefreshRejected(initialSession.refreshToken());

        assertFalse(isSessionActive(familyId));
    }

    // =============================================
    // UNKNOWN TOKEN
    // =============================================

    @Test
    void shouldRejectUnknownRefreshToken() {

        assertRefreshRejected(refreshTokenGenerator.generate());

        assertTrue(isSessionActive(familyId));
    }

    // =============================================
    // CONCURRENT ROTATION
    // =============================================

    @Test
    void shouldPreventConcurrentRefreshTokenReuse() throws Exception {

        var executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> task = () -> {

            ready.countDown();

            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Concurrent test start timed out"
                );
            }

            try {
                refresh(initialSession.refreshToken());
                return true;
            } catch (ResponseStatusException ex) {
                assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
                return false;
            }
        };

        try {

            var first = executor.submit(task);
            var second = executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            boolean firstSucceeded = first.get(30, TimeUnit.SECONDS);
            boolean secondSucceeded = second.get(30, TimeUnit.SECONDS);

            // Exactly one request successfully rotated the token
            assertNotEquals(firstSucceeded, secondSucceeded);

            // The second request detected reuse and revoked the family
            assertFalse(isSessionActive(familyId));

            assertTrue(
                    refreshTokenRepository
                            .findUnrevokedByUserIdAndFamilyId(userId, familyId)
                            .isEmpty()
            );

        } finally {

            start.countDown();

            executor.shutdownNow();

            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
        }
    }

    // =============================================
    // LOGOUT
    // =============================================

    @Test
    void shouldLogoutAndRevokeEntireSession() {

        AuthResponse refreshed = refresh(initialSession.refreshToken());

        logout(refreshed, refreshed.refreshToken());

        RefreshToken savedToken = findToken(refreshed.refreshToken());

        assertTrue(savedToken.getIsRevoked());
        assertNotNull(savedToken.getRevokedAt());

        assertFalse(isSessionActive(familyId));

        assertTrue(
                refreshTokenRepository
                        .findUnrevokedByUserIdAndFamilyId(userId, familyId)
                        .isEmpty()
        );

        UUID firstAccessTokenId = UUID.fromString(
                jwtService.decodeAccessToken(initialSession.accessToken()).getId()
        );

        UUID secondAccessTokenId = UUID.fromString(
                jwtService.decodeAccessToken(refreshed.accessToken()).getId()
        );

        assertTrue(
                tokenBlacklistService.isRevoked(firstAccessTokenId, familyId)
        );

        assertTrue(
                tokenBlacklistService.isRevoked(secondAccessTokenId, familyId)
        );

        assertRefreshRejected(refreshed.refreshToken());
    }

    @Test
    void shouldNotRevokeIndependentSessionOnLogout() {

        AuthResponse independentSession = login();

        UUID independentFamilyId = getFamilyId(independentSession);

        logout(initialSession, initialSession.refreshToken());

        assertFalse(isSessionActive(familyId));

        assertTrue(isSessionActive(independentFamilyId));

        UUID independentAccessTokenId = UUID.fromString(
                jwtService.decodeAccessToken(
                        independentSession.accessToken()
                ).getId()
        );

        assertFalse(
                tokenBlacklistService.isRevoked(
                        independentAccessTokenId,
                        independentFamilyId
                )
        );

        assertNotNull(
                refresh(independentSession.refreshToken()).accessToken()
        );
    }

    @Test
    void shouldRejectLogoutWithDifferentSessionToken() {

        AuthResponse independentSession = login();

        UUID independentFamilyId = getFamilyId(independentSession);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> logout(initialSession, independentSession.refreshToken())
        );

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatusCode());

        assertTrue(isSessionActive(familyId));
        assertTrue(isSessionActive(independentFamilyId));
    }

    @Test
    void shouldRejectLogoutWithUnknownRefreshToken() {

        String unknownToken = refreshTokenGenerator.generate();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> logout(initialSession, unknownToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatusCode());

        assertTrue(isSessionActive(familyId));
    }

    @Test
    void shouldAllowLogoutWithPreviouslyRotatedToken() {

        AuthResponse refreshed = refresh(initialSession.refreshToken());

        logout(refreshed, initialSession.refreshToken());

        assertFalse(isSessionActive(familyId));

        assertTrue(findToken(refreshed.refreshToken()).getIsRevoked());

        assertRefreshRejected(refreshed.refreshToken());
    }

    @Test
    void shouldKeepSessionRevokedWithoutRedisEntry() {

        logout(initialSession, initialSession.refreshToken());

        redisTemplate.delete("auth:revoked:sid:" + familyId);

        UUID accessTokenId = UUID.fromString(
                jwtService.decodeAccessToken(initialSession.accessToken()).getId()
        );

        assertFalse(tokenBlacklistService.isRevoked(accessTokenId, familyId));

        assertFalse(isSessionActive(familyId));

        assertRefreshRejected(initialSession.refreshToken());
    }

    // =============================================
    // HELPERS
    // =============================================

    private AuthResponse login() {

        AuthResponse response = authenticationService.login(
                new LoginRequest(email, PASSWORD),
                "Integration Test Device",
                null
        );

        sessionIds.add(getFamilyId(response));

        return response;
    }

    private AuthResponse refresh(String rawToken) {

        return authenticationService.refresh(
                new RefreshTokenRequest(rawToken),
                "Integration Test Device",
                null
        );
    }

    private void logout(AuthResponse session, String rawRefreshToken) {

        var jwt = jwtService.decodeAccessToken(session.accessToken());

        UUID actorUserId = UUID.fromString(jwt.getSubject());
        UUID sessionId = UUID.fromString(jwt.getClaimAsString("sid"));

        authenticationService.logout(
                new LogoutRequest(rawRefreshToken),
                actorUserId,
                sessionId
        );
    }

    private void assertRefreshRejected(String rawToken) {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> refresh(rawToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatusCode());
    }

    private RefreshToken findToken(String rawToken) {

        return refreshTokenRepository
                .findByTokenHash(refreshTokenGenerator.hash(rawToken))
                .orElseThrow();
    }

    private UUID getFamilyId(AuthResponse response) {

        return UUID.fromString(
                jwtService.decodeAccessToken(response.accessToken())
                        .getClaimAsString("sid")
        );
    }

    private boolean isSessionActive(UUID sessionId) {

        return refreshTokenRepository.existsActiveSession(
                userId,
                sessionId,
                OffsetDateTime.now(ZoneOffset.UTC),
                UserStatus.ACTIVE
        );
    }
}