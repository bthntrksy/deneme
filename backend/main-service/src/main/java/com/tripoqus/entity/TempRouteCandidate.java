package com.tripoqus.entity;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.UUID;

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

@Entity
@Table(name = "temp_route_candidates", uniqueConstraints = {
        @UniqueConstraint(name = "uk_temp_route_candidates_group_place", columnNames = { "group_id", "place_id" })
})
public class TempRouteCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "place_id", nullable = false)
    private Place place;

    @Column(name = "ai_priority_score", precision = 5, scale = 2, nullable = false, columnDefinition = "NUMERIC(5, 2) DEFAULT 50.00 CHECK (ai_priority_score >= 0 AND ai_priority_score <= 100)")
    private BigDecimal aiPriorityScore = new BigDecimal("50.00");

    @Column(name = "recommended_visit_duration_min", nullable = false)
    private Integer recommendedVisitDurationMin;

    @Column(name = "estimated_cost_per_person", precision = 10, scale = 2, nullable = false, columnDefinition = "NUMERIC(10, 2) DEFAULT 0.00")
    private BigDecimal estimatedCostPerPerson = new BigDecimal("0.00");

    @Column(name = "ideal_time_window_start", nullable = true)
    private LocalTime idealTimeWindowStart;

    @Column(name = "ideal_time_window_end", nullable = true)
    private LocalTime idealTimeWindowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "hours_confidence", length = 30, nullable = false)
    private HoursConfidence hoursConfidence;

    @Column(name = "kmeans_cluster_day", nullable = true)
    private Integer kmeansClusterDay;

    @Column(name = "is_selected_in_route", nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean isSelectedInRoute = false;

    @Column(name = "exclusion_reason", columnDefinition = "TEXT", nullable = true)
    private String exclusionReason;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "node_type", length = 30, nullable = false)
    private ItineraryStopNodeType nodeType = ItineraryStopNodeType.ATTRACTION;

    public TempRouteCandidate() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
        if (this.aiPriorityScore == null) {
            this.aiPriorityScore = new BigDecimal("50.00");
        }
        if (this.estimatedCostPerPerson == null) {
            this.estimatedCostPerPerson = new BigDecimal("0.00");
        }
        if (this.isSelectedInRoute == null) {
            this.isSelectedInRoute = false;
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Group getGroup() {
        return group;
    }

    public void setGroup(Group group) {
        this.group = group;
    }

    public Place getPlace() {
        return place;
    }

    public void setPlace(Place place) {
        this.place = place;
    }

    public BigDecimal getAiPriorityScore() {
        return aiPriorityScore;
    }

    public void setAiPriorityScore(BigDecimal aiPriorityScore) {
        this.aiPriorityScore = aiPriorityScore;
    }

    public Integer getRecommendedVisitDurationMin() {
        return recommendedVisitDurationMin;
    }

    public void setRecommendedVisitDurationMin(Integer recommendedVisitDurationMin) {
        this.recommendedVisitDurationMin = recommendedVisitDurationMin;
    }

    public BigDecimal getEstimatedCostPerPerson() {
        return estimatedCostPerPerson;
    }

    public void setEstimatedCostPerPerson(BigDecimal estimatedCostPerPerson) {
        this.estimatedCostPerPerson = estimatedCostPerPerson;
    }

    public LocalTime getIdealTimeWindowStart() {
        return idealTimeWindowStart;
    }

    public void setIdealTimeWindowStart(LocalTime idealTimeWindowStart) {
        this.idealTimeWindowStart = idealTimeWindowStart;
    }

    public LocalTime getIdealTimeWindowEnd() {
        return idealTimeWindowEnd;
    }

    public void setIdealTimeWindowEnd(LocalTime idealTimeWindowEnd) {
        this.idealTimeWindowEnd = idealTimeWindowEnd;
    }

    public HoursConfidence getHoursConfidence() {
        return hoursConfidence;
    }

    public void setHoursConfidence(HoursConfidence hoursConfidence) {
        this.hoursConfidence = hoursConfidence;
    }

    public Integer getKmeansClusterDay() {
        return kmeansClusterDay;
    }

    public void setKmeansClusterDay(Integer kmeansClusterDay) {
        this.kmeansClusterDay = kmeansClusterDay;
    }

    public Boolean getIsSelectedInRoute() {
        return isSelectedInRoute;
    }

    public void setIsSelectedInRoute(Boolean isSelectedInRoute) {
        this.isSelectedInRoute = isSelectedInRoute;
    }

    public String getExclusionReason() {
        return exclusionReason;
    }

    public void setExclusionReason(String exclusionReason) {
        this.exclusionReason = exclusionReason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public ItineraryStopNodeType getNodeType() {
        return nodeType;
    }

    public void setNodeType(ItineraryStopNodeType nodeType) {
        this.nodeType = nodeType;
    }
}