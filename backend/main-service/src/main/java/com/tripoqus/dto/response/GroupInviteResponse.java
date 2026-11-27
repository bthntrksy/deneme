package com.tripoqus.dto.response;

import java.time.OffsetDateTime;
import java.util.UUID;

public record GroupInviteResponse(
    UUID id,
    UUID groupId,
    String inviteCode,
    UUID createdByUserId,
    Integer maxUses,
    Integer usedCount,
    OffsetDateTime expiresAt,
    Boolean isRevoked,
    OffsetDateTime revokedAt,
    OffsetDateTime createdAt
) {
}