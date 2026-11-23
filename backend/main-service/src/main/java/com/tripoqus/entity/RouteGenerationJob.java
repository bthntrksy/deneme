package com.tripoqus.entity;

import com.tripoqus.entity.enums.RouteGenerationJobStatus;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "route_generation_jobs")
public class RouteGenerationJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "triggered_by", nullable = true)
    private User triggeredBy;

    @Column(name = "source_vote_id", nullable = true)
    private UUID sourceVoteId;

    @Column(name = "trigger_reason", length = 50, nullable = false, columnDefinition = "VARCHAR(50) DEFAULT 'INITIAL_GENERATE'")
    private String triggerReason = "INITIAL_GENERATE";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'PENDING'")
    private RouteGenerationJobStatus status = RouteGenerationJobStatus.PENDING;

    @Column(name = "relaxation_level_reached", columnDefinition = "INT DEFAULT 0 CHECK (relaxation_level_reached >= 0 AND relaxation_level_reached <= 3)")
    private Integer relaxationLevelReached = 0;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "warnings", columnDefinition = "JSONB DEFAULT '[]'::jsonb")
    private List<Object> warnings = new ArrayList<>();

    @Column(name = "error_message", columnDefinition = "TEXT", nullable = true)
    private String errorMessage;

    @Column(name = "result_route_version", nullable = true)
    private Integer resultRouteVersion;

    @Column(name = "started_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime startedAt;

    @Column(name = "completed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    public RouteGenerationJob() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
        if (this.triggerReason == null) {
            this.triggerReason = "INITIAL_GENERATE";
        }
        if (this.status == null) {
            this.status = RouteGenerationJobStatus.PENDING;
        }
        if (this.relaxationLevelReached == null) {
            this.relaxationLevelReached = 0;
        }
        if (this.warnings == null) {
            this.warnings = new ArrayList<>();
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

    public User getTriggeredBy() {
        return triggeredBy;
    }

    public void setTriggeredBy(User triggeredBy) {
        this.triggeredBy = triggeredBy;
    }

    public UUID getSourceVoteId() {
        return sourceVoteId;
    }

    public void setSourceVoteId(UUID sourceVoteId) {
        this.sourceVoteId = sourceVoteId;
    }

    public String getTriggerReason() {
        return triggerReason;
    }

    public void setTriggerReason(String triggerReason) {
        this.triggerReason = triggerReason;
    }

    public RouteGenerationJobStatus getStatus() {
        return status;
    }

    public void setStatus(RouteGenerationJobStatus status) {
        this.status = status;
    }

    public Integer getRelaxationLevelReached() {
        return relaxationLevelReached;
    }

    public void setRelaxationLevelReached(Integer relaxationLevelReached) {
        this.relaxationLevelReached = relaxationLevelReached;
    }

    public List<Object> getWarnings() {
        return warnings;
    }

    public void setWarnings(List<Object> warnings) {
        this.warnings = warnings;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Integer getResultRouteVersion() {
        return resultRouteVersion;
    }

    public void setResultRouteVersion(Integer resultRouteVersion) {
        this.resultRouteVersion = resultRouteVersion;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(OffsetDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(OffsetDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}