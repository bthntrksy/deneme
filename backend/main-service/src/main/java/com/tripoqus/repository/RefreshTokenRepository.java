
package com.tripoqus.repository;

import com.tripoqus.entity.RefreshToken;

import com.tripoqus.entity.enums.UserStatus;
import java.time.OffsetDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository
        extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Query("""
        SELECT rt.user.id
        FROM RefreshToken rt
        WHERE rt.tokenHash = :tokenHash
        """)
    Optional<UUID> findUserIdByTokenHash(
        @Param("tokenHash") String tokenHash
    );

    @Query("""
        SELECT rt
        FROM RefreshToken rt
        WHERE rt.user.id = :userId
          AND rt.familyId = :familyId
          AND rt.isRevoked = false
        """)
    List<RefreshToken> findUnrevokedByUserIdAndFamilyId(
        @Param("userId") UUID userId,
        @Param("familyId") UUID familyId
    );

    @Query("""
        SELECT CASE WHEN COUNT(rt) > 0
            THEN true ELSE false END
        FROM RefreshToken rt
        WHERE rt.user.id = :userId
        AND rt.familyId = :familyId
        AND rt.isRevoked = false
        AND rt.expiresAt > :now
        AND rt.user.isDeleted = false
        AND rt.user.status = :status
        """)
    boolean existsActiveSession(
            @Param("userId") UUID userId,
            @Param("familyId") UUID familyId,
            @Param("now") OffsetDateTime now,
            @Param("status") UserStatus status
    );
}
