
package com.tripoqus.service.impl;

import com.tripoqus.config.JwtProperties;
import com.tripoqus.service.TokenBlacklistService;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class TokenBlacklistServiceImpl
        implements TokenBlacklistService {

    private static final String TOKEN_PREFIX =
            "auth:revoked:jti:";

    private static final String SESSION_PREFIX =
            "auth:revoked:sid:";

    private final StringRedisTemplate redisTemplate;
    private final JwtProperties jwtProperties;

    public TokenBlacklistServiceImpl(
            StringRedisTemplate redisTemplate,
            JwtProperties jwtProperties) {

        this.redisTemplate = redisTemplate;
        this.jwtProperties = jwtProperties;
    }

    @Override
    public void revokeAccessToken(
            UUID tokenId,
            Instant expiresAt) {

        Duration remainingTime = Duration.between(
                Instant.now(),
                expiresAt
        );

        if (remainingTime.isNegative()
                || remainingTime.isZero()) {
            return;
        }

        redisTemplate.opsForValue().set(
                TOKEN_PREFIX + tokenId,
                "1",
                remainingTime.plusSeconds(1)
        );
    }

    @Override
    public void revokeSession(UUID familyId) {

        redisTemplate.opsForValue().set(
                SESSION_PREFIX + familyId,
                "1",
                jwtProperties.accessTtl().plusSeconds(1)
        );
    }

    @Override
    public boolean isRevoked(
            UUID tokenId,
            UUID familyId) {

        return containsKey(SESSION_PREFIX + familyId)
                || containsKey(TOKEN_PREFIX + tokenId);
    }

    private boolean containsKey(String key) {

        Boolean exists = redisTemplate.hasKey(key);

        if (exists == null) {

            throw new DataAccessResourceFailureException(
                    "Unable to check token revocation"
            );
        }

        return exists;
    }
}
