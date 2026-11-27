
package com.tripoqus.security;

import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.repository.UserRepository;

import com.tripoqus.service.JwtService;
import com.tripoqus.service.TokenBlacklistService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;

import org.springframework.context.annotation.Import;

import org.springframework.data.redis.core.StringRedisTemplate;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.transaction.annotation.Transactional;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK
)
@Transactional
@Import(JwtSecurityIntegrationTest.ProbeController.class)
class JwtSecurityIntegrationTest {

    private static final String PROBE_URL =
            "/api/v1/security-probe/me";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private RefreshTokenGenerator refreshTokenGenerator;

    @Autowired
    private TokenBlacklistService tokenBlacklistService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private MockMvc mockMvc;

    private User user;
    private RefreshToken refreshToken;
    private UUID familyId;
    private Jwt accessToken;

    private final List<String> redisKeys =
            new ArrayList<>();

    @BeforeEach
    void setUp() {

        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        user = new User();

        user.setEmail(
                "security-" + UUID.randomUUID()
                        + "@example.com"
        );

        user.setFullName("Security Test User");
        user.setPasswordHash("test-password-hash");

        user = userRepository.saveAndFlush(user);

        familyId = UUID.randomUUID();

        refreshToken = new RefreshToken();

        refreshToken.setUser(user);
        refreshToken.setFamilyId(familyId);

        refreshToken.setTokenHash(
                refreshTokenGenerator.hash(
                        refreshTokenGenerator.generate()
                )
        );

        refreshToken.setExpiresAt(
                OffsetDateTime.now().plusDays(7)
        );

        refreshToken = refreshTokenRepository
                .saveAndFlush(refreshToken);

        accessToken = jwtService.createAccessToken(
                user.getId(),
                familyId
        );
    }

    @AfterEach
    void cleanRedis() {

        if (!redisKeys.isEmpty()) {
            redisTemplate.delete(redisKeys);
        }
    }

    @Test
    void shouldRejectRequestWithoutToken()
            throws Exception {

        mockMvc.perform(get(PROBE_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void shouldAcceptValidAccessToken()
            throws Exception {

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId")
                        .value(user.getId().toString()));
    }

    @Test
    void shouldRejectMalformedToken()
            throws Exception {

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                "Bearer invalid-token"
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectBlacklistedAccessToken()
            throws Exception {

        UUID tokenId =
                UUID.fromString(accessToken.getId());

        redisKeys.add("auth:revoked:jti:" + tokenId);

        tokenBlacklistService.revokeAccessToken(
                tokenId,
                accessToken.getExpiresAt()
        );

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectAllTokensOfRevokedSession()
            throws Exception {

        Jwt anotherAccessToken =
                jwtService.createAccessToken(
                        user.getId(),
                        familyId
                );

        redisKeys.add("auth:revoked:sid:" + familyId);

        tokenBlacklistService.revokeSession(familyId);

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(anotherAccessToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectRevokedDatabaseSession()
            throws Exception {

        refreshToken.setIsRevoked(true);

        refreshToken.setRevokedAt(
                OffsetDateTime.now()
        );

        refreshTokenRepository.saveAndFlush(refreshToken);

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectSuspendedUser()
            throws Exception {

        user.setStatus(UserStatus.SUSPENDED);

        userRepository.saveAndFlush(user);

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectTokenWithoutDatabaseSession()
            throws Exception {

        Jwt unknownSessionToken =
                jwtService.createAccessToken(
                        user.getId(),
                        UUID.randomUUID()
                );

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                "Authorization",
                                bearer(unknownSessionToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldDenyProtectedActuatorEndpoint()
            throws Exception {

        mockMvc.perform(get("/actuator/info")
                        .header(
                                "Authorization",
                                bearer(accessToken)
                        ))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    private String bearer(Jwt jwt) {

        return "Bearer " + jwt.getTokenValue();
    }

    @TestComponent
    @RestController
    static class ProbeController {

        @GetMapping(PROBE_URL)
        public Map<String, String> me(
                @AuthenticationPrincipal Jwt jwt) {

            return Map.of(
                    "userId",
                    jwt.getSubject()
            );
        }
    }
}
