package com.tripoqus.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "tripoqus.jwt")
public record JwtProperties(

        String secretBase64,
        String issuer,
        String audience,
        Duration accessTtl,
        Duration refreshTtl

) {

    public JwtProperties {

        if (secretBase64 == null || secretBase64.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT signing key is required"
            );
        }

        if (issuer == null || issuer.isBlank()
                || audience == null || audience.isBlank()) {

            throw new IllegalArgumentException(
                    "JWT issuer and audience are required"
            );
        }

        if (accessTtl == null
                || accessTtl.isNegative()
                || accessTtl.isZero()
                || refreshTtl == null
                || refreshTtl.isNegative()
                || refreshTtl.isZero()) {

            throw new IllegalArgumentException(
                    "Token durations must be positive"
            );
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[secret=REDACTED]";
    }
}