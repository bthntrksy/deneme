package com.tripoqus.repository;

import com.tripoqus.entity.GroupInvite;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface GroupInviteRepository extends JpaRepository<GroupInvite, UUID> {

    boolean existsByInviteCode(String inviteCode);

    @Query("""
        SELECT gi.group.id
        FROM GroupInvite gi
        WHERE gi.inviteCode = :inviteCode
        """)
    Optional<UUID> findGroupIdByInviteCode(@Param("inviteCode") String inviteCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT gi
        FROM GroupInvite gi
        WHERE gi.group.id = :groupId
          AND gi.inviteCode = :inviteCode
        """)
    Optional<GroupInvite> findByGroupIdAndInviteCodeForUpdate(
        @Param("groupId") UUID groupId,
        @Param("inviteCode") String inviteCode
    );
}