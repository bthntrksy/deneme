package com.tripoqus.repository;

import com.tripoqus.entity.ExpenseSplit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExpenseSplitRepository extends JpaRepository<ExpenseSplit, UUID> {

    @Query("""
        SELECT es
        FROM ExpenseSplit es
        JOIN FETCH es.user
        WHERE es.expense.id = :expenseId
          AND es.isDeleted = false
        ORDER BY es.user.id ASC
        """)
    List<ExpenseSplit> findAllByExpenseIdWithUser(@Param("expenseId") UUID expenseId);

    @Query("""
        SELECT es
        FROM ExpenseSplit es
        JOIN FETCH es.user
        WHERE es.expense.id IN :expenseIds
          AND es.isDeleted = false
        ORDER BY es.user.id ASC
        """)
    List<ExpenseSplit> findAllByExpenseIdInWithUser(@Param("expenseIds") Collection<UUID> expenseIds);
}