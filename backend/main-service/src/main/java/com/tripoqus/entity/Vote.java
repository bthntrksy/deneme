package com.tripoqus.entity;

import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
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
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "votes")
public class Vote {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "itinerary_id", nullable = false)
    private Itinerary itinerary;

    @Column(name = "base_route_version", nullable = false)
    private Integer baseRouteVersion;

    @Column(name = "day_number", nullable = false)
    private Integer dayNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "vote_type", length = 20, nullable = false)
    private VoteType voteType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "target_place_id", nullable = false)
    private Place targetPlace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_stop_id", nullable = true)
    private ItineraryStop targetStop;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "initiated_by", nullable = false)
    private User initiatedBy;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "eligible_voter_ids", nullable = false, columnDefinition = "UUID[]")
    private UUID[] eligibleVoterIds;

    @Column(name = "total_eligible_voters", nullable = false)
    private Integer totalEligibleVoters;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(
        name = "required_majority_count",
        insertable = false,
        updatable = false,
        columnDefinition = "INT GENERATED ALWAYS AS ((total_eligible_voters / 2) + 1) STORED"
    )
    private Integer requiredMajorityCount;

    @Column(name = "approve_count", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer approveCount = 0;

    @Column(name = "reject_count", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer rejectCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'ACTIVE'")
    private VoteStatus status = VoteStatus.ACTIVE;

    @Column(name = "expires_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime expiresAt;

    @Column(name = "resolved_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime resolvedAt;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime updatedAt;

    public Vote() {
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
        if (this.approveCount == null) {
            this.approveCount = 0;
        }
        if (this.rejectCount == null) {
            this.rejectCount = 0;
        }
        if (this.status == null) {
            this.status = VoteStatus.ACTIVE;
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

    public Group getGroup() {
        return group;
    }

    public void setGroup(Group group) {
        this.group = group;
    }

    public Itinerary getItinerary() {
        return itinerary;
    }

    public void setItinerary(Itinerary itinerary) {
        this.itinerary = itinerary;
    }

    public Integer getBaseRouteVersion() {
        return baseRouteVersion;
    }

    public void setBaseRouteVersion(Integer baseRouteVersion) {
        this.baseRouteVersion = baseRouteVersion;
    }

    public Integer getDayNumber() {
        return dayNumber;
    }

    public void setDayNumber(Integer dayNumber) {
        this.dayNumber = dayNumber;
    }

    public VoteType getVoteType() {
        return voteType;
    }

    public void setVoteType(VoteType voteType) {
        this.voteType = voteType;
    }

    public Place getTargetPlace() {
        return targetPlace;
    }

    public void setTargetPlace(Place targetPlace) {
        this.targetPlace = targetPlace;
    }

    public ItineraryStop getTargetStop() {
        return targetStop;
    }

    public void setTargetStop(ItineraryStop targetStop) {
        this.targetStop = targetStop;
    }

    public User getInitiatedBy() {
        return initiatedBy;
    }

    public void setInitiatedBy(User initiatedBy) {
        this.initiatedBy = initiatedBy;
    }

    public UUID[] getEligibleVoterIds() {
        return eligibleVoterIds;
    }

    public void setEligibleVoterIds(UUID[] eligibleVoterIds) {
        this.eligibleVoterIds = eligibleVoterIds;
    }

    public Integer getTotalEligibleVoters() {
        return totalEligibleVoters;
    }

    public void setTotalEligibleVoters(Integer totalEligibleVoters) {
        this.totalEligibleVoters = totalEligibleVoters;
    }

    public Integer getRequiredMajorityCount() {
        return requiredMajorityCount;
    }

    public void setRequiredMajorityCount(Integer requiredMajorityCount) {
        this.requiredMajorityCount = requiredMajorityCount;
    }

    public Integer getApproveCount() {
        return approveCount;
    }

    public void setApproveCount(Integer approveCount) {
        this.approveCount = approveCount;
    }

    public Integer getRejectCount() {
        return rejectCount;
    }

    public void setRejectCount(Integer rejectCount) {
        this.rejectCount = rejectCount;
    }

    public VoteStatus getStatus() {
        return status;
    }

    public void setStatus(VoteStatus status) {
        this.status = status;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public OffsetDateTime getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(OffsetDateTime resolvedAt) {
        this.resolvedAt = resolvedAt;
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