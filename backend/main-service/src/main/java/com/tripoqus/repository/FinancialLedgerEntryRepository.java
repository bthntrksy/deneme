package com.tripoqus.repository;

import com.tripoqus.entity.FinancialLedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface FinancialLedgerEntryRepository extends JpaRepository<FinancialLedgerEntry, UUID> {

    @Query("""
        SELECT fle
        FROM FinancialLedgerEntry fle
        JOIN FETCH fle.user
        LEFT JOIN FETCH fle.sourceSplit
        WHERE fle.sourceExpense.id = :sourceExpenseId
          AND fle.reversedEntry IS NULL
        ORDER BY fle.createdAt ASC, fle.id ASC
        """)
    List<FinancialLedgerEntry> findOriginalEntriesBySourceExpenseId(@Param("sourceExpenseId") UUID sourceExpenseId);

    boolean existsBySourceExpenseIdAndReversedEntryIsNotNull(UUID sourceExpenseId);

    @Query("""
        SELECT SUM(CASE WHEN TRIM(fle.direction) = 'CREDIT' THEN fle.amount ELSE -fle.amount END)
        FROM FinancialLedgerEntry fle
        WHERE fle.group.id = :groupId
          AND fle.user.id = :userId
        """)
    BigDecimal calculateNetBalanceByGroupIdAndUserId(
        @Param("groupId") UUID groupId,
        @Param("userId") UUID userId
    );

    @Query("""
        SELECT fle.user.id,
               SUM(CASE WHEN TRIM(fle.direction) = 'CREDIT' THEN fle.amount ELSE -fle.amount END)
        FROM FinancialLedgerEntry fle
        WHERE fle.group.id = :groupId
        GROUP BY fle.user.id
        """)
    List<Object[]> findNetBalancesByGroupId(@Param("groupId") UUID groupId);

    @Query("""
        SELECT fle
        FROM FinancialLedgerEntry fle
        JOIN FETCH fle.user
        WHERE fle.group.id = :groupId
        ORDER BY fle.createdAt ASC, fle.id ASC
        """)
    List<FinancialLedgerEntry> findAllByGroupIdWithUser(@Param("groupId") UUID groupId);

    @Query(
        value = """
            SELECT fle
            FROM FinancialLedgerEntry fle
            JOIN FETCH fle.user
            WHERE fle.group.id = :groupId
            ORDER BY fle.createdAt ASC, fle.id ASC
            """,
        countQuery = """
            SELECT COUNT(fle)
            FROM FinancialLedgerEntry fle
            WHERE fle.group.id = :groupId
            """
    )
    Page<FinancialLedgerEntry> findAllByGroupIdWithUser(
        @Param("groupId") UUID groupId,
        Pageable pageable
    );

    boolean existsBySourcePaymentId(UUID sourcePaymentId);
}