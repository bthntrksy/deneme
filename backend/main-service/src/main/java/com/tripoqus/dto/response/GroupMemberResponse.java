package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;

import java.time.OffsetDateTime;
import java.util.UUID;

public record GroupMemberResponse(
    UUID memberId,
    UUID userId,
    String fullName,
    String avatarUrl,
    GroupMemberRole role,
    GroupMemberStatus status,
    OffsetDateTime joinedAt
) {
}