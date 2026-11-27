
package com.tripoqus;

import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.JwtService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK
)
@Import(AuthenticationHttpIntegrationTest.ProbeController.class)
class AuthenticationHttpIntegrationTest {

    private static final String AUTH_URL =
            "/api/v1/auth";

    private static final String PROBE_URL =
            "/api/v1/auth-http-test/me";

    private static final String PASSWORD =
            "correct-horse-battery-staple";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private MockMvc mockMvc;

    private String email;

    private final Set<UUID> sessionIds =
            new HashSet<>();

    @BeforeEach
    void setUp() {

        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        email = "auth-http-" + UUID.randomUUID()
                + "@example.com";
    }

    @AfterEach
    void cleanUp() {

        for (UUID sessionId : sessionIds) {

            redisTemplate.delete(
                    "auth:revoked:sid:" + sessionId
            );
        }

        userRepository.findByEmail(email)
                .ifPresent(userRepository::delete);
    }

    // =============================================
    // COMPLETE AUTHENTICATION FLOW
    // =============================================

    @Test
    void shouldCompleteAuthenticationLifecycle()
            throws Exception {

        register()
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        JsonNode initial = login();

        String accessToken =
                initial.get("accessToken").asText();

        String refreshToken =
                initial.get("refreshToken").asText();

        // Protected endpoint must accept the access token
        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(accessToken)
                        ))
                .andExpect(status().isOk());

        // Rotate refresh token
        JsonNode refreshed = readResponse(
                refresh(refreshToken)
                        .andExpect(status().isOk())
                        .andExpect(header().string(
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
                        ))
        );

        String newAccessToken =
                refreshed.get("accessToken").asText();

        String newRefreshToken =
                refreshed.get("refreshToken").asText();

        assertNotEquals(accessToken, newAccessToken);
        assertNotEquals(refreshToken, newRefreshToken);

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(newAccessToken)
                        ))
                .andExpect(status().isOk());

        // Logout
        mockMvc.perform(post(AUTH_URL + "/logout")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(newAccessToken)
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "refreshToken", newRefreshToken
                        ))))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        // Both access tokens must be rejected
        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(accessToken)
                        ))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(newAccessToken)
                        ))
                .andExpect(status().isUnauthorized());

        // Refresh must also be rejected
        refresh(newRefreshToken)
                .andExpect(status().isUnauthorized());
    }

    // =============================================
    // DUPLICATE EMAIL
    // =============================================

    @Test
    void shouldRejectDuplicateRegistration()
            throws Exception {

        register()
                .andExpect(status().isCreated());

        register()
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail")
                        .value("Email already exists"));
    }

    // =============================================
    // REQUEST VALIDATION
    // =============================================

    @Test
    void shouldRejectInvalidRegisterRequest()
            throws Exception {

        mockMvc.perform(post(AUTH_URL + "/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "fullName", "",
                                "email", "invalid-email",
                                "password", "short"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    // =============================================
    // INCORRECT PASSWORD
    // =============================================

    @Test
    void shouldRejectIncorrectPassword()
            throws Exception {

        register()
                .andExpect(status().isCreated());

        mockMvc.perform(post(AUTH_URL + "/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", email,
                                "password", "incorrect-password"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail")
                        .value("Invalid email or password"));
    }

    // =============================================
    // REFRESH TOKEN REUSE
    // =============================================

    @Test
    void shouldRejectAccessAfterRefreshTokenReuse()
            throws Exception {

        register()
                .andExpect(status().isCreated());

        JsonNode initial = login();

        String oldRefreshToken =
                initial.get("refreshToken").asText();

        JsonNode refreshed = readResponse(
                refresh(oldRefreshToken)
                        .andExpect(status().isOk())
        );

        String newAccessToken =
                refreshed.get("accessToken").asText();

        String newRefreshToken =
                refreshed.get("refreshToken").asText();

        // Reuse a previously rotated refresh token
        refresh(oldRefreshToken)
                .andExpect(status().isUnauthorized());

        // The entire session must be revoked
        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(newAccessToken)
                        ))
                .andExpect(status().isUnauthorized());

        refresh(newRefreshToken)
                .andExpect(status().isUnauthorized());

        // Remove the Redis entry and verify database protection
        UUID familyId = UUID.fromString(
                jwtService.decodeAccessToken(newAccessToken)
                        .getClaimAsString("sid")
        );

        redisTemplate.delete(
                "auth:revoked:sid:" + familyId
        );

        mockMvc.perform(get(PROBE_URL)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(newAccessToken)
                        ))
                .andExpect(status().isUnauthorized());
    }

    // =============================================
    // UNAUTHENTICATED LOGOUT
    // =============================================

    @Test
    void shouldRejectLogoutWithoutAccessToken()
            throws Exception {

        mockMvc.perform(post(AUTH_URL + "/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "refreshToken", "example-token"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    // =============================================
    // HELPERS
    // =============================================

    private ResultActions register() throws Exception {

        return mockMvc.perform(post(AUTH_URL + "/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of(
                        "fullName", "HTTP Test User",
                        "email", email,
                        "password", PASSWORD
                ))));
    }

    private JsonNode login() throws Exception {

        JsonNode response = readResponse(
                mockMvc.perform(post(AUTH_URL + "/login")
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .content(json(Map.of(
                                        "email", email,
                                        "password", PASSWORD
                                ))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.accessToken").exists())
                        .andExpect(jsonPath("$.refreshToken").exists())
                        .andExpect(jsonPath("$.tokenType").value("Bearer"))
                        .andExpect(jsonPath("$.expiresIn").value(900))
                        .andExpect(jsonPath("$.refreshExpiresIn")
                                .value(604800))
                        .andExpect(header().string(
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
                        ))
        );

        UUID familyId = UUID.fromString(
                jwtService.decodeAccessToken(
                        response.get("accessToken").asText()
                ).getClaimAsString("sid")
        );

        sessionIds.add(familyId);

        return response;
    }

    private ResultActions refresh(String refreshToken)
            throws Exception {

        return mockMvc.perform(post(AUTH_URL + "/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of(
                        "refreshToken", refreshToken
                ))));
    }

    private JsonNode readResponse(ResultActions result)
            throws Exception {

        return jsonMapper.readTree(
                result.andReturn()
                        .getResponse()
                        .getContentAsString()
        );
    }

    private String json(Object value) {

        return jsonMapper.writeValueAsString(value);
    }

    private String bearer(String token) {

        return "Bearer " + token;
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
