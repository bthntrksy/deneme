
package com.tripoqus.service.impl;

import com.tripoqus.config.JwtProperties;
import com.tripoqus.service.JwtService;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class JwtServiceImpl implements JwtService {

    private final JwtEncoder jwtEncoder;
    private final JwtDecoder jwtDecoder;
    private final JwtProperties jwtProperties;

    public JwtServiceImpl(
            JwtEncoder jwtEncoder,
            JwtDecoder jwtDecoder,
            JwtProperties jwtProperties) {

        this.jwtEncoder = jwtEncoder;
        this.jwtDecoder = jwtDecoder;
        this.jwtProperties = jwtProperties;
    }

    @Override
    public Jwt createAccessToken(
            UUID userId,
            UUID familyId) {

        Objects.requireNonNull(userId, "User ID is required");
        Objects.requireNonNull(familyId, "Family ID is required");

        Instant now = Instant.now()
                .truncatedTo(ChronoUnit.SECONDS);

        JwtClaimsSet claims = JwtClaimsSet.builder()

                .issuer(jwtProperties.issuer())

                .subject(userId.toString())

                .audience(
                        List.of(jwtProperties.audience())
                )

                .issuedAt(now)

                .expiresAt(
                        now.plus(jwtProperties.accessTtl())
                )

                .id(UUID.randomUUID().toString())

                .claim("sid", familyId.toString())

                .build();

        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .build();

        return jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims)
        );
    }

    @Override
    public Jwt decodeAccessToken(String accessToken) {

        return jwtDecoder.decode(accessToken);
    }
}
