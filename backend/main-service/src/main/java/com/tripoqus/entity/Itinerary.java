package com.tripoqus.entity;

import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.TransportMode;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(
    name = "itineraries",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_itineraries_group_route_version", columnNames = {"group_id", "route_version"})
    }
)
public class Itinerary {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @Column(name = "route_version", nullable = false)
    private Integer routeVersion;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = true)
    private RouteGenerationJob job;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "changed_days", nullable = false, columnDefinition = "INTEGER[] DEFAULT '{}'")
    private Integer[] changedDays = new Integer[0];

    @Enumerated(EnumType.STRING)
    @Column(name = "transport_mode", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'WALKING'")
    private TransportMode transportMode = TransportMode.WALKING;

    @Column(name = "routing_provider", length = 50, nullable = false, columnDefinition = "VARCHAR(50) DEFAULT 'OPENROUTESERVICE'")
    private String routingProvider = "OPENROUTESERVICE";

    @Column(name = "relaxation_stage_applied", nullable = false, columnDefinition = "INT DEFAULT 0 CHECK (relaxation_stage_applied >= 0 AND relaxation_stage_applied <= 3)")
    private Integer relaxationStageApplied = 0;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "solver_metadata", columnDefinition = "JSONB DEFAULT '{}'::jsonb")
    private Map<String, Object> solverMetadata = new HashMap<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'ACTIVE'")
    private ItineraryStatus status = ItineraryStatus.ACTIVE;

    @Column(name = "is_deleted", nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean isDeleted = false;

    @Column(name = "deleted_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime deletedAt;

    @Column(name = "generated_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime generatedAt;

    public Itinerary() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.generatedAt == null) {
            this.generatedAt = OffsetDateTime.now();
        }
        if (this.changedDays == null) {
            this.changedDays = new Integer[0];
        }
        if (this.transportMode == null) {
            this.transportMode = TransportMode.WALKING;
        }
        if (this.routingProvider == null) {
            this.routingProvider = "OPENROUTESERVICE";
        }
        if (this.relaxationStageApplied == null) {
            this.relaxationStageApplied = 0;
        }
        if (this.solverMetadata == null) {
            this.solverMetadata = new HashMap<>();
        }
        if (this.status == null) {
            this.status = ItineraryStatus.ACTIVE;
        }
        if (this.isDeleted == null) {
            this.isDeleted = false;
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

    public Integer getRouteVersion() {
        return routeVersion;
    }

    public void setRouteVersion(Integer routeVersion) {
        this.routeVersion = routeVersion;
    }

    public RouteGenerationJob getJob() {
        return job;
    }

    public void setJob(RouteGenerationJob job) {
        this.job = job;
    }

    public Integer[] getChangedDays() {
        return changedDays;
    }

    public void setChangedDays(Integer[] changedDays) {
        this.changedDays = changedDays;
    }

    public TransportMode getTransportMode() {
        return transportMode;
    }

    public void setTransportMode(TransportMode transportMode) {
        this.transportMode = transportMode;
    }

    public String getRoutingProvider() {
        return routingProvider;
    }

    public void setRoutingProvider(String routingProvider) {
        this.routingProvider = routingProvider;
    }

    public Integer getRelaxationStageApplied() {
        return relaxationStageApplied;
    }

    public void setRelaxationStageApplied(Integer relaxationStageApplied) {
        this.relaxationStageApplied = relaxationStageApplied;
    }

    public Map<String, Object> getSolverMetadata() {
        return solverMetadata;
    }

    public void setSolverMetadata(Map<String, Object> solverMetadata) {
        this.solverMetadata = solverMetadata;
    }

    public ItineraryStatus getStatus() {
        return status;
    }

    public void setStatus(ItineraryStatus status) {
        this.status = status;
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

    public OffsetDateTime getGeneratedAt() {
        return generatedAt;
    }

    public void setGeneratedAt(OffsetDateTime generatedAt) {
        this.generatedAt = generatedAt;
    }
}