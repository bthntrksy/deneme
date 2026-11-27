
package com.tripoqus.repository;

import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    // Register
    boolean existsByEmail(String email);

    // Login
    Optional<User> findByEmail(String email);

    // Existing group and finance operations
    @Query("""
        SELECT u
        FROM User u
        WHERE u.id = :id
          AND u.isDeleted = false
          AND u.status = :status
        """)
    Optional<User> findActiveById(
        @Param("id") UUID id,
        @Param("status") UserStatus status
    );

    // Authentication concurrency control
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT u
        FROM User u
        WHERE u.id = :id
        """)
    Optional<User> findByIdForUpdate(
        @Param("id") UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT u
        FROM User u
        WHERE u.email = :email
        """)
    Optional<User> findByEmailForUpdate(
            @Param("email") String email
    );
}
