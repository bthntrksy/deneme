package com.tripoqus.repository;

import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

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
}