package com.tripoqus.entity;

import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
    name = "itinerary_stops",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_itinerary_stops_day_stop_order", columnNames = {"itinerary_day_id", "stop_order"})
    }
)
public class ItineraryStop {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "itinerary_day_id", nullable = false)
    private ItineraryDay itineraryDay;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "place_id", nullable = true)
    private Place place;

    @Column(name = "stop_order", nullable = false)
    private Integer stopOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "node_type", nullable = false, columnDefinition = "VARCHAR(30) DEFAULT 'ATTRACTION'")
    private ItineraryStopNodeType nodeType = ItineraryStopNodeType.ATTRACTION;

    @Column(name = "planned_arrival_time", nullable = false)
    private LocalTime plannedArrivalTime;

    @Column(name = "planned_departure_time", nullable = false)
    private LocalTime plannedDepartureTime;

    @Column(name = "visit_duration_min", nullable = false)
    private Integer visitDurationMin;

    @Column(name = "time_window_start", nullable = true)
    private LocalTime timeWindowStart;

    @Column(name = "time_window_end", nullable = true)
    private LocalTime timeWindowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "hours_confidence", nullable = false, columnDefinition = "VARCHAR(30) DEFAULT 'AI_ESTIMATED'")
    private HoursConfidence hoursConfidence = HoursConfidence.AI_ESTIMATED;

    @Column(name = "is_soft_window_relaxed", nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean isSoftWindowRelaxed = false;

    @Column(name = "travel_time_from_prev_sec", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer travelTimeFromPrevSec = 0;

    @Column(name = "distance_from_prev_meters", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer distanceFromPrevMeters = 0;

    @Column(name = "estimated_cost", precision = 10, scale = 2, nullable = false, columnDefinition = "NUMERIC(10, 2) DEFAULT 0.00")
    private BigDecimal estimatedCost = new BigDecimal("0.00");

    @Column(name = "is_visited", nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean isVisited = false;

    @Column(name = "visited_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime visitedAt;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    public ItineraryStop() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
        if (this.nodeType == null) {
            this.nodeType = ItineraryStopNodeType.ATTRACTION;
        }
        if (this.hoursConfidence == null) {
            this.hoursConfidence = HoursConfidence.AI_ESTIMATED;
        }
        if (this.isSoftWindowRelaxed == null) {
            this.isSoftWindowRelaxed = false;
        }
        if (this.travelTimeFromPrevSec == null) {
            this.travelTimeFromPrevSec = 0;
        }
        if (this.distanceFromPrevMeters == null) {
            this.distanceFromPrevMeters = 0;
        }
        if (this.estimatedCost == null) {
            this.estimatedCost = new BigDecimal("0.00");
        }
        if (this.isVisited == null) {
            this.isVisited = false;
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public ItineraryDay getItineraryDay() {
        return itineraryDay;
    }

    public void setItineraryDay(ItineraryDay itineraryDay) {
        this.itineraryDay = itineraryDay;
    }

    public Place getPlace() {
        return place;
    }

    public void setPlace(Place place) {
        this.place = place;
    }

    public Integer getStopOrder() {
        return stopOrder;
    }

    public void setStopOrder(Integer stopOrder) {
        this.stopOrder = stopOrder;
    }

    public ItineraryStopNodeType getNodeType() {
        return nodeType;
    }

    public void setNodeType(ItineraryStopNodeType nodeType) {
        this.nodeType = nodeType;
    }

    public LocalTime getPlannedArrivalTime() {
        return plannedArrivalTime;
    }

    public void setPlannedArrivalTime(LocalTime plannedArrivalTime) {
        this.plannedArrivalTime = plannedArrivalTime;
    }

    public LocalTime getPlannedDepartureTime() {
        return plannedDepartureTime;
    }

    public void setPlannedDepartureTime(LocalTime plannedDepartureTime) {
        this.plannedDepartureTime = plannedDepartureTime;
    }

    public Integer getVisitDurationMin() {
        return visitDurationMin;
    }

    public void setVisitDurationMin(Integer visitDurationMin) {
        this.visitDurationMin = visitDurationMin;
    }

    public LocalTime getTimeWindowStart() {
        return timeWindowStart;
    }

    public void setTimeWindowStart(LocalTime timeWindowStart) {
        this.timeWindowStart = timeWindowStart;
    }

    public LocalTime getTimeWindowEnd() {
        return timeWindowEnd;
    }

    public void setTimeWindowEnd(LocalTime timeWindowEnd) {
        this.timeWindowEnd = timeWindowEnd;
    }

    public HoursConfidence getHoursConfidence() {
        return hoursConfidence;
    }

    public void setHoursConfidence(HoursConfidence hoursConfidence) {
        this.hoursConfidence = hoursConfidence;
    }

    public Boolean getIsSoftWindowRelaxed() {
        return isSoftWindowRelaxed;
    }

    public void setIsSoftWindowRelaxed(Boolean isSoftWindowRelaxed) {
        this.isSoftWindowRelaxed = isSoftWindowRelaxed;
    }

    public Integer getTravelTimeFromPrevSec() {
        return travelTimeFromPrevSec;
    }

    public void setTravelTimeFromPrevSec(Integer travelTimeFromPrevSec) {
        this.travelTimeFromPrevSec = travelTimeFromPrevSec;
    }

    public Integer getDistanceFromPrevMeters() {
        return distanceFromPrevMeters;
    }

    public void setDistanceFromPrevMeters(Integer distanceFromPrevMeters) {
        this.distanceFromPrevMeters = distanceFromPrevMeters;
    }

    public BigDecimal getEstimatedCost() {
        return estimatedCost;
    }

    public void setEstimatedCost(BigDecimal estimatedCost) {
        this.estimatedCost = estimatedCost;
    }

    public Boolean getIsVisited() {
        return isVisited;
    }

    public void setIsVisited(Boolean isVisited) {
        this.isVisited = isVisited;
    }

    public OffsetDateTime getVisitedAt() {
        return visitedAt;
    }

    public void setVisitedAt(OffsetDateTime visitedAt) {
        this.visitedAt = visitedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}