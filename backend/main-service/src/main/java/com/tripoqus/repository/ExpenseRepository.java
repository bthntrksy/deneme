package com.tripoqus.repository;

import com.tripoqus.entity.Expense;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExpenseRepository extends JpaRepository<Expense, UUID> {

    @Query("""
        SELECT e
        FROM Expense e
        JOIN FETCH e.paidByUser
        JOIN FETCH e.createdByUser
        LEFT JOIN FETCH e.cancelledByUser
        WHERE e.group.id = :groupId
          AND e.isDeleted = false
        ORDER BY e.expenseDate DESC, e.createdAt DESC
        """)
    List<Expense> findAllByGroupIdWithUsers(@Param("groupId") UUID groupId);

    @Query(
        value = """
            SELECT e
            FROM Expense e
            JOIN FETCH e.paidByUser
            JOIN FETCH e.createdByUser
            LEFT JOIN FETCH e.cancelledByUser
            WHERE e.group.id = :groupId
              AND e.isDeleted = false
            ORDER BY e.expenseDate DESC, e.createdAt DESC
            """,
        countQuery = """
            SELECT COUNT(e)
            FROM Expense e
            WHERE e.group.id = :groupId
              AND e.isDeleted = false
            """
    )
    Page<Expense> findAllByGroupIdWithUsers(
        @Param("groupId") UUID groupId,
        Pageable pageable
    );

    @Query("""
        SELECT e
        FROM Expense e
        JOIN FETCH e.paidByUser
        JOIN FETCH e.createdByUser
        LEFT JOIN FETCH e.cancelledByUser
        WHERE e.group.id = :groupId
          AND e.id = :expenseId
          AND e.isDeleted = false
        """)
    Optional<Expense> findByGroupIdAndIdWithUsers(
        @Param("groupId") UUID groupId,
        @Param("expenseId") UUID expenseId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT e
        FROM Expense e
        WHERE e.group.id = :groupId
          AND e.id = :expenseId
          AND e.isDeleted = false
        """)
    Optional<Expense> findByGroupIdAndIdForUpdate(
        @Param("groupId") UUID groupId,
        @Param("expenseId") UUID expenseId
    );

    @Modifying(flushAutomatically = true)
    @Query("""
        UPDATE Expense e
        SET e.hasSettledPaymentLock = true
        WHERE e.group.id = :groupId
          AND e.status = com.tripoqus.entity.enums.ExpenseStatus.ACTIVE
          AND e.isDeleted = false
          AND e.hasSettledPaymentLock = false
        """)
    int lockActiveExpensesByGroupId(@Param("groupId") UUID groupId);
}