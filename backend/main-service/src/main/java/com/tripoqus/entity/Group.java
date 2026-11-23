package com.tripoqus.entity;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "groups")
public class Group {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @Column(name = "name", length = 150, nullable = false)
    private String name;

    @Column(name = "description", columnDefinition = "TEXT", nullable = true)
    private String description;

    @Column(name = "destination_name", length = 255, nullable = false)
    private String destinationName;

    @Column(name = "destination_center", nullable = false, columnDefinition = "geography(Point, 4326)")
    private Point destinationCenter;

    @Column(name = "accommodation_location", nullable = true, columnDefinition = "geography(Point, 4326)")
    private Point accommodationLocation;

    @Column(name = "accommodation_name", length = 255, nullable = true)
    private String accommodationName;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "daily_start_time", nullable = false, columnDefinition = "TIME DEFAULT '09:00:00'")
    private LocalTime dailyStartTime = LocalTime.of(9, 0, 0);

    @Column(name = "daily_end_time", nullable = false, columnDefinition = "TIME DEFAULT '21:00:00'")
    private LocalTime dailyEndTime = LocalTime.of(21, 0, 0);

    @Column(name = "timezone", length = 64, nullable = false, columnDefinition = "VARCHAR(64) DEFAULT 'Europe/Istanbul'")
    private String timezone = "Europe/Istanbul";

    @Enumerated(EnumType.STRING)
    @Column(name = "base_currency", nullable = false, columnDefinition = "VARCHAR(10) DEFAULT 'TRY'")
    private Currency baseCurrency = Currency.TRY;

    @Column(name = "max_members", nullable = false, columnDefinition = "INT DEFAULT 15 CHECK (max_members >= 2 AND max_members <= 50)")
    private Integer maxMembers = 15;

    @Column(name = "current_route_version", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer currentRouteVersion = 0;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'PLANNING'")
    private GroupStatus status = GroupStatus.PLANNING;

    @Column(name = "settled_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime settledAt;

    @Column(name = "is_deleted", nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean isDeleted = false;

    @Column(name = "deleted_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime deletedAt;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime updatedAt;

    public Group() {
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
        if (this.dailyStartTime == null) {
            this.dailyStartTime = LocalTime.of(9, 0, 0);
        }
        if (this.dailyEndTime == null) {
            this.dailyEndTime = LocalTime.of(21, 0, 0);
        }
        if (this.timezone == null) {
            this.timezone = "Europe/Istanbul";
        }
        if (this.baseCurrency == null) {
            this.baseCurrency = Currency.TRY;
        }
        if (this.maxMembers == null) {
            this.maxMembers = 15;
        }
        if (this.currentRouteVersion == null) {
            this.currentRouteVersion = 0;
        }
        if (this.status == null) {
            this.status = GroupStatus.PLANNING;
        }
        if (this.isDeleted == null) {
            this.isDeleted = false;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDestinationName() {
        return destinationName;
    }

    public void setDestinationName(String destinationName) {
        this.destinationName = destinationName;
    }

    public Point getDestinationCenter() {
        return destinationCenter;
    }

    public void setDestinationCenter(Point destinationCenter) {
        this.destinationCenter = destinationCenter;
    }

    public Point getAccommodationLocation() {
        return accommodationLocation;
    }

    public void setAccommodationLocation(Point accommodationLocation) {
        this.accommodationLocation = accommodationLocation;
    }

    public String getAccommodationName() {
        return accommodationName;
    }

    public void setAccommodationName(String accommodationName) {
        this.accommodationName = accommodationName;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public LocalTime getDailyStartTime() {
        return dailyStartTime;
    }

    public void setDailyStartTime(LocalTime dailyStartTime) {
        this.dailyStartTime = dailyStartTime;
    }

    public LocalTime getDailyEndTime() {
        return dailyEndTime;
    }

    public void setDailyEndTime(LocalTime dailyEndTime) {
        this.dailyEndTime = dailyEndTime;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public Currency getBaseCurrency() {
        return baseCurrency;
    }

    public void setBaseCurrency(Currency baseCurrency) {
        this.baseCurrency = baseCurrency;
    }

    public Integer getMaxMembers() {
        return maxMembers;
    }

    public void setMaxMembers(Integer maxMembers) {
        this.maxMembers = maxMembers;
    }

    public Integer getCurrentRouteVersion() {
        return currentRouteVersion;
    }

    public void setCurrentRouteVersion(Integer currentRouteVersion) {
        this.currentRouteVersion = currentRouteVersion;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(User createdBy) {
        this.createdBy = createdBy;
    }

    public GroupStatus getStatus() {
        return status;
    }

    public void setStatus(GroupStatus status) {
        this.status = status;
    }

    public OffsetDateTime getSettledAt() {
        return settledAt;
    }

    public void setSettledAt(OffsetDateTime settledAt) {
        this.settledAt = settledAt;
    }

    public Boolean getIsDeleted() {
        return isDeleted;
    }

    public void setIsDeleted(Boolean isDeleted) {
        this.isDeleted = isDeleted;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(OffsetDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}