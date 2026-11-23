package com.tripoqus.entity;

import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.PreferredPace;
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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
    name = "group_members",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_group_members_group_user", columnNames = {"group_id", "user_id"})
    }
)
public class GroupMember {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'MEMBER'")
    private GroupMemberRole role = GroupMemberRole.MEMBER;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'ACTIVE'")
    private GroupMemberStatus status = GroupMemberStatus.ACTIVE;

    @Column(name = "max_budget", precision = 12, scale = 2, nullable = true)
    private BigDecimal maxBudget;

    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_pace", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'MODERATE'")
    private PreferredPace preferredPace = PreferredPace.MODERATE;

    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_transport", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'WALKING'")
    private TransportMode preferredTransport = TransportMode.WALKING;

    @Column(name = "joined_at", nullable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime joinedAt;

    @Column(name = "left_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime leftAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime updatedAt;

    public GroupMember() {
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (this.joinedAt == null) {
            this.joinedAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
        if (this.role == null) {
            this.role = GroupMemberRole.MEMBER;
        }
        if (this.status == null) {
            this.status = GroupMemberStatus.ACTIVE;
        }
        if (this.preferredPace == null) {
            this.preferredPace = PreferredPace.MODERATE;
        }
        if (this.preferredTransport == null) {
            this.preferredTransport = TransportMode.WALKING;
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

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public GroupMemberRole getRole() {
        return role;
    }

    public void setRole(GroupMemberRole role) {
        this.role = role;
    }

    public GroupMemberStatus getStatus() {
        return status;
    }

    public void setStatus(GroupMemberStatus status) {
        this.status = status;
    }

    public BigDecimal getMaxBudget() {
        return maxBudget;
    }

    public void setMaxBudget(BigDecimal maxBudget) {
        this.maxBudget = maxBudget;
    }

    public PreferredPace getPreferredPace() {
        return preferredPace;
    }

    public void setPreferredPace(PreferredPace preferredPace) {
        this.preferredPace = preferredPace;
    }

    public TransportMode getPreferredTransport() {
        return preferredTransport;
    }

    public void setPreferredTransport(TransportMode preferredTransport) {
        this.preferredTransport = preferredTransport;
    }

    public OffsetDateTime getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(OffsetDateTime joinedAt) {
        this.joinedAt = joinedAt;
    }

    public OffsetDateTime getLeftAt() {
        return leftAt;
    }

    public void setLeftAt(OffsetDateTime leftAt) {
        this.leftAt = leftAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}