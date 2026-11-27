package com.tripoqus.repository;

import com.tripoqus.entity.SettlementPayment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface SettlementPaymentRepository extends JpaRepository<SettlementPayment, UUID> {

    @Query("""
        SELECT sp
        FROM SettlementPayment sp
        JOIN FETCH sp.group
        JOIN FETCH sp.fromUser
        JOIN FETCH sp.toUser
        WHERE sp.idempotencyKey = :idempotencyKey
        """)
    Optional<SettlementPayment> findByIdempotencyKeyWithUsers(@Param("idempotencyKey") String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT sp
        FROM SettlementPayment sp
        WHERE sp.group.id = :groupId
          AND sp.id = :paymentId
        """)
    Optional<SettlementPayment> findByGroupIdAndIdForUpdate(
        @Param("groupId") UUID groupId,
        @Param("paymentId") UUID paymentId
    );
}