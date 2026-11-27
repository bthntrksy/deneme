
package com.tripoqus.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

    @Bean
    public SecretKey jwtSigningKey(JwtProperties properties) {

        byte[] keyBytes;

        try {
            keyBytes = Base64.getDecoder()
                    .decode(properties.secretBase64());

        } catch (IllegalArgumentException ex) {

            throw new IllegalArgumentException(
                    "JWT signing key must be valid Base64"
            );
        }

        if (keyBytes.length < 32) {

            throw new IllegalArgumentException(
                    "JWT signing key must be at least 256 bits"
            );
        }

        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }

    @Bean
    public JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {

        return NimbusJwtEncoder
                .withSecretKey(jwtSigningKey)
                .algorithm(MacAlgorithm.HS256)
                .build();
    }

    @Bean
    public JwtDecoder jwtDecoder(
            SecretKey jwtSigningKey,
            JwtProperties properties) {

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(jwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        OAuth2TokenValidator<Jwt> claimsValidator = jwt -> {

            boolean valid =
                    jwt.getAudience() != null
                    && jwt.getAudience()
                            .contains(properties.audience())
                    && jwt.getIssuedAt() != null
                    && jwt.getExpiresAt() != null
                    && jwt.getIssuedAt()
                            .isBefore(jwt.getExpiresAt())
                    && isUuid(jwt.getSubject())
                    && isUuid(jwt.getId())
                    && isUuid(jwt.getClaims().get("sid"));

            if (valid) {
                return OAuth2TokenValidatorResult.success();
            }

            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(
                            "invalid_token",
                            "Invalid access token claims",
                            null
                    )
            );
        };

        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        new JwtTimestampValidator(Duration.ZERO),
                        new JwtIssuerValidator(properties.issuer()),
                        claimsValidator
                )
        );

        return decoder;
    }

    private boolean isUuid(Object value) {

        if (!(value instanceof String text)) {
            return false;
        }

        try {
            return UUID.fromString(text)
                    .toString()
                    .equalsIgnoreCase(text);

        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
