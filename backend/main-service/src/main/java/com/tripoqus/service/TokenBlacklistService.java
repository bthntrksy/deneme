package com.tripoqus.service;

import java.time.Instant;
import java.util.UUID;

public interface TokenBlacklistService {

    void revokeAccessToken(
            UUID tokenId,
            Instant expiresAt
    );

    void revokeSession(UUID familyId);

    boolean isRevoked(
            UUID tokenId,
            UUID familyId
    );
}