package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.Currency;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;

public record CreateGroupRequest(
    @NotBlank(message = "Group name is required")
    @Size(max = 150, message = "Group name must be at most 150 characters")
    String name,

    String description,

    @NotBlank(message = "Destination name is required")
    @Size(max = 255, message = "Destination name must be at most 255 characters")
    String destinationName,

    @NotNull(message = "Destination latitude is required")
    @DecimalMin(value = "-90.0", message = "Destination latitude must be >= -90.0")
    @DecimalMax(value = "90.0", message = "Destination latitude must be <= 90.0")
    Double destinationLatitude,

    @NotNull(message = "Destination longitude is required")
    @DecimalMin(value = "-180.0", message = "Destination longitude must be >= -180.0")
    @DecimalMax(value = "180.0", message = "Destination longitude must be <= 180.0")
    Double destinationLongitude,

    @Size(max = 255, message = "Accommodation name must be at most 255 characters")
    String accommodationName,

    @DecimalMin(value = "-90.0", message = "Accommodation latitude must be >= -90.0")
    @DecimalMax(value = "90.0", message = "Accommodation latitude must be <= 90.0")
    Double accommodationLatitude,

    @DecimalMin(value = "-180.0", message = "Accommodation longitude must be >= -180.0")
    @DecimalMax(value = "180.0", message = "Accommodation longitude must be <= 180.0")
    Double accommodationLongitude,

    @NotNull(message = "Start date is required")
    LocalDate startDate,

    @NotNull(message = "End date is required")
    LocalDate endDate,

    LocalTime dailyStartTime,

    LocalTime dailyEndTime,

    @NotBlank(message = "Timezone is required")
    @Size(max = 64, message = "Timezone must be at most 64 characters")
    String timezone,

    @NotNull(message = "Base currency is required")
    Currency baseCurrency,

    @Min(value = 2, message = "Max members must be at least 2")
    @Max(value = 50, message = "Max members must be at most 50")
    Integer maxMembers
) {
}