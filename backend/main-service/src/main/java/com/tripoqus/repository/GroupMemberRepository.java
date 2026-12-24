package com.tripoqus.repository;

import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GroupMemberRepository extends JpaRepository<GroupMember, UUID> {

    @Query("""
        SELECT CASE WHEN COUNT(gm) > 0 THEN true ELSE false END
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
          AND gm.user.id = :userId
          AND gm.status = :status
          AND gm.group.isDeleted = false
        """)
    boolean existsActiveMembership(
        @Param("groupId") UUID groupId,
        @Param("userId") UUID userId,
        @Param("status") GroupMemberStatus status
    );

    @Query("""
        SELECT CASE WHEN COUNT(gm) > 0 THEN true ELSE false END
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
          AND gm.user.id = :userId
          AND gm.role = :role
          AND gm.status = :status
          AND gm.group.isDeleted = false
        """)
    boolean existsActiveMembershipWithRole(
        @Param("groupId") UUID groupId,
        @Param("userId") UUID userId,
        @Param("role") GroupMemberRole role,
        @Param("status") GroupMemberStatus status
    );

    @Query("""
        SELECT COUNT(gm)
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
          AND gm.status = :status
        """)
    long countByGroupIdAndStatus(
        @Param("groupId") UUID groupId,
        @Param("status") GroupMemberStatus status
    );

    @Query("""
        SELECT gm
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
          AND gm.user.id = :userId
        """)
    Optional<GroupMember> findByGroupIdAndUserId(
        @Param("groupId") UUID groupId,
        @Param("userId") UUID userId
    );
    
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT gm
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
          AND gm.user.id = :userId
        """)
    Optional<GroupMember> findByGroupIdAndUserIdForUpdate(
        @Param("groupId") UUID groupId,
        @Param("userId") UUID userId
    );

    @Query("""
        SELECT gm
        FROM GroupMember gm
        JOIN FETCH gm.group g
        WHERE gm.user.id = :userId
          AND gm.status = :status
          AND g.isDeleted = false
        ORDER BY g.createdAt DESC
        """)
    List<GroupMember> findAllByUserIdAndStatusWithGroup(
        @Param("userId") UUID userId,
        @Param("status") GroupMemberStatus status
    );

    @Query("""
        SELECT gm
        FROM GroupMember gm
        JOIN FETCH gm.user u
        WHERE gm.group.id = :groupId
          AND gm.status = :status
        ORDER BY gm.joinedAt ASC
        """)
    List<GroupMember> findAllByGroupIdAndStatusWithUser(
        @Param("groupId") UUID groupId,
        @Param("status") GroupMemberStatus status
    );

    @Query("""
        SELECT gm
        FROM GroupMember gm
        JOIN FETCH gm.user u
        WHERE gm.group.id IN :groupIds
          AND gm.status = :status
        ORDER BY gm.joinedAt ASC
        """)
    List<GroupMember> findAllByGroupIdInAndStatusWithUser(
        @Param("groupIds") Collection<UUID> groupIds,
        @Param("status") GroupMemberStatus status
    );
}