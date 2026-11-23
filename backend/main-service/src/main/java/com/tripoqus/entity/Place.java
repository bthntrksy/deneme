package com.tripoqus.entity;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Point;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "places")
public class Place {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @Column(name = "osm_id", length = 64, unique = true, nullable = true)
    private String osmId;

    @Column(name = "name", length = 255, nullable = false)
    private String name;

    @Column(name = "category", length = 100, nullable = false)
    private String category;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "osm_tags", columnDefinition = "JSONB DEFAULT '{}'::jsonb")
    private Map<String, Object> osmTags = new HashMap<>();

    @Column(name = "location", nullable = false, columnDefinition = "geography(Point, 4326)")
    private Point location;

    @Column(name = "address", columnDefinition = "TEXT", nullable = true)
    private String address;

    @Column(name = "opening_time", nullable = true)
    private LocalTime openingTime;

    @Column(name = "closing_time", nullable = true)
    private LocalTime closingTime;

    @Column(name = "opening_hours_raw", length = 255, nullable = true)
    private String openingHoursRaw;

    @Enumerated(EnumType.STRING)
    @Column(name = "hours_confidence", columnDefinition = "VARCHAR(30) DEFAULT 'AI_ESTIMATED'")
    private HoursConfidence hoursConfidence = HoursConfidence.AI_ESTIMATED;

    @Column(name = "default_visit_duration_min", nullable = false, columnDefinition = "INT DEFAULT 60")
    private Integer defaultVisitDurationMin = 60;

    @Column(name = "estimated_cost", precision = 10, scale = 2, columnDefinition = "NUMERIC(10, 2) DEFAULT 0.00")
    private BigDecimal estimatedCost = new BigDecimal("0.00");

    @Enumerated(EnumType.STRING)
    @Column(name = "currency", columnDefinition = "VARCHAR(10) DEFAULT 'EUR'")
    private Currency currency = Currency.EUR;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime updatedAt;

    public Place() {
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
        if (this.osmTags == null) {
            this.osmTags = new HashMap<>();
        }
        if (this.hoursConfidence == null) {
            this.hoursConfidence = HoursConfidence.AI_ESTIMATED;
        }
        if (this.defaultVisitDurationMin == null) {
            this.defaultVisitDurationMin = 60;
        }
        if (this.estimatedCost == null) {
            this.estimatedCost = new BigDecimal("0.00");
        }
        if (this.currency == null) {
            this.currency = Currency.EUR;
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

    public String getOsmId() {
        return osmId;
    }

    public void setOsmId(String osmId) {
        this.osmId = osmId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Map<String, Object> getOsmTags() {
        return osmTags;
    }

    public void setOsmTags(Map<String, Object> osmTags) {
        this.osmTags = osmTags;
    }

    public Point getLocation() {
        return location;
    }

    public void setLocation(Point location) {
        this.location = location;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public LocalTime getOpeningTime() {
        return openingTime;
    }

    public void setOpeningTime(LocalTime openingTime) {
        this.openingTime = openingTime;
    }

    public LocalTime getClosingTime() {
        return closingTime;
    }

    public void setClosingTime(LocalTime closingTime) {
        this.closingTime = closingTime;
    }

    public String getOpeningHoursRaw() {
        return openingHoursRaw;
    }

    public void setOpeningHoursRaw(String openingHoursRaw) {
        this.openingHoursRaw = openingHoursRaw;
    }

    public HoursConfidence getHoursConfidence() {
        return hoursConfidence;
    }

    public void setHoursConfidence(HoursConfidence hoursConfidence) {
        this.hoursConfidence = hoursConfidence;
    }

    public Integer getDefaultVisitDurationMin() {
        return defaultVisitDurationMin;
    }

    public void setDefaultVisitDurationMin(Integer defaultVisitDurationMin) {
        this.defaultVisitDurationMin = defaultVisitDurationMin;
    }

    public BigDecimal getEstimatedCost() {
        return estimatedCost;
    }

    public void setEstimatedCost(BigDecimal estimatedCost) {
        this.estimatedCost = estimatedCost;
    }

    public Currency getCurrency() {
        return currency;
    }

    public void setCurrency(Currency currency) {
        this.currency = currency;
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