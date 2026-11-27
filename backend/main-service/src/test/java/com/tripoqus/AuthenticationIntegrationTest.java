
package com.tripoqus;

import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.RegisterRequest;

import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.repository.UserRepository;

import com.tripoqus.security.RefreshTokenGenerator;
import com.tripoqus.service.AuthenticationService;
import com.tripoqus.service.JwtService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class AuthenticationIntegrationTest {

    private static final String PASSWORD =
            "correct-horse-battery-staple";

    @Autowired
    private AuthenticationService authenticationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private RefreshTokenGenerator refreshTokenGenerator;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void shouldRegisterAndLoginSuccessfully()
            throws Exception {

        String email = randomEmail();

        var registered = authenticationService.register(
                new RegisterRequest(
                        "Test User",
                        email.toUpperCase(Locale.ROOT),
                        PASSWORD
                )
        );

        entityManager.flush();
        entityManager.clear();

        User savedUser = userRepository
                .findById(registered.id())
                .orElseThrow();

        assertEquals(email, savedUser.getEmail());

        assertNotEquals(
                PASSWORD,
                savedUser.getPasswordHash()
        );

        assertTrue(passwordEncoder.matches(
                PASSWORD,
                savedUser.getPasswordHash()
        ));

        entityManager.clear();

        var authResponse = authenticationService.login(
                new LoginRequest(email, PASSWORD),
                "Integration Test Device",
                InetAddress.getByName("192.0.2.10")
        );

        assertNotNull(authResponse.accessToken());
        assertNotNull(authResponse.refreshToken());

        assertEquals("Bearer", authResponse.tokenType());
        assertEquals(900, authResponse.expiresIn());
        assertEquals(604800, authResponse.refreshExpiresIn());

        entityManager.flush();
        entityManager.clear();

        Jwt jwt = jwtService.decodeAccessToken(
                authResponse.accessToken()
        );

        assertEquals(
                registered.id().toString(),
                jwt.getSubject()
        );

        UUID familyId = UUID.fromString(
                jwt.getClaimAsString("sid")
        );

        String tokenHash = refreshTokenGenerator.hash(
                authResponse.refreshToken()
        );

        RefreshToken savedToken = refreshTokenRepository
                .findByTokenHash(tokenHash)
                .orElseThrow();

        assertEquals(
                registered.id(),
                savedToken.getUser().getId()
        );

        assertEquals(familyId, savedToken.getFamilyId());

        assertNotEquals(
                authResponse.refreshToken(),
                savedToken.getTokenHash()
        );

        assertFalse(savedToken.getIsRevoked());

        assertEquals(
                "Integration Test Device",
                savedToken.getDeviceInfo()
        );

        assertEquals(
                "192.0.2.10",
                savedToken.getIpAddress().getHostAddress()
        );

        assertTrue(refreshTokenRepository.existsActiveSession(
                registered.id(),
                familyId,
                OffsetDateTime.now(ZoneOffset.UTC),
                UserStatus.ACTIVE
        ));
    }

    @Test
    void shouldCreateIndependentSessionForEachLogin() {

        String email = randomEmail();

        authenticationService.register(
                new RegisterRequest(
                        "Test User",
                        email,
                        PASSWORD
                )
        );

        entityManager.flush();
        entityManager.clear();

        var first = authenticationService.login(
                new LoginRequest(email, PASSWORD),
                "Phone",
                null
        );

        entityManager.flush();
        entityManager.clear();

        var second = authenticationService.login(
                new LoginRequest(email, PASSWORD),
                "Tablet",
                null
        );

        Jwt firstJwt = jwtService.decodeAccessToken(
                first.accessToken()
        );

        Jwt secondJwt = jwtService.decodeAccessToken(
                second.accessToken()
        );

        assertEquals(
                firstJwt.getSubject(),
                secondJwt.getSubject()
        );

        assertNotEquals(
                firstJwt.getClaimAsString("sid"),
                secondJwt.getClaimAsString("sid")
        );

        assertNotEquals(
                first.refreshToken(),
                second.refreshToken()
        );

        assertNotEquals(
                firstJwt.getId(),
                secondJwt.getId()
        );
    }

    private String randomEmail() {

        return "auth-" + UUID.randomUUID()
                + "@example.com";
    }
}
