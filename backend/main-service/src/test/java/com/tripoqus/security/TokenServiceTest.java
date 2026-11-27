
package com.tripoqus.security;

import com.tripoqus.config.JwtConfig;
import com.tripoqus.config.JwtProperties;
import com.tripoqus.service.JwtService;
import com.tripoqus.service.impl.JwtServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TokenServiceTest {

    private JwtProperties properties;
    private JwtConfig config;
    private JwtEncoder encoder;
    private JwtDecoder decoder;
    private JwtService jwtService;

    private final RefreshTokenGenerator refreshTokenGenerator =
            new RefreshTokenGenerator();

    @BeforeEach
    void setUp() {

        properties = new JwtProperties(
                generateTestKey(),
                "tripoqus",
                "tripoqus-api",
                Duration.ofMinutes(15),
                Duration.ofDays(7)
        );

        config = new JwtConfig();

        var key = config.jwtSigningKey(properties);

        encoder = config.jwtEncoder(key);
        decoder = config.jwtDecoder(key, properties);

        jwtService = new JwtServiceImpl(
                encoder,
                decoder,
                properties
        );
    }

    @Test
    void shouldGenerateAndDecodeAccessToken() {

        UUID userId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();

        Jwt generated = jwtService.createAccessToken(
                userId,
                familyId
        );

        Jwt decoded = jwtService.decodeAccessToken(
                generated.getTokenValue()
        );

        assertEquals(
                userId.toString(),
                decoded.getSubject()
        );

        assertEquals(
                familyId.toString(),
                decoded.getClaimAsString("sid")
        );

        assertNotNull(decoded.getId());

        assertTrue(
                decoded.getAudience().contains("tripoqus-api")
        );

        assertEquals(
                Duration.ofMinutes(15),
                Duration.between(
                        decoded.getIssuedAt(),
                        decoded.getExpiresAt()
                )
        );
    }

    @Test
    void shouldGenerateUniqueAccessTokenIds() {

        UUID userId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();

        Jwt first = jwtService.createAccessToken(
                userId, familyId
        );

        Jwt second = jwtService.createAccessToken(
                userId, familyId
        );

        assertNotEquals(first.getId(), second.getId());

        assertNotEquals(
                first.getTokenValue(),
                second.getTokenValue()
        );
    }

    @Test
    void shouldRejectTokenSignedWithDifferentKey() {

        Jwt token = jwtService.createAccessToken(
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        JwtProperties anotherProperties =
                new JwtProperties(
                        generateTestKey(),
                        "tripoqus",
                        "tripoqus-api",
                        Duration.ofMinutes(15),
                        Duration.ofDays(7)
                );

        JwtDecoder anotherDecoder = config.jwtDecoder(
                config.jwtSigningKey(anotherProperties),
                anotherProperties
        );

        assertThrows(
                JwtException.class,
                () -> anotherDecoder.decode(
                        token.getTokenValue()
                )
        );
    }

    @Test
    void shouldRejectExpiredAccessToken() {

        JwtClaimsSet claims = validClaims()

                .issuedAt(Instant.now().minusSeconds(1200))
                .expiresAt(Instant.now().minusSeconds(300))
                .build();

        String token = sign(claims);

        assertThrows(
                JwtException.class,
                () -> jwtService.decodeAccessToken(token)
        );
    }

    @Test
    void shouldRejectWrongAudience() {

        JwtClaimsSet claims = validClaims()
                .audience(List.of("another-api"))
                .build();

        assertThrows(
                JwtException.class,
                () -> decoder.decode(sign(claims))
        );
    }

    @Test
    void shouldRejectWrongIssuer() {

        JwtClaimsSet claims = validClaims()
                .issuer("another-service")
                .build();

        assertThrows(
                JwtException.class,
                () -> decoder.decode(sign(claims))
        );
    }

    @Test
    void shouldRejectInvalidSessionId() {

        JwtClaimsSet claims = validClaims()
                .claim("sid", "invalid-session-id")
                .build();

        assertThrows(
                JwtException.class,
                () -> decoder.decode(sign(claims))
        );
    }

    @Test
    void shouldRejectWeakSigningKey() {

        String weakKey = Base64.getEncoder()
                .encodeToString(new byte[16]);

        JwtProperties weakProperties =
                new JwtProperties(
                        weakKey,
                        "tripoqus",
                        "tripoqus-api",
                        Duration.ofMinutes(15),
                        Duration.ofDays(7)
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> config.jwtSigningKey(weakProperties)
        );
    }

    @Test
    void shouldGenerateUniqueRefreshTokens() {

        String first = refreshTokenGenerator.generate();
        String second = refreshTokenGenerator.generate();

        assertNotEquals(first, second);

        assertEquals(43, first.length());
        assertEquals(43, second.length());
    }

    @Test
    void shouldGenerateDeterministicRefreshTokenHash() {

        String token = refreshTokenGenerator.generate();

        String firstHash = refreshTokenGenerator.hash(token);

        String secondHash = refreshTokenGenerator.hash(token);

        assertEquals(firstHash, secondHash);
        assertEquals(64, firstHash.length());
        assertNotEquals(token, firstHash);

        assertTrue(firstHash.matches("[0-9a-f]{64}"));
    }

    @Test
    void shouldGenerateDifferentHashesForDifferentTokens() {

        String first = refreshTokenGenerator.generate();
        String second = refreshTokenGenerator.generate();

        assertNotEquals(
                refreshTokenGenerator.hash(first),
                refreshTokenGenerator.hash(second)
        );
    }

    private JwtClaimsSet.Builder validClaims() {

        Instant now = Instant.now();

        return JwtClaimsSet.builder()
                .issuer("tripoqus")
                .subject(UUID.randomUUID().toString())
                .audience(List.of("tripoqus-api"))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .id(UUID.randomUUID().toString())
                .claim("sid", UUID.randomUUID().toString());
    }

    private String sign(JwtClaimsSet claims) {

        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .build();

        return encoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }

    private String generateTestKey() {

        byte[] bytes = new byte[32];

        new SecureRandom().nextBytes(bytes);

        return Base64.getEncoder().encodeToString(bytes);
    }
}
