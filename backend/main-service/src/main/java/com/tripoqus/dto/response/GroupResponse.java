package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupStatus;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record GroupResponse(
    UUID id,
    String name,
    String description,
    String destinationName,
    Double destinationLatitude,
    Double destinationLongitude,
    String accommodationName,
    Double accommodationLatitude,
    Double accommodationLongitude,
    LocalDate startDate,
    LocalDate endDate,
    LocalTime dailyStartTime,
    LocalTime dailyEndTime,
    String timezone,
    Currency baseCurrency,
    Integer maxMembers,
    Integer currentRouteVersion,
    GroupStatus status,
    UUID createdByUserId,
    OffsetDateTime createdAt,
    List<GroupMemberResponse> members
) {
}